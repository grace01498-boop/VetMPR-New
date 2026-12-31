package com.vetmpr.mpr.data

import android.content.Context
import org.json.JSONObject

/**
 * Local form persistence for the new app: all cell values are saved on the
 * phone (SharedPreferences) on every change and restored on launch, so
 * closing or restarting the app never loses entered data.
 */
object FormStore {
    const val PREFS = "vetmpr_form_prefs"
    const val KEY = "form_cells_json"

    fun load(context: Context): Map<String, String>? {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY, null) ?: return null
            val obj = JSONObject(raw)
            val result = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty()) result[k] = v
            }
            result
        } catch (e: Exception) {
            null
        }
    }

    fun save(context: Context, cells: Map<String, String>) {
        try {
            val obj = JSONObject()
            cells.forEach { (k, v) -> if (v.isNotEmpty()) obj.put(k, v) }
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, obj.toString())
                .commit()
        } catch (_: Exception) {
            // Persistence is best-effort; the in-memory form keeps working.
        }
    }

    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY)
            .commit()
    }
}
