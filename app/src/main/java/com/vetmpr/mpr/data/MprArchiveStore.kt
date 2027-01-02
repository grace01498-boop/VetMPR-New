package com.vetmpr.mpr.data

import android.content.Context
import com.vetmpr.mpr.domain.MprMonthRecord
import com.vetmpr.mpr.domain.MprYearly
import com.vetmpr.mpr.model.MprFieldLabels
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * In-app month archive (v1.6): after a month's PDF is exported, that month
 * is auto-saved here so the full financial-year record stays in the app.
 * Stored in SharedPreferences as JSON; survives Clear-data of the form.
 */
object MprArchiveStore {
    private const val PREFS = "vetmpr_archive_prefs"
    private const val KEY = "month_records_json"

    fun list(context: Context): List<MprMonthRecord> {
        return try {
            val raw = prefs(context).getString(KEY, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<MprMonthRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cellsObj = o.optJSONObject("cells") ?: JSONObject()
                val cells = LinkedHashMap<String, String>()
                val keys = cellsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = cellsObj.optString(k, "")
                    if (v.isNotEmpty()) cells[k] = v
                }
                out.add(
                    MprMonthRecord(
                        id = o.optString("id"),
                        financialYear = o.optString("fy"),
                        month = o.optString("month"),
                        monthIndex = o.optInt("monthIndex", 0),
                        savedAtEpochMs = o.optLong("savedAt", 0L),
                        cells = cells
                    )
                )
            }
            out.sortedWith(compareByDescending<MprMonthRecord> { it.financialYear }.thenBy { it.fyOrder })
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Saves (or replaces) the month found in [cells]. Month is read from any
     * sheet's month field, else from the treatment date, else the current
     * calendar month. Returns the saved record, or null if there is no data.
     */
    fun saveCurrentMonth(context: Context, cells: Map<String, String>): MprMonthRecord? {
        val metaKeys = setOf("meta_center", "meta_district", "meta_block", "meta_month", "meta_date")
        val editable = cells.filterKeys { MprFieldLabels.isValidEditableCellId(it) || it in metaKeys }
            .filterValues { it.isNotBlank() }
        val dataCells = editable.keys.count {
            it !in metaKeys &&
                !MprFieldLabels.isMonthField(it) &&
                !MprFieldLabels.isDateField(it) &&
                it != "s4_dist"
        }
        if (dataCells == 0) return null

        val now = Calendar.getInstance()
        var monthIndex = listOf("meta_month", "s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")
            .firstNotNullOfOrNull { id -> editable[id]?.let { MprYearly.monthIndexOf(it).takeIf { i -> i >= 0 } } }
        var calendarYear = now.get(Calendar.YEAR)
        // Date field dd/MM/yyyy pins both month and year when present.
        val dateCandidate = editable["meta_date"].orEmpty().ifBlank { editable["s1_date"].orEmpty() }.ifBlank { editable["s5_date"].orEmpty() }
        if (dateCandidate.isNotBlank()) {
            val parts = dateCandidate.split("/", "-", ".")
            if (parts.size == 3) {
                val mo = parts[1].toIntOrNull()
                val yr = parts[2].toIntOrNull()
                if (mo != null && mo in 1..12 && yr != null && yr in 1950..2100) {
                    if (monthIndex == null) monthIndex = mo - 1
                    calendarYear = yr
                }
            }
        }
        if (monthIndex == null) monthIndex = now.get(Calendar.MONTH)
        val month = MprYearly.monthNames[monthIndex]
        val fy = MprYearly.financialYearOf(calendarYear, monthIndex)
        val record = MprMonthRecord(
            id = "$fy|$month",
            financialYear = fy,
            month = month,
            monthIndex = monthIndex,
            savedAtEpochMs = System.currentTimeMillis(),
            cells = editable
        )
        val existing = list(context).filterNot { it.id == record.id }
        persist(context, existing + record)
        return record
    }

    fun delete(context: Context, id: String) {
        persist(context, list(context).filterNot { it.id == id })
    }

    private fun persist(context: Context, records: List<MprMonthRecord>) {
        try {
            val arr = JSONArray()
            for (r in records) {
                val cellsObj = JSONObject()
                r.cells.forEach { (k, v) -> if (v.isNotEmpty()) cellsObj.put(k, v) }
                arr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("fy", r.financialYear)
                        .put("month", r.month)
                        .put("monthIndex", r.monthIndex)
                        .put("savedAt", r.savedAtEpochMs)
                        .put("cells", cellsObj)
                )
            }
            prefs(context).edit().putString(KEY, arr.toString()).commit()
        } catch (_: Exception) {
            // Archive is best-effort; the form itself is already saved by FormStore.
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
