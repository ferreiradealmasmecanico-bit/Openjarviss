package ai.openjarvis.mobile

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class ChatRepositoryTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var repository: ChatRepository

    @Before
    fun setUp() {
        repository = ChatRepository(context)
        repository.clear()
    }

    @After
    fun tearDown() {
        repository.clear()
    }

    @Test
    fun persistsConversationHistoryAcrossRepositoryInstances() {
        val conversation = ChatConversation(
            id = 42L,
            title = "Pergunta de teste",
            messages = listOf(
                ChatMessage("user", "Quanto é dois mais dois?"),
                ChatMessage("assistant", "Quatro.")
            )
        )

        repository.save(listOf(conversation))
        val restored = ChatRepository(context).load()

        assertEquals(listOf(conversation), restored)
    }

    @Test
    fun firstRunDefaultsToGeminiWithoutLocalhost() {
        val prefs = context.getSharedPreferences("cloud_first_test", 0)
        prefs.edit().clear().commit()

        val provider = loadInitialProvider(prefs)

        assertEquals(Provider.GEMINI, provider)
        assertEquals(defaultBaseUrl(Provider.GEMINI), loadBaseUrl(prefs, provider))
        assertFalse(loadBaseUrl(prefs, provider).contains("127.0.0.1"))
    }

    @Test
    fun migratesUnconfiguredLegacyLocalhostToGemini() {
        val prefs = context.getSharedPreferences("legacy_provider_test", 0)
        prefs.edit()
            .clear()
            .putString("provider", Provider.OPENJARVIS_SERVER.name)
            .putString("baseUrl", defaultBaseUrl(Provider.OPENJARVIS_SERVER))
            .commit()

        val provider = loadInitialProvider(prefs)

        assertEquals(Provider.GEMINI, provider)
        assertTrue(prefs.getBoolean("providerConfigured", false).not())
    }
}
