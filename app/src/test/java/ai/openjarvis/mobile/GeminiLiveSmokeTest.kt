package ai.openjarvis.mobile

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GeminiLiveSmokeTest {
    @Test
    fun sendsPromptToRealGeminiApiWhenSecretIsConfigured() = runBlocking {
        val apiKey = System.getenv("GEMINI_API_KEY").orEmpty()
        assumeTrue("GEMINI_API_KEY is not configured; skipping live provider test.", apiKey.isNotBlank())

        val chunks = OpenJarvisApi().stream(
            provider = Provider.GEMINI,
            baseUrl = defaultBaseUrl(Provider.GEMINI),
            apiKey = apiKey,
            model = defaultModel(Provider.GEMINI),
            messages = listOf(ChatMessage("user", "Responda apenas com: OK"))
        ).toList()

        assertTrue("Gemini returned no response text.", chunks.joinToString("").isNotBlank())
    }
}
