package ai.openjarvis.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OpenJarvisApi {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun send(
        provider: Provider,
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
    ): String = withContext(Dispatchers.IO) {
        validateMessage(messages.lastOrNull()?.content.orEmpty())
        when (provider) {
            Provider.OPENJARVIS_SERVER -> sendOpenJarvisServer(baseUrl, apiKey, model, messages.last().content)
            Provider.GEMINI -> sendGemini(baseUrl, apiKey, model, messages)
            Provider.OPENAI -> sendOpenAi(baseUrl.ifBlank { "https://api.openai.com/v1" }, apiKey, model, messages)
            Provider.OPENAI_COMPATIBLE -> sendOpenAi(normalizeBaseUrl(baseUrl), apiKey, model, messages)
        }
    }

    private fun validateMessage(message: String) {
        InputValidator.validateMessage(message)
    }

    private fun normalizeBaseUrl(baseUrl: String): String =
        baseUrl.trim().trimEnd('/').ifBlank { throw IllegalArgumentException("Informe a URL do servidor ou provedor.") }

    private fun validateHttpUrl(rawUrl: String) {
        InputValidator.validateHttpUrl(rawUrl)
    }

    private fun sendOpenJarvisServer(baseUrl: String, apiKey: String, model: String, message: String): String {
        val normalized = normalizeBaseUrl(baseUrl)
        validateHttpUrl(normalized)
        val wsUrl = normalized
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/v1/chat/stream"
        val requestBuilder = Request.Builder().url(wsUrl)
        if (apiKey.isNotBlank()) requestBuilder.addHeader("Authorization", "Bearer $apiKey")
        val latch = CountDownLatch(1)
        val result = StringBuilder()
        var failure: String? = null
        val socket = client.newWebSocket(requestBuilder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                webSocket.send(JSONObject().put("message", message).put("model", model).toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val data = JSONObject(text)
                    when (data.optString("type")) {
                        "chunk" -> result.append(data.optString("content"))
                        "done" -> {
                            if (result.isEmpty()) result.append(data.optString("content"))
                            latch.countDown()
                            webSocket.close(1000, "done")
                        }
                        "error" -> {
                            failure = data.optString("detail", "Erro do servidor")
                            latch.countDown()
                            webSocket.close(1000, "error")
                        }
                    }
                } catch (_: Exception) {
                    failure = "Resposta inválida do servidor"
                    latch.countDown()
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                failure = t.message ?: "Falha de conexão"
                latch.countDown()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (latch.count > 0) {
                    failure = "Conexão encerrada antes da resposta final."
                    latch.countDown()
                }
            }
        })
        val completed = latch.await(180, TimeUnit.SECONDS)
        if (!completed) {
            socket.cancel()
            throw IOException("Tempo limite: o servidor não respondeu em 180 segundos.")
        }
        failure?.let { throw IOException("Erro do servidor: $it") }
        return result.toString().ifBlank { throw IOException("O servidor encerrou sem enviar resposta.") }
    }

    private fun sendGemini(baseUrl: String, apiKey: String, model: String, messages: List<ChatMessage>): String {
        if (apiKey.isBlank()) throw IllegalArgumentException("Informe a chave da API Gemini.")
        if (model.isBlank()) throw IllegalArgumentException("Informe o nome do modelo Gemini.")
        val endpointBase = normalizeBaseUrl(baseUrl.ifBlank { "https://generativelanguage.googleapis.com/v1beta" })
        validateHttpUrl(endpointBase)
        val safeModel = model.trim().removePrefix("models/")
        val url = "$endpointBase/models/$safeModel:generateContent"
        val contents = JSONArray()
        messages.forEach { message ->
            if (message.role != "system") {
                val role = if (message.role == "assistant") "model" else "user"
                contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", message.content))))
            }
        }
        val body = JSONObject().put("contents", contents)
        val request = Request.Builder().url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return executeJsonRequest(request) { json ->
            val candidates = json.optJSONArray("candidates")
            val text = candidates?.optJSONObject(0)?.optJSONObject("content")
                ?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
            if (!text.isNullOrBlank()) text else throw IOException(extractProviderError(json, "O Gemini não retornou texto."))
        }
    }

    private fun sendOpenAi(baseUrl: String, apiKey: String, model: String, messages: List<ChatMessage>): String {
        if (apiKey.isBlank()) throw IllegalArgumentException("Informe a chave da API.")
        if (model.isBlank()) throw IllegalArgumentException("Informe o nome do modelo.")
        val normalized = normalizeBaseUrl(baseUrl)
        validateHttpUrl(normalized)
        val url = if (normalized.endsWith("/chat/completions")) normalized else "$normalized/chat/completions"
        val messageArray = JSONArray()
        messages.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.content))
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", messageArray)
            .put("temperature", 0.7)
        val request = Request.Builder().url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        return executeJsonRequest(request) { json ->
            val choices = json.optJSONArray("choices")
            val text = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                ?: choices?.optJSONObject(0)?.optString("text")
            if (!text.isNullOrBlank()) text else throw IOException(extractProviderError(json, "O provedor não retornou texto."))
        }
    }

    private fun executeJsonRequest(request: Request, extractor: (JSONObject) -> String): String {
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = try {
                    JSONObject(text).optJSONObject("error")?.optString("message")
                        ?: JSONObject(text).optString("detail")
                } catch (_: Exception) {
                    null
                }
                throw IOException(detail?.takeIf { it.isNotBlank() } ?: "Erro HTTP ${response.code}")
            }
            if (text.isBlank()) throw IOException("Resposta vazia do provedor.")
            return try {
                extractor(JSONObject(text))
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException("Resposta JSON inválida do provedor.", e)
            }
        }
    }

    private fun extractProviderError(json: JSONObject, fallback: String): String {
        return json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: fallback
    }
}
