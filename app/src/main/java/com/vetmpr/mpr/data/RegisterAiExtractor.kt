package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume

data class RegisterExtractionOutput(
    val detectedSheet: String,
    val extractedCells: Map<String, String>,
    val recognizedText: String = "",
    val rawElements: List<Token> = emptyList(),
    val ocrTotals: Map<String, String> = emptyMap(),
    val lowConfidenceKeys: Set<String> = emptySet()
)

/** One OCR token with layout position and ML Kit confidence score. */
data class Token(
    val text: String,
    val centerX: Int,
    val centerY: Int,
    val width: Int,
    val height: Int,
    val confidence: Float = 1f
)

private data class OcrPassResult(
    val tokens: List<Token>,
    val lineAngles: List<Float>,
    val fullText: String
)

/**
 * Dual-engine scanner (v1.6 — Zero-API Offline Perfection):
 * 1) Offline-first (NO API KEY NEEDED):
 *    - Adaptive shadow removal (local background illumination normalization)
 *    - Auto-deskew using ML Kit horizontal text line angles
 *    - True dual-script ML Kit OCR (Devanagari + Latin) with confidence scores
 *    - OfflineTableParser: 2D proforma grids (skipping column-index row 1..32,
 *      matching official gov typos) AND handwritten open-notebook diary pages
 *      (OBC/SC/ST Owner trees, 13+6=19 sums, 6V vial guard, 2-digit date ranges, Online/BP)
 *    - Photo-vs-App Total Reconciliation anchors (ocrTotals)
 * 2) Optional Cloud AI (when user saves a Gemini API key):
 *    - Gemini 3.8 Flash Vision/Text with fallback to 3.6 Flash / 3.5 Flash-Lite
 */
class RegisterAiExtractor {

