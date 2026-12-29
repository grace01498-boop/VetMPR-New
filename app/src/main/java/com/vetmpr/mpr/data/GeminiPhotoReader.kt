package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Gemini Vision & Text reader (v1.5).
 * - Uses gemini-3.8-flash (GA) with automatic fallback to gemini-3.6-flash and gemini-3.5-flash-lite.
 * - Complies with Gemini 3 API rules: no deprecated temperature/topP/topK/candidateCount,
 *   uses thinkingConfig.thinkingLevel (LOW/MEDIUM/HIGH), skips thought parts when unwrapping.
 * - Routes multi-photo uploads independently per photo so all 4 official MPR proformas
 *   (s1_ Treatment, s2_ Sex Sorted, s3_ Conventional, s4_ Vaccination) fill accurately without mixing.
 * - Supports high-res (2048px, JPEG 90%) images for dense 24/32-column handwritten tables.
 * - All totals/calculations remain deterministic on-device (MprCalculator).
 */
object GeminiPhotoReader {
    val MODEL_CHAIN = listOf(
        "gemini-3.8-flash",
        "gemini-3.6-flash",
        "gemini-3.5-flash-lite"
    )
    const val MODEL = "gemini-3.8-flash"
    private const val TAG = "GeminiPhotoReader"

    /** Lightweight key verification without uploading any image. */
    suspend fun testApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Pehle Gemini API key paste karein."))
        }
        try {
            val parts = JSONArray().put(JSONObject().put("text", "Reply with ONLY valid JSON: {\"ok\":true}"))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            val genConfig = JSONObject()
                .put("responseMimeType", "application/json")
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "LOW"))
            val body = JSONObject()
                .put("contents", contents)
                .put("generationConfig", genConfig)
            val (_, modelUsed) = postWithFallback(key, body.toString(), timeoutMs = 25000)
            Result.success(modelUsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e)))
        }
    }

    /** Multi-photo extraction: analyzes each photo independently and merges into all 4 sheets. */
    suspend fun extract(
        bitmaps: List<Bitmap>,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> = withContext(Dispatchers.IO) {
        try {
            val key = apiKey.trim()
            if (key.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Gemini API key nahi diya gaya — offline reader chalaya gaya. Key daalna ho to aistudio.google.com se copy karke paste karein aur Save dabayein.")
                )
            }
            if (bitmaps.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein.")
                )
            }

            val mergedCells = LinkedHashMap<String, String>()
            val detectedSheets = LinkedHashSet<MprSheet>()
            val modelsUsed = LinkedHashSet<String>()
            val overlapNotes = mutableListOf<String>()
            val pageSummaries = mutableListOf<String>()
            var lastError: String? = null
            var anySuccess = false

            for ((index, bmp) in bitmaps.withIndex()) {
                onProgress?.invoke(index + 1, bitmaps.size)
                val pageLabel = "Photo ${index + 1}/${bitmaps.size}"
                val pageResult = extractSinglePhoto(bmp, key, thinkingMode, pageLabel)
                pageResult.fold(
                    onSuccess = { out ->
                        anySuccess = true
                        out.modelsUsed.forEach { modelsUsed.add(it) }
                        if (out.parsed.extractedCells.isEmpty()) {
                            pageSummaries.add("$pageLabel: koi aankda nahi mila")
                        } else {
                            val sheetsOnPage = out.parsed.extractedCells.keys
                                .mapNotNull { MprFieldLabels.sheetFor(it) }
                                .toSet()
                            detectedSheets.addAll(sheetsOnPage)

                            var pageNew = 0
                            var pageUpdated = 0
                            out.parsed.extractedCells.forEach { (id, value) ->
                                val prev = mergedCells[id]
                                if (prev != null && prev != value && !MprFieldLabels.isMonthField(id) && !MprFieldLabels.isDateField(id)) {
                                    // Record conflict explicitly so user reviews before Apply
                                    overlapNotes.add("${MprFieldLabels.labelFor(id)}: '$prev' → '$value' ($pageLabel)")
                                    pageUpdated++
                                } else {
                                    pageNew++
                                }
                                mergedCells[id] = value
                            }
                            val sheetNames = if (sheetsOnPage.isEmpty()) {
                                out.parsed.detectedSheet
                            } else {
                                sheetsOnPage.joinToString(", ") { it.shortTitle }
                            }
                            pageSummaries.add("$pageLabel → $sheetNames (${pageNew + pageUpdated} fields)")
                        }
                    },
                    onFailure = { err ->
                        lastError = "$pageLabel: ${friendlyError(err)}"
                        pageSummaries.add("$pageLabel: ERROR (${friendlyError(err)})")
                        Log.w(TAG, "Gemini failed for $pageLabel", err)
                    }
                )
            }

            if (!anySuccess && lastError != null) {
                return@withContext Result.failure(IllegalStateException(lastError))
            }

            val dataCount = mergedCells.keys.count {
                !MprFieldLabels.isMonthField(it) && !MprFieldLabels.isDateField(it)
            }
            if (dataCount == 0) {
                val hint = if (lastError != null) " ($lastError)" else ""
                return@withContext Result.failure(
                    IllegalStateException("Gemini ne photo se koi aankda nahi pehchana$hint. Photo seedhi, saaf aur poori table ke saath kheenkein.")
                )
            }

            val detectedLabel = formatDetectedSheets(detectedSheets, mergedCells)
            val summary = buildString {
                append("✨ Gemini AI (").append(modelsUsed.joinToString(", ").ifBlank { MODEL }).append(")\n")
                append("Detected: ").append(detectedLabel).append("\n")
                pageSummaries.forEach { append("• ").append(it).append("\n") }
                if (overlapNotes.isNotEmpty()) {
                    append("\n⚠ Overlapping cells (latest photo kept — check in Review):\n")
                    overlapNotes.take(8).forEach { append("  - ").append(it).append("\n") }
                }
            }.trim()

            Result.success(
                RegisterExtractionOutput(
                    detectedSheet = detectedLabel,
                    extractedCells = mergedCells,
                    recognizedText = summary
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Vision failed", e)
            Result.failure(IllegalStateException(friendlyError(e)))
        }
    }

    /** Natural-language Hindi/Hinglish/English extraction for Voice & Manual Text using Gemini AI. */
    suspend fun extractFromText(
        rawText: String,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.FAST
    ): Result<RegisterExtractionOutput> = withContext(Dispatchers.IO) {
        val text = rawText.trim()
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key"))
        }
        if (text.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Text khaali hai."))
        }
        try {
            val prompt = buildTextPrompt(text)
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            val genConfig = JSONObject()
                .put("responseMimeType", "application/json")
                .put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingMode.level))
            val body = JSONObject()
                .put("contents", contents)
                .put("generationConfig", genConfig)

            val (rawResp, modelUsed) = postWithFallback(key, body.toString(), timeoutMs = 45000)
            val innerText = unwrapGeminiResponse(rawResp)
            val parsed = finalizeParsed(parseGeminiJson(innerText))
            if (parsed.extractedCells.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Gemini ko is text mein koi valid MPR entry nahi mili.")
                )
            }
            val sheets = parsed.extractedCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
            val label = formatDetectedSheets(sheets, parsed.extractedCells)
            val summary = "✨ Gemini AI ($modelUsed) text/voice parsed:\nDetected: $label\nInput: ${text.take(220)}"
            Result.success(
                RegisterExtractionOutput(
                    detectedSheet = label,
                    extractedCells = parsed.extractedCells,
                    recognizedText = summary
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e)))
        }
    }

    private data class SinglePageResult(
        val parsed: GeminiParsed,
        val modelsUsed: List<String>
    )

    private fun extractSinglePhoto(
        bmp: Bitmap,
        key: String,
        thinkingMode: AiThinkingMode,
        pageLabel: String
    ): Result<SinglePageResult> {
        var resized: Bitmap? = null
        return try {
            val parts = JSONArray()
            parts.put(JSONObject().put("text", buildPhotoPrompt(pageLabel)))
            resized = resizeForGemini(bmp, 2048)
            val b64 = bitmapToBase64(resized, quality = 90)
            val inline = JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", b64)
            parts.put(JSONObject().put("inlineData", inline))

            val contents = JSONArray()
                .put(JSONObject().put("role", "user").put("parts", parts))
            val genConfig = JSONObject()
                .put("responseMimeType", "application/json")
                .put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingMode.level))
            val body = JSONObject()
                .put("contents", contents)
                .put("generationConfig", genConfig)

            val (rawResp, modelUsed) = postWithFallback(key, body.toString(), timeoutMs = 90000)
            val innerText = unwrapGeminiResponse(rawResp)
            val parsed = finalizeParsed(parseGeminiJson(innerText))
            Result.success(SinglePageResult(parsed, listOf(modelUsed)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (resized != null && resized !== bmp && !resized.isRecycled) {
                try { resized.recycle() } catch (_: Exception) {}
            }
        }
    }

    private fun postWithFallback(key: String, jsonBody: String, timeoutMs: Int): Pair<String, String> {
        var lastError: Exception? = null
        for ((idx, model) in MODEL_CHAIN.withIndex()) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val text = postJson(url, key, jsonBody, timeoutMs)
                return text to model
            } catch (e: ApiHttpException) {
                lastError = e
                // Invalid API key / forbidden -> don't waste retries on other models
                if (e.code == 400 && e.body.contains("API_KEY_INVALID", ignoreCase = true)) throw e
                if (e.code == 401 || e.code == 403) throw e
                val retryable = e.code in setOf(404, 429, 500, 502, 503, 504)
                if (!retryable || idx == MODEL_CHAIN.lastIndex) throw e
                Log.w(TAG, "Model $model failed with HTTP ${e.code}, falling back...")
            } catch (e: SocketTimeoutException) {
                lastError = e
                if (idx == MODEL_CHAIN.lastIndex) throw e
                Log.w(TAG, "Model $model timed out, falling back...")
            } catch (e: Exception) {
                lastError = e
                throw e
            }
        }
        throw lastError ?: IllegalStateException("Gemini API call failed.")
    }

    private class ApiHttpException(val code: Int, val body: String) :
        IllegalStateException("Gemini API error $code: ${body.take(400)}")

    private fun postJson(urlStr: String, key: String, json: String, readTimeoutMs: Int): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 25000
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", key)
        }
        return try {
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw ApiHttpException(code, text)
            }
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            msg.contains("API_KEY_INVALID", ignoreCase = true) || msg.contains("401") ->
                "Gemini API Key galat hai. Google AI Studio (aistudio.google.com) se sahi key copy karke Save karein."
            msg.contains("403") ->
                "Gemini API Key ko permission nahi mili (403). AI Studio mein key status check karein."
            msg.contains("429") ->
                "Gemini rate limit poori ho gayi (429). Kuch seconds baad phir try karein."
            msg.contains("503") || msg.contains("UNAVAILABLE", ignoreCase = true) ->
                "Gemini server abhi busy hai (503). Phir se try karein ya offline reader use karein."
            err is SocketTimeoutException || msg.contains("timeout", ignoreCase = true) ->
                "Internet slow hone se request timeout ho gayi. Dobara try karein."
            msg.contains("Unable to resolve host", ignoreCase = true) ->
                "Internet connection nahi mila — offline reader se padh sakte hain."
            msg.isNotBlank() -> msg
            else -> "Gemini AI error aayi. Dobara try karein."
        }
    }

    /**
     * Unwraps Gemini REST response -> final non-thought model JSON text.
     * Critical for Gemini 3.x thinking models which may emit {"thought": true, "text": "..."}
     * parts before the actual JSON answer part.
     */
    internal fun unwrapGeminiResponse(raw: String): String {
        val stripped = stripFences(raw)
        val outer = try {
            JSONObject(stripped)
        } catch (_: Exception) {
            throw IllegalStateException("Gemini response JSON parse nahi hua: ${raw.take(400)}")
        }
        // Fast-path: already inner model JSON (for unit tests / gateways)
        if (!outer.has("candidates") && (
                outer.has("entries") || outer.has("cells") ||
                    outer.has("sheet") || outer.has("sheets")
                )
        ) {
            return stripped
        }
        if (outer.has("error")) {
            val errObj = outer.optJSONObject("error")
            val errMsg = errObj?.optString("message").orEmpty().ifBlank { raw.take(300) }
            throw IllegalStateException("Gemini API error: $errMsg")
        }
        val candidates = outer.optJSONArray("candidates")
            ?: throw IllegalStateException("Gemini response me candidates nahi mile: ${raw.take(400)}")
        if (candidates.length() == 0) {
            throw IllegalStateException("Gemini response me candidates khaali hain.")
        }
        val first = candidates.getJSONObject(0)
        val content = first.optJSONObject("content")
        val parts = content?.optJSONArray("parts")
        if (parts != null) {
            val nonThoughtTexts = mutableListOf<String>()
            val allTexts = mutableListOf<String>()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (!part.has("text")) continue
                val t = part.optString("text", "")
                if (t.isBlank()) continue
                allTexts.add(t)
                if (!part.optBoolean("thought", false)) {
                    nonThoughtTexts.add(t)
                }
            }
            if (nonThoughtTexts.isNotEmpty()) return nonThoughtTexts.joinToString("\n")
            if (allTexts.isNotEmpty()) return allTexts.last()
        }
        content?.optString("text", "")?.takeIf { it.isNotBlank() }?.let { return it }
        first.optString("text", "").takeIf { it.isNotBlank() }?.let { return it }
        throw IllegalStateException("Gemini response me text part nahi mila.")
    }

    private fun finalizeParsed(parsed: GeminiParsed): GeminiParsed {
        val finalCells = LinkedHashMap(parsed.extractedCells)
        val monthNorm = normalizeMonthName(parsed.month)
        if (monthNorm.isNotEmpty()) {
            val sheetsPresent = finalCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
            if (sheetsPresent.isNotEmpty()) {
                sheetsPresent.forEach { sheet ->
                    val monthId = when (sheet) {
                        MprSheet.TREATMENT -> "s1_month"
                        MprSheet.SEX_SORTED -> "s2_month"
                        MprSheet.CONVENTIONAL -> "s3_month"
                        MprSheet.VACCINATION -> "s4_month"
                    }
                    finalCells.putIfAbsent(monthId, monthNorm)
                }
            } else {
                val monthId = when (parsed.detectedSheet) {
                    "Sex Sorted" -> "s2_month"
                    "Conventional" -> "s3_month"
                    "Vaccination" -> "s4_month"
                    else -> "s1_month"
                }
                finalCells.putIfAbsent(monthId, monthNorm)
            }
        }
        val dateNorm = normalizeDateValue(parsed.date)
        if (dateNorm.isNotEmpty()) {
            finalCells.putIfAbsent("s1_date", dateNorm)
        }
        return parsed.copy(extractedCells = finalCells)
    }

    private fun formatDetectedSheets(sheets: Set<MprSheet>, cells: Map<String, String>): String {
        val active = if (sheets.isNotEmpty()) sheets else cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        return when {
            active.isEmpty() -> "Register"
            active.size == 1 -> active.first().shortTitle
            else -> active.sortedBy { it.index }.joinToString(" + ") { it.shortTitle }
        }
    }

    internal fun normalizeMonthName(raw: String): String {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return ""
        val exact = mapOf(
            "january" to "January", "jan" to "January", "janwari" to "January",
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
            "जनवरी" to "January", "फरवरी" to "February", "फ़रवरी" to "February",
            "मार्च" to "March", "अप्रैल" to "April", "मई" to "May",
            "जून" to "June", "जुलाई" to "July", "अगस्त" to "August",
            "सितंबर" to "September", "सितम्बर" to "September",
            "अक्टूबर" to "October", "अक्तूबर" to "October",
            "नवंबर" to "November", "नवम्बर" to "November",
            "दिसंबर" to "December", "दिसम्बर" to "December"
        )
        exact[s]?.let { return it }
        for ((k, v) in exact) {
            if (k.length >= 3 && s.contains(k)) return v
        }
        return ""
    }

    internal fun normalizeDateValue(raw: String): String {
        val ascii = MprCalculator.normalizeDigits(raw.trim())
        if (ascii.isEmpty()) return ""
        val m = Regex("""(\d{1,2})[/\\\-.](\d{1,2})[/\\\-.](\d{4})""").find(ascii)
        if (m != null) {
            val d = m.groupValues[1].toIntOrNull() ?: return ""
            val mo = m.groupValues[2].toIntOrNull() ?: return ""
            val y = m.groupValues[3].toIntOrNull() ?: return ""
            if (d in 1..31 && mo in 1..12 && y in 1950..2100) {
                return "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y"
            }
        }
        val iso = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""").find(ascii)
        if (iso != null) {
            val y = iso.groupValues[1].toIntOrNull() ?: return ""
            val mo = iso.groupValues[2].toIntOrNull() ?: return ""
            val d = iso.groupValues[3].toIntOrNull() ?: return ""
            if (d in 1..31 && mo in 1..12 && y in 1950..2100) {
                return "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y"
            }
        }
        return ""
    }

    /** Robust parser supporting entries[], cells{}, extractedCells{}, values{}, fields{}, and flat s1_..s4_ keys. */
    internal fun parseGeminiJson(raw: String): GeminiParsed {
        val jsonText = stripFences(raw)
        val root = JSONObject(jsonText)
        var sheet = root.optString("sheet", root.optString("detectedSheet", ""))
        if (sheet.isBlank()) {
            val arr = root.optJSONArray("sheets")
            if (arr != null && arr.length() > 0) sheet = arr.optString(0, "")
        }
        val month = root.optString("month", "")
        val date = root.optString("date", "")
        val cells = LinkedHashMap<String, String>()

        fun add(keyRaw: String, valueRaw: String) {
            val id = keyRaw.trim()
            if (!MprFieldLabels.isValidEditableCellId(id)) return
            val cleaned = valueRaw.trim()
            if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true) || cleaned == "-" || cleaned == "—") return
            when {
                MprFieldLabels.isMonthField(id) -> {
                    val m = normalizeMonthName(cleaned)
                    if (m.isNotEmpty()) cells[id] = m
                }
                MprFieldLabels.isDateField(id) -> {
                    val d = normalizeDateValue(cleaned)
                    if (d.isNotEmpty()) cells[id] = d
                }
                MprFieldLabels.isTextField(id) -> {
                    cells[id] = MprCalculator.normalizeDigits(cleaned).take(120)
                }
                else -> {
                    val num = normalizeNumber(cleaned)
                    if (num.isNotEmpty()) cells[id] = num
                }
            }
        }

        if (root.has("entries") && root.get("entries") is JSONArray) {
            val arr = root.getJSONArray("entries")
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("field", item.optString("id", item.optString("cell", "")))
                val value = if (item.has("value") && !item.isNull("value")) item.optString("value", "")
                else if (item.has("val") && !item.isNull("val")) item.optString("val", "")
                else ""
                if (id.isNotEmpty()) add(id, value)
            }
        }
        for (box in listOf("cells", "extractedCells", "values", "fields")) {
            if (root.has(box) && root.get(box) is JSONObject) {
                val obj = root.getJSONObject(box)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (!obj.isNull(k)) add(k, obj.optString(k, ""))
                }
            }
        }
        // Flat fallback: {"s1_t1_c0": "25", ...}
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith("s1_") || k.startsWith("s2_") || k.startsWith("s3_") || k.startsWith("s4_")) {
                if (!root.isNull(k) && !cells.containsKey(k)) add(k, root.optString(k, ""))
            }
        }

        val detectedSheet = when {
            sheet.startsWith("s2", true) || sheet.contains("sex", true) -> "Sex Sorted"
            sheet.startsWith("s3", true) || sheet.contains("conventional", true) -> "Conventional"
            sheet.startsWith("s4", true) || sheet.contains("vacc", true) -> "Vaccination"
            sheet.startsWith("s1", true) || sheet.contains("treat", true) -> "Treatment"
            else -> {
                val counts = cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }
                    .groupingBy { it }.eachCount()
                when (counts.maxByOrNull { it.value }?.key) {
                    MprSheet.SEX_SORTED -> "Sex Sorted"
                    MprSheet.CONVENTIONAL -> "Conventional"
                    MprSheet.VACCINATION -> "Vaccination"
                    else -> "Treatment"
                }
            }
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
        var t = MprCalculator.normalizeDigits(raw.trim()).replace(",", "").replace(" ", "")
        if (t.isEmpty()) return ""
        // Handle "13+6" style handwritten sums
        if (t.contains("+")) {
            val parts = t.split("+")
            var total = 0.0
            for (p in parts) {
                val n = normalizeNumber(p)
                val d = n.toDoubleOrNull() ?: return ""
                total += d
            }
            return MprCalculator.formatNum(total)
        }
        t = t.replace("O", "0").replace("o", "0").replace("l", "1").replace("I", "1")
        val d = t.toDoubleOrNull() ?: return ""
        if (d < 0) return ""
        return MprCalculator.formatNum(d)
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

    private fun bitmapToBase64(bmp: Bitmap, quality: Int): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun schemaReference(): String = """
        === SHEET 1: TREATMENT (prefix s1_) ===
        Title cue: "HEALTH ACTIVITIES - TREATMENT" / "उपचार" / species treated table / Dosing & Dusting.
        Meta: s1_month (English month e.g. "December"), s1_date (dd/MM/yyyy), s1_t1_lbl (Institution name text).
        Section 1 (Institutions) prefix s1_t1_:
          c0=Cattle, c1=Buffalo, c2=Sheep, c3=Goat, c4=Equine, c5=Camel, c6=Other,
          [SKIP c7=Auto Total A1],
          c8=Dosing During Month (A2), c9=Dosing Upto Month (B1),
          c10=Dusting During Month (A3), c11=Dusting Upto Month (B2),
          [SKIP c12=Auto Total M A1+A2+A3],
          c13=Upto Last Month (B3),
          [SKIP c14=Auto Total Upto M],
          c15=Male SC, c16=Male ST, c17=Male OTH, [SKIP c18=Auto Male Tot],
          c19=Female SC, c20=Female ST, c21=Female OTH, [SKIP c22=Auto Female Tot], [SKIP c23=Auto Grand Tot].
        Section 2 (Camps) rows r1=Gaushala, r2=VHF/VH, r3=Sub center, r4=DMU, r5=Other camps:
          s1_t2_r{1..5}_tgt=Annual Target, _cdm=Camps During Month, _cum=Camps Upto Month,
          plus s1_t2_r{1..5}_c{0..6,8,9,10,11,13,15,16,17,19,20,21} (EXACT same columns as Section 1).
        Section 3 (Outbreaks) rows r1..r4:
          s1_t3_r{r}_type=Disease Name (text e.g. "HS","FMD"), _mort=Mortality, _morb=Morbidity,
          _c0=Cattle, _c1=Buffalo, _c2=Sheep, _c3=Goat, _c4=Equine, _c5=Camel, _c6=Other,
          [SKIP _c7=Auto Total], _c8=Upto Last Month, [SKIP _c9=Auto Upto This M],
          _c10=Male SC, _c11=Male ST, _c12=Male OTH, [SKIP _c13],
          _c14=Female SC, _c15=Female ST, _c16=Female OTH, [SKIP _c17,_c18].
        Section 4 (Cattle Heads & Fees):
          r1=DURING THE MONTH, r2=UPTO LAST MONTH ([SKIP r3=Auto Upto This M]):
          s1_t4_r{1|2}_c1=Inst. Charged, _c2=Inst. Not Charged,
          _c3=Camps Charged, _c4=Camps Not Charged,
          _c5=Vacc. Charged, _c6=Vacc. Not Charged.
          [SKIP _c7,_c8 auto totals].

        === SHEET 2: SEX SORTED SEMEN (prefix s2_) ===
        Title cue: "Breeding Activities with Sex Sorted Semen" / "सेक्स सॉर्टेड".
        Meta: s2_office, s2_district, s2_month.
        Grid rows:
          r0=1. AI Done by Dept (also s2_r0_c0=AI Target),
          r1=2. PD Follow up Total, r2=2. PD Found +ve,
          r3=3. Calf Born Male, r4=3. Calf Born Female, [SKIP r5=Auto Calf Total],
          r6=4. FS Balance as on 1st April, r7=4. FS Received from Distt. HQ,
          r8=4. FS Received from Other Inst., r9=4. FS Used for AI during month,
          r10=4. FS Issued to Other Inst., [SKIP r11=Auto Net Balance].
        EXACT columns for every editable row (s2_r{r}_c{c}):
          c1=Gir, c2=Rathi, c3=Tharparkar, c4=Sahiwal, c5=Kankrej, c6=Others,
          c7=HF Cross, c8=Jersey Cross, c9=HF 100%/Imp, c10=JR 100%,
          [SKIP c11=Auto Total Cow],
          c12=Murrah Buff, c13=Surti Buff,
          [SKIP c14=Auto Total Buff, c15=Auto Grand Total (M)],
          c16=Upto Last M,
          [SKIP c17=Auto Total Upto M]. (There is NO c18!)
        Section 5 Fees: s2_f1_dm=Jdah AI Count (DM), s2_f1_um=(UM), s2_f3_dm=Pariseva Doorstep AI (DM), s2_f3_um=(UM). [SKIP f2/f4 auto ₹].
        Section 6 Bharat Pashudhan: s2_bp1=DM AI, s2_bp2=DM Uploaded, s2_bp3=UM AI, s2_bp4=UM Uploaded.
        Section 7 Beneficiaries (g0=Male, g1=Female; [SKIP g2=Auto Total]):
          s2_ben_{0|1}_c0=DM ST, _c1=DM SC, _c2=DM Gen, [SKIP _c3], _c4=UM ST, _c5=UM SC, _c6=UM Gen, [SKIP _c7].

        === SHEET 3: CONVENTIONAL SEMEN (prefix s3_) ===
        Title cue: "Breeding Activities with Conventional Semen" / "कन्वेंशनल".
        Meta: s3_office, s3_district, s3_month.
        Grid rows:
          r0=1. AI Done by Dept (also s3_r0_c0=AI Target),
          r1=2. PD Follow up Total, r2=2. PD Found +ve,
          r3=3. Calf Born Male, r4=3. Calf Born Female, [SKIP r5=Auto Calf Total],
          r6=4. FS Balance as on 1st April, r7=4. FS Straws received (month),
          r8=4. FS Straws used (month), [SKIP r9=Auto Net Balance].
        Columns c1..c16 are IDENTICAL to Sheet 2! ([SKIP c11,c14,c15,c17]).
        Section 5 Fees: s3_f1_dm/um (Nodal Office AI count), s3_f3_dm/um (Pariseva count). [SKIP f2/f4 auto ₹].
        Section 6 Beneficiaries: s3_ben_{0|1}_c{0,1,2,4,5,6} (identical to Sheet 2).
        Section 7 Castration: s3_cas_s_dm=Small DM, s3_cas_s_um=Small UM, s3_cas_l_dm=Large DM, s3_cas_l_um=Large UM.
        Section 8 Bharat Pashudhan: s3_bp1=DM AI, s3_bp2=DM Uploaded, s3_bp3=UM AI, s3_bp4=UM Uploaded.

        === SHEET 4: VACCINATION (prefix s4_) ===
        Title cue: "HEALTH ACTIVITIES - VACCINATION" / "टीकाकरण".
        Meta: s4_dist, s4_month.
        Targets: s4_t_hs, s4_t_bq, s4_t_fmd, s4_t_bru, s4_t_lsd, s4_t_et, s4_t_ppr, s4_t_arv, s4_t_csf.
        Rows:
          s4_r1 = A.(i) All Other Institutions
          s4_c1 = 1.1 Combat Infertility (SCP), s4_c2 = 1.2 (TSP), s4_c3 = 1.3 RKVY General,
          s4_c4 = 1.4 RKVY Gaushala, s4_c5 = 2. GAUSHALA, s4_c6 = 3.1 Bhed Nishkarman,
          s4_c7 = 3.2 Kharif Abhiyan, s4_c8 = 4. ASCAD, s4_c9 = 5.1 District Mobile,
          s4_c10 = 5.2 Tehsil Mobile, s4_c11 = 6. RLDB/Gopalan, s4_c12 = 7. SURRA,
          s4_c13 = 8. TADA/MADA, s4_c14 = 9. Other Deptt. Camp, s4_c15 = 10. Mass one day camp
          s4_out = C. Outbreak Vaccination
          s4_tot_lm = Total Vaccination Upto Last Month
          [SKIP s4_tot_dm, s4_tot_tm auto rows]
        EXACT columns for every vaccination row (s4_{row}_c{c}):
          c2=HS Cattle, c3=HS Buff, c4=BQ Cattle, c5=BQ Buff,
          c6=FMD Cattle, c7=FMD Buff, c8=FMD Sh&Gt, c9=FMD Pigs,
          c10=Bruc Cattle, c11=Bruc Buff, c12=LSD Cattle,
          c13=ET Sheep, c14=ET Goat, c15=Sheep Pox,
          c16=PPR Sheep, c17=PPR Goat,
          c18=ARV Pre-Bite, c19=ARV Post-Bite, c20=ARV Other,
          c21=CSF Pigs, c22=Others,
          [SKIP c23=Auto Total Vacc],
          c24=Male SC, c25=Male ST, c26=Male OTH, [SKIP c27=Auto Male Total],
          c28=Female SC, c29=Female ST, c30=Female OTH, [SKIP c31=Auto Female Total, c32=Auto Grand Total].
        Stock Ledger (cols c2..c23):
          s4_st0=Opening Balance 1st Apr/Prev M, s4_st1=Recd Nodal Office,
          s4_st2=Recd Other Inst., s4_st3=Used during month, s4_st4=Issued to Other Inst.
          [SKIP s4_st5=Auto Net Balance].
    """.trimIndent()

    private fun buildPhotoPrompt(pageLabel: String): String = """
        You are an expert data-entry reader for official Rajasthan Animal Husbandry Department Veterinary MPR (2025-26) forms.
        Carefully read EVERY visible handwritten or printed data value in $pageLabel.
        Convert Devanagari digits (०-९) to English digits (0-9). Never hallucinate or guess: if a cell is blank, dashed, or unreadable, omit it.
        Ignore printed header numbers, SNOs, column index numbers (1..32), formula notes, and financial year "2025-26".
        Read column alignment carefully from top headers down to the exact row! If a single photo contains data for multiple sheets (e.g. a handwritten diary page listing Treatment, AI, and Vaccination together), map EACH entry to its correct sheet prefix (s1_, s2_, s3_, or s4_).
        NEVER return auto-calculated total cells marked [SKIP].


        ROUGH-PAGE RULES (handwritten diary page, not a printed table):
        - "गाय इलाज 120, भैंस 80" -> s1_t1_c0=120, s1_t1_c1=80 (institution treatment unless camp named).
        - Owners/farmers (मालिक/किसान): SC/ST as written; OBC and सामान्य/General go to OTH in Treatment/Vaccination (c17/c21, c26/c30) and to Gen in Breeding beneficiaries. If महिला/female is not written, owners are Male.
        - Breed semen: "गिर सीमन उपयोग 40, बकाया 160" -> used row (s3_r8_c1=40 conventional default; s2_r9_c1 only if sex sorted written). बकाया/shेष is the closing Net Balance: never return the auto net row; instead set opening balance row (r6) = बकाया + used + issued - received so the auto Net Balance equals the written बकाया.
        - प्राप्त/received -> received row, जारी/issued -> issued row, शुरुआती/1 अप्रैल -> opening row.
        - Disease + species: "HS भैंस 300" -> s4_r1_c3; without species use cattle column (ET/PPR use sheep column).
        - Headings carry to lines below them until a new heading appears.

        ${schemaReference()}

        OUTPUT FORMAT: Reply with ONLY valid JSON (no markdown fences, no commentary):
        {"sheets":["s1"],"month":"December","date":"24/12/2026","entries":[{"field":"s1_t1_c0","value":"25"},{"field":"s1_t1_c1","value":"4"}]}
        Use sheet codes "s1" (Treatment), "s2" (Sex Sorted), "s3" (Conventional), "s4" (Vaccination).
    """.trimIndent()

    private fun buildTextPrompt(userText: String): String = """
        You are an expert Veterinary MPR (2025-26) assistant for Rajasthan Animal Husbandry Department.
        Parse the following Hindi / Hinglish / English note or voice transcript into exact MPR cell IDs across ALL 4 proformas.
        Convert Hindi number words (e.g., पच्चीस -> 25, सौ -> 100) and Devanagari digits (०-९) to English digits.
        Route each item to the exact matching proforma (s1_, s2_, s3_, s4_). Multi-sheet notes MUST populate all relevant sheets!
        Never invent data not mentioned by the user. NEVER return [SKIP] auto-total cells.


        ROUGH-PAGE RULES (handwritten diary page, not a printed table):
        - "गाय इलाज 120, भैंस 80" -> s1_t1_c0=120, s1_t1_c1=80 (institution treatment unless camp named).
        - Owners/farmers (मालिक/किसान): SC/ST as written; OBC and सामान्य/General go to OTH in Treatment/Vaccination (c17/c21, c26/c30) and to Gen in Breeding beneficiaries. If महिला/female is not written, owners are Male.
        - Breed semen: "गिर सीमन उपयोग 40, बकाया 160" -> used row (s3_r8_c1=40 conventional default; s2_r9_c1 only if sex sorted written). बकाया/shेष is the closing Net Balance: never return the auto net row; instead set opening balance row (r6) = बकाया + used + issued - received so the auto Net Balance equals the written बकाया.
        - प्राप्त/received -> received row, जारी/issued -> issued row, शुरुआती/1 अप्रैल -> opening row.
        - Disease + species: "HS भैंस 300" -> s4_r1_c3; without species use cattle column (ET/PPR use sheep column).
        - Headings carry to lines below them until a new heading appears.

        ${schemaReference()}

        USER INPUT:
        $userText

        OUTPUT FORMAT: Reply with ONLY valid JSON (no markdown fences, no commentary):
        {"sheets":["s1","s4"],"month":"","date":"","entries":[{"field":"s1_t1_c0","value":"25"},{"field":"s4_r1_c2","value":"120"}]}
    """.trimIndent()
}
