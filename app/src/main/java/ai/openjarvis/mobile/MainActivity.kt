package ai.openjarvis.mobile

import android.os.Bundle
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import java.io.IOException
import kotlinx.coroutines.launch

private val Navy = Color(0xFF080D18)
private val Panel = Color(0xFF111B2B)
private val Cyan = Color(0xFF65D6FF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            JarvisApp(applicationContext)
        }
    }
}

@Composable
fun JarvisApp(applicationContext: android.content.Context) {
    val prefs = remember { applicationContext.getSharedPreferences("openjarvis_config", android.content.Context.MODE_PRIVATE) }
    val secure = remember { SecurePreferences(applicationContext) }
    val repository = remember { ChatRepository(applicationContext) }
    var provider by remember { mutableStateOf(loadInitialProvider(prefs)) }
    val initialCredential = remember {
        runCatching { secure.get(apiKeyPreferenceKey(provider)).orEmpty() }
    }
    var baseUrl by remember { mutableStateOf(loadBaseUrl(prefs, provider)) }
    var apiKey by remember { mutableStateOf(initialCredential.getOrDefault("")) }
    var credentialError by remember {
        mutableStateOf(initialCredential.exceptionOrNull()?.message)
    }
    var model by remember { mutableStateOf(loadModel(prefs, provider)) }
    var tab by remember { mutableStateOf("chat") }
    var busy by remember { mutableStateOf(false) }
    var connection by remember {
        mutableStateOf(
            if (credentialError != null) "Falha ao recuperar API Key"
            else if (apiKey.isBlank() && provider != Provider.OPENJARVIS_SERVER) "Configure uma API Key"
            else "Não testada"
        )
    }
    var connectionOk by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var streamingResponse by remember { mutableStateOf("") }
    var activeGeneration by remember { mutableStateOf<Job?>(null) }
    var conversations by remember { mutableStateOf(repository.load()) }
    var activeId by remember { mutableStateOf(conversations.lastOrNull()?.id) }
    var clearDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val api = remember { OpenJarvisApi() }

    fun persistConfig(explicitlyConfigured: Boolean = false): String {
        val editor = prefs.edit()
            .putString("provider", provider.name)
            .putString("baseUrl", baseUrl.trim())
            .putString("model", model.trim())
            .putString("baseUrl_${provider.name}", baseUrl.trim())
            .putString("model_${provider.name}", model.trim())
        when (provider) {
            Provider.GEMINI -> editor.putString("geminiBaseUrl", baseUrl.trim())
            Provider.OPENAI -> editor.putString("openAiBaseUrl", baseUrl.trim())
            Provider.OPENAI_COMPATIBLE -> editor.putString("compatibleBaseUrl", baseUrl.trim())
            Provider.OPENJARVIS_SERVER -> editor.putString("serverBaseUrl", baseUrl.trim())
        }
        if (explicitlyConfigured) editor.putBoolean("providerConfigured", true)
        editor.apply()
        val keyName = apiKeyPreferenceKey(provider)
        val value = apiKey.trim()
        if (value.isNotEmpty()) {
            secure.put(keyName, value)
        } else if (explicitlyConfigured) {
            secure.put(keyName, "")
        }
        if (credentialError != null && value.isBlank()) {
            throw CredentialStorageException(credentialError ?: "A chave salva não pôde ser recuperada.")
        }
        val recovered = secure.get(keyName).orEmpty()
        if (value.isNotEmpty() && recovered != value) {
            throw CredentialStorageException("A chave salva não pôde ser confirmada no armazenamento seguro.")
        }
        apiKey = recovered
        credentialError = null
        return recovered
    }

    fun activeMessages(): MutableList<ChatMessage> {
        val current = conversations.find { it.id == activeId }
        return current?.messages?.toMutableList() ?: mutableListOf()
    }

    fun saveConversation(id: Long, messages: List<ChatMessage>, select: Boolean) {
        val title = conversations.find { it.id == id }?.title
            ?: messages.firstOrNull { it.role == "user" }?.content?.take(32)
            ?: "Nova conversa"
        val conversation = ChatConversation(id, title, messages)
        val updated = conversations.filterNot { it.id == id }.toMutableList()
        updated.add(conversation)
        conversations = updated
        if (select) activeId = id
        repository.save(updated)
    }

    fun appendFailure(conversationId: Long, partialResponse: String, message: String) {
        val current = conversations.find { it.id == conversationId } ?: return
        val additions = buildList {
            if (partialResponse.isNotEmpty()) add(ChatMessage("assistant", partialResponse))
            add(ChatMessage("assistant", message))
        }
        saveConversation(
            conversationId,
            current.messages + additions,
            select = false
        )
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Cyan,
            background = Navy,
            surface = Panel,
            onSurface = Color.White
        )
    ) {
        Column(Modifier.fillMaxSize().background(Navy).padding(horizontal = 16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CoreVisualization(Modifier.size(38.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("OPENJARVIS", color = Cyan, fontSize = 20.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            color = if (connectionOk) Color(0xFF50D890) else Color(0xFFFFA65A),
                            shape = CircleShape,
                            modifier = Modifier.size(8.dp)
                        ) {}
                        Spacer(Modifier.width(6.dp))
                        Text(connection, color = Color.LightGray, fontSize = 11.sp)
                    }
                }
                Text(provider.displayName, color = Color.LightGray, fontSize = 12.sp)
            }

            when (tab) {
                "chat" -> ChatPane(
                    provider = provider,
                    messages = activeMessages().let { savedMessages ->
                        if (streamingResponse.isNotEmpty() &&
                            savedMessages.lastOrNull() != ChatMessage("assistant", streamingResponse)
                        ) {
                            savedMessages + ChatMessage("assistant", streamingResponse)
                        } else {
                            savedMessages
                        }
                    },
                    input = input,
                    busy = busy,
                    isStreaming = streamingResponse.isNotEmpty(),
                    connection = connection,
                    isConnected = connectionOk,
                    onConfigure = { tab = "settings" },
                    onInput = { input = it },
                    onStop = { activeGeneration?.cancel() },
                    onSend = {
                        val prompt = input.trim()
                        if (prompt.isBlank() || busy) return@ChatPane
                        input = ""
                        val messages = activeMessages().toMutableList()
                        messages.add(ChatMessage("user", prompt))
                        val requestProvider = provider
                        val requestBaseUrl = baseUrl
                        val requestModel = model
                        val requestMessages = messages.toList()
                        val requestConversationId = activeId ?: System.currentTimeMillis()
                        saveConversation(requestConversationId, messages, select = true)
                        busy = true
                        streamingResponse = ""
                        connectionOk = false
                        connection = "Conectando…"
                        activeGeneration = scope.launch {
                            val answer = StringBuilder()
                            try {
                                val requestApiKey = persistConfig()
                                api.stream(
                                    requestProvider,
                                    requestBaseUrl,
                                    requestApiKey,
                                    requestModel,
                                    requestMessages
                                ).collect { chunk ->
                                    answer.append(chunk)
                                    streamingResponse = answer.toString()
                                    connectionOk = true
                                    connection = "Conectado"
                                }
                                if (answer.isEmpty()) throw IOException("O provedor encerrou sem retornar texto.")
                                val current = conversations.find { it.id == requestConversationId }
                                if (current != null) {
                                    saveConversation(
                                        requestConversationId,
                                        current.messages + ChatMessage("assistant", answer.toString()),
                                        select = false
                                    )
                                }
                                connectionOk = true
                                connection = "Conectado"
                            } catch (e: CancellationException) {
                                val current = conversations.find { it.id == requestConversationId }
                                if (answer.isNotEmpty() && current != null) {
                                    saveConversation(
                                        requestConversationId,
                                        current.messages + ChatMessage("assistant", answer.toString()),
                                        select = false
                                    )
                                }
                                connectionOk = false
                                connection = "Interrompido"
                            } catch (e: CredentialStorageException) {
                                appendFailure(
                                    requestConversationId,
                                    answer.toString(),
                                    "Falha no armazenamento seguro da API Key: ${e.message}"
                                )
                                connectionOk = false
                                connection = "Falha na API Key salva"
                            } catch (e: ProviderAuthenticationException) {
                                appendFailure(requestConversationId, answer.toString(), e.message.orEmpty())
                                connectionOk = false
                                connection = "Falha de autenticação"
                            } catch (e: ProviderModelException) {
                                appendFailure(requestConversationId, answer.toString(), e.message.orEmpty())
                                connectionOk = false
                                connection = "Modelo inválido"
                            } catch (e: ProviderRateLimitException) {
                                appendFailure(requestConversationId, answer.toString(), e.message.orEmpty())
                                connectionOk = false
                                connection = "Limite do provedor"
                            } catch (e: ProviderHttpException) {
                                appendFailure(requestConversationId, answer.toString(), e.message.orEmpty())
                                connectionOk = false
                                connection = "Erro do provedor"
                            } catch (e: ProviderConfigurationException) {
                                appendFailure(requestConversationId, answer.toString(), "Configuração inválida: ${e.message}")
                                connectionOk = false
                                connection = "Configuração inválida"
                            } catch (e: IllegalArgumentException) {
                                appendFailure(requestConversationId, answer.toString(), "Erro: ${e.message}")
                                connectionOk = false
                                connection = "Entrada inválida"
                            } catch (e: IOException) {
                                appendFailure(requestConversationId, answer.toString(), "Erro de conexão: ${e.message}")
                                connectionOk = false
                                connection = "Sem conexão"
                            } catch (e: Exception) {
                                Log.e("OpenJarvis", "Unexpected chat failure (${e.javaClass.simpleName}).")
                                appendFailure(
                                    requestConversationId,
                                    answer.toString(),
                                    "Erro inesperado: ${e.message ?: e.javaClass.simpleName}"
                                )
                                connectionOk = false
                                connection = "Falha"
                            } finally {
                                busy = false
                                activeGeneration = null
                                streamingResponse = ""
                            }
                        }
                    }
                )
                "history" -> HistoryPane(
                    conversations = conversations,
                    onOpen = { id ->
                        activeId = id
                        tab = "chat"
                    },
                    onNew = {
                        activeId = null
                        tab = "chat"
                    }
                )
                "settings" -> SettingsPane(
                    provider = provider,
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    onProvider = { selected ->
                        try {
                            if (apiKey.isNotBlank()) {
                                val keyName = apiKeyPreferenceKey(provider)
                                secure.put(keyName, apiKey.trim())
                                if (secure.get(keyName) != apiKey.trim()) {
                                    throw CredentialStorageException("A chave atual não pôde ser confirmada.")
                                }
                            }
                            provider = selected
                            baseUrl = loadBaseUrl(prefs, selected)
                            model = loadModel(prefs, selected)
                            val storedKey = secure.get(apiKeyPreferenceKey(selected)).orEmpty()
                            apiKey = storedKey
                            credentialError = null
                            connectionOk = false
                            connection = if (apiKey.isBlank() && selected != Provider.OPENJARVIS_SERVER) {
                                "Configure uma API Key"
                            } else {
                                "Não testada"
                            }
                        } catch (e: CredentialStorageException) {
                            apiKey = ""
                            credentialError = e.message ?: "Não foi possível acessar a chave salva."
                            connectionOk = false
                            connection = "Falha ao recuperar API Key"
                        }
                    },
                    onBaseUrl = { baseUrl = it },
                    onApiKey = {
                        apiKey = it
                        if (it.isNotBlank()) credentialError = null
                    },
                    onModel = { model = it },
                    onOpenGeminiKeySetup = {
                        try {
                            applicationContext.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://aistudio.google.com/apikey")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        } catch (e: ActivityNotFoundException) {
                            Log.e("OpenJarvis", "Could not open a browser for Gemini API key setup.")
                            connection = "Nenhum navegador disponível"
                        }
                    },
                    onSave = {
                        try {
                            persistConfig(explicitlyConfigured = true)
                            connection = if (apiKey.isBlank() && provider != Provider.OPENJARVIS_SERVER) {
                                "Configure uma API Key"
                            } else {
                                "Configuração salva · ainda não testada"
                            }
                        } catch (e: CredentialStorageException) {
                            credentialError = e.message ?: "Não foi possível salvar a chave."
                            connection = "Falha ao salvar API Key"
                        }
                        connectionOk = false
                    },
                    onClear = { clearDialog = true }
                )
            }

            NavigationBar(containerColor = Navy) {
                NavigationBarItem(selected = tab == "chat", enabled = !busy, onClick = { tab = "chat" }, label = { Text("Chat") }, icon = {})
                NavigationBarItem(selected = tab == "history", enabled = !busy, onClick = { tab = "history" }, label = { Text("Histórico") }, icon = {})
                NavigationBarItem(selected = tab == "settings", enabled = !busy, onClick = { tab = "settings" }, label = { Text("Config") }, icon = {})
            }
        }
    }

    if (clearDialog) {
        AlertDialog(
            onDismissRequest = { clearDialog = false },
            title = { Text("Apagar histórico") },
            text = { Text("Todas as conversas persistidas serão removidas deste dispositivo.") },
            confirmButton = {
                TextButton(onClick = {
                    repository.clear()
                    conversations = mutableListOf()
                    activeId = null
                    clearDialog = false
                }) { Text("Apagar") }
            },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancelar") } }
        )
    }

}