    suspend fun extractFromPhotos(
        photos: List<Bitmap>,
        targetSheet: MprSheet? = null,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> {
        if (photos.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein."))
        }
        return try {
            val result = withTimeout(180_000L) {
                val mergedCells = LinkedHashMap<String, String>()
                val mergedTotals = LinkedHashMap<String, String>()
                val mergedLowConf = LinkedHashSet<String>()
                val detectedSheets = LinkedHashSet<MprSheet>()
                val summaryBuilder = StringBuilder()
                val sampleTokens = mutableListOf<Token>()

                for ((photoIndex, bmp) in photos.withIndex()) {
                    onProgress?.invoke(photoIndex + 1, photos.size)

                    // Pass 1: Adaptive shadow removal + unsharp mask
                    val enhanced = OfflineImagePreprocessor.enhanceForTableOcr(bmp, maxDim = 2048)
                    var workingBmp = enhanced
                    var ownsWorking = enhanced !== bmp
                    var pass = runOcrDual(workingBmp)

                    // Pass 2: Auto-deskew if tilted (0.8°..35°) and re-run OCR for razor-straight table rows!
                    val deskewed = OfflineImagePreprocessor.deskewIfNeeded(workingBmp, pass.lineAngles)
                    if (deskewed !== workingBmp) {
                        if (ownsWorking && !workingBmp.isRecycled) {
                            try { workingBmp.recycle() } catch (_: Exception) {}
                        }
                        workingBmp = deskewed
                        ownsWorking = deskewed !== bmp
                        pass = runOcrDual(workingBmp)
                    }

                    // Also run quick pass on original bitmap if enhanced returned very few tokens
                    val finalPass = if (pass.tokens.size < 8) {
                        val plainPass = runOcrDual(bmp)
                        if (plainPass.tokens.size > pass.tokens.size) plainPass else pass
                    } else pass

                    if (ownsWorking && !workingBmp.isRecycled) {
                        try { workingBmp.recycle() } catch (_: Exception) {}
                    }

                    val parsed = OfflineTableParser.parse(
                        tokens = finalPass.tokens,
                        rawFullText = finalPass.fullText,
                        targetSheet = targetSheet
                    )
                    // Fix: Run RoughDataParser whenever ZERO data cells were extracted (even if date/month meta was found!)
                    val parsedDataCount = parsed.cells.keys.count {
                        !MprFieldLabels.isMonthField(it) && !MprFieldLabels.isDateField(it)
                    }
                    var fallbackNote = ""
                    val effectiveCells = if (parsedDataCount == 0 && finalPass.fullText.isNotBlank()) {
                        val mergedFallback = LinkedHashMap<String, String>(parsed.cells)
                        val rough = com.vetmpr.mpr.domain.RoughDataParser.parse(finalPass.fullText).cells
                        rough.forEach { (k, v) -> mergedFallback.putIfAbsent(k, v) }
                        val afterRoughCount = mergedFallback.keys.count {
                            !MprFieldLabels.isMonthField(it) && !MprFieldLabels.isDateField(it)
                        }
                        if (afterRoughCount > 0) {
                            fallbackNote = "RoughDataParser matched $afterRoughCount fields"
                        } else {
                            val kw = parseInlineKeywords(finalPass.fullText, targetSheet).extractedCells
                            kw.forEach { (k, v) -> mergedFallback.putIfAbsent(k, v) }
                            val afterKwCount = mergedFallback.keys.count {
                                !MprFieldLabels.isMonthField(it) && !MprFieldLabels.isDateField(it)
                            }
                            if (afterKwCount > 0) fallbackNote = "Keyword fallback matched $afterKwCount fields"
                        }
                        mergedFallback
                    } else {
                        parsed.cells
                    }

                    if (photoIndex > 0) summaryBuilder.append("\n---\n")
                    summaryBuilder.append("Photo ").append(photoIndex + 1).append(": ")
                        .append(
                            if (fallbackNote.isNotEmpty()) {
                                "$fallbackNote\n${parsed.debugSummary}"
                            } else {
                                parsed.debugSummary
                            }
                        )

                    effectiveCells.forEach { (k, v) ->
                        if (MprFieldLabels.isValidEditableCellId(k)) {
                            mergedCells[k] = v
                            MprFieldLabels.sheetFor(k)?.let { detectedSheets.add(it) }
                        }
                    }
                    parsed.ocrTotals.forEach { (k, v) -> mergedTotals[k] = v }
                    mergedLowConf.addAll(parsed.lowConfidenceKeys)
                    if (photoIndex == 0) sampleTokens.addAll(finalPass.tokens)
                }

                val sheetLabel = formatDetectedSheets(detectedSheets, mergedCells, targetSheet)
                RegisterExtractionOutput(
                    detectedSheet = sheetLabel,
                    extractedCells = mergedCells,
                    recognizedText = summaryBuilder.toString().trim(),
                    rawElements = sampleTokens,
                    ocrTotals = mergedTotals,
                    lowConfidenceKeys = mergedLowConf
                )
            }
            Result.success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (_: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Photo padhne mein samay laga — saaf photo ke saath phir try karein."))
        } catch (e: Exception) {
            Log.e(TAG, "On-device OCR failed", e)
            Result.failure(IllegalStateException("Photo padhi nahi ja payi: ${e.message ?: "OCR error"}. Saaf, seedhi photo phir try karein."))
        }
    }

    /**
     * Smart photo extraction:
     * 1) Server AI Proxy (zero API key needed on user's phone!)
     * 2) Device-saved encrypted Gemini API key
     * 3) Zero-API Offline 2D Table + Diary + RoughDataParser engine
     */
    suspend fun extractFromPhotosSmart(
        photos: List<Bitmap>,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
        targetSheet: MprSheet? = null,
        proxyUrl: String = "",
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> {
        val cleanProxy = GeminiKeyStore.sanitizeProxyUrl(proxyUrl)
        val key = GeminiKeyStore.sanitizeKey(apiKey)
        if (cleanProxy.isEmpty() && key.isEmpty()) return extractFromPhotos(photos, targetSheet, onProgress)
        val gemini = GeminiPhotoReader.extract(photos, key, thinkingMode, targetSheet, cleanProxy, onProgress)
        if (gemini.isSuccess) return gemini
        val geminiError = gemini.exceptionOrNull()?.message ?: "AI error"
        val mlkit = extractFromPhotos(photos, targetSheet, onProgress)
        return if (mlkit.isSuccess) {
            val base = mlkit.getOrNull()!!
            val note = "⚠ Cloud/Server AI नहीं चला ($geminiError)\nफ़िलहाल Offline Table AI से पढ़ा गया है, Review में जाँच लें।\n\n" + base.recognizedText
            Result.success(base.copy(recognizedText = note))
        } else {
            Result.failure(IllegalStateException(geminiError))
        }
    }

    suspend fun extractFromTextSmart(
        rawText: String,
        apiKey: String,
        targetSheet: MprSheet? = null
    ): Result<RegisterExtractionOutput> {
        val text = rawText.trim()
        if (text.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle kuch likhein, paste karein ya mic se bolkar text banayein."))
        }
        val key = GeminiKeyStore.sanitizeKey(apiKey)
        if (key.isNotEmpty()) {
            val aiResult = GeminiPhotoReader.extractFromText(text, key, AiThinkingMode.FAST)
            if (aiResult.isSuccess) return aiResult
            val errMsg = aiResult.exceptionOrNull()?.message.orEmpty()
            val local = parseMultiSegmentText(text, targetSheet)
            val note = "⚠ Cloud AI नहीं चला ($errMsg)\nआपकी saved Key सुरक्षित है — Offline parser से पढ़ा गया:\n$text"
            return Result.success(local.copy(recognizedText = note))
        }
        return Result.success(parseMultiSegmentText(text, targetSheet).copy(recognizedText = text))
    }

    suspend fun extractFromVoice(
        transcript: String,
        targetSheet: MprSheet? = null
    ): Result<RegisterExtractionOutput> {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle mic dabakar kuch bole — jaise \"Treatment mein 25 gay, 4 bhains\"."))
        }
        return Result.success(parseMultiSegmentText(spoken, targetSheet).copy(recognizedText = spoken))
    }

