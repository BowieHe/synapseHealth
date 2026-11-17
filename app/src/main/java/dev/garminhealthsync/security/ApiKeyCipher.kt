package dev.garminhealthsync.security

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ApiKeyCipher(private val key: SecretKey) {
    fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return cipher.iv + cipher.doFinal(plaintext)
    }

    fun decrypt(encoded: ByteArray): ByteArray {
        require(encoded.size >= NONCE_SIZE + TAG_SIZE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encoded.copyOfRange(0, NONCE_SIZE)))
        return cipher.doFinal(encoded, NONCE_SIZE, encoded.size - NONCE_SIZE)
    }

    private companion object {
        const val NONCE_SIZE = 12
        const val TAG_SIZE = 16
    }
}