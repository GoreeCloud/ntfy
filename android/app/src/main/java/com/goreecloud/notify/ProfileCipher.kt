package com.goreecloud.notify

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object ProfileCipher {
    private val aad = "GoreeCloud Notify connection profile v1".toByteArray(Charsets.UTF_8)
    private const val MAX = 8192
    fun encrypt(key: SecretKey, plain: ByteArray): ByteArray {
        require(plain.size in 1..MAX)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        require(cipher.iv.size == 12)
        return byteArrayOf(1) + cipher.iv + cipher.doFinal(plain)
    }
    fun decrypt(key: SecretKey, envelope: ByteArray): ByteArray {
        require(envelope.size in 30..(MAX + 29) && envelope[0] == 1.toByte())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, envelope.copyOfRange(1, 13)))
        cipher.updateAAD(aad)
        return cipher.doFinal(envelope, 13, envelope.size - 13)
    }
}
