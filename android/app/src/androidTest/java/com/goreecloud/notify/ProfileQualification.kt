package com.goreecloud.notify

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.security.KeyStore
import java.util.UUID

class ProfileQualification : Instrumentation() {
    private var options = Bundle()
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        options = arguments ?: Bundle()
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val context = targetContext
        val mode = options.getString("fixtureMode")
        if (context.packageName == "com.goreecloud.notify.qualification" &&
            mode in setOf("login-write", "login-read", "login-clear", "login-absent")) {
            val ok = runCatching {
                val active = ProfileStore(context, "active-login")
                val manual = ProfileStore(context)
                val credential = NotifyApi.basicCredential("fixture", "synthetic login password")
                val candidate = ConnectionProfile("https://notify.example.invalid", credential, "alpha,beta")
                val file = File(context.noBackupFilesDir, "notify-active-login.v1")
                val alias = "goreecloud.notify.active-login.v1"
                when (mode) {
                    "login-write" -> {
                        check(active.loadOrNull() == null)
                        manual.save(ConnectionProfile(candidate.server, "manual-fixture-token", "manual"))
                        active.save(candidate)
                        check(!String(file.readBytes(), Charsets.ISO_8859_1).contains(credential))
                        check(!String(file.readBytes(), Charsets.ISO_8859_1).contains("synthetic login password"))
                    }
                    "login-read" -> {
                        val value = checkNotNull(active.loadOrNull())
                        check(value.server == candidate.server && value.token == credential && value.topics == candidate.topics)
                        check(manual.load().token == "manual-fixture-token")
                    }
                    "login-clear" -> {
                        active.forget()
                        check(active.loadOrNull() == null)
                        check(!KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
                        check(manual.load().token == "manual-fixture-token")
                    }
                    "login-absent" -> {
                        check(active.loadOrNull() == null && !file.exists())
                        check(!KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
                        check(manual.load().token == "manual-fixture-token")
                        manual.forget()
                    }
                }
            }.onFailure { result.putString("failure", it.javaClass.simpleName) }.isSuccess
            result.putString("stream", if (ok) "PASS: remembered login $mode" else "FAIL: remembered login $mode")
            finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
            return
        }
        if (context.packageName == "com.goreecloud.notify.qualification" && mode in setOf("consent-denied", "consent-active", "consent-cleared", "channel-blocked")) {
            val ok = runCatching { ConsentQualification.verify(this, mode!!) }
                .onFailure { result.putString("failure", it.javaClass.simpleName) }.isSuccess
            result.putString("stream", if (ok) "PASS: isolated consent $mode" else "FAIL: isolated consent $mode")
            finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
            return
        }
        if (context.packageName != "com.goreecloud.notify.preview" &&
            !(context.packageName == "com.goreecloud.notify.qualification" &&
                (mode == null || mode in setOf("trusted", "trusted-basic", "untrusted", "wrong-host", "background")))) {
            result.putString("stream", "REFUSED: qualification requires Preview package")
            finish(Activity.RESULT_CANCELED, result)
            return
        }
        options.getString("fixtureMode")?.let { mode ->
            val ok = runCatching {
                val port = options.getString("fixturePort")!!.toInt()
                val certificate = options.getString("fixtureCertificate") ?: ""
                if (mode == "background") BackgroundQualification.verify(this, port, certificate)
                else TlsQualification.verify(mode, port, certificate)
            }.onFailure { result.putString("failure", it.javaClass.simpleName) }.isSuccess
            result.putString("stream", if (ok) "PASS: Android native TLS $mode" else "FAIL: Android native TLS $mode")
            finish(if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
            return
        }
        val slot = "qualification-" + UUID.randomUUID().toString().replace("-", "")
        val file = File(context.noBackupFilesDir, "notify-$slot.v1")
        val alias = "goreecloud.notify.$slot.v1"
        val store = ProfileStore(context, slot)
        val value = ConnectionProfile("https://notify.example.invalid/", "synthetic-profile-only-token", "alpha, beta")
        var passed = false
        try {
            check(!file.exists())
            store.save(value)
            val first = file.readBytes()
            check(!String(first, Charsets.ISO_8859_1).contains(value.token))
            check(!String(first, Charsets.ISO_8859_1).contains("example.invalid"))
            val loaded = ProfileStore(context, slot).load()
            check(loaded.server == "https://notify.example.invalid" && loaded.token == value.token && loaded.topics == "alpha,beta")
            val basic = NotifyApi.basicCredential("fixture", "synthetic profile password")
            store.save(ConnectionProfile(value.server, basic, value.topics))
            val basicLoaded = store.load()
            check(NotifyApi.basicParts(basicLoaded.token) == ("fixture" to "synthetic profile password"))
            check(!String(file.readBytes(), Charsets.ISO_8859_1).contains(basic))
            store.save(value)
            val second = file.readBytes()
            check(!first.contentEquals(second))
            second[second.lastIndex] = (second.last().toInt() xor 1).toByte()
            file.writeBytes(second)
            check(runCatching { store.load() }.isFailure)
            store.forget()
            check(!file.exists() && !KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias))
            check(runCatching { store.load() }.isFailure)
            passed = true
        } catch (_: Exception) {
            result.putString("stream", "FAIL: isolated profile lifecycle qualification")
        } finally {
            try { store.forget() } catch (_: Exception) { passed = false }
        }
        if (passed) result.putString("stream", "PASS: actual Android Keystore save/load, random IV, tamper rejection, forget and cleanup")
        finish(if (passed) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
