package com.goreecloud.notify

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

// Storage only. Never connects, logs values, exports keys or falls back to plaintext.
// Separate active-login and optional manual-profile slots use distinct keys.
internal class ConnectionProfile(val server: String, val token: String, val topics: String)

internal class ProfileStore(context: Context, private val slot: String = "connection") {
    init { require(slot in setOf("connection", "active-login") || Regex("^qualification-[a-f0-9]{32}$").matches(slot)) }
    private val file = AtomicFile(File(context.noBackupFilesDir, "notify-$slot.v1"))
    private val alias = "goreecloud.notify.$slot.v1"
    companion object { private val lock = Any() }
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(create: Boolean): SecretKey {
        val ks = store()
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        // Never replace a key if a ciphertext already exists.
        check(create && !file.baseFile.exists() &&
            !File(file.baseFile.path + ".bak").exists() && !File(file.baseFile.path + ".new").exists())
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private fun validated(profile: ConnectionProfile): ConnectionProfile {
        val topics = NotifyApi.topics(profile.topics)
        // Constructing an HttpURLConnection does not connect to the server.
        val origin = NotifyApi.validatedOrigin(profile.server, profile.token, topics.first())
        return ConnectionProfile(origin, profile.token, topics.joinToString(","))
    }

    fun save(profile: ConnectionProfile) = synchronized(lock) {
        val value = validated(profile)
        val plain = JSONObject().put("server", value.server).put("token", value.token)
            .put("topics", value.topics).toString().toByteArray(Charsets.UTF_8)
        val encrypted = try { ProfileCipher.encrypt(key(true), plain) } finally { plain.fill(0) }
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun loadOrNull(): ConnectionProfile? = synchronized(lock) {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists() &&
            !File(file.baseFile.path + ".new").exists()) null else load()
    }

    fun load(): ConnectionProfile = synchronized(lock) {
        val encrypted = file.openRead().use { input ->
            val bytes = ByteArray(8222)
            var size = 0
            while (size < bytes.size) {
                val read = input.read(bytes, size, bytes.size - size)
                if (read == -1) break
                size += read
            }
            require(size <= 8221)
            bytes.copyOf(size)
        }
        val plain = ProfileCipher.decrypt(key(false), encrypted)
        try {
            val item = JSONObject(plain.toString(Charsets.UTF_8))
            validated(ConnectionProfile(item.getString("server"), item.getString("token"), item.getString("topics")))
        } finally { plain.fill(0) }
    }

    fun forget() = synchronized(lock) {
        // Destroy the key before removing the ciphertext. No recoverable plaintext.
        store().deleteEntry(alias)
        file.delete()
        check(!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists() &&
            !File(file.baseFile.path + ".new").exists() && !store().containsAlias(alias))
    }
}
