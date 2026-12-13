package ai.openjarvis.mobile

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class OpenJarvisApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: OpenJarvisApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = OpenJarvisApi()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun streamsGeminiChunksAndSendsConversationContext() = runBlocking {
        server.enqueue(
            MockResponse()
                .addHeader("Content-Type", "text/event-stream")
                .setBody(
                    """data: {"candidates":[{"content":{"parts":[{"text":"Ola "}]}}]}""" + "\n\n" +
                        """data: {"candidates":[{"content":{"parts":[{"text":"Gemini"}]}}]}""" + "\n\n"
                )
        )

        val chunks = api.stream(
            Provider.GEMINI,
            server.url("/v1beta").toString().trimEnd('/'),
            "  test-key-not-for-production \n",
            "gemini-test",
            listOf(
                ChatMessage("user", "Primeira pergunta"),
                ChatMessage("assistant", "Resposta anterior"),
                ChatMessage("user", "Pergunta atual")
            )
        ).toList()

        assertEquals(listOf("Ola ", "Gemini"), chunks)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1beta/models/gemini-test:streamGenerateContent?alt=sse", request.path)
        assertEquals("test-key-not-for-production", request.getHeader("x-goog-api-key"))
        val contents = JSONObject(request.body.readUtf8()).getJSONArray("contents")
        assertEquals(3, contents.length())
        assertEquals("model", contents.getJSONObject(1).getString("role"))
    }

    @Test
    fun streamsOpenAiCompatibleChunks() = runBlocking {
        server.enqueue(
            MockResponse()
                .addHeader("Content-Type", "text/event-stream")
                .setBody(
                    """data: {"choices":[{"delta":{"content":"streamed"}}]}""" + "\n\n" +
                        "data: [DONE]\n\n"
                )
        )

        val chunks = api.stream(
            Provider.OPENAI_COMPATIBLE,
            server.url("/v1").toString().trimEnd('/'),
            "test-key-not-for-production",
            "test-model",
            listOf(ChatMessage("user", "Hello"))
        ).toList()

        assertEquals(listOf("streamed"), chunks)
        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer test-key-not-for-production", request.getHeader("Authorization"))
        assertTrue(JSONObject(request.body.readUtf8()).getBoolean("stream"))
    }

    @Test
    fun reportsProviderHttpErrorsInsteadOfReturningContent() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setBody("""{"error":{"message":"Invalid API key"}}""")
        )

        val failure = runCatching {
            api.stream(
                Provider.OPENAI,
                server.url("/v1").toString().trimEnd('/'),
                "test-key-not-for-production",
                "test-model",
                listOf(ChatMessage("user", "Hello"))
            ).toList()
        }.exceptionOrNull()

        assertTrue(failure is ProviderAuthenticationException)
        assertTrue(failure?.message.orEmpty().contains("recusou a API Key"))
        assertFalse(server.takeRequest().path.orEmpty().contains("test-key-not-for-production"))
    }

    @Test
    fun reportsInvalidGeminiKeyFromBadRequestAsAuthenticationFailure() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"error":{"message":"API key not valid. Please pass a valid API key."}}""")
        )

        val failure = runCatching {
            api.stream(
                Provider.GEMINI,
                server.url("/v1beta").toString().trimEnd('/'),
                "test-key-not-for-production",
                "gemini-test",
                listOf(ChatMessage("user", "Hello"))
            ).toList()
        }.exceptionOrNull()

        assertTrue(failure is ProviderAuthenticationException)
        assertFalse(failure?.message.orEmpty().contains("test-key-not-for-production"))
    }

    @Test
    fun sendsGeminiKeyRestoredFromSecurePreferences() = runBlocking {
        val key = "AIza-test-value-for-unit-test"
        val testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secure = SecurePreferences(
            org.robolectric.RuntimeEnvironment.getApplication(),
            { testKey }
        )
        secure.put(apiKeyPreferenceKey(Provider.GEMINI), key)
        val restoredKey = secure.get(apiKeyPreferenceKey(Provider.GEMINI)).orEmpty()
        server.enqueue(
            MockResponse()
                .addHeader("Content-Type", "text/event-stream")
                .setBody("""data: {"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}""" + "\n\n")
        )

        val chunks = api.stream(
            Provider.GEMINI,
            server.url("/v1beta").toString().trimEnd('/'),
            restoredKey,
            "gemini-test",
            listOf(ChatMessage("user", "Hello"))
        ).toList()

        assertEquals(listOf("OK"), chunks)
        assertEquals(key, server.takeRequest().getHeader("x-goog-api-key"))
    }

    @Test
    fun rejectsBlankMessagesBeforeNetworkRequest() {
        val failure = runCatching {
            api.stream(
                Provider.GEMINI,
                server.url("/v1beta").toString().trimEnd('/'),
                "test-key",
                "gemini-test",
                listOf(ChatMessage("user", " "))
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun reportsMissingGeminiKeyAsConfigurationError() {
        val failure = runCatching {
            api.stream(
                Provider.GEMINI,
                server.url("/v1beta").toString().trimEnd('/'),
                "   ",
                "gemini-test",
                listOf(ChatMessage("user", "Hello"))
            )
        }.exceptionOrNull()

        assertTrue(failure is ProviderConfigurationException)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun reportsInvalidGeminiModelAsModelError() {
        val failure = runCatching {
            api.stream(
                Provider.GEMINI,
                server.url("/v1beta").toString().trimEnd('/'),
                "test-key",
                "invalid model name",
                listOf(ChatMessage("user", "Hello"))
            )
        }.exceptionOrNull()

        assertTrue(failure is ProviderModelException)
        assertEquals(0, server.requestCount)
    }
}