    private fun parseMultiSegmentText(rawText: String, targetSheet: MprSheet? = null): RegisterExtractionOutput {
        val segments = rawText.split(Regex("""[;\n]+""")).map { it.trim() }.filter { it.isNotEmpty() }
        val merged = LinkedHashMap<String, String>()
        val sheets = LinkedHashSet<MprSheet>()
        val totals = LinkedHashMap<String, String>()
        var lastSheet: MprSheet? = targetSheet

        for (seg in segments) {
            val low = MprCalculator.normalizeDigits(seg).lowercase()
            val detected = OfflineTableParser.detectSheetFromText(low) ?: lastSheet
            if (detected != null) lastSheet = detected
            val fakeTokens = seg.split(Regex("""\s+""")).mapIndexed { idx, w ->
                Token(w, idx * 40, 20, 32, 18)
            }
            val parsed = OfflineTableParser.parse(fakeTokens, seg, detected)
            parsed.cells.forEach { (k, v) ->
                if (MprFieldLabels.isValidEditableCellId(k)) {
                    merged[k] = v
                    MprFieldLabels.sheetFor(k)?.let { sheets.add(it) }
                }
            }
            parsed.ocrTotals.forEach { (k, v) -> totals[k] = v }
        }
        // Fallback to keyword matcher if diary parser didn't capture inline prose ("Gir mein 25, HS 360")
        if (merged.isEmpty()) {
            val kw = parseInlineKeywords(rawText, targetSheet)
            kw.extractedCells.forEach { (k, v) ->
                merged[k] = v
                MprFieldLabels.sheetFor(k)?.let { sheets.add(it) }
            }
        }
        return RegisterExtractionOutput(
            detectedSheet = formatDetectedSheets(sheets, merged, targetSheet),
            extractedCells = merged,
            recognizedText = rawText,
            ocrTotals = totals
        )
    }