@Composable
private fun ChatPane(
    provider: Provider,
    messages: List<ChatMessage>,
    input: String,
    busy: Boolean,
    isStreaming: Boolean,
    connection: String,
    isConnected: Boolean,
    onConfigure: () -> Unit,
    onInput: (String) -> Unit,
    onStop: () -> Unit,
    onSend: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 18.dp)
                    ) {
                        CoreVisualization(Modifier.fillMaxWidth().height(220.dp))
                        Surface(
                            color = Panel.copy(alpha = 0.96f),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, Cyan.copy(alpha = 0.65f)),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp)
                            ) {
                                Text("Olá. Sou o OpenJarvis.", color = Color.White, fontSize = 20.sp)
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (isConnected) "Como posso ajudar você hoje?"
                                    else "Configure o provedor para iniciar uma conversa.",
                                    color = Color.LightGray,
                                    fontSize = 14.sp
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(connection, color = if (isConnected) Color(0xFF50D890) else Cyan, fontSize = 12.sp)
                                if (!isConnected) {
                                    Spacer(Modifier.height(10.dp))
                                    OutlinedButton(onClick = onConfigure) {
                                        Text(
                                            if (provider == Provider.GEMINI) "CONFIGURAR GEMINI"
                                            else "CONFIGURAR PROVEDOR"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            items(messages) { message ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.role == "user") Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        color = if (message.role == "user") Color(0xFF12334A) else Panel,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.widthIn(max = 310.dp)
                    ) {
                        Text(message.content, color = Color.White, modifier = Modifier.padding(12.dp))
                    }
                }
            }
            if (busy && !isStreaming) item { Text("Conectando e gerando resposta…", color = Cyan, fontSize = 12.sp) }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Enviar mensagem…") },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() })
            )
            Spacer(Modifier.width(8.dp))
            if (busy) {
                OutlinedButton(onClick = onStop) { Text("PARAR") }
            } else {
                Button(enabled = input.isNotBlank(), onClick = onSend) { Text("ENVIAR") }
            }
        }
    }
}

