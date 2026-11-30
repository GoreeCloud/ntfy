package com.goreecloud.notify

import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Test

class ProfileCipherTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun rejects(block: () -> Unit) {
        try { block(); fail("invalid envelope accepted") } catch (_: Exception) { }
    }
    @Test fun randomizedAuthenticatedEncryptionAndWrongKeyRejection() {
        val key = key()
        val plain = "synthetic private profile".toByteArray()
        val first = ProfileCipher.encrypt(key, plain)
        val second = ProfileCipher.encrypt(key, plain)
        assertFalse(first.contentEquals(second))
        assertArrayEquals(plain, ProfileCipher.decrypt(key, first))
        rejects { ProfileCipher.decrypt(key(), first) }
        for (index in listOf(0, 1, 13, first.lastIndex)) {
            val modified = first.copyOf()
            modified[index] = (modified[index].toInt() xor 1).toByte()
            rejects { ProfileCipher.decrypt(key, modified) }
        }
        rejects { ProfileCipher.decrypt(key, first.copyOf(10)) }
        rejects { ProfileCipher.encrypt(key, ByteArray(8193)) }
    }
}
