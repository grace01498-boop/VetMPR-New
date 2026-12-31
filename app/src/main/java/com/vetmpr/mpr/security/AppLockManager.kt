package com.vetmpr.mpr.security

import android.content.Context

/**
 * Optional local App Lock (4–6 digit PIN hashed with salted PBKDF2-SHA256)
 * with configurable inactivity timeout and brute-force backoff lockout.
 * Disabled by default so existing users aren't blocked unexpectedly.
 */
object AppLockManager {
    private const val PREFS = "vetmpr_lock_prefs"
    private const val KEY_ENABLED = "lock_enabled"
    private const val KEY_PIN_HASH = "lock_pin_hash"
    private const val KEY_PIN_SALT = "lock_pin_salt"
    private const val KEY_TIMEOUT_MIN = "lock_timeout_min" // 0 = never auto-lock, 2, 5, 15
    private const val KEY_FAIL_COUNT = "lock_fail_count"
    private const val KEY_LOCKOUT_UNTIL = "lock_lockout_until"
    private const val KEY_LAST_ACTIVE = "lock_last_active"

    val TIMEOUT_OPTIONS = listOf(2, 5, 15, 0) // 0 = Only on app restart

    fun isEnabled(context: Context): Boolean {
        val p = prefs(context)
        return p.getBoolean(KEY_ENABLED, false) && !p.getString(KEY_PIN_HASH, null).isNullOrBlank()
    }

    fun getTimeoutMinutes(context: Context): Int = prefs(context).getInt(KEY_TIMEOUT_MIN, 5)

    fun setTimeoutMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_TIMEOUT_MIN, minutes).commit()
    }

    fun enableWithPin(context: Context, pin: String): Boolean {
        val clean = pin.filter { it.isDigit() }
        if (clean.length !in 4..6) return false
        val salt = SecureVault.generateSaltBase64()
        val hash = SecureVault.hashPin(clean, salt)
        return prefs(context).edit()
            .putBoolean(KEY_ENABLED, true)
            .putString(KEY_PIN_SALT, salt)
            .putString(KEY_PIN_HASH, hash)
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .putLong(KEY_LAST_ACTIVE, System.currentTimeMillis())
            .commit()
    }

    fun disable(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_SALT)
            .putInt(KEY_FAIL_COUNT, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    fun remainingLockoutSeconds(context: Context): Long {
        val until = prefs(context).getLong(KEY_LOCKOUT_UNTIL, 0L)
        val diffMs = until - System.currentTimeMillis()
        return if (diffMs > 0L) (diffMs + 999L) / 1000L else 0L
    }

    /** Returns true if PIN matches. Applies exponential backoff after 5 consecutive failures. */
    fun verifyPin(context: Context, pin: String): Boolean {
        val p = prefs(context)
        if (remainingLockoutSeconds(context) > 0L) return false
        val salt = p.getString(KEY_PIN_SALT, null) ?: return false
        val storedHash = p.getString(KEY_PIN_HASH, null) ?: return false
        val computed = SecureVault.hashPin(pin.filter { it.isDigit() }, salt)
        return if (SecureVault.constantTimeEquals(computed, storedHash)) {
            p.edit()
                .putInt(KEY_FAIL_COUNT, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .putLong(KEY_LAST_ACTIVE, System.currentTimeMillis())
                .commit()
            true
        } else {
            val fails = p.getInt(KEY_FAIL_COUNT, 0) + 1
            val editor = p.edit().putInt(KEY_FAIL_COUNT, fails)
            if (fails >= 5) {
                val penaltySec = (15L * (1L shl (fails - 5).coerceAtMost(4))).coerceAtMost(300L)
                editor.putLong(KEY_LOCKOUT_UNTIL, System.currentTimeMillis() + penaltySec * 1000L)
            }
            editor.commit()
            false
        }
    }

    fun recordActivity(context: Context) {
        if (!isEnabled(context)) return
        prefs(context).edit().putLong(KEY_LAST_ACTIVE, System.currentTimeMillis()).apply()
    }

    fun shouldAutoLockOnResume(context: Context): Boolean {
        if (!isEnabled(context)) return false
        val timeoutMin = getTimeoutMinutes(context)
        if (timeoutMin <= 0) return false
        val last = prefs(context).getLong(KEY_LAST_ACTIVE, 0L)
        if (last <= 0L) return true
        val elapsedMs = System.currentTimeMillis() - last
        return elapsedMs >= timeoutMin * 60_000L
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