@Composable
private fun CoreVisualization(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.32f
        val bounds = Size(radius * 2f, radius * 2f)
        val topLeft = Offset(center.x - radius, center.y - radius)

        drawCircle(Color(0xFF06192D), radius * 1.38f, center)
        drawCircle(Cyan.copy(alpha = 0.12f), radius * 1.26f, center, style = Stroke(1.dp.toPx()))
        drawCircle(Cyan.copy(alpha = 0.35f), radius * 1.08f, center, style = Stroke(2.dp.toPx()))
        drawArc(
            color = Cyan.copy(alpha = 0.9f),
            startAngle = 208f,
            sweepAngle = 236f,
            useCenter = false,
            topLeft = topLeft,
            size = bounds,
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
        )
        drawArc(
            color = Color(0xFF168BFF).copy(alpha = 0.8f),
            startAngle = 25f,
            sweepAngle = 74f,
            useCenter = false,
            topLeft = Offset(center.x - radius * 1.15f, center.y - radius * 1.15f),
            size = Size(radius * 2.3f, radius * 2.3f),
            style = Stroke(width = 2.dp.toPx())
        )
        drawCircle(Cyan.copy(alpha = 0.8f), radius * 0.48f, center, style = Stroke(2.dp.toPx()))
        drawCircle(Color(0xFF123957), radius * 0.27f, center)
        drawCircle(Cyan.copy(alpha = 0.9f), radius * 0.07f, center)
    }
}

