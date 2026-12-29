package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.RoughDataParser
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RegisterExtractionOutput(
    val detectedSheet: String,
    val extractedCells: Map<String, String>,
    val recognizedText: String = "",
    val rawElements: List<Token> = emptyList()
)

/** One OCR token with layout position. */
data class Token(
    val text: String,
    val centerX: Int,
    val centerY: Int,
    val width: Int,
    val height: Int
)

/**
 * Dual-engine scanner (v1.5):
 * 1) Primary AI path: Gemini 3.8 Flash Vision/Text (with fallback to 3.6 Flash / 3.5 Flash-Lite)
 *    when the user has saved their Gemini API key.
 * 2) Offline fallback path: True dual-script on-device ML Kit OCR (Latin + Devanagari)
 *    with per-photo independent layout parsing (prevents cross-page header bleed)
 *    and multi-sheet routing across all 4 official MPR proformas.
 */
class RegisterAiExtractor {

    suspend fun extractFromPhotos(
        photos: List<Bitmap>,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> {
        if (photos.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein."))
        }
        return try {
            val result = withTimeout(150_000L) {
                val mergedCells = LinkedHashMap<String, String>()
                val detectedSheets = LinkedHashSet<MprSheet>()
                val textBuilder = StringBuilder()
                val sampleTokens = mutableListOf<Token>()

                for ((photoIndex, bmp) in photos.withIndex()) {
                    onProgress?.invoke(photoIndex + 1, photos.size)
                    val enhanced = enhance(bmp)
                    val tokens = try {
                        runOcrDual(enhanced)
                    } finally {
                        if (enhanced !== bmp && !enhanced.isRecycled) {
                            try { enhanced.recycle() } catch (_: Exception) {}
                        }
                    }
                    val tokenText = tokensToLines(tokens)
                    val plainText = try { runOcrText(bmp) } catch (_: Exception) { "" }
                    // Line breaks matter: on a rough page each line is one entry.
                    val pageText = (tokenText + "\n" + plainText).trim()
                    if (photoIndex > 0) textBuilder.append("\n--- Photo ${photoIndex + 1} ---\n")
                    textBuilder.append(pageText.take(600)).append("\n")

                    // Parse EACH photo independently so Page 2 never collides with Page 1 headers.
                    val textParsed = parseTextToCells(pageText)
                    val layoutCells = parseLayoutAware(tokens, pageText)
                    val pageCells = LinkedHashMap<String, String>()
                    textParsed.extractedCells.forEach { (k, v) ->
                        if (MprFieldLabels.isValidEditableCellId(k)) pageCells[k] = v
                    }
                    layoutCells.forEach { (k, v) ->
                        if (MprFieldLabels.isValidEditableCellId(k)) pageCells[k] = v
                    }
                    pageCells.forEach { (k, v) ->
                        mergedCells[k] = v
                        MprFieldLabels.sheetFor(k)?.let { detectedSheets.add(it) }
                    }
                    if (photoIndex == 0) sampleTokens.addAll(tokens)
                }

                val sheetLabel = formatDetectedSheets(detectedSheets, mergedCells)
                RegisterExtractionOutput(
                    detectedSheet = sheetLabel,
                    extractedCells = mergedCells,
                    recognizedText = "Offline OCR (Latin + Devanagari)\nDetected: $sheetLabel\n${textBuilder.toString().trim()}",
                    rawElements = sampleTokens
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
     * Smart photo extraction: Gemini Vision primary when apiKey is present;
     * automatic fallback to dual-script ML Kit OCR on error while clearly surfacing the real error.
     */
    suspend fun extractFromPhotosSmart(
        photos: List<Bitmap>,
        apiKey: String,
        thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
        onProgress: ((current: Int, total: Int) -> Unit)? = null
    ): Result<RegisterExtractionOutput> {
        val key = apiKey.trim()
        if (key.isEmpty()) return extractFromPhotos(photos, onProgress)
        val gemini = GeminiPhotoReader.extract(photos, key, thinkingMode, onProgress)
        if (gemini.isSuccess) return gemini
        val geminiError = gemini.exceptionOrNull()?.message ?: "Gemini error"
        val mlkit = extractFromPhotos(photos, onProgress)
        return if (mlkit.isSuccess) {
            val base = mlkit.getOrNull()!!
            val note = "⚠ Gemini AI error: $geminiError\n\nOffline OCR (Hindi + English) fallback se padha gaya — Review mein ek baar check karein.\n\n" + base.recognizedText
            Result.success(base.copy(recognizedText = note))
        } else {
            Result.failure(IllegalStateException(geminiError))
        }
    }

    /**
     * Smart Voice / Manual Text extraction: uses Gemini AI when key is present
     * (understands natural multi-sheet Hindi/Hinglish!) with instant offline fallback.
     */
    suspend fun extractFromTextSmart(
        rawText: String,
        apiKey: String
    ): Result<RegisterExtractionOutput> {
        val text = rawText.trim()
        if (text.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle kuch likhein, paste karein ya mic se bolkar text banayein."))
        }
        val key = apiKey.trim()
        if (key.isNotEmpty()) {
            val aiResult = GeminiPhotoReader.extractFromText(text, key, AiThinkingMode.FAST)
            if (aiResult.isSuccess) return aiResult
            val errMsg = aiResult.exceptionOrNull()?.message.orEmpty()
            val local = parseMultiSegmentText(text)
            val note = "⚠ Gemini AI error: $errMsg\n\nOffline parser se padha gaya:\n$text"
            return Result.success(local.copy(recognizedText = note))
        }
        return Result.success(parseMultiSegmentText(text))
    }

    suspend fun extractFromVoice(transcript: String): Result<RegisterExtractionOutput> {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle mic dabakar kuch bole — jaise \"Treatment mein 25 gay, 4 bhains\"."))
        }
        return Result.success(parseMultiSegmentText(spoken))
    }

    /**
     * Rough-page / voice / manual text: context (sheet, owner, semen) carries
     * across lines, so the whole note is parsed together instead of splitting
     * it into independent segments that lose their heading.
     */
    private fun parseMultiSegmentText(rawText: String): RegisterExtractionOutput =
        parseTextToCells(rawText)

    /** Rebuild OCR lines from token positions so each rough-page line stays one entry. */
    private fun tokensToLines(tokens: List<Token>): String {
        if (tokens.isEmpty()) return ""
        val sorted = tokens.sortedWith(compareBy({ it.centerY }, { it.centerX }))
        val lines = mutableListOf<MutableList<Token>>()
        for (tok in sorted) {
            val line = lines.lastOrNull()
            val tol = maxOf(10, tok.height / 2)
            if (line != null && kotlin.math.abs(tok.centerY - line.first().centerY) <= tol) {
                line.add(tok)
            } else {
                lines.add(mutableListOf(tok))
            }
        }
        return lines.joinToString("\n") { line ->
            line.sortedBy { it.centerX }.joinToString(" ") { it.text }
        }
    }

    // ---------- Preprocessing (memory-safe image enhancement) ----------
    private fun enhance(src: Bitmap): Bitmap {
        var working = cropMargins(src)
        val ownsWorking = working !== src
        try {
            val target = 2048
            val maxSide = maxOf(working.width, working.height)
            if (maxSide > 0 && maxSide != target) {
                val ratio = target.toFloat() / maxSide
                val scaled = Bitmap.createScaledBitmap(
                    working,
                    (working.width * ratio).toInt().coerceAtLeast(1),
                    (working.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
                if (ownsWorking && scaled !== working && !working.isRecycled) working.recycle()
                working = scaled
            }
            val w = working.width
            val h = working.height
            val pixels = IntArray(w * h)
            working.getPixels(pixels, 0, w, 0, 0, w, h)
            var minL = 255
            var maxL = 0
            for (i in pixels.indices) {
                val p = pixels[i]
                val l = (0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)).toInt()
                if (l < minL) minL = l
                if (l > maxL) maxL = l
                pixels[i] = l
            }
            val range = (maxL - minL).coerceAtLeast(1)
            for (i in pixels.indices) {
                var v = ((pixels[i] - minL).toFloat() / range * 255).toInt()
                v = ((v - 128) * 1.25 + 128).toInt().coerceIn(0, 255)
                pixels[i] = v
            }
            val out = IntArray(w * h)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val s = if (y == 0 || y == h - 1 || x == 0 || x == w - 1) {
                        pixels[idx]
                    } else {
                        (pixels[idx] * 5 - pixels[idx - w] - pixels[idx + w] - pixels[idx - 1] - pixels[idx + 1])
                            .coerceIn(0, 255)
                    }
                    out[idx] = Color.rgb(s, s, s)
                }
            }
            val result = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
            if (working !== src && !working.isRecycled) working.recycle()
            return result
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "enhance OOM, returning original bitmap", e)
            if (working !== src && !working.isRecycled) {
                try { working.recycle() } catch (_: Exception) {}
            }
            return src
        } catch (e: Exception) {
            Log.w(TAG, "enhance failed, fallback", e)
            return if (working !== src) working else src
        }
    }

