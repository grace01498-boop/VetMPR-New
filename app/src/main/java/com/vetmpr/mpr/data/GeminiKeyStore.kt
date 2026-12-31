package com.vetmpr.mpr.data

import android.content.Context
import com.vetmpr.mpr.security.SecureVault

enum class AiThinkingMode(val level: String, val label: String) {
    FAST("LOW", "Fast"),
    BALANCED("MEDIUM", "Smart (Recommended)"),
    HIGH("HIGH", "Deep Accuracy")
}

/**
 * Permanently stores the user's own Gemini API key encrypted at rest using
 * Android Keystore (AES-256-GCM), plus verification state and AI mode.
 * Automatically migrates any legacy plaintext key on first load.
 * Never logged, never hardcoded, never cleared on transient network errors.
 */
object GeminiKeyStore {
    const val PREFS = "vetmpr_prefs"
    const val KEY = "gemini_api_key"
    const val KEY_MODE = "gemini_thinking_mode"
    const val KEY_VERIFIED = "gemini_key_verified"
    const val KEY_VERIFIED_MODEL = "gemini_verified_model"

    fun sanitizeKey(raw: String): String {
        var k = raw.trim()
            .replace("\n", "")
            .replace("\r", "")
            .trim('"', '\'', '`')
        if (k.startsWith("GEMINI_API_KEY=", ignoreCase = true)) {
            k = k.substringAfter("=").trim().trim('"', '\'', '`')
        }
        if (k.startsWith("Bearer ", ignoreCase = true)) {
            k = k.substringAfter(" ").trim().trim('"', '\'', '`')
        }
        return k.replace(" ", "").trim('"', '\'', '`')
    }

    fun load(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY, "") ?: ""
        if (stored.isEmpty()) return ""
        val decrypted = SecureVault.decrypt(stored)
        val clean = sanitizeKey(decrypted)
        // Transparent one-time upgrade of legacy plaintext key -> AES-256-GCM
        if (clean.isNotEmpty() && !SecureVault.isEncrypted(stored)) {
            val enc = SecureVault.encrypt(clean)
            if (enc != clean) {
                prefs.edit().putString(KEY, enc).commit()
            }
        }
        return clean
    }

    /** Synchronously encrypts and saves the key to disk so it persists permanently after one save. */
    fun save(context: Context, key: String): String {
        val clean = sanitizeKey(key)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val toStore = if (clean.isEmpty()) "" else SecureVault.encrypt(clean)
        prefs.edit()
            .putString(KEY, toStore)
            .putBoolean(KEY_VERIFIED, false)
            .remove(KEY_VERIFIED_MODEL)
            .commit()
        return clean
    }

    fun isEncryptedAtRest(context: Context): Boolean {
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "") ?: ""
        return stored.isNotEmpty() && SecureVault.isEncrypted(stored)
    }

    fun markVerified(context: Context, model: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VERIFIED, true)
            .putString(KEY_VERIFIED_MODEL, model)
            .commit()
    }

    fun isVerified(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY, "").orEmpty().isNotBlank() && prefs.getBoolean(KEY_VERIFIED, false)
    }

    fun verifiedModel(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VERIFIED_MODEL, "") ?: ""
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .remove(KEY_VERIFIED)
            .remove(KEY_VERIFIED_MODEL)
            .commit()
    }

    fun loadMode(context: Context): AiThinkingMode {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, AiThinkingMode.BALANCED.name)
        return AiThinkingMode.entries.firstOrNull { it.name == raw } ?: AiThinkingMode.BALANCED
    }

    fun saveMode(context: Context, mode: AiThinkingMode) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode.name).commit()
    }

    const val KEY_PROXY_URL = "ai_server_proxy_url"

    fun sanitizeProxyUrl(raw: String): String {
        val u = raw.trim().trimEnd('/')
        if (u.isEmpty()) return ""
        val lower = u.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) return ""
        return u
    }

    fun loadProxyUrl(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = sanitizeProxyUrl(prefs.getString(KEY_PROXY_URL, "").orEmpty())
        if (saved.isNotEmpty()) return saved
        return try {
            sanitizeProxyUrl(com.vetmpr.mpr.BuildConfig.DEFAULT_AI_PROXY_URL)
        } catch (_: Throwable) {
            ""
        }
    }

    fun saveProxyUrl(context: Context, url: String): String {
        val clean = sanitizeProxyUrl(url)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROXY_URL, clean)
            .commit()
        return clean
    }

    fun clearProxyUrl(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PROXY_URL)
            .commit()
    }

    fun maskedPreview(key: String): String {
        val k = sanitizeKey(key)
        if (k.isEmpty()) return ""
        return if (k.length <= 8) "••••" else "${k.take(4)}••••${k.takeLast(4)}"
    }
}
