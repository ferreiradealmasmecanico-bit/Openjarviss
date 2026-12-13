package ai.openjarvis.mobile

import android.content.Context
import android.util.Log
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CredentialStorageException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

class SecurePreferences internal constructor(
    context: Context,
    private val keyProvider: () -> SecretKey
) {
    constructor(context: Context) : this(context, ::androidSecretKey)

    private val prefs = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private fun secretKey(): SecretKey = keyProvider()

    fun put(key: String, value: String) {
        try {
            if (value.isEmpty()) {
                if (!prefs.edit().remove(key).commit()) {
                    throw CredentialStorageException("Não foi possível remover a credencial salva.")
                }
                return
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val combined = cipher.iv + encrypted
            val saved = prefs.edit()
                .putString(key, Base64.encodeToString(combined, Base64.NO_WRAP))
                .commit()
            if (!saved) throw CredentialStorageException("Não foi possível salvar a credencial no dispositivo.")
        } catch (e: CredentialStorageException) {
            throw e
        } catch (e: Exception) {
            Log.e("SecurePreferences", "Credential encryption failed (${e.javaClass.simpleName}).")
            throw CredentialStorageException("Não foi possível proteger a chave no Android Keystore.", e)
        }
    }

    fun get(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            require(combined.size > GCM_IV_LENGTH) { "Invalid encrypted credential." }
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val encrypted = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e("SecurePreferences", "Credential decryption failed (${e.javaClass.simpleName}).")
            throw CredentialStorageException(
                "Não foi possível recuperar a chave salva. Digite-a novamente e salve a configuração.",
                e
            )
        }
    }

    companion object {
        private const val PREFERENCES_NAME = "openjarvis_secure"
        private const val KEY_ALIAS = "openjarvis_api_keys"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH_BITS = 128

        private fun androidSecretKey(): SecretKey {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            return generator.generateKey()
        }
    }
}