    private fun cropMargins(src: Bitmap): Bitmap {
        return try {
            val w = src.width
            val h = src.height
            if (w < 60 || h < 60) return src
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            fun rowIsWhite(y: Int): Boolean {
                var dark = 0
                val rowOffset = y * w
                for (x in 0 until w step 4) {
                    val c = px[rowOffset + x]
                    if ((Color.red(c) + Color.green(c) + Color.blue(c)) / 3 < 245) {
                        dark++
                        if (dark > 0) return false
                    }
                }
                return true
            }
            fun colIsWhite(x: Int): Boolean {
                for (y in 0 until h step 4) {
                    val c = px[y * w + x]
                    if ((Color.red(c) + Color.green(c) + Color.blue(c)) / 3 < 245) return false
                }
                return true
            }
            var top = 0
            var bottom = h - 1
            var left = 0
            var right = w - 1
            val maxTrim = (minOf(w, h) * 0.12).toInt()
            while (top < bottom && top < maxTrim && rowIsWhite(top)) top++
            while (bottom > top && (h - 1 - bottom) < maxTrim && rowIsWhite(bottom)) bottom--
            while (left < right && left < maxTrim && colIsWhite(left)) left++
            while (right > left && (w - 1 - right) < maxTrim && colIsWhite(right)) right--
            if (right - left < w * 0.6 || bottom - top < h * 0.6) return src
            if (top == 0 && left == 0 && right == w - 1 && bottom == h - 1) return src
            Bitmap.createBitmap(src, left, top, right - left + 1, bottom - top + 1)
        } catch (_: OutOfMemoryError) {
            src
        } catch (_: Exception) {
            src
        }
    }

