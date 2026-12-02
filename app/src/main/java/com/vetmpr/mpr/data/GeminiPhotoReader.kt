package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.vetmpr.mpr.domain.MprCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini Vision reader (v1.3). Primary photo path when the user has pasted
 * their own Gemini API key. The model ONLY reads numbers from the image and
 * returns cell-id JSON. All totals/calculation stay deterministic on-device
 * (MprCalculator). If the key is missing or the call fails, the caller falls
 * back to the on-device ML Kit reader and the real Gemini error is shown.
 */
object GeminiPhotoReader {
    const val MODEL = "gemini-3.8-flash"
    private const val TAG = "GeminiPhotoReader"

    suspend fun extract(bitmaps: List<Bitmap>, apiKey: String): Result<RegisterExtractionOutput> =
        withContext(Dispatchers.IO) {
            try {
                val key = apiKey.trim()
                if (key.isEmpty()) {
                    return@withContext Result.failure(
                        IllegalStateException("Gemini API key nahi diya gaya — offline reader chalaya gaya. Key daalna ho to aistudio.google.com se copy karke paste karein aur Save dabayein.")
                    )
                }
                val parts = JSONArray()
                val prompt = buildPrompt()
                parts.put(JSONObject().put("text", prompt))
                for (bmp in bitmaps) {
                    val resized = resizeForGemini(bmp, 1280)
                    val b64 = bitmapToBase64(resized)
                    val inline = JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", b64)
                    parts.put(JSONObject().put("inlineData", inline))
                }
                val contents = JSONArray()
                    .put(JSONObject().put("role", "user").put("parts", parts))
                val genConfig = JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0)
                val body = JSONObject()
                    .put("contents", contents)
                    .put("generationConfig", genConfig)
                val rawText = postJson(
                    "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent",
                    key,
                    body.toString()
                )
                // v1.4 FIX: postJson returns FULL Gemini REST wrapper
                // {"candidates":[{"content":{"parts":[{"text":"{model json}"}],...}}]}
                // parseGeminiJson expects the INNER model JSON, so unwrap first.
                val innerText = unwrapGeminiResponse(rawText)
                val parsed = parseGeminiJson(innerText)
                // v1.4 FIX: month/date were parsed but never put into cells, so
                // Review/Apply dropped them. Inject now (non-blank only).
                val finalCells = LinkedHashMap(parsed.extractedCells)
                val monthNorm = normalizeMonthName(parsed.month)
                if (monthNorm.isNotEmpty()) {
                    val monthId = when (parsed.detectedSheet) {
                        "Sex Sorted" -> "s2_month"
                        "Conventional" -> "s3_month"
                        "Vaccination" -> "s4_month"
                        else -> "s1_month"
                    }
                    finalCells[monthId] = monthNorm
                }
                val dateNorm = normalizeDateValue(parsed.date)
                if (dateNorm.isNotEmpty()) {
                    // Only Sheet 1 form has a DatePicker (s1_date). Inject there
                    // regardless of detected sheet so Treatment view shows it.
                    finalCells["s1_date"] = dateNorm
                }
                if (finalCells.filterKeys { !it.endsWith("_month") && it != "s1_date" }.isEmpty()) {
                    return@withContext Result.failure(
                        IllegalStateException("Gemini ne photo se koi aankda nahi pehchana (model $MODEL). Photo saaf/seedhi karke phir try karein.")
                    )
                }
                val summary = buildString {
                    append("Gemini Vision (").append(MODEL).append(") se padha gaya:\n")
                    append("Detected sheet: ").append(parsed.detectedSheet).append("\n")
                    append("Month: ").append(parsed.month).append("  Date: ").append(parsed.date).append("\n")
                    append("Entries:\n")
                    finalCells.forEach { (k, v) -> append(k).append(" = ").append(v).append("\n") }
                }
                Result.success(RegisterExtractionOutput(detectedSheet = parsed.detectedSheet, extractedCells = finalCells, recognizedText = summary))
            } catch (e: Exception) {
                Log.e(TAG, "Gemini Vision failed", e)
                Result.failure(e)
            }
        }

    private fun postJson(urlStr: String, key: String, json: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", key)
        }
        conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader().use { it?.readText() } ?: ""
        if (code !in 200..299) {
            throw IllegalStateException("Gemini API error $code: ${text.take(500)}")
        }
        return text
    }

    /**
     * Unwrap Gemini REST response -> inner model JSON text.
     * Defensive: if input already looks like model JSON (has sheet/entries/cells),
     * return it as-is. Otherwise extract candidates[0].content.parts[*].text.
     */
    internal fun unwrapGeminiResponse(raw: String): String {
        val trimmed = raw.trim()
        // Fast-path: already inner model JSON
        val braceStart = trimmed.indexOf('{')
        if (braceStart >= 0) {
            val snippet = trimmed.substring(braceStart, minOf(trimmed.length, braceStart + 800))
            if (snippet.contains("\"sheet\"") || snippet.contains("\"entries\"") || snippet.contains("\"cells\"")) {
                // Still could be wrapper whose text contains those keys deeper; only fast-path
                // if root itself has them (check quickly by parsing first object).
                try {
                    val probe = JSONObject(stripFences(raw))
                    if (probe.has("sheet") || probe.has("detectedSheet") || probe.has("entries") || probe.has("cells")) {
                        return stripFences(raw)
                    }
                } catch (e: Exception) { /* fall through to wrapper path */ }
            }
        }
        // Wrapper path: candidates[0].content.parts -> first text part
        val outer = try { JSONObject(stripFences(raw)) } catch (e: Exception) {
            throw IllegalStateException("Gemini response parse nahi hua: ${raw.take(500)}")
        }
        if (!outer.has("candidates")) {
            throw IllegalStateException("Gemini response me candidates nahi mile: ${raw.take(500)}")
        }
        val candidates = outer.getJSONArray("candidates")
        if (candidates.length() == 0) {
            throw IllegalStateException("Gemini response me candidates khaali: ${raw.take(500)}")
        }
        val first = candidates.getJSONObject(0)
        if (first.has("content")) {
            val content = first.getJSONObject("content")
            if (content.has("parts")) {
                val parts = content.getJSONArray("parts")
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.has("text")) return part.getString("text")
                }
            }
            // Some gateways nest text directly under content
            if (content.has("text")) return content.getString("text")
        }
        if (first.has("text")) return first.getString("text")
        throw IllegalStateException("Gemini response me text part nahi mila: ${raw.take(500)}")
    }

    internal fun normalizeMonthName(raw: String): String {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return ""
        val map = mapOf(
            "january" to "January", "jan" to "January",
            "february" to "February", "feb" to "February",
            "march" to "March", "mar" to "March",
            "april" to "April", "apr" to "April",
            "may" to "May",
            "june" to "June", "jun" to "June",
            "july" to "July", "jul" to "July",
            "august" to "August", "aug" to "August",
            "september" to "September", "sep" to "September", "sept" to "September",
            "october" to "October", "oct" to "October",
            "november" to "November", "nov" to "November",
            "december" to "December", "dec" to "December",
            "janwari" to "January", "जनवरी" to "January",
            "फरवरी" to "February", "मार्च" to "March", "अप्रैल" to "April",
            "मई" to "May", "जून" to "June", "जुलाई" to "July",
            "अगस्त" to "August", "सितंबर" to "September", "अक्टूबर" to "October",
            "नवंबर" to "November", "दिसंबर" to "December"
        )
        map[s]?.let { return it }
        // Fallback: capitalise first letter if it contains a known English month substring
        for ((k, v) in map) if (s.contains(k) && k.all { it in 'a'..'z' }) return v
        return raw.trim()
    }

    internal fun normalizeDateValue(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        // Devanagari digits -> ASCII
        val devMap = mapOf('०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4', '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9')
        val ascii = s.map { devMap[it] ?: it }.joinToString("")
        val m = Regex("""(\d{1,2})[/\\\-.](\d{1,2})[/\\\-.](\d{4})""").find(ascii)
        if (m != null) {
            return "${m.groupValues[1].padStart(2, '0')}/${m.groupValues[2].padStart(2, '0')}/${m.groupValues[3]}"
        }
        return ""
    }

    /** Robust parse: accepts entries[] / cells{} / extractedCells{} / values{} / flat s1_ object. */
    internal fun parseGeminiJson(raw: String): GeminiParsed {
        val jsonText = stripFences(raw)
        val root = JSONObject(jsonText)
        var sheet = ""
        var month = ""
        var date = ""
        if (root.has("sheet")) sheet = root.optString("sheet", "")
        if (root.has("detectedSheet")) sheet = root.optString("detectedSheet", "")
        if (root.has("month")) month = root.optString("month", "")
        if (root.has("date")) date = root.optString("date", "")
        val cells = LinkedHashMap<String, String>()
        fun add(keyRaw: String, valueRaw: String) {
            val id = keyRaw.trim()
            if (!id.startsWith("s1_") && !id.startsWith("s2_") && !id.startsWith("s3_") && !id.startsWith("s4_")) return
            if (MprCalculator.isReadOnlyId(id)) return
            val value = normalizeNumber(valueRaw)
            if (value.isEmpty()) return
            cells[id] = value
        }
        if (root.has("entries") && root.get("entries") is JSONArray) {
            val arr = root.getJSONArray("entries")
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("field", item.optString("id", item.optString("cell", "")))
                val value = item.optString("value", item.optString("val", ""))
                if (id.isNotEmpty()) add(id, value)
            }
        }
        for (box in listOf("cells", "extractedCells", "values", "fields")) {
            if (root.has(box) && root.get(box) is JSONObject) {
                val obj = root.getJSONObject(box)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    add(k, obj.optString(k, ""))
                }
            }
        }
        // flat object fallback: {"s1_t1_c0":"25",...}
        if (cells.isEmpty()) {
            val keys = root.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k.startsWith("s1_") || k.startsWith("s2_") || k.startsWith("s3_") || k.startsWith("s4_")) {
                    add(k, root.optString(k, ""))
                }
            }
        }
        val detectedSheet = when {
            sheet.startsWith("s2") || sheet.contains("sex", ignoreCase = true) -> "Sex Sorted"
            sheet.startsWith("s3") || sheet.contains("conventional", ignoreCase = true) -> "Conventional"
            sheet.startsWith("s4") || sheet.contains("vacc", ignoreCase = true) -> "Vaccination"
            else -> "Treatment"
        }
        return GeminiParsed(detectedSheet, cells, month, date)
    }

    internal data class GeminiParsed(
        val detectedSheet: String,
        val extractedCells: Map<String, String>,
        val month: String = "",
        val date: String = ""
    )

    private fun stripFences(raw: String): String {
        var t = raw.trim()
        if (t.startsWith("```")) {
            t = t.substringAfter("\n").trim()
            if (t.endsWith("```")) t = t.substringBeforeLast("```").trim()
        }
        val first = t.indexOf('{')
        val last = t.lastIndexOf('}')
        if (first >= 0 && last > first) t = t.substring(first, last + 1)
        return t
    }

    internal fun normalizeNumber(raw: String): String {
        var t = raw.trim().replace(",", "").replace(" ", "")
        // "13+6" style sums
        if (t.contains("+")) {
            val parts = t.split("+")
            var total = 0.0
            var ok = true
            for (p in parts) {
                val n = normalizeNumber(p)
                val d = n.toDoubleOrNull()
                if (d == null) { ok = false; break }
                total += d
            }
            if (ok) return if (total == total.toLong().toDouble()) total.toLong().toString() else total.toString()
            return ""
        }
        // Devanagari digits ०-९
        val devMap = mapOf('०' to '0', '१' to '1', '२' to '2', '३' to '3', '४' to '4', '५' to '5', '६' to '6', '७' to '7', '८' to '8', '९' to '9')
        val sb = StringBuilder()
        for (ch in t) sb.append(devMap[ch] ?: ch)
        t = sb.toString().replace("O", "0").replace("o", "0").replace("l", "1").replace("I", "1")
        val d = t.toDoubleOrNull() ?: return ""
        if (d < 0) return ""
        // v1.4: year guard REMOVED from Gemini path. Gemini already scoped this
        // value as a data cell (entries[] field), so a 4-digit count like 2025
        // is legitimate data, not a header year. Header/year filtering lives in
        // the ML Kit offline reader (normalizeTokenNumber), not here.
        return if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
    }

    private fun resizeForGemini(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide <= maxDim || maxSide == 0) return bmp
        val scale = maxDim.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun bitmapToBase64(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun buildPrompt(): String = """
        You are an expert Veterinary MPR data reader for Rajasthan Animal Husbandry Department forms.
        Read the handwritten/printed numbers in the attached photo(s). Convert Devanagari digits (०-९) to English digits. Never guess: only report numbers you can clearly see. If a cell is blank or unclear, omit it completely.

        FIRST identify which sheet the photo belongs to from its title/header:
        - "MONTHLY PROGRESS REPORT (HEALTH ACTIVITIES - TREATMENT)" -> Sheet 1 Treatment (prefix s1_)
        - "Breeding Activities with Sex Sorted Semen" -> Sheet 2 Sex Sorted (prefix s2_)
        - "Breeding Activities with Conventional Semen" -> Sheet 3 Conventional (prefix s3_)
        - "HEALTH ACTIVITIES - VACCINATION" -> Sheet 4 Vaccination (prefix s4_)

        SHEET ROUTING (mandatory): Treatment data goes ONLY to s1_* cells, Sex Sorted ONLY to s2_*, Conventional ONLY to s3_*, Vaccination ONLY to s4_*. Never mix sheets.

        Treatment (s1_) field list — use these exact IDs:
        - Section 1 header row: s1_t1_c0=Cattle, s1_t1_c1=Buffalo, s1_t1_c2=Sheep, s1_t1_c3=Goat, s1_t1_c4=Equine, s1_t1_c5=Camels, s1_t1_c6=Other, s1_t1_c8=Dosing During the month (A2), s1_t1_c10=Dusting During the month (A3), s1_t1_c13=Total Upto Last Month B3, s1_t1_c15=Male SC, s1_t1_c16=Male ST, s1_t1_c17=Male OTH, s1_t1_c19=Female SC, s1_t1_c20=Female ST, s1_t1_c21=Female OTH.
        - Section 2 camps rows r1..r5 same columns: s1_t2_r{r}_c0..c6 species, _c8 dosing, _c10 dusting, _c13 upto-last, _c15.._c17 male, _c19.._c21 female. Also s1_t2_r{r}_tgt Annual Target, _cdm During this month (camps count), _cum Upto this month (camps count).
        - Section 3 outbreak rows r1..r4: s1_t3_r{r}_mort Mortality, s1_t3_r{r}_morb Morbidity, _c0.._c6 species during month, _c8 Total upto last month (typed), _c10.._c12 male SC/ST/OTH, _c14.._c16 female SC/ST/OTH.
        - Section 4 fees rows: s1_t4_r1_* DURING THE MONTH, s1_t4_r2_* UPTO LAST MONTH with _c1.._c6 (fee charged/not charged counts). Do NOT return totals (c7/c8 are auto).
        - Month and Date fields at top: return "month" (English month name like "January") and "date" (dd/MM/yyyy).

        Sex Sorted (s2_) / Conventional (s3_) breeding field list — use these exact IDs (same columns for both, prefix s2_ or s3_):
        Columns: _r0_c1=Gir, _r0_c2=Rathi, _r0_c3=Tharparkar, _r0_c4=Sahiwal, _r0_c5=Kankrej, _r0_c6=Other, _r0_c7=HF Cross, _r0_c8=Jersey, _r0_c9=Other breed (if distinct printed column), _r0_c10=Total inseminated (IF printed as data, else omit), _r0_c12=Murrah, _r0_c13=Surti, _r0_c16/17/18 = remaining breed columns as printed (use exact _cN shown in header). Do NOT return auto-computed totals (_c11,_c14,_c15,_c17 style summary IDs the app calculates). Month field: s2_month / s3_month.
        Vaccination (s4_) field list — use these exact IDs:
        Rows: _r1_ = Institutional (main row), _c1_ = Camps row, _out_ = Outbreak row. Columns per row: _c2=HS, _c4=BQ, _c6=FMD, _c8=Cattle total vaccines (if data), _c10=Brucella, _c12=LSD, _c13=ET, _c16=PPR, _c18=ARV, _c21=CSF, _c22=Other vaccines. Do NOT return auto totals (_c23,_c27,_c31,_c32 style IDs the app calculates). Month field: s4_month.
        Only return IDs you are sure about. If unsure of the exact column, omit it rather than inventing an ID.

        OUTPUT FORMAT: Reply with ONLY valid JSON, no markdown, no extra text, exactly in this shape:
        {"sheet":"s1","month":"January","date":"15/08/2026","entries":[{"field":"s1_t1_c0","value":"25"},{"field":"s1_t1_c1","value":"4"}]}
        Use sheet "s1" for Treatment, "s2" for Sex Sorted, "s3" for Conventional, "s4" for Vaccination.
    """.trimIndent()
}