@Composable
private fun HistoryPane(
    conversations: List<ChatConversation>,
    onOpen: (Long) -> Unit,
    onNew: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onNew) { Text("Nova conversa", color = Cyan) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(conversations.sortedByDescending { it.id }) { conversation ->
                Surface(
                    color = Panel,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(conversation.id) }
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(conversation.title, color = Color.White)
                        Text("${conversation.messages.size} mensagens", color = Color.Gray, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPane(
    provider: Provider,
    baseUrl: String,
    apiKey: String,
    model: String,
    onProvider: (Provider) -> Unit,
    onBaseUrl: (String) -> Unit,
    onApiKey: (String) -> Unit,
    onModel: (String) -> Unit,
    onOpenGeminiKeySetup: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Text("Provedor", color = Cyan)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Provider.values().take(2).forEach { option ->
                    FilterChip(
                        selected = provider == option,
                        onClick = { onProvider(option) },
                        label = { Text(if (option == Provider.OPENJARVIS_SERVER) "Servidor" else "Gemini") }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Provider.values().drop(2).forEach { option ->
                    FilterChip(
                        selected = provider == option,
                        onClick = { onProvider(option) },
                        label = { Text(if (option == Provider.OPENAI) "OpenAI" else "Compatível") }
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = baseUrl,
                onValueChange = onBaseUrl,
                label = { Text("URL base") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            OutlinedTextField(
                value = apiKey,
                onValueChange = onApiKey,
                label = { Text(if (provider == Provider.GEMINI) "Chave da API Gemini" else "API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (provider == Provider.GEMINI) {
            item {
                Column {
                    Text(
                        "A chave é necessária para conversar com o Gemini e fica criptografada neste aparelho.",
                        color = Color.LightGray,
                        fontSize = 12.sp
                    )
                    TextButton(onClick = onOpenGeminiKeySetup) {
                        Text("Obter chave no Google AI Studio", color = Cyan)
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                value = model,
                onValueChange = onModel,
                label = { Text("Modelo") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            Text(
                "As chaves são criptografadas pelo Android Keystore. Não são gravadas no código-fonte.",
                color = Color.LightGray,
                fontSize = 12.sp
            )
        }
        item {
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("Salvar configuração") }
        }
        item {
            OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Apagar histórico") }
        }
    }
}
