package com.forkedlab.skysurf

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings. The API key is typed on the phone and stored encrypted with a key that can't leave the phone. */
class Config(ctx: Context) {
    private val p = ctx.getSharedPreferences("skysurf", Context.MODE_PRIVATE)

    var model: String
        get() = p.getString("model", MODELS[0])!!
        set(v) = p.edit().putString("model", v).apply()
    /** The old way, for the comparison: one screenshot, wait for the whole answer, one action, repeat. */
    var oldWay: Boolean
        get() = p.getBoolean("oldWay", false)
        set(v) = p.edit().putBoolean("oldWay", v).apply()
    var showClock: Boolean
        get() = p.getBoolean("clock", true)
        set(v) = p.edit().putBoolean("clock", v).apply()
    var speak: Boolean
        get() = p.getBoolean("speak", true)
        set(v) = p.edit().putBoolean("speak", v).apply()

    /** Keep listening with the screen off, so "unlock the phone" works. */
    /** Listen by itself. Off only after the person switches it off with the dot. */
    var listen: Boolean
        get() = p.getBoolean("listen", true)
        set(v) = p.edit().putBoolean("listen", v).apply()
    /** What was taught with "when I say X, I mean Y". */
    var fixes: Map<String, String>
        get() = p.getString("fixes", "").orEmpty().lines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        set(v) = p.edit().putString("fixes", v.entries.joinToString("\n") { "${it.key}\t${it.value}" }).apply()
    var accent: String
        get() = p.getString("accent", "en-US") ?: "en-US"
        set(v) = p.edit().putString("accent", v).apply()
    var online: Boolean
        get() = p.getBoolean("online", false)
        set(v) = p.edit().putBoolean("online", v).apply()
    var always: Boolean
        get() = p.getBoolean("always", false)
        set(v) = p.edit().putBoolean("always", v).apply()

    val hasClaude get() = p.contains("key")
    val hasGroq get() = p.contains("groq")
    /** For Whisper, which hears much better than the phone's own recognizer. */
    var groq: String
        get() = unseal("groq")
        set(v) = seal("groq", v)
    val hasKey get() = hasClaude || p.contains("web")
    var apiKey: String
        get() = unseal("key")
        set(v) = seal("key", v)
    /** The keys and model order of the Jarvis website, copied from its screen inside this app. */
    var web: String
        get() = unseal("web")
        set(v) = seal("web", v)

    private fun unseal(name: String): String = runCatching {
        val raw = Base64.decode(p.getString(name, "")!!, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrDefault("")

    private fun seal(name: String, v: String) {
        if (v.isBlank()) { p.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, secret())
        p.edit().putString(name, Base64.encodeToString(c.iv + c.doFinal(v.trim().toByteArray()), Base64.NO_WRAP)).apply()
    }

    private fun secret(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("skysurf", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("skysurf", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    companion object { val MODELS = listOf("claude-haiku-5-5", "claude-sonnet-5-5") }
}
