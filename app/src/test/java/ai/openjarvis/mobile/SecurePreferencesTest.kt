package ai.openjarvis.mobile

import android.util.Base64
import javax.crypto.KeyGenerator
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class SecurePreferencesTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val keyProvider = { testKey }

    @Before
    fun setUp() {
        context.getSharedPreferences("openjarvis_secure", 0).edit().clear().commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("openjarvis_secure", 0).edit().clear().commit()
    }

    @Test
    fun savedGeminiKeySurvivesRecreatingSecurePreferences() {
        val apiKey = "AIza-test-value-for-unit-test"
        SecurePreferences(context, keyProvider).put(apiKeyPreferenceKey(Provider.GEMINI), apiKey)

        val reopenedStore = SecurePreferences(context, keyProvider)
        val restoredKey = reopenedStore.get(apiKeyPreferenceKey(Provider.GEMINI))

        assertEquals(apiKey, restoredKey)
        val encryptedValue = context.getSharedPreferences("openjarvis_secure", 0)
            .getString("api_key_GEMINI", null)
        assertNotNull(encryptedValue)
        assertFalse(encryptedValue!!.contains(apiKey))
    }

    @Test
    fun failedDecryptionReportsErrorWithoutDeletingSavedValue() {
        val keyName = apiKeyPreferenceKey(Provider.GEMINI)
        val corruptValue = Base64.encodeToString(byteArrayOf(1, 2, 3), Base64.NO_WRAP)
        context.getSharedPreferences("openjarvis_secure", 0)
            .edit()
            .putString(keyName, corruptValue)
            .commit()

        val failure = runCatching {
            SecurePreferences(context, keyProvider).get(keyName)
        }.exceptionOrNull()

        assertTrue(failure is CredentialStorageException)
        assertEquals(
            corruptValue,
            context.getSharedPreferences("openjarvis_secure", 0).getString(keyName, null)
        )
    }
}
