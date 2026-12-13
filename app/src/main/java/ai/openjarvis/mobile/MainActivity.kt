package ai.openjarvis.mobile

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var provider by remember { mutableStateOf(Provider.valueOf(prefs.getString("provider", Provider.OPENJARVIS_SERVER.name) ?: Provider.OPENJARVIS_SERVER.name)) }
    var baseUrl by remember { mutableStateOf(prefs.getString("baseUrl", "http://127.0.0.1:8000") ?: "http://127.0.0.1:8000") }
    var apiKey by remember { mutableStateOf(secure.get("api_key_$provider") ?: "") }
    var model by remember { mutableStateOf(prefs.getString("model", "default") ?: "default") }
    var tab by remember { mutableStateOf("chat") }
    var busy by remember { mutableStateOf(false) }
    var connection by remember { mutableStateOf("Não testada") }
    var connectionOk by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var conversations by remember { mutableStateOf(repository.load()) }
    var activeId by remember { mutableStateOf(conversations.lastOrNull()?.id) }
    var clearDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val api = remember { OpenJarvisApi() }

    fun persistConfig() {
        prefs.edit()
            .putString("provider", provider.name)
            .putString("baseUrl", baseUrl.trim())
            .putString("model", model.trim())
            .apply()
        secure.put("api_key_$provider", apiKey.trim())
        apiKey = secure.get("api_key_$provider") ?: ""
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

    fun appendError(conversationId: Long, message: String) {
        val current = conversations.find { it.id == conversationId } ?: return
        saveConversation(
            conversationId,
            current.messages + ChatMessage("assistant", message),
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
                    Text("OPENJARVIS", color = Cyan, fontSize = 22.sp)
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
                    messages = activeMessages(),
                    input = input,
                    busy = busy,
                    onInput = { input = it },
                    onSend = {
                        val prompt = input.trim()
                        if (prompt.isBlank() || busy) return@ChatPane
                        input = ""
                        val messages = activeMessages().toMutableList()
                        messages.add(ChatMessage("user", prompt))
                        val requestConversationId = activeId ?: System.currentTimeMillis()
                        saveConversation(requestConversationId, messages, select = true)
                        busy = true
                        scope.launch {
                            try {
                                persistConfig()
                                val answer = api.send(provider, baseUrl, apiKey, model, messages)
                                val current = conversations.find { it.id == requestConversationId }
                                if (current != null) {
                                    saveConversation(
                                        requestConversationId,
                                        current.messages + ChatMessage("assistant", answer),
                                        select = false
                                    )
                                }
                                connectionOk = true
                                connection = "Conectado"
                            } catch (e: IllegalArgumentException) {
                                appendError(requestConversationId, "Erro: ${e.message}")
                                connectionOk = false
                                connection = "Entrada inválida"
                            } catch (e: IOException) {
                                appendError(requestConversationId, "Erro de conexão: ${e.message}")
                                connectionOk = false
                                connection = "Sem conexão"
                            } catch (e: Exception) {
                                Log.e("OpenJarvis", "Unexpected chat failure.", e)
                                appendError(requestConversationId, "Erro inesperado: ${e.message ?: e.javaClass.simpleName}")
                                connectionOk = false
                                connection = "Falha"
                            } finally {
                                busy = false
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
                        secure.put("api_key_$provider", apiKey)
                        provider = selected
                        apiKey = secure.get("api_key_$selected") ?: ""
                        baseUrl = when (selected) {
                            Provider.GEMINI -> prefs.getString("geminiBaseUrl", "https://generativelanguage.googleapis.com/v1beta") ?: ""
                            Provider.OPENAI -> prefs.getString("openAiBaseUrl", "https://api.openai.com/v1") ?: ""
                            Provider.OPENAI_COMPATIBLE -> prefs.getString("compatibleBaseUrl", baseUrl) ?: baseUrl
                            Provider.OPENJARVIS_SERVER -> prefs.getString("serverBaseUrl", "http://127.0.0.1:8000") ?: ""
                        }
                        model = when (selected) {
                            Provider.GEMINI -> "gemini-2.0-flash"
                            Provider.OPENAI -> "gpt-4o-mini"
                            Provider.OPENAI_COMPATIBLE -> "default"
                            Provider.OPENJARVIS_SERVER -> "default"
                        }
                    },
                    onBaseUrl = { baseUrl = it },
                    onApiKey = { apiKey = it },
                    onModel = { model = it },
                    onSave = {
                        persistConfig()
                        when (provider) {
                            Provider.GEMINI -> prefs.edit().putString("geminiBaseUrl", baseUrl).apply()
                            Provider.OPENAI -> prefs.edit().putString("openAiBaseUrl", baseUrl).apply()
                            Provider.OPENAI_COMPATIBLE -> prefs.edit().putString("compatibleBaseUrl", baseUrl).apply()
                            Provider.OPENJARVIS_SERVER -> prefs.edit().putString("serverBaseUrl", baseUrl).apply()
                        }
                        connection = "Configuração salva"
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
    messages: List<ChatMessage>,
    input: String,
    busy: Boolean,
    onInput: (String) -> Unit,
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
                    Text(
                        "Nova conversa. Escolha o provedor nas Configurações.",
                        color = Color.LightGray,
                        modifier = Modifier.padding(8.dp)
                    )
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
            if (busy) item { Text("OpenJarvis está processando…", color = Cyan, fontSize = 12.sp) }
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
            Button(enabled = input.isNotBlank() && !busy, onClick = onSend) { Text("ENVIAR") }
        }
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
                label = { Text("API Key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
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
