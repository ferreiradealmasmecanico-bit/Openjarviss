package ai.openjarvis.mobile

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class OpenJarvisApi {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.MINUTES)
        .build()

    fun stream(
        provider: Provider,
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
    ): Flow<String> {
        InputValidator.validateMessage(messages.lastOrNull()?.content.orEmpty())
        require(messages.all { it.role in ALLOWED_ROLES }) { "A conversa contém um papel de mensagem inválido." }
        return when (provider) {
            Provider.OPENJARVIS_SERVER ->
                streamOpenJarvisServer(baseUrl, apiKey, model, messages.last().content)
            Provider.GEMINI -> streamGemini(baseUrl, apiKey, model, messages)
            Provider.OPENAI ->
                streamOpenAi(baseUrl.ifBlank { defaultBaseUrl(provider) }, apiKey, model, messages)
            Provider.OPENAI_COMPATIBLE -> streamOpenAi(baseUrl, apiKey, model, messages)
        }
    }

    private fun normalizeBaseUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/').ifBlank {
            throw IllegalArgumentException("Informe a URL do servidor ou provedor.")
        }

    private fun validateHttpUrl(rawUrl: String) {
        InputValidator.validateHttpUrl(rawUrl)
    }

    private fun streamOpenJarvisServer(
        baseUrl: String,
        apiKey: String,
        model: String,
        message: String
    ): Flow<String> {
        val normalized = normalizeBaseUrl(baseUrl)
        validateHttpUrl(normalized)
        val wsUrl = normalized
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/v1/chat/stream"
        val requestBuilder = Request.Builder().url(wsUrl)
        if (apiKey.isNotBlank()) requestBuilder.addHeader("Authorization", "Bearer $apiKey")

        return callbackFlow {
            val assembled = StringBuilder()
            var completed = false
            val socket = client.newWebSocket(requestBuilder.build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!webSocket.send(JSONObject().put("message", message).put("model", model).toString())) {
                        close(IOException("Não foi possível enviar a mensagem ao servidor OpenJarvis."))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val data = JSONObject(text)
                        when (data.optString("type")) {
                            "chunk" -> {
                                val chunk = data.optString("content")
                                if (chunk.isNotEmpty()) {
                                    assembled.append(chunk)
                                    trySend(chunk)
                                }
                            }
                            "done" -> {
                                if (assembled.isEmpty()) {
                                    data.optString("content").takeIf { it.isNotBlank() }?.let {
                                        assembled.append(it)
                                        trySend(it)
                                    }
                                }
                                completed = true
                                close()
                                webSocket.close(1000, "done")
                            }
                            "error" -> {
                                completed = true
                                close(IOException(data.optString("detail", "Erro do servidor OpenJarvis.")))
                                webSocket.close(1000, "error")
                            }
                        }
                    } catch (e: Exception) {
                        completed = true
                        close(IOException("Resposta inválida do servidor OpenJarvis.", e))
                        webSocket.close(1002, "invalid response")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    completed = true
                    close(IOException(t.message ?: "Falha de conexão com o servidor OpenJarvis.", t))
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!completed) close(IOException("Conexão encerrada antes da resposta final."))
                }
            })
            awaitClose { socket.cancel() }
        }
    }

    private fun streamGemini(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
    ): Flow<String> {
        if (apiKey.isBlank()) throw IllegalArgumentException("Configure uma chave da API Gemini nas Configurações.")
        val safeModel = validateModelName(model, "Gemini")
        val endpointBase = normalizeBaseUrl(baseUrl.ifBlank { defaultBaseUrl(Provider.GEMINI) })
        validateHttpUrl(endpointBase)

        val contents = JSONArray()
        val systemParts = JSONArray()
        messages.forEach { message ->
            if (message.role == "system") {
                systemParts.put(JSONObject().put("text", message.content))
            } else {
                val role = if (message.role == "assistant") "model" else "user"
                contents.put(
                    JSONObject()
                        .put("role", role)
                        .put("parts", JSONArray().put(JSONObject().put("text", message.content)))
                )
            }
        }
        val body = JSONObject().put("contents", contents)
        if (systemParts.length() > 0) body.put("systemInstruction", JSONObject().put("parts", systemParts))
        val request = Request.Builder()
            .url("$endpointBase/models/$safeModel:streamGenerateContent?alt=sse")
            .addHeader("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return streamSse(request, ::geminiChunk)
    }

    private fun streamOpenAi(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
    ): Flow<String> {
        if (apiKey.isBlank()) throw IllegalArgumentException("Configure a chave da API do provedor nas Configurações.")
        if (model.isBlank()) throw IllegalArgumentException("Informe o nome do modelo.")
        val normalized = normalizeBaseUrl(baseUrl)
        validateHttpUrl(normalized)
        val url = if (normalized.endsWith("/chat/completions")) normalized else "$normalized/chat/completions"
        val messageArray = JSONArray()
        messages.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        val body = JSONObject()
            .put("model", model.trim())
            .put("messages", messageArray)
            .put("temperature", 0.7)
            .put("stream", true)
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return streamSse(request, ::openAiChunk)
    }

    private fun streamSse(request: Request, decode: (JSONObject) -> String?): Flow<String> = callbackFlow {
        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                close(IOException(e.message ?: "Falha de rede ao conectar ao provedor.", e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!response.isSuccessful) {
                        close(IOException(providerError(response)))
                        return
                    }
                    val body = response.body
                    if (body == null) {
                        close(IOException("O provedor retornou uma resposta vazia."))
                        return
                    }
                    try {
                        val source = body.source()
                        while (!source.exhausted()) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val payload = line.substringAfter("data:").trim()
                            if (payload.isEmpty()) continue
                            if (payload == "[DONE]") break
                            val json = try {
                                JSONObject(payload)
                            } catch (e: Exception) {
                                throw IOException("O provedor enviou um evento de streaming inválido.", e)
                            }
                            json.optJSONObject("error")?.let { error ->
                                throw IOException(error.optString("message").ifBlank { "Erro retornado pelo provedor." })
                            }
                            decode(json)?.takeIf { it.isNotEmpty() }?.let { chunk ->
                                if (trySend(chunk).isFailure) {
                                    call.cancel()
                                    return
                                }
                            }
                        }
                        close()
                    } catch (e: Exception) {
                        close(if (e is IOException) e else IOException("Erro ao ler a resposta do provedor.", e))
                    }
                }
            }
        })
        awaitClose { call.cancel() }
    }

    private fun geminiChunk(json: JSONObject): String? {
        val parts = json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: return null
        return buildString {
            for (index in 0 until parts.length()) {
                append(parts.optJSONObject(index)?.optString("text").orEmpty())
            }
        }.ifEmpty { null }
    }

    private fun openAiChunk(json: JSONObject): String? =
        json.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("delta")
            ?.optString("content")
            ?.takeIf { it.isNotEmpty() }

    private fun providerError(response: Response): String {
        val responseBody = response.body?.string().orEmpty()
        val detail = try {
            val json = JSONObject(responseBody)
            json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: json.optString("detail").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        return detail ?: "Erro HTTP ${response.code} do provedor."
    }

    private fun validateModelName(model: String, provider: String): String {
        val value = model.trim().removePrefix("models/")
        if (value.isBlank() || !value.matches(Regex("[A-Za-z0-9._-]+"))) {
            throw IllegalArgumentException("Informe um nome de modelo $provider válido.")
        }
        return value
    }

    companion object {
        private val ALLOWED_ROLES = setOf("system", "user", "assistant")
    }
}
