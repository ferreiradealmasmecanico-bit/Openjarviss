package ai.openjarvis.mobile

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

data class ChatMessage(val role: String, val content: String)
data class ChatConversation(val id: Long, val title: String, val messages: List<ChatMessage>)

class ChatRepository(context: Context) {
    private val prefs = context.getSharedPreferences("openjarvis_history", Context.MODE_PRIVATE)

    fun load(): MutableList<ChatConversation> {
        val result = mutableListOf<ChatConversation>()
        val raw = prefs.getString("conversations", null) ?: return result
        return try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val conversation = array.getJSONObject(i)
                val messages = mutableListOf<ChatMessage>()
                val messageArray = conversation.optJSONArray("messages") ?: JSONArray()
                for (j in 0 until messageArray.length()) {
                    val message = messageArray.getJSONObject(j)
                    messages.add(ChatMessage(message.optString("role"), message.optString("content")))
                }
                result.add(ChatConversation(conversation.optLong("id"), conversation.optString("title"), messages))
            }
            result
        } catch (e: Exception) {
            Log.e("ChatRepository", "Could not read conversation history.", e)
            result
        }
    }

    fun save(conversations: List<ChatConversation>) {
        val bounded = conversations.takeLast(MAX_CONVERSATIONS)
        val array = JSONArray()
        bounded.forEach { conversation ->
            val messages = JSONArray()
            conversation.messages.takeLast(MAX_MESSAGES).forEach { message ->
                messages.put(JSONObject().put("role", message.role).put("content", message.content.take(MAX_MESSAGE_CHARS)))
            }
            array.put(
                JSONObject()
                    .put("id", conversation.id)
                    .put("title", conversation.title.take(80))
                    .put("messages", messages)
            )
        }
        prefs.edit().putString("conversations", array.toString()).apply()
    }

    fun clear() {
        prefs.edit().remove("conversations").apply()
    }

    companion object {
        private const val MAX_CONVERSATIONS = 25
        private const val MAX_MESSAGES = 50
        private const val MAX_MESSAGE_CHARS = 12000
    }
}
