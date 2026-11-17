package dev.garminhealthsync.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class PersonalApiKeyStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("secure_credentials", Context.MODE_PRIVATE)

    @Synchronized
    fun save(key: String) {
        require(key.isNotBlank())
        val ciphertext = ApiKeyCipher(secretKey()).encrypt(key.toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString("api_key", Base64.encodeToString(ciphertext, Base64.NO_WRAP)).commit())
    }

    @Synchronized
    fun read(): String? {
        val stored = preferences.getString("api_key", null) ?: return null
        val plaintext = ApiKeyCipher(secretKey()).decrypt(Base64.decode(stored, Base64.NO_WRAP))
        return plaintext.toString(Charsets.UTF_8)
    }

    @Synchronized
    fun clear() {
        check(preferences.edit().remove("api_key").commit())
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val KEY_ALIAS = "garmin_personal_api_key"
    }
}