    private fun isBlockedLabel(raw: String): Boolean {
        val t = raw.trim().lowercase().removeSurrounding("(", ")").trim()
        if (t in setOf(
                "a1", "a2", "a3", "b1", "b2", "b3", "sc", "st", "oth", "sno", "no", "month",
                "dn/date", "dn", "date", "total", "grand", "m+f", "m", "f", "sno.", "1.", "2.", "3.", "4.", "5.",
                "s1", "s2", "s3", "s4", "rs", "rs.", "(in rs)", "q1", "q2"
            )
        ) return true
        if (Regex("^[a-b][1-3]$").matches(t)) return true
        if (t.contains("2025") && (t.contains("2026") || t.contains("-"))) return true
        return false
    }

    private fun canonicalWord(w: String): String {
        val t = w.trim().lowercase()
        fun hit(vararg keys: String): Boolean =
            keys.any { t == it || t.startsWith(it) || (it.length >= 4 && t.contains(it)) }
        return when {
            hit("cattle", "catte", "गाय", "गौ") -> "cattle"
            hit("buffalo", "buffaio", "buff", "भैंस") -> "buffalo"
            hit("sheep", "shep", "भेड़") -> "sheep"
            hit("goat", "बकर") -> "goat"
            hit("equine", "equin", "horse", "घोड़") -> "equine"
            hit("camel", "ऊंट", "ऊँट") -> "camel"
            hit("dosing", "do sing", "doss", "डोजिं", "डोज") -> "dosing"
            hit("dusting", "dustin", "डस्टिं", "डस्ट") -> "dusting"
            hit("farmers", "farmer") -> "farmers"
            hit("benefitted", "benefited", "benefit") -> "benefitted"
            hit("during") -> "during"
            hit("upto", "up to", "u pto") -> "upto"
            else -> t
        }
    }

    // ---------- True Dual-Script OCR (Latin + Devanagari) ----------
    private suspend fun runOcrText(bitmap: Bitmap): String = withContext(Dispatchers.Default) {
        val dev = TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        val image = InputImage.fromBitmap(bitmap, 0)
        try {
            suspendCancellableCoroutine { cont ->
                dev.process(image)
                    .addOnSuccessListener { text -> cont.resume(text.text) }
                    .addOnFailureListener { err -> cont.resumeWithException(err) }
            }
        } finally {
            dev.close()
        }
    }

    private suspend fun runOcrDual(bitmap: Bitmap): List<Token> = withContext(Dispatchers.Default) {
        val all = mutableListOf<Token>()
        val image = InputImage.fromBitmap(bitmap, 0)

        // 1) Devanagari recognizer (handles BOTH Devanagari Hindi + Latin digits/headers)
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
            all.addAll(extractTokens(devText))
        } catch (e: Exception) {
            Log.w(TAG, "devanagari ocr fail", e)
        }