    /** Inline prose fallback for voice/text like "Gir mein 25, HS 360, Treat 25 gay 4 bhains". */
    private fun parseInlineKeywords(rawText: String, targetSheet: MprSheet?): RegisterExtractionOutput {
        val text = MprCalculator.normalizeDigits(rawText).lowercase().replace(Regex("""\s+"""), " ")
        val cells = LinkedHashMap<String, String>()
        val (_, foundMonth) = OfflineTableParser.extractDateAndMonth(rawText)
        val (foundDate, _) = OfflineTableParser.extractDateAndMonth(rawText)
        val sheet = targetSheet ?: OfflineTableParser.detectSheetFromText(text)

        fun numNear(keys: List<String>): String? {
            val numRx = Regex("""(\d+(?:\s*\+\s*\d+)?(?:\.\d+)?)""")
            for (k in keys) {
                val idx = text.indexOf(k)
                if (idx < 0) continue
                if (k.length <= 3 && k.all { it in 'a'..'z' }) {
                    val b = if (idx > 0) text[idx - 1] else ' '
                    val a = if (idx + k.length < text.length) text[idx + k.length] else ' '
                    if (b.isLetterOrDigit() || a.isLetterOrDigit()) continue
                }
                val ws = maxOf(0, idx - 22)
                val we = minOf(text.length, idx + k.length + 22)
                val window = text.substring(ws, we)
                val m = numRx.findAll(window).minByOrNull { kotlin.math.abs(it.range.first - (idx - ws)) }
                if (m != null) {
                    val d = MprCalculator.parseNumber(m.value)
                    if (d in 1950.0..2100.0 && m.value.length == 4) continue
                    return MprCalculator.formatNum(d)
                }
            }
            return null
        }

        // Treatment
        if (sheet == null || sheet == MprSheet.TREATMENT) {
            listOf(
                listOf("cattle", "cow", "गाय") to "s1_t1_c0",
                listOf("buffalo", "buff", "भैंस") to "s1_t1_c1",
                listOf("sheep", "भेड़") to "s1_t1_c2",
                listOf("goat", "बकरी") to "s1_t1_c3",
                listOf("equine", "horse", "घोड़ा") to "s1_t1_c4",
                listOf("camel", "ऊँट", "ऊंट") to "s1_t1_c5",
                listOf("dosing", "डोजिंग") to "s1_t1_c8",
                listOf("dusting", "डस्टिंग") to "s1_t1_c10"
            ).forEach { (k, id) -> numNear(k)?.let { cells[id] = it } }
        }
        // Breeding
        if (sheet == null || sheet == MprSheet.SEX_SORTED || sheet == MprSheet.CONVENTIONAL) {
            val p = if (sheet == MprSheet.SEX_SORTED) "s2" else "s3"
            listOf(
                listOf("gir", "गिर") to "${p}_r0_c1",
                listOf("rathi", "राठी") to "${p}_r0_c2",
                listOf("tharparkar", "थारपारकर") to "${p}_r0_c3",
                listOf("sahiwal", "साहीवाल") to "${p}_r0_c4",
                listOf("kankrej", "कांक्रेज") to "${p}_r0_c5",
                listOf("hf cross", "hf") to "${p}_r0_c7",
                listOf("jersey", "jersy", "जर्सी") to "${p}_r0_c8",
                listOf("murrah", "मुर्रा") to "${p}_r0_c12",
                listOf("surti", "सुर्ती") to "${p}_r0_c13"
            ).forEach { (k, id) -> numNear(k)?.let { cells[id] = it } }
        }
        // Vaccination
        if (sheet == null || sheet == MprSheet.VACCINATION) {
            listOf(
                listOf("hs") to "s4_r1_c2",
                listOf("bq") to "s4_r1_c4",
                listOf("fmd") to "s4_r1_c6",
                listOf("brucella", "bruc") to "s4_r1_c10",
                listOf("lsd") to "s4_r1_c12",
                listOf("et") to "s4_r1_c13",
                listOf("ppr") to "s4_r1_c16",
                listOf("arv") to "s4_r1_c18",
                listOf("csf") to "s4_r1_c21"
            ).forEach { (k, id) -> numNear(k)?.let { cells[id] = it } }
        }
        foundMonth?.let { m ->
            val sheets = cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
            sheets.forEach { sh ->
                val mId = when (sh) {
                    MprSheet.TREATMENT -> "s1_month"
                    MprSheet.SEX_SORTED -> "s2_month"
                    MprSheet.CONVENTIONAL -> "s3_month"
                    MprSheet.VACCINATION -> "s4_month"
                    MprSheet.AMOUNT_DEPOSIT -> "s5_month"
                    MprSheet.ATTENDANCE -> "s6_month"
                }
                cells.putIfAbsent(mId, m)
            }
        }
        foundDate?.let {
            if (cells.keys.any { it.startsWith("s1_") }) cells.putIfAbsent("s1_date", it)
            if (cells.keys.any { it.startsWith("s5_") }) cells.putIfAbsent("s5_date", it)
        }

        val label = formatDetectedSheets(cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet(), cells, targetSheet)
        return RegisterExtractionOutput(label, cells, rawText)
    }

