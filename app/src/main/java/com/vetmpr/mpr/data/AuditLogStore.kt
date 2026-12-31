package com.vetmpr.mpr.data

import android.content.Context
import com.vetmpr.mpr.security.SecureVault
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AuditCategory(val label: String) {
    DATA("DATA"),
    AI("AI"),
    BACKUP("BACKUP"),
    SECURITY("SECURITY"),
    SYSTEM("SYSTEM"),
    ERROR("ERROR")
}

data class AuditLogEntry(
    val timestampMs: Long,
    val category: AuditCategory,
    val action: String,
    val detail: String = ""
) {
    fun formattedTime(): String {
        val fmt = SimpleDateFormat("dd MMM HH:mm:ss", Locale.ENGLISH)
        return fmt.format(Date(timestampMs))
    }
}

/**
 * Structured on-device Audit & Activity Log (ring buffer of latest 250 entries).
 * Automatically redacts API keys/tokens before persisting.
 */
object AuditLogStore {
    private const val PREFS = "vetmpr_audit_prefs"
    private const val KEY_LOGS = "audit_logs_json"
    private const val KEY_CRASH = "last_crash_report"
    private const val MAX_ENTRIES = 250

    fun log(context: Context, category: AuditCategory, action: String, detail: String = "") {
        try {
            val existing = loadAll(context).toMutableList()
            val entry = AuditLogEntry(
                timestampMs = System.currentTimeMillis(),
                category = category,
                action = SecureVault.redactSecrets(action).take(140),
                detail = SecureVault.redactSecrets(detail).take(260)
            )
            existing.add(0, entry)
            val trimmed = existing.take(MAX_ENTRIES)
            val arr = JSONArray()
            trimmed.forEach { e ->
                arr.put(
                    JSONObject()
                        .put("ts", e.timestampMs)
                        .put("cat", e.category.name)
                        .put("act", e.action)
                        .put("det", e.detail)
                )
            }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LOGS, arr.toString())
                .apply()
        } catch (_: Exception) {
            // Audit logging must never disrupt core app workflows.
        }
    }

    fun loadAll(context: Context): List<AuditLogEntry> {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LOGS, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<AuditLogEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val catName = o.optString("cat", AuditCategory.SYSTEM.name)
                val cat = AuditCategory.entries.firstOrNull { it.name == catName } ?: AuditCategory.SYSTEM
                out.add(
                    AuditLogEntry(
                        timestampMs = o.optLong("ts", 0L),
                        category = cat,
                        action = o.optString("act", ""),
                        detail = o.optString("det", "")
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearLogs(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LOGS)
            .commit()
    }

    fun saveCrashReport(context: Context, threadName: String, throwable: Throwable) {
        try {
            val report = buildString {
                append("Time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH).format(Date())).append("\n")
                append("Thread: ").append(threadName).append("\n")
                append("Type: ").append(throwable.javaClass.name).append("\n")
                append("Message: ").append(SecureVault.redactSecrets(throwable.message.orEmpty())).append("\n")
                append("Trace:\n").append(throwable.stackTrace.take(12).joinToString("\n") { "  at $it" })
            }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CRASH, report)
                .commit()
        } catch (_: Exception) {
        }
    }

    fun getLastCrashReport(context: Context): String {
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CRASH, "") ?: ""
    }

    fun clearCrashReport(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CRASH)
            .commit()
    }
}
