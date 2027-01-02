package com.vetmpr.mpr.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class ArchivedMonth(
    val id: String,
    val label: String,
    val centerName: String,
    val district: String,
    val savedAtMs: Long,
    val checksumSha256: String,
    val cells: Map<String, String>,
    val deleted: Boolean = false
) {
    fun formattedDate(): String =
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.ENGLISH).format(Date(savedAtMs))

    fun dataFieldCount(): Int = cells.keys.count { MprFieldLabels.sheetFor(it) != null && !cells[it].isNullOrBlank() }
}

sealed class BackupImportResult {
    data class Success(
        val activeCells: Map<String, String>,
        val archivesImported: Int,
        val checksumVerified: Boolean
    ) : BackupImportResult()

    data class Failure(val reason: String) : BackupImportResult()
}

/**
 * Local monthly snapshot archive (with soft-delete & restore) plus verified
 * JSON backup/restore (SHA-256 integrity checksum) and CSV export.
 * STRICT SECURITY: Never includes API keys or PIN hashes in backups/exports.
 */
object ArchiveBackupStore {
    private const val PREFS = "vetmpr_archive_prefs"
    private const val KEY_ARCHIVES = "archived_months_json"
    private const val SCHEMA_VERSION = 1

    fun sha256Hex(content: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(content.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        bytes.forEach { b -> sb.append(String.format("%02x", b)) }
        return sb.toString()
    }

    private fun canonicalCellsJson(cells: Map<String, String>): String {
        val obj = JSONObject()
        cells.toSortedMap().forEach { (k, v) -> if (v.isNotEmpty()) obj.put(k, v) }
        return obj.toString()
    }

    fun saveSnapshot(
        context: Context,
        cells: Map<String, String>,
        customLabel: String = ""
    ): ArchivedMonth {
        val nonEmpty = cells.filterValues { it.isNotBlank() }
        val month = nonEmpty["meta_month"].orEmpty().ifBlank {
            listOf("s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")
                .firstNotNullOfOrNull { nonEmpty[it]?.takeIf(String::isNotBlank) }
                ?: SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(Date())
        }
        val center = nonEmpty["meta_center"].orEmpty().ifBlank { "Vet Centre" }
        val district = nonEmpty["meta_district"].orEmpty()
        val label = customLabel.trim().ifBlank { "$month • $center" }
        val canonical = canonicalCellsJson(nonEmpty)
        val checksum = sha256Hex(canonical)

        val existing = loadAll(context, includeDeleted = true).toMutableList()
        // Duplicate prevention: replace exact same label+checksum if already saved
        existing.removeAll { !it.deleted && it.label == label && it.checksumSha256 == checksum }

        val snap = ArchivedMonth(
            id = UUID.randomUUID().toString(),
            label = label.take(80),
            centerName = center.take(80),
            district = district.take(60),
            savedAtMs = System.currentTimeMillis(),
            checksumSha256 = checksum,
            cells = LinkedHashMap(nonEmpty),
            deleted = false
        )
        existing.add(0, snap)
        persist(context, existing.take(40))
        return snap
    }

    fun loadAll(context: Context, includeDeleted: Boolean = false): List<ArchivedMonth> {
        return try {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ARCHIVES, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<ArchivedMonth>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val deleted = o.optBoolean("deleted", false)
                if (deleted && !includeDeleted) continue
                val cellsObj = o.optJSONObject("cells") ?: JSONObject()
                val cellsMap = LinkedHashMap<String, String>()
                val keys = cellsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = cellsObj.optString(k, "")
                    if (v.isNotEmpty()) cellsMap[k] = v
                }
                out.add(
                    ArchivedMonth(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        label = o.optString("label", "Saved Snapshot"),
                        centerName = o.optString("centerName", ""),
                        district = o.optString("district", ""),
                        savedAtMs = o.optLong("savedAtMs", 0L),
                        checksumSha256 = o.optString("checksum", ""),
                        cells = cellsMap,
                        deleted = deleted
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun verifyIntegrity(snapshot: ArchivedMonth): Boolean {
        if (snapshot.checksumSha256.isBlank()) return false
        return sha256Hex(canonicalCellsJson(snapshot.cells)) == snapshot.checksumSha256
    }

    fun softDelete(context: Context, id: String) {
        val updated = loadAll(context, includeDeleted = true).map {
            if (it.id == id) it.copy(deleted = true) else it
        }
        persist(context, updated)
    }

    fun restoreFromTrash(context: Context, id: String) {
        val updated = loadAll(context, includeDeleted = true).map {
            if (it.id == id) it.copy(deleted = false) else it
        }
        persist(context, updated)
    }

    fun purgePermanently(context: Context, id: String) {
        val updated = loadAll(context, includeDeleted = true).filterNot { it.id == id }
        persist(context, updated)
    }

    private fun persist(context: Context, list: List<ArchivedMonth>) {
        val arr = JSONArray()
        list.forEach { s ->
            val cellsObj = JSONObject()
            s.cells.forEach { (k, v) -> if (v.isNotEmpty()) cellsObj.put(k, v) }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("centerName", s.centerName)
                    .put("district", s.district)
                    .put("savedAtMs", s.savedAtMs)
                    .put("checksum", s.checksumSha256)
                    .put("deleted", s.deleted)
                    .put("cells", cellsObj)
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ARCHIVES, arr.toString())
            .commit()
    }

    /** Builds a portable, SHA-256-verified JSON backup string (NEVER includes API keys or PINs). */
    fun buildBackupJson(activeCells: Map<String, String>, archives: List<ArchivedMonth>): String {
        val activeObj = JSONObject()
        activeCells.toSortedMap().forEach { (k, v) -> if (v.isNotEmpty()) activeObj.put(k, v) }

        val archArr = JSONArray()
        archives.forEach { s ->
            val cObj = JSONObject()
            s.cells.toSortedMap().forEach { (k, v) -> if (v.isNotEmpty()) cObj.put(k, v) }
            archArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("centerName", s.centerName)
                    .put("district", s.district)
                    .put("savedAtMs", s.savedAtMs)
                    .put("checksum", s.checksumSha256)
                    .put("deleted", s.deleted)
                    .put("cells", cObj)
            )
        }
        val payload = JSONObject()
            .put("activeCells", activeObj)
            .put("archives", archArr)
        val payloadStr = payload.toString()
        val checksum = sha256Hex(payloadStr)

        return JSONObject()
            .put("app", "VetMPR")
            .put("schemaVersion", SCHEMA_VERSION)
            .put("exportedAtMs", System.currentTimeMillis())
            .put("payloadChecksumSha256", checksum)
            .put("payload", payload)
            .toString(2)
    }

    /** Parses and verifies SHA-256 integrity of a backup JSON string. */
    fun parseBackupJson(rawJson: String): BackupImportResult {
        return try {
            val root = JSONObject(rawJson)
            if (root.optString("app") != "VetMPR") {
                return BackupImportResult.Failure("यह VetMPR की मान्य backup फ़ाइल नहीं है।")
            }
            val version = root.optInt("schemaVersion", 0)
            if (version <= 0 || version > SCHEMA_VERSION) {
                return BackupImportResult.Failure("असमर्थित backup संस्करण (v$version)।")
            }
            val payload = root.optJSONObject("payload")
                ?: return BackupImportResult.Failure("Backup डेटा अधूरा है (payload missing)।")
            val expectedHash = root.optString("payloadChecksumSha256", "")
            val actualHash = sha256Hex(payload.toString())
            if (expectedHash.isNotBlank() && expectedHash != actualHash) {
                return BackupImportResult.Failure("Backup checksum मेल नहीं खाया — फ़ाइल बदली या ख़राब हो चुकी है।")
            }

            val activeObj = payload.optJSONObject("activeCells") ?: JSONObject()
            val active = LinkedHashMap<String, String>()
            val aKeys = activeObj.keys()
            while (aKeys.hasNext()) {
                val k = aKeys.next()
                val v = activeObj.optString(k, "").trim()
                if (v.isNotEmpty() && (k.startsWith("meta_") || MprFieldLabels.isValidEditableCellId(k))) {
                    active[k] = v
                }
            }
            BackupImportResult.Success(
                activeCells = active,
                archivesImported = payload.optJSONArray("archives")?.length() ?: 0,
                checksumVerified = expectedHash.isNotBlank()
            )
        } catch (e: Exception) {
            BackupImportResult.Failure("Backup पढ़ी नहीं जा सकी: ${e.message ?: "invalid JSON"}")
        }
    }

    fun applyImportedArchives(context: Context, rawJson: String): Int {
        return try {
            val payload = JSONObject(rawJson).optJSONObject("payload") ?: return 0
            val archArr = payload.optJSONArray("archives") ?: return 0
            val existing = loadAll(context, includeDeleted = true).toMutableList()
            val existingIds = existing.map { it.id }.toMutableSet()
            var added = 0
            for (i in 0 until archArr.length()) {
                val o = archArr.optJSONObject(i) ?: continue
                val id = o.optString("id", UUID.randomUUID().toString())
                if (id in existingIds) continue
                val cObj = o.optJSONObject("cells") ?: continue
                val cells = LinkedHashMap<String, String>()
                val keys = cObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = cObj.optString(k, "")
                    if (v.isNotEmpty()) cells[k] = v
                }
                existing.add(
                    ArchivedMonth(
                        id = id,
                        label = o.optString("label", "Imported"),
                        centerName = o.optString("centerName", ""),
                        district = o.optString("district", ""),
                        savedAtMs = o.optLong("savedAtMs", System.currentTimeMillis()),
                        checksumSha256 = o.optString("checksum", sha256Hex(canonicalCellsJson(cells))),
                        cells = cells,
                        deleted = o.optBoolean("deleted", false)
                    )
                )
                existingIds.add(id)
                added++
            }
            if (added > 0) persist(context, existing.sortedByDescending { it.savedAtMs }.take(40))
            added
        } catch (_: Exception) {
            0
        }
    }

    /** Generates RFC-4180 CSV across all 4 proformas with Hindi/English field labels & auto-totals. */
    fun buildCsvExport(computedCells: Map<String, String>): String {
        fun esc(s: String): String = "\"${s.replace("\"", "\"\"")}\""
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM so Excel opens Hindi Devanagari cleanly!
        sb.append("Sheet,Cell ID,Field Label,Value,Type\n")
        val center = computedCells["meta_center"].orEmpty()
        val block = computedCells["meta_block"].orEmpty()
        val district = computedCells["meta_district"].orEmpty()
        val month = computedCells["meta_month"].orEmpty()
        val date = computedCells["meta_date"].orEmpty()
        if (center.isNotBlank()) sb.append("Meta,meta_center,Centre Name,${esc(center)},Meta\n")
        if (block.isNotBlank()) sb.append("Meta,meta_block,Block/Tehsil,${esc(block)},Meta\n")
        if (district.isNotBlank()) sb.append("Meta,meta_district,District,${esc(district)},Meta\n")
        if (month.isNotBlank()) sb.append("Meta,meta_month,Month,${esc(month)},Meta\n")
        if (date.isNotBlank()) sb.append("Meta,meta_date,Date,${esc(date)},Meta\n")

        computedCells.entries
            .filter { it.value.isNotBlank() && MprFieldLabels.sheetFor(it.key) != null }
            .sortedWith(compareBy({ MprFieldLabels.sheetFor(it.key)?.index ?: 99 }, { it.key }))
            .forEach { (id, v) ->
                val sheet = MprFieldLabels.sheetFor(id) ?: return@forEach
                val type = if (MprCalculator.isReadOnlyId(id)) "AutoTotal" else "Input"
                sb.append(
                    listOf(
                        esc(sheet.shortTitle),
                        esc(id),
                        esc(MprFieldLabels.labelFor(id)),
                        esc(v),
                        esc(type)
                    ).joinToString(",")
                ).append("\n")
            }
        return sb.toString()
    }

    /** Writes a file into cacheDir for FileProvider sharing. */
    fun writeTempShareFile(context: Context, fileName: String, content: String): File {
        val f = File(context.cacheDir, fileName)
        f.writeText(content, Charsets.UTF_8)
        return f
    }

    /** Saves JSON backup or CSV directly to the phone's Downloads folder. */
    fun saveTextToDownloads(context: Context, fileName: String, mimeType: String, content: String): String {
        val bytes = content.toByteArray(Charsets.UTF_8)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads folder access failed.")
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("Could not write file.")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            fileName
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, fileName)
            FileOutputStream(dest).use { it.write(bytes) }
            dest.name
        }
    }
}