    // ---------- Dual-Script ML Kit OCR (Latin + Devanagari) with Line Angles & Confidence ----------
    private suspend fun runOcrDual(bitmap: Bitmap): OcrPassResult = withContext(Dispatchers.Default) {
        val tokens = mutableListOf<Token>()
        val angles = mutableListOf<Float>()
        val textParts = StringBuilder()
        val image = InputImage.fromBitmap(bitmap, 0)

        // 1) Latin recognizer (sharpest on digits, English headers, blue pen numerals)
        try {
            val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val latinText = try {
                suspendCancellableCoroutine<Text> { cont ->
                    latin.process(image)
                        .addOnSuccessListener { t -> cont.resume(t) }
                        .addOnFailureListener { cont.resume(Text("", emptyList<Text.TextBlock>())) }
                }
            } finally {
                latin.close()
            }
            extractTokensAndAngles(latinText, tokens, angles)
            if (latinText.text.isNotBlank()) textParts.append(latinText.text).append("\n")
        } catch (e: Exception) {
            Log.w(TAG, "latin ocr fail", e)
        }

        // 2) Devanagari recognizer (handles Hindi labels + Devanagari digits ०-९)
        try {
            val dev = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
            val devText = try {
                suspendCancellableCoroutine<Text> { cont ->
                    dev.process(image)
                        .addOnSuccessListener { t -> cont.resume(t) }
                        .addOnFailureListener { cont.resume(Text("", emptyList<Text.TextBlock>())) }
                }
            } finally {
                dev.close()
            }
            extractTokensAndAngles(devText, tokens, angles)
            if (devText.text.isNotBlank()) textParts.append(devText.text).append("\n")
        } catch (e: Exception) {
            Log.w(TAG, "devanagari ocr fail", e)
        }

        // Keep highest-confidence token when both recognizers emit the same spatial word
        val deduped = tokens
            .groupBy { "${it.text.lowercase()}:${it.centerX / 14}:${it.centerY / 14}" }
            .values
            .map { group -> group.maxByOrNull { it.confidence } ?: group.first() }

        OcrPassResult(deduped, angles, textParts.toString())
    }

    private fun extractTokensAndAngles(
        text: Text,
        outTokens: MutableList<Token>,
        outAngles: MutableList<Float>
    ) {
        try {
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    val lineBox = line.boundingBox
                    if (lineBox != null && lineBox.width() > 60) {
                        outAngles.add(line.angle)
                    }
                    for (el in line.elements) {
                        val bb = try { el.boundingBox } catch (_: Exception) { null }
                        val conf = try { el.confidence } catch (_: Exception) { 1f }
                        if (bb != null) {
                            outTokens.add(Token(el.text, bb.centerX(), bb.centerY(), bb.width(), bb.height(), conf))
                        } else {
                            outTokens.add(Token(el.text, 0, 0, 0, 0, conf))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "extractTokensAndAngles fail", e)
        }
    }

    private fun formatDetectedSheets(
        sheets: Set<MprSheet>,
        cells: Map<String, String>,
        targetSheet: MprSheet?
    ): String {
        val active = if (sheets.isNotEmpty()) sheets else cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        return when {
            active.isEmpty() -> targetSheet?.shortTitle ?: "Register"
            active.size == 1 -> active.first().shortTitle
            else -> active.sortedBy { it.index }.joinToString(" + ") { it.shortTitle }
        }
    }

    private companion object {
        const val TAG = "RegisterAiExtractor"
    }
}
