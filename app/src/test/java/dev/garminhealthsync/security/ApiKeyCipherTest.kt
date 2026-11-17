package dev.garminhealthsync.security

import java.nio.charset.StandardCharsets
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiKeyCipherTest {
    @Test
    fun `encrypts and decrypts with a fresh nonce each time`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = ApiKeyCipher(key)
        val plaintext = "example-key".toByteArray(StandardCharsets.UTF_8)

        val first = cipher.encrypt(plaintext)
        val second = cipher.encrypt(plaintext)

        assertArrayEquals(plaintext, cipher.decrypt(first))
        assertFalse(String(first, StandardCharsets.ISO_8859_1).contains("example-key"))
        assertNotEquals(first.toList(), second.toList())
    }

    @Test
    fun `rejects altered ciphertext`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher = ApiKeyCipher(key)
        val ciphertext = cipher.encrypt("example-key".toByteArray(StandardCharsets.UTF_8))
        ciphertext[ciphertext.lastIndex] = (ciphertext.last().toInt() xor 1).toByte()

        assertTrue(runCatching { cipher.decrypt(ciphertext) }.isFailure)
    }
}