        // 2) Latin recognizer (sharpest on printed English tables & numerals)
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
            all.addAll(extractTokens(latinText))
        } catch (e: Exception) {
            Log.w(TAG, "latin ocr fail", e)
        }

        // Spatial deduplication: keep one token per rough (text, 12px bucket)
        all.distinctBy { "${it.text.lowercase()}:${it.centerX / 12}:${it.centerY / 12}" }
    }

    private fun extractTokens(text: Text): List<Token> {
        val out = mutableListOf<Token>()
        try {
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    for (el in line.elements) {
                        val bb = try { el.boundingBox } catch (_: Exception) { null }
                        if (bb != null) {
                            out.add(Token(el.text, bb.centerX(), bb.centerY(), bb.width(), bb.height()))
                        } else {
                            out.add(Token(el.text, 0, 0, 0, 0))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "extractTokens fail", e)
        }
        return out
    }

    // ---------- Layout-aware column mapping ----------
    private fun parseLayoutAware(tokens: List<Token>, fullText: String): Map<String, String> {
        if (tokens.isEmpty()) return emptyMap()
        val cells = LinkedHashMap<String, String>()
        val low = tokens.map { it.text.lowercase() }
        val sheet = detectSheet(normalize(fullText))

        val treatHeaders = mapOf(
            "cattle" to "s1_t1_c0", "cow" to "s1_t1_c0", "गाय" to "s1_t1_c0",
            "buffalo" to "s1_t1_c1", "buff" to "s1_t1_c1", "भैंस" to "s1_t1_c1", "भैंसा" to "s1_t1_c1",
            "sheep" to "s1_t1_c2", "भेड़" to "s1_t1_c2",
            "goat" to "s1_t1_c3", "बकरी" to "s1_t1_c3", "बकरा" to "s1_t1_c3",
            "equine" to "s1_t1_c4", "horse" to "s1_t1_c4", "घोड़ा" to "s1_t1_c4",
            "camel" to "s1_t1_c5", "ऊंट" to "s1_t1_c5", "ऊँट" to "s1_t1_c5"
        )
        val vaccineHeaders = mapOf(
            "hs" to "c2", "bq" to "c4", "fmd" to "c6", "brucella" to "c10", "bruc" to "c10",
            "lsd" to "c12", "et" to "c13", "ppr" to "c16", "arv" to "c18", "csf" to "c21"
        )
        val breedHeaders = mapOf(
            "gir" to "c1", "गिर" to "c1", "rathi" to "c2", "राठी" to "c2",
            "tharparkar" to "c3", "थारपारकर" to "c3",
            "sahiwal" to "c4", "साहीवाल" to "c4",
            "kankrej" to "c5", "कांक्रेज" to "c5",
            "hf" to "c7", "jersey" to "c8", "जर्सी" to "c8",
            "murrah" to "c12", "मुर्रा" to "c12",
            "surti" to "c13", "सुर्ती" to "c13"
        )

        val headerTokens = mutableListOf<Pair<Token, String>>()
        for ((i, tok) in tokens.withIndex()) {
            val t = low[i]
            val direct = treatHeaders[t]
            val fuzzy = when (canonicalWord(t)) {
                "cattle" -> "s1_t1_c0"
                "buffalo" -> "s1_t1_c1"
                "sheep" -> "s1_t1_c2"
                "goat" -> "s1_t1_c3"
                "equine" -> "s1_t1_c4"
                "camel" -> "s1_t1_c5"
                else -> null
            }
            (direct ?: fuzzy)?.let { headerTokens.add(tok to it) }
        }

        if (sheet == SheetKind.TREATMENT) {
            val dosingToks = tokens.withIndex()
                .filter { low[it.index] in setOf("dosing", "dose", "डोजिंग") }
                .map { it.value }
                .sortedBy { it.centerX }
            if (dosingToks.isNotEmpty()) headerTokens.add(dosingToks[0] to "s1_t1_c8")
            if (dosingToks.size >= 2) headerTokens.add(dosingToks[1] to "s1_t1_c9")

            val dustingToks = tokens.withIndex()
                .filter { low[it.index] in setOf("dusting", "dust", "डस्टिंग") }
                .map { it.value }
                .sortedBy { it.centerX }
            if (dustingToks.isNotEmpty()) headerTokens.add(dustingToks[0] to "s1_t1_c10")
            if (dustingToks.size >= 2) headerTokens.add(dustingToks[1] to "s1_t1_c11")

            val farmerToks = tokens.withIndex()
                .filter { low[it.index] in setOf("sc", "st", "oth") }
                .map { it.value }
                .sortedBy { it.centerX }
            val hasMale = low.any { it in setOf("male", "पुरुष") }
            val hasFemale = low.any { it in setOf("female", "महिला") }
            if (farmerToks.size >= 3 && hasMale && hasFemale) {
                headerTokens.add(farmerToks[0] to "s1_t1_c15")
                headerTokens.add(farmerToks[1] to "s1_t1_c16")
                headerTokens.add(farmerToks[2] to "s1_t1_c17")
                if (farmerToks.size >= 6) {
                    headerTokens.add(farmerToks[3] to "s1_t1_c19")
                    headerTokens.add(farmerToks[4] to "s1_t1_c20")
                    headerTokens.add(farmerToks[5] to "s1_t1_c21")
                }
            }
            tokens.withIndex()
                .filter { low[it.index] in setOf("b3", "b_3") }
                .forEach { headerTokens.add(it.value to "s1_t1_c13") }
        }

        val numbers = tokens.withIndex()
            .filter { !isBlockedLabel(it.value.text) }
            .mapNotNull { indexed ->
                val n = normalizeTokenNumber(indexed.value.text) ?: return@mapNotNull null
                indexed.value to n
            }

        for ((numTok, numStr) in numbers) {
            val iv = numStr.toIntOrNull()
            if (iv != null && iv in 1950..2100 && numStr.length == 4 && !fullText.contains("$numStr/")) continue
            when (sheet) {
                SheetKind.TREATMENT -> {
                    val cand = headerTokens
                        .filter { it.second.startsWith("s1_") }
                        .minByOrNull { kotlin.math.abs(it.first.centerX - numTok.centerX) }
                    if (cand != null) {
                        val dy = numTok.centerY - cand.first.centerY
                        val dx = kotlin.math.abs(cand.first.centerX - numTok.centerX)
                        if (dy in 21..599 && dx < 220 && MprFieldLabels.isValidEditableCellId(cand.second)) {
                            cells.putIfAbsent(cand.second, numStr)
                        }
                    }
                }
                SheetKind.VACCINATION -> {
                    var bestHdr: Pair<Token, String>? = null
                    var bestDist = Int.MAX_VALUE
                    for ((i, tok) in tokens.withIndex()) {
                        val col = vaccineHeaders[low[i]] ?: continue
                        val d = kotlin.math.abs(tok.centerX - numTok.centerX)
                        if (d < bestDist) {
                            bestDist = d
                            bestHdr = tok to col
                        }
                    }
                    if (bestHdr != null && bestDist < 220) {
                        val dy = numTok.centerY - bestHdr.first.centerY
                        if (dy in 21..599) {
                            val id = "s4_r1_${bestHdr.second}"
                            if (MprFieldLabels.isValidEditableCellId(id)) {
                                cells.putIfAbsent(id, numStr)
                            }
                        }
                    }
                }
                SheetKind.SEX_SORTED, SheetKind.CONVENTIONAL -> {
                    val prefix = if (sheet == SheetKind.SEX_SORTED) "s2" else "s3"
                    var bestHdr: Pair<Token, String>? = null
                    var bestDist = Int.MAX_VALUE
                    for ((i, tok) in tokens.withIndex()) {
                        val col = breedHeaders[low[i]] ?: continue
                        val d = kotlin.math.abs(tok.centerX - numTok.centerX)
                        if (d < bestDist) {
                            bestDist = d
                            bestHdr = tok to col
                        }
                    }
                    if (bestHdr != null && bestDist < 220) {
                        val dy = numTok.centerY - bestHdr.first.centerY
                        if (dy in 21..599) {
                            val id = "${prefix}_r0_${bestHdr.second}"
                            if (MprFieldLabels.isValidEditableCellId(id)) {
                                cells.putIfAbsent(id, numStr)
                            }
                        }
                    }
                }
                SheetKind.UNKNOWN -> Unit
            }
        }
        return cells
    }

    private fun normalizeTokenNumber(raw: String): String? {
        if (isBlockedLabel(raw)) return null
        var s = MprCalculator.normalizeDigits(raw.trim()).replace(",", "").replace(" ", "").replace("'", "")
        if (s.matches(Regex("[0-9OoIl|]+"))) {
            s = s.replace('O', '0').replace('o', '0').replace('l', '1').replace('I', '1').replace('|', '1')
        }
        if (s.contains("-") || s.contains("/")) {
            if (s.count { it == '-' } >= 1 && Regex(".*\\d{4}.*\\d+.*").matches(s)) return null
            if (s.contains("/")) return null
            s = s.replace("-", "")
        }
        if (!s.matches(Regex("[0-9.+]+"))) return null
        if (s.contains("+")) {
            val parts = s.split("+").mapNotNull { it.toDoubleOrNull() }
            if (parts.size < 2) return null
            return MprCalculator.formatNum(parts.sum())
        }
        if (!s.matches(Regex("\\d+(\\.\\d+)?"))) return null
        if (s.length == 4) {
            val y = s.toIntOrNull()
            if (y != null && y in 1950..2100) return null
        }
        val dVal = s.toDoubleOrNull() ?: return null
        return MprCalculator.formatNum(dVal)
    }

    // ---------- Local keyword + number parser (shared by OCR text and voice) ----------
    fun parseTextToCells(rawText: String): RegisterExtractionOutput {
        val text = normalize(rawText)
        val sheet = detectSheet(text)
        val cells = LinkedHashMap<String, String>()
        fun put(id: String, value: String) {
            if (value.isNotEmpty() && MprFieldLabels.isValidEditableCellId(id)) cells[id] = value
        }

        val monthNames = listOf(
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december"
        )
        val monthAliases = listOf(
            "जनवरी" to 0, "फरवरी" to 1, "फ़रवरी" to 1, "मार्च" to 2, "अप्रैल" to 3,
            "मई" to 4, "जून" to 5, "जुलाई" to 6, "अगस्त" to 7,
            "सितंबर" to 8, "सितम्बर" to 8, "अक्टूबर" to 9, "अक्तूबर" to 9,
            "नवंबर" to 10, "नवम्बर" to 10, "दिसंबर" to 11, "दिसम्बर" to 11
        )
        var foundMonth: String? = null
        monthNames.forEachIndexed { i, m ->
            if (Regex("\\b$m\\b").containsMatchIn(text)) foundMonth = m.replaceFirstChar { it.uppercase() }
        }
        monthAliases.forEach { (h, idx) ->
            if (text.contains(h)) foundMonth = monthNames[idx].replaceFirstChar { it.uppercase() }
        }
        // One rough page = one month for all 4 proformas (PDF + archive use it).
        foundMonth?.let { m ->
            put("s1_month", m); put("s2_month", m); put("s3_month", m); put("s4_month", m)
        }
        Regex("""(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})""").find(text)?.let { m ->
            val d = m.groupValues[1].toIntOrNull()
            val mo = m.groupValues[2].toIntOrNull()
            val y = m.groupValues[3].toIntOrNull()
            if (d != null && mo != null && y != null && d in 1..31 && mo in 1..12 && y in 1950..2100) {
                put("s1_date", "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y")
            }
        }

        when (sheet) {
            SheetKind.TREATMENT -> fillTreatment(text, ::put)
            SheetKind.SEX_SORTED -> fillBreeding(text, "s2", ::put)
            SheetKind.CONVENTIONAL -> fillBreeding(text, "s3", ::put)
            SheetKind.VACCINATION -> fillVaccination(text, ::put)
            SheetKind.UNKNOWN -> {
                fillTreatment(text, ::put)
                fillBreeding(text, "s2", ::put)
                fillBreeding(text, "s3", ::put)
                fillVaccination(text, ::put)
            }
        }
        // Rough-page parser (v1.6): plain Hindi lines like
        // "गाय इलाज 120, मालिक OBC 60, गिर सीमन उपयोग 40, बकाया 160".
        // It is authoritative for any sheet it filled, so legacy keyword
        // guesses for that sheet (e.g. Gir in BOTH breeding sheets) are dropped.
        val rough = RoughDataParser.parse(rawText)
        val roughCells = rough.cells.filterKeys { MprFieldLabels.isValidEditableCellId(it) }
        if (roughCells.isNotEmpty()) {
            val roughSheets = roughCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
            val legacyOnly = cells.filterKeys { id ->
                MprFieldLabels.isMonthField(id) || MprFieldLabels.isDateField(id) ||
                    MprFieldLabels.sheetFor(id) !in roughSheets
            }
            cells.clear()
            cells.putAll(legacyOnly)
            cells.putAll(roughCells)
        }
        val sheetsPresent = cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        val sheetLabel = if (sheetsPresent.isNotEmpty()) {
            formatDetectedSheets(sheetsPresent, cells)
        } else {
            when (sheet) {
                SheetKind.TREATMENT -> MprSheet.TREATMENT.shortTitle
                SheetKind.SEX_SORTED -> MprSheet.SEX_SORTED.shortTitle
                SheetKind.CONVENTIONAL -> MprSheet.CONVENTIONAL.shortTitle
                SheetKind.VACCINATION -> MprSheet.VACCINATION.shortTitle
                SheetKind.UNKNOWN -> "Register"
            }
        }
        val recognized = if (rough.notes.isEmpty()) rawText
            else rawText + "\n" + rough.notes.joinToString("\n") { "• $it" }
        return RegisterExtractionOutput(sheetLabel, cells, recognized)
    }

    private enum class SheetKind { TREATMENT, SEX_SORTED, CONVENTIONAL, VACCINATION, UNKNOWN }

    private fun detectSheet(text: String): SheetKind {
        val t = text.lowercase()
        val sorted = t.contains("sex sorted") || t.contains("sexsorted") || t.contains("sex-sorted") ||
            t.contains("सॉर्ट") || t.contains("sorted semen")
        val conv = t.contains("conventional") || t.contains("कन्वेंशनल") || t.contains("convention")
        if (sorted) return SheetKind.SEX_SORTED
        if (conv) return SheetKind.CONVENTIONAL
        val vaccTitle = t.contains("vaccin") || t.contains("टीकाकरण") || t.contains("टीका") ||
            t.contains("vaccine") || t.contains("टीक")
        if (vaccTitle) return SheetKind.VACCINATION
        val treat = t.contains("treat") || t.contains("treatm") || t.contains("treatme") ||
            t.contains("उपचार") || t.contains("pogress")
        if (treat) return SheetKind.TREATMENT
        if (Regex("""\b(hs|bq|fmd|lsd|brucella|ppr|arv|csf)\b""").containsMatchIn(t)) return SheetKind.VACCINATION
        if (Regex("""\b(gir|rathi|tharparkar|sahiwal|kankrej|murrah|surti)\b""").containsMatchIn(t)) return SheetKind.CONVENTIONAL
        return SheetKind.UNKNOWN
    }

    private fun fillTreatment(text: String, put: (String, String) -> Unit) {
        val species = listOf(
            listOf("cattle", "cow", "गाय", "गौ") to "c0",
            listOf("buffalo", "buff", "भैंस", "भैंसा", "भैंसे") to "c1",
            listOf("sheep", "भेड़", "भेड़ें") to "c2",
            listOf("goat", "बकरी", "बकरा", "बकरियाँ") to "c3",
            listOf("equine", "horse", "घोड़ा", "घोड़ी") to "c4",
            listOf("camel", "ऊँट", "ऊंट") to "c5"
        )
        species.forEach { (words, col) ->
            numberNear(words, text)?.let { put("s1_t1_$col", it) }
        }
        // Only match "other" when not part of "other camp/inst/dept/any other"
        numberNear(
            listOf("other", "अन्य"),
            text,
            mustNotContain = listOf("other camp", "other inst", "other dept", "any other", "अन्य शिविर", "अन्य संस्था")
        )?.let { put("s1_t1_c6", it) }

        val uptoWords = listOf("upto", "up to", "up-to")
        numberNear(listOf("dosing during", "dosing", "dose", "डोजिंग", "डोज"), text, mustNotContain = uptoWords)
            ?.let { put("s1_t1_c8", it) }
        numberNear(listOf("dosing upto", "dosing up to", "dosing"), text, mustContain = uptoWords)
            ?.let { put("s1_t1_c9", it) }
        numberNear(listOf("dusting during", "dusting", "डस्टिंग", "डस्ट"), text, mustNotContain = uptoWords)
            ?.let { put("s1_t1_c10", it) }
        numberNear(listOf("dusting upto", "dusting up to", "dusting"), text, mustContain = uptoWords)
            ?.let { put("s1_t1_c11", it) }
        numberNear(listOf("total upto last", "upto last month", "up to last month", "upto last", "up to last"), text)
            ?.let { put("s1_t1_c13", it) }

        numberNear(listOf("sc"), text, mustContain = listOf("male", "पुरुष"), mustNotContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c15", it) }
        numberNear(listOf("st"), text, mustContain = listOf("male", "पुरुष"), mustNotContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c16", it) }
        numberNear(listOf("oth", "other"), text, mustContain = listOf("male", "पुरुष"), mustNotContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c17", it) }
        numberNear(listOf("sc"), text, mustContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c19", it) }
        numberNear(listOf("st"), text, mustContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c20", it) }
        numberNear(listOf("oth", "other"), text, mustContain = listOf("female", "महिला"))
            ?.let { put("s1_t1_c21", it) }
    }

    private fun fillBreeding(text: String, prefix: String, put: (String, String) -> Unit) {
        val breeds = listOf(
            listOf("gir", "गिर") to "c1",
            listOf("rathi", "राठी") to "c2",
            listOf("tharparkar", "थारपारकर") to "c3",
            listOf("sahiwal", "साहीवाल") to "c4",
            listOf("kankrej", "कांक्रेज") to "c5",
            listOf("hf cross", "hf", "एचएफ") to "c7",
            listOf("jersey cross", "jersey", "jersy", "जर्सी") to "c8",
            listOf("murrah", "मुर्रा") to "c12",
            listOf("surti", "सुर्ती") to "c13"
        )
        breeds.forEach { (words, col) ->
            numberNear(words, text)?.let { put("${prefix}_r0_$col", it) }
        }
        numberNear(
            listOf("other breed", "others", "अन्य नस्ल"),
            text
        )?.let { put("${prefix}_r0_c6", it) }
    }

    private fun fillVaccination(text: String, put: (String, String) -> Unit) {
        val vaccines = listOf(
            listOf("hs") to "c2",
            listOf("bq") to "c4",
            listOf("fmd") to "c6",
            listOf("brucella", "bru") to "c10",
            listOf("lsd") to "c12",
            listOf("et") to "c13",
            listOf("ppr") to "c16",
            listOf("arv") to "c18",
            listOf("csf") to "c21"
        )
        // Route each vaccine mention to EXACTLY ONE row (never double/triple count!)
        val isOutbreak = text.contains("outbreak") || text.contains("प्रकोप")
        val isCamp = text.contains("camp") || text.contains("शिविर")
        vaccines.forEach { (words, col) ->
            numberNear(words, text)?.let { v ->
                when {
                    isOutbreak -> put("s4_out_$col", v)
                    isCamp -> put("s4_c1_$col", v)
                    else -> put("s4_r1_$col", v)
                }
            }
        }
    }

    private fun formatDetectedSheets(sheets: Set<MprSheet>, cells: Map<String, String>): String {
        val active = if (sheets.isNotEmpty()) sheets else cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        return when {
            active.isEmpty() -> "Register"
            active.size == 1 -> active.first().shortTitle
            else -> active.sortedBy { it.index }.joinToString(" + ") { it.shortTitle }
        }
    }

    private fun speciesCountIn(word: String): Int {
        val low = word.lowercase()
        return listOf("cattle", "buffalo", "sheep", "goat", "equine", "camel").count { low.contains(it) }
    }

    private fun numberNear(
        keywords: List<String>,
        text: String,
        mustContain: List<String> = emptyList(),
        mustNotContain: List<String> = emptyList()
    ): String? {
        fun passesFilters(idx: Int, kwLen: Int): Boolean {
            val ws = maxOf(0, idx - 40)
            val we = minOf(text.length, idx + kwLen + 40)
            val w = text.substring(ws, we)
            if (mustContain.isNotEmpty() && mustContain.none { w.contains(it) }) return false
            if (mustNotContain.isNotEmpty() && mustNotContain.any { w.contains(it) }) return false
            return true
        }
        val wordNum = hindiNumberWordBefore(keywords, text, mustContain, mustNotContain)
        if (wordNum != null) return wordNum
        val numRegex = Regex("""\d+(?:\.\d+)?""")
        for (kw in keywords) {
            var from = 0
            while (true) {
                val idx = text.indexOf(kw, from)
                if (idx < 0) break
                // Ensure word boundary for short ASCII keywords like "hs","bq","et","sc","st","hf"
                if (kw.length <= 3 && kw.all { it in 'a'..'z' }) {
                    val before = if (idx > 0) text[idx - 1] else ' '
                    val after = if (idx + kw.length < text.length) text[idx + kw.length] else ' '
                    if (before.isLetterOrDigit() || after.isLetterOrDigit()) {
                        from = idx + kw.length
                        continue
                    }
                }
                if (!passesFilters(idx, kw.length)) {
                    from = idx + kw.length
                    continue
                }
                val start = maxOf(0, idx - 60)
                val end = minOf(text.length, idx + kw.length + 60)
                val window = text.substring(start, end)
                if (speciesCountIn(window) >= 3) {
                    from = idx + kw.length
                    continue
                }
                val tightStart = maxOf(0, idx - 28)
                val tightEnd = minOf(text.length, idx + kw.length + 28)
                val tight = text.substring(tightStart, tightEnd)
                val m = numRegex.findAll(tight).minByOrNull { kotlin.math.abs(it.range.first - (idx - tightStart)) }
                if (m != null) {
                    val v = m.value
                    val iv = v.toIntOrNull()
                    val absStart = tightStart + m.range.first
                    val charBefore = if (absStart > 0) text[absStart - 1] else ' '
                    val charAfter = if (absStart + v.length < text.length) text[absStart + v.length] else ' '
                    if (charBefore == '-' || charAfter == '-') {
                        from = idx + kw.length
                        continue
                    }
                    if (iv != null && iv in 1950..2100 && v.length == 4) {
                        from = idx + kw.length
                        continue
                    }
                    if (charBefore.isLetter()) {
                        from = idx + kw.length
                        continue
                    }
                    return v
                }
                from = idx + kw.length
            }
        }
        return null
    }

    private fun hindiNumberWordBefore(
        keywords: List<String>,
        text: String,
        mustContain: List<String> = emptyList(),
        mustNotContain: List<String> = emptyList()
    ): String? {
        val words = mapOf(
            "शून्य" to "0", "एक" to "1", "दो" to "2", "तीन" to "3", "चार" to "4", "पांच" to "5", "पाँच" to "5",
            "छह" to "6", "सात" to "7", "आठ" to "8", "नौ" to "9", "दस" to "10",
            "ग्यारह" to "11", "बारह" to "12", "तेरह" to "13", "चौदह" to "14", "पंद्रह" to "15",
            "सोलह" to "16", "सत्रह" to "17", "अठारह" to "18", "उन्नीस" to "19", "बीस" to "20",
            "पच्चीस" to "25", "तीस" to "30", "चालीस" to "40", "पचास" to "50",
            "साठ" to "60", "सत्तर" to "70", "अस्सी" to "80", "नब्बे" to "90", "सौ" to "100"
        )
        fun passesFilters(window: String): Boolean {
            if (mustContain.isNotEmpty() && mustContain.none { window.contains(it) }) return false
            if (mustNotContain.isNotEmpty() && mustNotContain.any { window.contains(it) }) return false
            return true
        }
        val list = words.keys.sortedByDescending { it.length }
        for (kw in keywords) {
            var from = 0
            while (true) {
                val idx = text.indexOf(kw, from)
                if (idx < 0) break
                val window = text.substring(maxOf(0, idx - 40), minOf(text.length, idx + kw.length + 40))
                if (!passesFilters(window)) {
                    from = idx + kw.length
                    continue
                }
                for (w in list) if (window.contains(w)) return words[w]
                from = idx + kw.length
            }
        }
        return null
    }

    private fun normalize(raw: String): String {
        return MprCalculator.normalizeDigits(raw).lowercase().replace(Regex("""\s+"""), " ")
    }

    private companion object {
        const val TAG = "RegisterAiExtractor"
    }
}
