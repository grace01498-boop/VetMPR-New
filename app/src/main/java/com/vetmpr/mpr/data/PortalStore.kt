package com.vetmpr.mpr.data

import android.content.Context
import com.vetmpr.mpr.model.MprSheet
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

data class PortalLink(
    val id: String,
    val name: String,
    val url: String,
    val targetSheet: MprSheet? = null,
    val lastUsedMs: Long = 0L
)

/**
 * Stores user-added government/online portal URLs locally on the phone.
 * Strictly validates URLs to http/https only (blocks javascript:, file:, content:, data:).
 * Never stores portal passwords, OTPs, or cookies.
 */
object PortalStore {
    private const val PREFS = "vetmpr_portals_prefs"
    private const val KEY_LIST = "saved_portals_json"

    /** Normalizes and validates a user-entered portal URL. Returns null if unsafe or invalid. */
    fun sanitizeUrl(raw: String): String? {
        var u = raw.trim()
        if (u.isEmpty()) return null
        val lower = u.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("file:") ||
            lower.startsWith("content:") || lower.startsWith("data:") ||
            lower.startsWith("intent:") || lower.startsWith("vbscript:")
        ) {
            return null
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            u = "https://$u"
        }
        return try {
            val uri = URI(u)
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            val host = uri.host ?: return null
            if (!host.contains(".") && host != "localhost") return null
            u
        } catch (_: Exception) {
            null
        }
    }

    fun loadAll(context: Context): List<PortalLink> {
        return try {
            val raw = prefs(context).getString(KEY_LIST, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<PortalLink>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cleanUrl = sanitizeUrl(o.optString("url", "")) ?: continue
                val shName = o.optString("targetSheet", "")
                val sh = MprSheet.entries.firstOrNull { it.name == shName }
                out.add(
                    PortalLink(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        name = o.optString("name", cleanUrl).take(60),
                        url = cleanUrl,
                        targetSheet = sh,
                        lastUsedMs = o.optLong("lastUsedMs", 0L)
                    )
                )
            }
            out.sortedByDescending { it.lastUsedMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun upsert(context: Context, name: String, rawUrl: String, targetSheet: MprSheet?): PortalLink? {
        val cleanUrl = sanitizeUrl(rawUrl) ?: return null
        val displayName = name.trim().ifBlank {
            try { URI(cleanUrl).host ?: cleanUrl } catch (_: Exception) { cleanUrl }
        }.take(60)
        val existing = loadAll(context).toMutableList()
        val match = existing.firstOrNull { it.url.equals(cleanUrl, ignoreCase = true) }
        val entry = PortalLink(
            id = match?.id ?: UUID.randomUUID().toString(),
            name = displayName,
            url = cleanUrl,
            targetSheet = targetSheet,
            lastUsedMs = System.currentTimeMillis()
        )
        existing.removeAll { it.id == entry.id }
        existing.add(0, entry)
        persist(context, existing.take(30))
        return entry
    }

    fun markUsed(context: Context, id: String) {
        val updated = loadAll(context).map {
            if (it.id == id) it.copy(lastUsedMs = System.currentTimeMillis()) else it
        }
        persist(context, updated)
    }

    fun delete(context: Context, id: String) {
        persist(context, loadAll(context).filterNot { it.id == id })
    }

    private fun persist(context: Context, list: List<PortalLink>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("url", p.url)
                    .put("targetSheet", p.targetSheet?.name ?: "")
                    .put("lastUsedMs", p.lastUsedMs)
            )
        }
        prefs(context).edit().putString(KEY_LIST, arr.toString()).commit()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
