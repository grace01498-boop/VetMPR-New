package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprValidator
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
    private const val CIRCUIT_THRESHOLD = 3
    private const val CIRCUIT_COOLDOWN_MS = 45_000L

    @Volatile private var totalCalls = 0
    @Volatile private var successCount = 0
    @Volatile private var failureCount = 0
    @Volatile private var totalLatencyMs = 0L
    @Volatile private var lastModelUsed = ""
    @Volatile private var consecutiveServerFailures = 0
    @Volatile private var circuitOpenUntilMs = 0L

    data class AiHealthSnapshot(
        val totalCalls: Int,
        val successCount: Int,
        val failureCount: Int,
        val avgLatencyMs: Long,
        val lastModelUsed: String,
        val circuitOpenSecondsLeft: Long
    )

    fun healthSnapshot(): AiHealthSnapshot {
        val rem = ((circuitOpenUntilMs - System.currentTimeMillis()) + 999L) / 1000L
        return AiHealthSnapshot(
            totalCalls = totalCalls,
            successCount = successCount,
            failureCount = failureCount,
            avgLatencyMs = if (successCount > 0) totalLatencyMs / successCount else 0L,
            lastModelUsed = lastModelUsed,
            circuitOpenSecondsLeft = if (rem > 0L) rem else 0L
        )
    }

    fun resetCircuitBreaker() {
        consecutiveServerFailures = 0
        circuitOpenUntilMs = 0L
    }

    /** Lightweight key verification without uploading any image. */
    suspend fun testApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val key = GeminiKeyStore.sanitizeKey(apiKey)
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

    /** Lightweight verification against the Server AI Proxy (no API key on phone). */
    suspend fun testProxy(proxyUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanProxy = GeminiKeyStore.sanitizeProxyUrl(proxyUrl)
        if (cleanProxy.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Sahi https:// Server Proxy URL daalein."))
        }
        try {
            val conn = (URL("$cleanProxy/v1/ai/verify").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val resp = try {
                conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) throw ApiHttpException(code, text)
                text
            } finally {
                conn.disconnect()
            }
            val obj = JSONObject(resp)
            if (!obj.optBoolean("ok", false)) {
                return@withContext Result.failure(IllegalStateException(obj.optString("error", "Server verification failed")))
            }
            val model = obj.optString("model", MODEL).ifBlank { MODEL }
            Result.success("Server AI ($model)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(friendlyError(e)))
        }
    }

    /**
     * Multi-photo extraction with automatic 2-pass self-verification:
     * - Supports Server AI Proxy (zero API key on user's phone!) OR device-saved Gemini API key.
     * - Analyzes each photo independently (respecting optional targetSheet).
     * - Extracts photoTotals (ocrTotals) + per-cell confidence flags.
     * - If MprCalculator disagrees with any photo total, automatically runs ONE
     *   focused correction pass showing Gemini the exact mismatch & diff!
     */
    suspend fun extract(
        bitmaps: List<Bitmap>,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
        targetSheet: MprSheet? = null,
        proxyUrl: String = "",
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> = withContext(Dispatchers.IO) {
        try {
            val cleanProxy = GeminiKeyStore.sanitizeProxyUrl(proxyUrl)
            val key = GeminiKeyStore.sanitizeKey(apiKey)
            if (cleanProxy.isEmpty() && key.isEmpty()) {
                return@withContext Result.failure(
                    IllegalStateException("Server AI / Gemini API key configured nahi hai — offline reader chalaya gaya.")
                )
            }
            if (bitmaps.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein.")
                )
            }

            val mergedCells = LinkedHashMap<String, String>()
            val mergedTotals = LinkedHashMap<String, String>()
            val mergedLowConf = LinkedHashSet<String>()
            val detectedSheets = LinkedHashSet<MprSheet>()
            val modelsUsed = LinkedHashSet<String>()
            val overlapNotes = mutableListOf<String>()
            val pageSummaries = mutableListOf<String>()
            var lastError: String? = null
            var anySuccess = false

            for ((index, bmp) in bitmaps.withIndex()) {
                onProgress?.invoke(index + 1, bitmaps.size)
                val pageLabel = "Photo ${index + 1}/${bitmaps.size}"
                val pageResult = extractSinglePhoto(bmp, key, thinkingMode, targetSheet, pageLabel, cleanProxy)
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
                                    overlapNotes.add("${MprFieldLabels.labelFor(id)}: '$prev' → '$value' ($pageLabel)")
                                    pageUpdated++
                                } else {
                                    pageNew++
                                }
                                mergedCells[id] = value
                            }
                            mergedTotals.putAll(out.parsed.photoTotals)
                            mergedLowConf.addAll(out.parsed.lowConfidenceKeys)

                            val sheetNames = if (sheetsOnPage.isEmpty()) {
                                out.parsed.detectedSheet
                            } else {
                                sheetsOnPage.joinToString(", ") { it.shortTitle }
                            }
                            val passTag = if (out.selfCorrected) " • ✓ re-checked" else ""
                            pageSummaries.add("$pageLabel → $sheetNames (${pageNew + pageUpdated} fields$passTag)")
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
                if (mergedTotals.isNotEmpty()) {
                    append("• Photo totals verified: ").append(mergedTotals.size).append("\n")
                }
                if (overlapNotes.isNotEmpty()) {
                    append("\n⚠ Overlapping cells (latest photo kept — check in Review):\n")
                    overlapNotes.take(8).forEach { append("  - ").append(it).append("\n") }
                }
            }.trim()

            Result.success(
                RegisterExtractionOutput(
                    detectedSheet = detectedLabel,
                    extractedCells = mergedCells,
                    recognizedText = summary,
                    ocrTotals = mergedTotals,
                    lowConfidenceKeys = mergedLowConf.filter { it in mergedCells }.toSet()
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini Vision failed", e)
            Result.failure(IllegalStateException(friendlyError(e)))
        }
    }

    /** Natural-language Hindi/Hinglish/English extraction helper (kept for compatibility). */
    suspend fun extractFromText(
        rawText: String,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.FAST
    ): Result<RegisterExtractionOutput> = withContext(Dispatchers.IO) {
        val text = rawText.trim()
        val key = GeminiKeyStore.sanitizeKey(apiKey)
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
            val summary = "✨ Gemini AI ($modelUsed):\nDetected: $label\nInput: ${text.take(220)}"
            Result.success(
                RegisterExtractionOutput(
                    detectedSheet = label,
                    extractedCells = parsed.extractedCells,
                    recognizedText = summary,
                    ocrTotals = parsed.photoTotals,
                    lowConfidenceKeys = parsed.lowConfidenceKeys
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
        val modelsUsed: List<String>,
        val selfCorrected: Boolean = false
    )

    private fun extractSinglePhoto(
        bmp: Bitmap,
        key: String,
        thinkingMode: AiThinkingMode,
        targetSheet: MprSheet?,
        pageLabel: String,
        proxyUrl: String = ""
    ): Result<SinglePageResult> {
        var resized: Bitmap? = null
        return try {
            resized = resizeForGemini(bmp, 2048)
            val b64 = bitmapToBase64(resized, quality = 90)
            val inline = JSONObject()
                .put("mimeType", "image/jpeg")
                .put("data", b64)

            // Pass 1: Read complete photo (entries + printed/written totals + confidence)
            val pass1 = runVisionCall(
                inlineImage = inline,
                prompt = buildPhotoPrompt(pageLabel, targetSheet),
                key = key,
                thinkingLevel = thinkingMode.level,
                proxyUrl = proxyUrl
            )
            val parsed1 = finalizeParsed(parseGeminiJson(unwrapGeminiResponse(pass1.first)))
            val models = mutableListOf(pass1.second)

            // Verify every extracted row against the photo's OWN printed/written totals!
            val computed1 = MprCalculator.recalculate(parsed1.extractedCells)
            val mismatches1 = MprValidator.reconcileOcrTotals(computed1, parsed1.photoTotals).filter { !it.matches }

            if (mismatches1.isEmpty()) {
                return Result.success(SinglePageResult(parsed1, models, selfCorrected = false))
            }

            // Pass 2: Targeted self-correction when ANY total mismatches (keeps Pass 2 only if better!)
            Log.i(TAG, "$pageLabel has ${mismatches1.size} total mismatch(es) — running self-correction pass")
            return try {
                val feedback = mismatches1.take(8).joinToString("\n") { m ->
                    "- ${m.cellId} (${m.label}): photo total=${m.photoValue}, your entries summed to ${m.appValue} (diff=${MprCalculator.formatNum(m.diff)})"
                }
                val pass2Prompt = buildCorrectionPrompt(pageLabel, targetSheet, parsed1.extractedCells, feedback)
                val pass2 = runVisionCall(
                    inlineImage = inline,
                    prompt = pass2Prompt,
                    key = key,
                    thinkingLevel = "HIGH",
                    proxyUrl = proxyUrl
                )
                models.add(pass2.second)
                val parsed2 = finalizeParsed(parseGeminiJson(unwrapGeminiResponse(pass2.first)))
                val computed2 = MprCalculator.recalculate(parsed2.extractedCells)
                val effectiveTotals = if (parsed2.photoTotals.isNotEmpty()) parsed2.photoTotals else parsed1.photoTotals
                val mismatches2 = MprValidator.reconcileOcrTotals(computed2, effectiveTotals).filter { !it.matches }
                if (mismatches2.size < mismatches1.size && parsed2.extractedCells.isNotEmpty()) {
                    Result.success(
                        SinglePageResult(
                            parsed2.copy(photoTotals = effectiveTotals),
                            models.distinct(),
                            selfCorrected = true
                        )
                    )
                } else {
                    Result.success(SinglePageResult(parsed1, models.distinct(), selfCorrected = false))
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Self-correction pass failed, keeping Pass 1", e)
                Result.success(SinglePageResult(parsed1, models.distinct(), selfCorrected = false))
            }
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

    private fun runVisionCall(
        inlineImage: JSONObject,
        prompt: String,
        key: String,
        thinkingLevel: String,
        proxyUrl: String = ""
    ): Pair<String, String> {
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inlineData", inlineImage))
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
        val genConfig = JSONObject()
            .put("responseMimeType", "application/json")
            .put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingLevel))
        val body = JSONObject()
            .put("contents", contents)
            .put("generationConfig", genConfig)
        return postWithFallback(key, body.toString(), timeoutMs = 90000, proxyUrl = proxyUrl)
    }

    private fun postWithFallback(
        key: String,
        jsonBody: String,
        timeoutMs: Int,
        proxyUrl: String = ""
    ): Pair<String, String> {
        val now = System.currentTimeMillis()
        if (now < circuitOpenUntilMs) {
            val waitSec = ((circuitOpenUntilMs - now) + 999L) / 1000L
            throw IllegalStateException("AI server अस्थायी रूप से व्यस्त था — सुरक्षा मोड (${waitSec}s)। अभी Offline AI से काम होगा।")
        }
        val cleanProxy = GeminiKeyStore.sanitizeProxyUrl(proxyUrl)
        totalCalls++
        val startMs = System.currentTimeMillis()
        if (cleanProxy.isNotEmpty()) {
            return try {
                val url = "$cleanProxy/v1/ai/generate"
                val (text, modelHeader) = postJsonWithMeta(url, "", jsonBody, timeoutMs)
                val modelUsed = modelHeader.ifBlank { "server-proxy" }
                successCount++
                totalLatencyMs += (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                lastModelUsed = modelUsed
                consecutiveServerFailures = 0
                circuitOpenUntilMs = 0L
                text to modelUsed
            } catch (e: ApiHttpException) {
                failureCount++
                if (e.code >= 500) {
                    consecutiveServerFailures++
                    if (consecutiveServerFailures >= CIRCUIT_THRESHOLD) {
                        circuitOpenUntilMs = System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS
                    }
                }
                throw e
            } catch (e: Exception) {
                failureCount++
                throw e
            }
        }
        var lastError: Exception? = null
        for ((idx, model) in MODEL_CHAIN.withIndex()) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val text = postJson(url, key, jsonBody, timeoutMs)
                successCount++
                totalLatencyMs += (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                lastModelUsed = model
                consecutiveServerFailures = 0
                circuitOpenUntilMs = 0L
                return text to model
            } catch (e: ApiHttpException) {
                lastError = e
                // Invalid API key / forbidden -> don't trip circuit breaker or waste retries on other models
                if (e.code == 400 && e.body.contains("API_KEY_INVALID", ignoreCase = true)) {
                    failureCount++
                    throw e
                }
                if (e.code == 401 || e.code == 403) {
                    failureCount++
                    throw e
                }
                val retryable = e.code in setOf(404, 429, 500, 502, 503, 504)
                if (!retryable || idx == MODEL_CHAIN.lastIndex) {
                    failureCount++
                    if (e.code >= 500) {
                        consecutiveServerFailures++
                        if (consecutiveServerFailures >= CIRCUIT_THRESHOLD) {
                            circuitOpenUntilMs = System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS
                        }
                    }
                    throw e
                }
                // Exponential backoff between fallback attempts
                try {
                    Thread.sleep(600L * (idx + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
                Log.w(TAG, "Model $model failed with HTTP ${e.code}, falling back...")
            } catch (e: SocketTimeoutException) {
                lastError = e
                if (idx == MODEL_CHAIN.lastIndex) {
                    failureCount++
                    consecutiveServerFailures++
                    if (consecutiveServerFailures >= CIRCUIT_THRESHOLD) {
                        circuitOpenUntilMs = System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS
                    }
                    throw e
                }
                try {
                    Thread.sleep(500L * (idx + 1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
                Log.w(TAG, "Model $model timed out, falling back...")
            } catch (e: Exception) {
                lastError = e
                failureCount++
                throw e
            }
        }
        failureCount++
        throw lastError ?: IllegalStateException("Gemini API call failed.")
    }

    private class ApiHttpException(val code: Int, val body: String) :
        IllegalStateException("Gemini API error $code: ${body.take(400)}")

    private fun postJson(urlStr: String, key: String, json: String, readTimeoutMs: Int): String =
        postJsonWithMeta(urlStr, key, json, readTimeoutMs).first

    private fun postJsonWithMeta(
        urlStr: String,
        key: String,
        json: String,
        readTimeoutMs: Int
    ): Pair<String, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 25000
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (key.isNotBlank()) setRequestProperty("x-goog-api-key", key)
        }
        return try {
            conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                throw ApiHttpException(code, text)
            }
            val modelHeader = conn.getHeaderField("X-Model-Used").orEmpty()
            text to modelHeader
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(err: Throwable): String {
        val msg = err.message.orEmpty()
        return when {
            msg.contains("API_KEY_INVALID", ignoreCase = true) || msg.contains("401") ->
                "API Key galat hai — कृपया Settings (⚙) में Google AI Studio से सही Key डालकर Save करें।"
            msg.contains("403") ->
                "API Key को अनुमति नहीं मिली (403) — AI Studio में Key का status जाँचें।"
            msg.contains("429") ->
                "Server व्यस्त/rate limit (429) — आपकी saved Key सुरक्षित है, कुछ सेकंड बाद फिर दबाएं।"
            msg.contains("503") || msg.contains("UNAVAILABLE", ignoreCase = true) ->
                "AI server अभी व्यस्त है (503) — आपकी saved Key सुरक्षित है, दोबारा कोशिश करें।"
            err is SocketTimeoutException || msg.contains("timeout", ignoreCase = true) ->
                "इंटरनेट धीमा होने से timeout हुआ — आपकी saved Key सुरक्षित है, दोबारा कोशिश करें।"
            msg.contains("Unable to resolve host", ignoreCase = true) ->
                "इंटरनेट कनेक्शन नहीं मिला — आपकी saved Key सुरक्षित है।"
            msg.isNotBlank() -> msg
            else -> "AI त्रुटि आई — आपकी saved Key सुरक्षित है, दोबारा कोशिश करें।"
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
        val sheetsPresent = finalCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        val monthNorm = normalizeMonthName(parsed.month)
        if (monthNorm.isNotEmpty()) {
            if (sheetsPresent.isNotEmpty()) {
                sheetsPresent.forEach { sheet ->
                    val monthId = when (sheet) {
                        MprSheet.TREATMENT -> "s1_month"
                        MprSheet.SEX_SORTED -> "s2_month"
                        MprSheet.CONVENTIONAL -> "s3_month"
                        MprSheet.VACCINATION -> "s4_month"
                        MprSheet.AMOUNT_DEPOSIT -> "s5_month"
                        MprSheet.ATTENDANCE -> "s6_month"
                    }
                    finalCells.putIfAbsent(monthId, monthNorm)
                }
            } else {
                val monthId = when (parsed.detectedSheet) {
                    "Sex Sorted" -> "s2_month"
                    "Conventional" -> "s3_month"
                    "Vaccination" -> "s4_month"
                    "Fee Deposit" -> "s5_month"
                    "Attendance" -> "s6_month"
                    else -> "s1_month"
                }
                finalCells.putIfAbsent(monthId, monthNorm)
            }
        }
        val dateNorm = normalizeDateValue(parsed.date)
        if (dateNorm.isNotEmpty()) {
            if (sheetsPresent.contains(MprSheet.AMOUNT_DEPOSIT) || parsed.detectedSheet == "Fee Deposit") {
                finalCells.putIfAbsent("s5_date", dateNorm)
            } else {
                finalCells.putIfAbsent("s1_date", dateNorm)
            }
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
        // Handle date ranges like "16/10/26 to 15/11/26" by picking the end (last) date.
        val dmyMatches = Regex("""(\d{1,2})[/\\\-.](\d{1,2})[/\\\-.](\d{2,4})""").findAll(ascii).toList()
        if (dmyMatches.isNotEmpty()) {
            val m = dmyMatches.last()
            val d = m.groupValues[1].toIntOrNull() ?: return ""
            val mo = m.groupValues[2].toIntOrNull() ?: return ""
            val rawY = m.groupValues[3].toIntOrNull() ?: return ""
            val y = when {
                rawY in 1950..2100 -> rawY
                rawY in 0..50 -> 2000 + rawY
                rawY in 51..99 -> 1900 + rawY
                else -> return ""
            }
            if (d in 1..31 && mo in 1..12) {
                return "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y"
            }
        }
        val isoMatches = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""").findAll(ascii).toList()
        if (isoMatches.isNotEmpty()) {
            val iso = isoMatches.last()
            val y = iso.groupValues[1].toIntOrNull() ?: return ""
            val mo = iso.groupValues[2].toIntOrNull() ?: return ""
            val d = iso.groupValues[3].toIntOrNull() ?: return ""
            if (d in 1..31 && mo in 1..12 && y in 1950..2100) {
                return "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y"
            }
        }
        return ""
    }

    /** Robust parser supporting entries[], totals[]/{}, confidence flags, cells{}, extractedCells{}, values{}, fields{}, and flat s1_..s4_ keys. */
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
        val photoTotals = LinkedHashMap<String, String>()
        val lowConfidenceKeys = LinkedHashSet<String>()

        fun add(keyRaw: String, valueRaw: String, isLowConf: Boolean = false) {
            val id = keyRaw.trim()
            if (!MprFieldLabels.isValidEditableCellId(id)) return
            val cleaned = valueRaw.trim()
            if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true) || cleaned == "-" || cleaned == "—") return
            var accepted = false
            when {
                MprFieldLabels.isMonthField(id) -> {
                    val m = normalizeMonthName(cleaned)
                    if (m.isNotEmpty()) {
                        cells[id] = m
                        accepted = true
                    }
                }
                MprFieldLabels.isDateField(id) -> {
                    val d = normalizeDateValue(cleaned)
                    if (d.isNotEmpty()) {
                        cells[id] = d
                        accepted = true
                    }
                }
                MprFieldLabels.isTextField(id) -> {
                    cells[id] = MprCalculator.normalizeDigits(cleaned).take(120)
                    accepted = true
                }
                else -> {
                    val num = normalizeNumber(cleaned)
                    if (num.isNotEmpty()) {
                        cells[id] = num
                        accepted = true
                    }
                }
            }
            if (accepted && isLowConf) lowConfidenceKeys.add(id)
        }

        fun addTotal(keyRaw: String, valueRaw: String) {
            val id = keyRaw.trim()
            if (!Regex("^s[1-6]_[a-z0-9_]+$").matches(id)) return
            if (!MprCalculator.isReadOnlyId(id)) return
            val cleaned = valueRaw.trim()
            if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true) || cleaned == "-" || cleaned == "—") return
            val num = normalizeNumber(cleaned)
            if (num.isNotEmpty()) photoTotals[id] = num
        }

        if (root.has("entries") && root.get("entries") is JSONArray) {
            val arr = root.getJSONArray("entries")
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optString("field", item.optString("id", item.optString("cell", "")))
                val value = if (item.has("value") && !item.isNull("value")) item.optString("value", "")
                else if (item.has("val") && !item.isNull("val")) item.optString("val", "")
                else ""
                val isLow = if (item.has("confidence") && !item.isNull("confidence")) {
                    val rawConf = item.opt("confidence")
                    when (rawConf) {
                        is Number -> rawConf.toDouble() < 0.65
                        is String -> {
                            val cs = rawConf.trim().lowercase()
                            cs == "low" || cs == "unsure" || (cs.toDoubleOrNull()?.let { it < 0.65 } ?: false)
                        }
                        else -> false
                    }
                } else false
                if (id.isNotEmpty()) add(id, value, isLow)
            }
        }
        if (root.has("totals")) {
            when (val t = root.get("totals")) {
                is JSONArray -> {
                    for (i in 0 until t.length()) {
                        val item = t.optJSONObject(i) ?: continue
                        val id = item.optString("field", item.optString("id", item.optString("cell", "")))
                        val value = if (item.has("value") && !item.isNull("value")) item.optString("value", "")
                        else if (item.has("val") && !item.isNull("val")) item.optString("val", "")
                        else ""
                        if (id.isNotEmpty()) addTotal(id, value)
                    }
                }
                is JSONObject -> {
                    val tKeys = t.keys()
                    while (tKeys.hasNext()) {
                        val k = tKeys.next()
                        if (!t.isNull(k)) addTotal(k, t.optString(k, ""))
                    }
                }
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
            if (k.startsWith("s1_") || k.startsWith("s2_") || k.startsWith("s3_") ||
                k.startsWith("s4_") || k.startsWith("s5_") || k.startsWith("s6_")
            ) {
                if (!root.isNull(k) && !cells.containsKey(k)) add(k, root.optString(k, ""))
            }
        }

        val detectedSheet = when {
            sheet.startsWith("s5", true) || sheet.contains("deposit", true) || sheet.contains("fee", true) || sheet.contains("शुल्क", true) -> "Fee Deposit"
            sheet.startsWith("s6", true) || sheet.contains("attend", true) || sheet.contains("उपस्थिति", true) -> "Attendance"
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
                    MprSheet.AMOUNT_DEPOSIT -> "Fee Deposit"
                    MprSheet.ATTENDANCE -> "Attendance"
                    else -> "Treatment"
                }
            }
        }
        return GeminiParsed(
            detectedSheet = detectedSheet,
            extractedCells = cells,
            month = month,
            date = date,
            photoTotals = photoTotals,
            lowConfidenceKeys = lowConfidenceKeys
        )
    }

    internal data class GeminiParsed(
        val detectedSheet: String,
        val extractedCells: Map<String, String>,
        val month: String = "",
        val date: String = "",
        val photoTotals: Map<String, String> = emptyMap(),
        val lowConfidenceKeys: Set<String> = emptySet()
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

        === SHEET 5: AMOUNT DEPOSIT / AI & PARISEVA FEE (prefix s5_) ===
        Title cue: "कृत्रिम गर्भाधान एवं परिसेवा शुल्क" / "MPR Parameter Name" / "15-Artificial Insemination" / "16-Artificial Insemination" / "40-Artificial Insemination Fee".
        Meta: s5_office (कार्यालय), s5_kramank (क्रमांक), s5_date (दिनांक dd/MM/yyyy), s5_month (माह).
        Section 15-Artificial Insemination (Conventional Semen) prefix s5_c_:
          c1=Gir, c2=Rathi, c3=Tharparkar, c4=Sahiwal, c5=Kankrej, c6=Other(Cattle),
          c7=Cross-bred (HF 50%), c8=Cross-bred (JR 50%), c9=HF(100%), c10=JR(100%),
          c12=Murrah, c13=Surti, c14=OTHER(Buffalo). [SKIP s5_c_tot].
        Section 16-Artificial Insemination (Sex Sorted Semen) prefix s5_s_:
          c1=Gir, c2=Rathi, c3=Tharparkar, c4=Sahiwal, c5=Kankrej, c6=Other(Cattle),
          c7=Cross-bred (HF 50%), c8=Cross-bred (JR 50%), c9=HF(100%), c10=JR(100%),
          c12=Murrah, c13=Surti, c14=OTHER(Buffalo). [SKIP s5_s_tot].
        Section 40-Artificial Insemination Fee:
          s5_fee_conv_ai=Conventional AI Fee@Rs50/Straw(RS.), s5_fee_conv_ds=Conv Doorstep Fee@Rs10(RS.),
          s5_fee_ss_ai=Sex Sorted AI Fee@Rs70/Straw(RS.), s5_fee_ss_ds=Sex Sorted Doorstep Fee@Rs10(RS.),
          [SKIP s5_fee_total=TOTAL Rs/-].

        === SHEET 6: STAFF ATTENDANCE 16 TO 15 (prefix s6_) ===
        Title cue: "राजस्थान सरकार" / "उपस्थिति प्रतिवेदन माह" / "कार्मिक का नाम" / "आकस्मिक अवकाश" / cols 16..31 1..15.
        Meta: s6_office (कार्यालय), s6_month (माह).
        Up to 8 staff rows (r1..r8):
          s6_r{r}_name=कार्मिक का नाम (text), s6_r{r}_post=पद (text),
          Daily marks (cols 16..31 and 1..15): s6_r{r}_d{16..31,1..15} (e.g. "P", "CL", "WO", "GH", "PL", "ML", "CCL"),
          Casual Leave (आकस्मिक अवकाश): s6_r{r}_cl_m=माह में, s6_r{r}_cl_lm=गत माह तक, [SKIP _cl_tot=कुल, _cl_bal=शेष],
          Other leaves: s6_r{r}_l_gh=राजकीय आवकाश, s6_r{r}_l_pl=PL, s6_r{r}_l_med=मेडिकल, s6_r{r}_l_ccl=CCL, s6_r{r}_l_wo=साप्ताहिक अवकाश.
    """.trimIndent()

    private fun buildPhotoPrompt(pageLabel: String, targetSheet: MprSheet? = null): String {
        val targetHint = if (targetSheet != null) {
            val code = when (targetSheet) {
                MprSheet.TREATMENT -> "s1 (Treatment)"
                MprSheet.SEX_SORTED -> "s2 (Sex Sorted Semen)"
                MprSheet.CONVENTIONAL -> "s3 (Conventional Semen)"
                MprSheet.VACCINATION -> "s4 (Vaccination)"
                MprSheet.AMOUNT_DEPOSIT -> "s5 (AI Fee Deposit)"
                MprSheet.ATTENDANCE -> "s6 (Staff Attendance 16-15)"
            }
            "USER SELECTED TARGET SHEET: $code. Map cropped/headerless rows to $code unless the photo explicitly shows a DIFFERENT titled sheet or multiple sections."
        } else {
            "AUTO-DETECT MODE: Identify the exact sheet(s) present (s1 Treatment, s2 Sex Sorted, s3 Conventional, s4 Vaccination, s5 Amount Deposit, s6 Attendance). If a page or open spread has multiple sections, map EACH section to its own sheet prefix!"
        }
        return """
            You are an expert data-entry reader for official Rajasthan Animal Husbandry Department Veterinary MPR (2025-26) forms AND handwritten monthly diary/notebook pages.
            $targetHint
            Carefully read EVERY visible handwritten or printed data value in $pageLabel.
            Convert Devanagari digits (०-९) to English digits (0-9). Evaluate inline sums like "13+6=19" or "10+2=12" to their exact total (19, 12).
            Never hallucinate or guess: if a cell is blank, dashed ("-"), or unreadable, omit it.
            If a handwritten digit is smudged/ambiguous/hard to read, still output your best reading WITH "confidence":"low". Otherwise omit confidence or set "high".
            Ignore printed header numbers, SNOs, column index numbers (1..32 or 16..15), formula notes, and financial year "2025-26".
            REAL-WORLD DIARY & PROFORMA RULES (CRITICAL):
            - Date ranges like "16/10/26 to 15/11/26" or "16/9/26 - 15/10/26" use 2-digit years (26 -> 2026); return end date (dd/MM/yyyy) and end month ("November" / "October").
            - Official gov form typos: "Pogress" (Progress), "Indegineous" (Indigenous), "Jersy" (Jersey), "Instiutions" (Institutions), "RKVY Genral", "RKVY Gushala", "Jdah sgnr" (Sex Sorted @Rs 70), "NO. O AI", "माह में".
            - Handwritten notebook pages may contain MULTIPLE sections on one page (e.g. AI on top + Treatment below) OR two open pages side-by-side (Left = Vaccination, Right = AI). Map EACH section to its exact sheet prefix (s1_, s2_, s3_, s4_, s5_, or s6_).
            - Under Vaccination, ignore vial counts like "6V" / "10V" — ONLY record animal counts (Cow/Cattle -> HS Cattle c2, Buff -> HS Buff c3, etc.).
            - Owner / Farmer categories: "OBC" or "GEN" or "General" map to OTH (Sheet 1 c17/c21, Sheet 4 c26/c30) or General (Sheet 2/3 ben_0_c2 / ben_1_c2). "(m)" means Male.
            - "Online = 13" / "BP" under an AI section maps to Bharat Pashudhan Uploaded (bp2), and total AI count maps to bp1 and f1_dm.
            - Sheet 1 Section 2 (Camps): r1..r5 are ONLY the camp rows. Do NOT put the bottom grand TOTAL row (Institutions + Camps) into r5 or s1_t2_tot_*.
            - Sheet 4 rows: s4_tot_lm is "Total Upto Last Month" (editable). s4_tot_dm and s4_tot_tm are auto-totals. Grey shaded "Amount deposite" rows are NOT stock rows; Stock starts at "Balance as on 1st April / Previous month" (s4_st0..s4_st4 editable, s4_st5 auto net balance).
            - Put ONLY editable data cells in "entries". NEVER put [SKIP] auto-calculated totals in "entries".
            - Put EVERY visible printed or handwritten TOTAL cell (auto-calculated totals marked [SKIP], e.g. s1_t1_c7, s1_t1_c12, s1_t1_c14, s1_t1_c18, s1_t1_c22, s1_t1_c23, s2_r0_c11, s2_r0_c14, s2_r0_c15, s2_r0_c17, s2_r11_c15, s4_r1_c23, s4_r1_c32, s4_tot_dm_c23, s4_tot_tm_c23, s4_st5_c2, s5_fee_total, s6_r1_cl_tot) into the SEPARATE "totals" array so the app can verify your math automatically!

            ${schemaReference()}

            OUTPUT FORMAT: Reply with ONLY valid JSON (no markdown fences, no commentary):
            {"sheets":["s1"],"month":"November","date":"15/11/2026","entries":[{"field":"s1_t1_c0","value":"25"},{"field":"s1_t1_c1","value":"4","confidence":"low"}],"totals":[{"field":"s1_t1_c7","value":"29"}]}
            Use sheet codes "s1" (Treatment), "s2" (Sex Sorted), "s3" (Conventional), "s4" (Vaccination), "s5" (Amount Deposit Fee), "s6" (Staff Attendance).
        """.trimIndent()
    }

    private fun buildCorrectionPrompt(
        pageLabel: String,
        targetSheet: MprSheet?,
        prevCells: Map<String, String>,
        mismatchFeedback: String
    ): String {
        val targetHint = targetSheet?.let { "Target sheet hint: ${it.shortTitle}." } ?: ""
        val prevJson = JSONObject().apply {
            prevCells.forEach { (k, v) -> put(k, v) }
        }.toString()
        return """
            You previously extracted data from $pageLabel, but deterministic math verification found TOTAL MISMATCHES against the totals written on the photo itself!
            $targetHint
            MISMATCHES FOUND:
            $mismatchFeedback

            PREVIOUS EXTRACTED CELLS:
            $prevJson

            Re-examine the image VERY CAREFULLY row by row and column by column (especially neighboring columns, skipped zeros, smudged digits like 3/8, 5/6, 1/7, 0/6, or inline sums like "13+6").
            Fix ONLY what disagrees with the image so every row matches the photo's real printed/handwritten total. NEVER fabricate numbers to force a total — read the real pixels again accurately.
            Keep "entries" strictly editable cells and put the photo's visible totals in "totals".

            ${schemaReference()}

            OUTPUT FORMAT: Reply with ONLY valid JSON (no markdown fences, no commentary):
            {"sheets":["s1"],"month":"","date":"","entries":[{"field":"s1_t1_c0","value":"25"}],"totals":[{"field":"s1_t1_c7","value":"25"}]}
        """.trimIndent()
    }

    private fun buildTextPrompt(userText: String): String = """
        You are an expert Veterinary MPR (2025-26) assistant for Rajasthan Animal Husbandry Department.
        Parse the following Hindi / Hinglish / English note or voice transcript into exact MPR cell IDs across ALL 6 proformas.
        Convert Hindi number words (e.g., पच्चीस -> 25, सौ -> 100) and Devanagari digits (०-९) to English digits.
        Route each item to the exact matching proforma (s1_, s2_, s3_, s4_, s5_, s6_). Multi-sheet notes MUST populate all relevant sheets!
        Never invent data not mentioned by the user. NEVER return [SKIP] auto-total cells.

        ${schemaReference()}

        USER INPUT:
        $userText

        OUTPUT FORMAT: Reply with ONLY valid JSON (no markdown fences, no commentary):
        {"sheets":["s1","s4"],"month":"","date":"","entries":[{"field":"s1_t1_c0","value":"25"},{"field":"s4_r1_c2","value":"120"}]}
    """.trimIndent()

    /**
     * Maps live webpage form fields (labels/names/placeholders/options) to the user's
     * MPR data using Gemini (with circuit breaker & backoff). Never receives passwords,
     * OTPs, or CAPTCHA fields — those are filtered out before calling this method.
     */
    suspend fun mapPortalFields(
        fields: List<PortalWebField>,
        computedCells: Map<String, String>,
        targetSheet: MprSheet?,
        apiKey: String,
        proxyUrl: String = ""
    ): Result<List<PortalFillEntry>> = withContext(Dispatchers.IO) {
        val cleanProxy = GeminiKeyStore.sanitizeProxyUrl(proxyUrl)
        val key = GeminiKeyStore.sanitizeKey(apiKey)
        if (cleanProxy.isEmpty() && key.isEmpty()) return@withContext Result.failure(IllegalStateException("No API key or Server Proxy"))
        val safeFields = fields.filter { PortalFieldMapper.isSafeField(it) }.take(80)
        if (safeFields.isEmpty()) return@withContext Result.success(emptyList())

        val dataSnapshot = JSONObject()
        computedCells.entries
            .filter { it.value.isNotBlank() && (it.key.startsWith("meta_") || MprFieldLabels.sheetFor(it.key) != null) }
            .filter { targetSheet == null || it.key.startsWith("meta_") || MprFieldLabels.sheetFor(it.key) == targetSheet }
            .take(160)
            .forEach { (id, v) ->
                val label = if (id.startsWith("meta_")) id else MprFieldLabels.labelFor(id)
                dataSnapshot.put(id, JSONObject().put("label", label).put("value", v))
            }
        if (dataSnapshot.length() == 0) return@withContext Result.success(emptyList())

        val fieldsJson = JSONArray()
        val bySelector = safeFields.associateBy { it.selector }
        safeFields.forEach { f ->
            fieldsJson.put(
                JSONObject()
                    .put("selector", f.selector)
                    .put("tag", f.tag)
                    .put("type", f.type)
                    .put("label", f.label.ifBlank { f.placeholder.ifBlank { f.name.ifBlank { f.id } } })
                    .put("name", f.name)
                    .put("options", JSONArray(f.options.take(20)))
            )
        }

        val prompt = """
            You are mapping Veterinary MPR (2025-26) data into an online government portal web form.
            Match ONLY fields where you are genuinely confident the portal box corresponds to an MPR value!
            Never invent values, never fill unrelated boxes, and for <select> dropdowns pick an exact matching option string from "options".

            MPR DATA (cellId -> {label, value}):
            $dataSnapshot

            PORTAL FORM FIELDS:
            $fieldsJson

            OUTPUT FORMAT: Reply with ONLY valid JSON:
            {"mappings":[{"selector":"#id","mprId":"s1_t1_c0","value":"25"}]}
        """.trimIndent()

        try {
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
            val genConfig = JSONObject()
                .put("responseMimeType", "application/json")
                .put("thinkingConfig", JSONObject().put("thinkingLevel", "LOW"))
            val body = JSONObject().put("contents", contents).put("generationConfig", genConfig)
            val (rawResp, modelUsed) = postWithFallback(key, body.toString(), timeoutMs = 45000, proxyUrl = cleanProxy)
            val inner = stripFences(unwrapGeminiResponse(rawResp))
            val arr = JSONObject(inner).optJSONArray("mappings") ?: JSONArray()
            val out = mutableListOf<PortalFillEntry>()
            val seen = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sel = o.optString("selector", "").trim()
                val mprId = o.optString("mprId", "").trim()
                val valStr = o.optString("value", "").trim()
                val wf = bySelector[sel] ?: continue
                if (sel in seen || valStr.isEmpty()) continue
                if (computedCells[mprId].isNullOrBlank()) continue
                seen.add(sel)
                out.add(
                    PortalFillEntry(
                        selector = sel,
                        webLabel = wf.label.ifBlank { wf.placeholder.ifBlank { wf.name.ifBlank { wf.id } } },
                        mprCellId = mprId,
                        mprLabel = if (mprId.startsWith("meta_")) mprId else MprFieldLabels.labelFor(mprId),
                        value = valStr,
                        source = "Gemini ($modelUsed)"
                    )
                )
            }
            Result.success(out)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
