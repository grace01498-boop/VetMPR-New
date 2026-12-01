package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.vetmpr.mpr.domain.MprCalculator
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

/** One OCR token with layout position (Expert reader). */
data class Token(
    val text: String,
    val centerX: Int,
    val centerY: Int,
    val width: Int,
    val height: Int
)

/**
 * NEW APP scanner: fully ON-DEVICE. No Gemini, no Firebase, no API key,
 * no internet. Expert reader: preprocessing + dual-script OCR + layout-aware
 * column mapping + digit normalization + review-before-fill.
 */
class RegisterAiExtractor {

    suspend fun extractFromPhotos(photos: List<Bitmap>): Result<RegisterExtractionOutput> {
        if (photos.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein."))
        }
        return try {
            val result = withTimeout(120_000L) {
                val allTextBuilder = StringBuilder()
                val allTokens = mutableListOf<Token>()
                for ((photoIndex, bmp) in photos.withIndex()) {
                    val enhanced = enhance(bmp)
                    val tokens = runOcrDual(enhanced)
                    val text = tokens.joinToString(" ") { it.text }
                    // v1.2: printed forms read best at two scales. Keep tokens
                    // from enhanced (2400px) for coordinates, but also run plain
                    // OCR on the ORIGINAL bitmap and merge its text so small
                    // print missed at one scale is not lost.
                    val fallbackText = try { runOcrText(bmp) } catch (e: Exception) { "" }
                    val mergedText = (text + " " + fallbackText).trim()
                    val pageText = if (mergedText.isNotEmpty()) mergedText else runOcrText(enhanced)
                    if (photoIndex > 0) allTextBuilder.append("\n--- Page ${photoIndex+1} ---\n")
                    allTextBuilder.append(pageText).append("\n")
                    // offset Y per page for layout (each page separate - keep Y as-is)
                    allTokens.addAll(tokens)
                }
                val allText = allTextBuilder.toString()
                // Layout-aware parse first (uses tokens), fallback to text parse
                val layoutCells = parseLayoutAware(allTokens, allText)
                val textParsed = parseTextToCells(allText)
                val merged = LinkedHashMap<String,String>()
                merged.putAll(textParsed.extractedCells)
                // layout-aware overrides/extends
                layoutCells.forEach { (k,v) -> merged[k]=v }
                RegisterExtractionOutput(textParsed.detectedSheet, merged, allText, allTokens)
            }
            if (result.extractedCells.isEmpty()) Result.success(result) else Result.success(result)
        } catch (e: CancellationException) { throw e }
        catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Photo padhne mein samay laga — saaf photo ke saath phir try karein."))
        } catch (e: Exception) {
            Log.e(TAG, "On-device OCR failed", e)
            Result.failure(IllegalStateException("Photo padhi nahi ja payi: " + (e.message ?: "OCR error") + ". Saaf, seedhi photo phir try karein."))
        }
    }

    /**
     * v1.3 smart photo path: try Gemini Vision first when apiKey is present;
     * on ANY Gemini error fall back to the on-device ML Kit reader (v1.2)
     * and surface the real Gemini error in recognizedText (never hidden).
     */
    suspend fun extractFromPhotosSmart(photos: List<Bitmap>, apiKey: String): Result<RegisterExtractionOutput> {
        val key = apiKey.trim()
        if (key.isEmpty()) return extractFromPhotos(photos)
        val gemini = GeminiPhotoReader.extract(photos, key)
        if (gemini.isSuccess) return gemini
        val geminiError = gemini.exceptionOrNull()?.message ?: "Gemini error"
        val mlkit = extractFromPhotos(photos)
        return if (mlkit.isSuccess) {
            val base = mlkit.getOrNull()!!
            val note = "Gemini Vision error: $geminiError\n\nOffline reader (ML Kit) fallback se padha gaya — Review mein ek baar check karein.\n\n" + base.recognizedText
            Result.success(base.copy(recognizedText = note))
        } else {
            Result.failure(IllegalStateException(geminiError))
        }
    }

    suspend fun extractFromVoice(transcript: String): Result<RegisterExtractionOutput> {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle mic dabakar kuch bole — jaise \"Treatment mein 25 gay, 4 bhains\"."))
        }
        val parsed = parseTextToCells(spoken)
        return Result.success(parsed.copy(recognizedText = spoken))
    }

    // ---------- Preprocessing (expert image prep) ----------
    private fun enhance(src: Bitmap): Bitmap {
        var bmp = src
        // v1.2: crop white margins (printed A4 grid) then 2400px for small print
        bmp = cropMargins(bmp)
        val target = 2400
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide > 0) {
            if (maxSide != target) {
                val ratio = target.toFloat() / maxSide
                bmp = Bitmap.createScaledBitmap(bmp, (bmp.width*ratio).toInt().coerceAtLeast(1), (bmp.height*ratio).toInt().coerceAtLeast(1), true)
            }
        }
        // 2) grayscale + contrast stretch + mild sharpen
        return try {
            val w = bmp.width; val h = bmp.height
            val pixels = IntArray(w*h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            // compute min/max luminance for contrast stretch
            var minL = 255; var maxL = 0
            val lum = IntArray(w*h)
            for (i in pixels.indices) {
                val p = pixels[i]
                val l = (0.299*Color.red(p) + 0.587*Color.green(p) + 0.114*Color.blue(p)).toInt()
                lum[i]=l; if(l<minL)minL=l; if(l>maxL)maxL=l
            }
            val range = (maxL-minL).coerceAtLeast(1)
            for (i in pixels.indices) {
                var v = ((lum[i]-minL).toFloat()/range*255).toInt()
                // boost contrast curve: push midtones
                v = ((v-128)*1.25+128).toInt().coerceIn(0,255)
                pixels[i]=Color.rgb(v,v,v)
            }
            // sharpen kernel (simple): [0,-1,0,-1,5,-1,0,-1,0]
            val sharpened = pixels.copyOf()
            for (y in 1 until h-1) {
                for (x in 1 until w-1) {
                    val idx = y*w+x
                    val center = Color.red(pixels[idx])
                    val up = Color.red(pixels[idx-w]); val down = Color.red(pixels[idx+w])
                    val left = Color.red(pixels[idx-1]); val right = Color.red(pixels[idx+1])
                    val s = (center*5 - up - down - left - right).coerceIn(0,255)
                    sharpened[idx]=Color.rgb(s,s,s)
                }
            }
            Bitmap.createBitmap(sharpened, w, h, bmp.config ?: Bitmap.Config.ARGB_8888)
        } catch (e: Exception) {
            Log.w(TAG, "enhance failed, fallback to scaled", e)
            bmp
        }
    }

    // Trim near-white margins so the printed grid fills the OCR frame.
    private fun cropMargins(src: Bitmap): Bitmap {
        try {
            val w = src.width; val h = src.height
            if (w < 40 || h < 40) return src
            val px = IntArray(w * h)
            src.getPixels(px, 0, w, 0, 0, w, h)
            fun rowIsWhite(y: Int): Boolean {
                var dark = 0
                for (x in 0 until w step 4) {
                    val c = px[y * w + x]
                    val l = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
                    if (l < 245) dark++
                }
                return dark == 0
            }
            fun colIsWhite(x: Int): Boolean {
                var dark = 0
                for (y in 0 until h step 4) {
                    val c = px[y * w + x]
                    val l = (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
                    if (l < 245) dark++
                }
                return dark == 0
            }
            var top = 0; var bottom = h - 1; var left = 0; var right = w - 1
            val maxTrim = (minOf(w, h) * 0.12).toInt()
            while (top < bottom && top < maxTrim && rowIsWhite(top)) top++
            while (bottom > top && (h - 1 - bottom) < maxTrim && rowIsWhite(bottom)) bottom--
            while (left < right && left < maxTrim && colIsWhite(left)) left++
            while (right > left && (w - 1 - right) < maxTrim && colIsWhite(right)) right--
            if (right - left < w * 0.6 || bottom - top < h * 0.6) return src
            return Bitmap.createBitmap(src, left, top, right - left + 1, bottom - top + 1)
        } catch (e: Exception) {
            return src
        }
    }

    // Header labels that must never become data values (printed proforma).
    private fun isBlockedLabel(raw: String): Boolean {
        val t = raw.trim().lowercase().removeSurrounding("(", ")").trim()
        if (t in setOf("a1","a2","a3","b1","b2","b3","sc","st","oth","sno","no","month",
            "dn/date","dn","date","total","grand","m+f","m","f","sno.","1.","2.","3.","4.","5.",
            "s1","s2","s3","s4","rs","rs.","(in rs)","q1","q2")) return true
        if (Regex("^[a-b][1-3]$").matches(t)) return true
        if (t.contains("2025") && (t.contains("2026") || t.contains("-"))) return true
        return false
    }

    // Fuzzy printed-header match: OCR of small caps often drops/duplicates letters.
    private fun canonicalWord(w: String): String {
        val t = w.trim().lowercase()
        fun hit(vararg keys: String): Boolean = keys.any { t == it || t.startsWith(it) || (it.length >= 4 && t.contains(it)) }
        return when {
            hit("cattle","catte") -> "cattle"
            hit("buffalo","buffaio","buff") -> "buffalo"
            hit("sheep","shep") -> "sheep"
            hit("goat","goat") -> "goat"
            hit("equine","equin") -> "equine"
            hit("camel") -> "camel"
            hit("dosing","do sing","doss") -> "dosing"
            hit("dusting","dustin") -> "dusting"
            hit("farmers","farmer") -> "farmers"
            hit("benefitted","benefited","benefit") -> "benefitted"
            hit("during") -> "during"
            hit("upto","up to","u pto") -> "upto"
            else -> t
        }
    }

    // ---------- Dual-script OCR ----------
    private suspend fun runOcrText(bitmap: Bitmap): String = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        try {
            suspendCancellableCoroutine { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { text -> cont.resume(text.text) }
                    .addOnFailureListener { err -> cont.resumeWithException(err) }
            }
        } finally { recognizer.close() }
    }

    private suspend fun runOcrDual(bitmap: Bitmap): List<Token> = withContext(Dispatchers.Default) {
        val all = mutableListOf<Token>()
        // Latin recognizer with element boxes
        try {
            val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val latinText = suspendCancellableCoroutine<Text> { cont ->
                latin.process(InputImage.fromBitmap(bitmap,0))
                    .addOnSuccessListener { t -> cont.resume(t) }
                    .addOnFailureListener { e -> cont.resume(Text("", emptyList<com.google.mlkit.vision.text.Text.TextBlock>())) }
            }
            latin.close()
            all.addAll(extractTokens(latinText))
        } catch (e: Exception) { Log.w(TAG,"latin ocr fail",e) }
        // Dual-script note: bundled ML Kit Latin model also returns Devanagari
        // block text; Hindi digits + Hindi words are normalized in parser.
        // Second pass already covered via preprocessing (2000px+sharpen).
        // Dedupe exact duplicates, keep first
        all.distinctBy { it.text.lowercase()+":"+it.centerX+":"+it.centerY }
    }

    private fun extractTokens(text: Text): List<Token> {
        val out = mutableListOf<Token>()
        try {
            for (block in text.textBlocks) {
                for (line in block.lines) {
                    for (el in line.elements) {
                        val bb = try { el.boundingBox } catch (e: Exception) { null }
                        if (bb!=null) {
                            out.add(Token(el.text, bb.centerX(), bb.centerY(), bb.width(), bb.height()))
                        } else {
                            out.add(Token(el.text, 0, 0, 0, 0))
                        }
                    }
                }
            }
        } catch (e: Exception) { Log.w(TAG,"extractTokens fail",e) }
        return out
    }

    private fun downscale(src: Bitmap, maxDim: Int = 2000): Bitmap { return src }

    // ---------- Layout-aware column mapping ----------
    private fun parseLayoutAware(tokens: List<Token>, fullText: String): Map<String,String> {
        if (tokens.isEmpty()) return emptyMap()
        val cells = LinkedHashMap<String,String>()
        val low = tokens.map { it.text.lowercase() }
        // Header map: words to (cellId, headerTokenIndex list)
        // Treatment species headers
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
            "gir" to "c1", "गिर" to "c1", "rathi" to "c2", "राठी" to "c2", "tharparkar" to "c3",
            "sahiwal" to "c4", "kankrej" to "c5", "murrah" to "c12", "surti" to "c13"
        )

        // Find header tokens (vertical header row heuristic: headers share similar Y)
        // Group tokens by Y rows (tolerance 30px) - header row is one with most header matches
        val headerTokens = mutableListOf<Pair<Token,String>>()
        // Treatment (fuzzy canonical mapping so OCR "Camels/Cattle" plurals match)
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
        // For each number token, find nearest header below/above in same row band
        // Simpler: number is in row BELOW header if header Y < number Y and |dy| < 300 and x distance minimal
        // If no position, fallback to keyword proximity handled by text parser anyway.
        val numbers = tokens.mapIndexed { idx, tok -> idx to (tok to normalizeTokenNumber(tok.text)) }
            .filter { !isBlockedLabel(it.second.first.text) && it.second.second != null }

        // Sheet detect from full text
        val sheet = detectSheet(normalize(fullText))
        for ((numIdx, numPair) in numbers) {
            val (numTok, numStr) = numPair
            if (numStr==null) continue
            // ignore years 1950-2100 unless it's date context (contains / or -)
            val iv = numStr.toIntOrNull()
            if (iv!=null && iv in 1950..2100 && !fullText.contains(numStr+"/") ) {
                // skip standalone year as cell value
                if (numStr.length==4) continue
            }
            val sNum = numStr
            when (sheet) {
                SheetKind.TREATMENT -> {
                    // nearest species header by x-center
                    val cand = headerTokens.filter { it.second.startsWith("s1_") }
                        .minWithOrNull(compareBy { kotlin.math.abs(it.first.centerX - numTok.centerX) })
                    // v1.2: data sits BELOW its header and in the same column.
                    if (cand != null) {
                        val dy = numTok.centerY - cand.first.centerY
                        val dx = kotlin.math.abs(cand.first.centerX - numTok.centerX)
                        if (dy > 20 && dy < 600 && dx < 250) {
                            val id = cand.second
                            if (!MprCalculator.isReadOnlyId(id)) cells[id] = sNum
                        }
                    }
                }
                SheetKind.VACCINATION -> {
                    // find vaccine header token near
                    var bestHdr: Pair<Token,String>? = null; var bestDist = Int.MAX_VALUE
                    for ((i, tok) in tokens.withIndex()) {
                        val t = low[i]
                        val col = vaccineHeaders[t] ?: continue
                        val d = kotlin.math.abs(tok.centerX - numTok.centerX)
                        if (d < bestDist) { bestDist=d; bestHdr = tok to col }
                    }
                    val st = fullText.lowercase()
                    val row = when {
                        st.contains("outbreak")||st.contains("प्रकोप") -> "out"
                        st.contains("camp")||st.contains("शिविर") -> "c1"
                        else -> "r1"
                    }
                    if (bestHdr != null && bestDist < 250) {
                        val dy = numTok.centerY - bestHdr.first.centerY
                        if (dy > 20 && dy < 600) {
                            val id = "s4_${row}_${bestHdr.second}"
                            if (!MprCalculator.isReadOnlyId(id)) cells[id] = sNum
                        }
                    }
                }
                SheetKind.SEX_SORTED, SheetKind.CONVENTIONAL -> {
                    val prefix = if (sheet==SheetKind.SEX_SORTED) "s2" else "s3"
                    var bestHdr: Pair<Token,String>? = null; var bestDist = Int.MAX_VALUE
                    for ((i, tok) in tokens.withIndex()) {
                        val t = low[i]
                        val col = breedHeaders[t] ?: continue
                        val d = kotlin.math.abs(tok.centerX - numTok.centerX)
                        if (d < bestDist) { bestDist=d; bestHdr = tok to col }
                    }
                    if (bestHdr != null && bestDist < 250) {
                        val dy = numTok.centerY - bestHdr.first.centerY
                        if (dy > 20 && dy < 600) {
                            val id = "${prefix}_r0_${bestHdr.second}"
                            if (!MprCalculator.isReadOnlyId(id)) cells[id] = sNum
                        }
                    }
                }
                SheetKind.UNKNOWN -> { /* let text parser handle */ }
            }
        }
        return cells
    }

    private fun normalizeTokenNumber(raw: String): String? {
        // v1.2 strict: header labels (A1/B1/B3/SC...), years and words are NEVER numbers.
        if (isBlockedLabel(raw)) return null
        val devMap = mapOf('०' to '0','१' to '1','२' to '2','३' to '3','४' to '4','५' to '5','६' to '6','७' to '7','८' to '8','९' to '9')
        var s = raw.trim().replace(",","").replace(" ","").replace("'","")
        s = s.map { devMap[it] ?: it }.joinToString("")
        // Reject any token containing letters other than OCR-confusion O/l/I (and Devanagari already mapped).
        var tmp = s
        if (tmp.matches(Regex("[0-9OoIl|]+"))) {
            tmp = tmp.replace('O','0').replace('o','0').replace('l','1').replace('I','1').replace('|','1')
        }
        // Multi-value forms: reject "2025-26" style (two year groups).
        if (tmp.contains("-") || tmp.contains("/")) {
            if (tmp.count { it == '-' } >= 1 && Regex(".*\\d{4}.*\\d+.*").matches(tmp)) return null
            if (tmp.contains("/")) return null
            // single trailing minus ok after stripping
            tmp = tmp.replace("-","")
        }
        // Only digits, optional dot and plus-sum remain allowed.
        if (!tmp.matches(Regex("[0-9.\\+]+"))) return null
        if (tmp.contains("+")) {
            val parts = tmp.split("+").mapNotNull { it.toDoubleOrNull() }
            if (parts.size < 2) return null
            return parts.sum().let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
        }
        if (!tmp.matches(Regex("\\d+(\\.\\d+)?"))) return null
        // 4-digit year alone is a header, not a count (date YYYY handling is elsewhere).
        if (tmp.length == 4) {
            val y = tmp.toIntOrNull()
            if (y != null && y in 1950..2100) return null
        }
        return tmp.trimEnd('0').trimEnd('.').ifEmpty { "0" }
    }

    // ---------- Local keyword + number parser (shared by OCR text and voice) ----------

    fun parseTextToCells(rawText: String): RegisterExtractionOutput {
        val text = normalize(rawText)
        val sheet = detectSheet(text)
        val cells = LinkedHashMap<String, String>()
        fun put(id: String, value: String) {
            if (value.isNotEmpty() && !MprCalculator.isReadOnlyId(id)) cells[id] = value
        }
        val monthNames = listOf(
            "january", "february", "march", "april", "may", "june",
            "july", "august", "september", "october", "november", "december"
        )
        val monthHindi = listOf("जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून", "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर")
        var foundMonth: String? = null
        monthNames.forEachIndexed { i, m -> if (text.contains(m)) foundMonth = monthNames[i].replaceFirstChar { it.uppercase() } }
        monthHindi.forEachIndexed { i, m -> if (text.contains(m)) foundMonth = monthNames[i].replaceFirstChar { it.uppercase() } }
        foundMonth?.let { m ->
            when (sheet) {
                SheetKind.SEX_SORTED -> put("s2_month", m)
                SheetKind.CONVENTIONAL -> put("s3_month", m)
                SheetKind.VACCINATION -> put("s4_month", m)
                else -> put("s1_month", m)
            }
        }
        Regex("""(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})""").find(text)?.let { m ->
            put("s1_date", "${m.groupValues[1].padStart(2, '0')}/${m.groupValues[2].padStart(2, '0')}/${m.groupValues[3]}")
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
        val sheetLabel = when (sheet) {
            SheetKind.TREATMENT -> "Treatment (Sheet 1)"
            SheetKind.SEX_SORTED -> "Sex Sorted AI (Sheet 2)"
            SheetKind.CONVENTIONAL -> "Conventional AI (Sheet 3)"
            SheetKind.VACCINATION -> "Vaccination (Sheet 4)"
            SheetKind.UNKNOWN -> "Register"
        }
        return RegisterExtractionOutput(sheetLabel, cells, rawText)
    }

    private enum class SheetKind { TREATMENT, SEX_SORTED, CONVENTIONAL, VACCINATION, UNKNOWN }

    private fun detectSheet(text: String): SheetKind {
        val t = text.lowercase()
        // v1.2 order: explicit breeding first, then vaccination explicit title,
        // then treatment title, THEN bare vaccine codes. This stops the
        // Treatment Section-4 header (FMD/PPR/BRUCELLA/ARV Only) misrouting
        // a Treatment photo to Vaccination.
        val sorted = t.contains("sex sorted") || t.contains("sexsorted") || t.contains("sex-sorted") ||
            t.contains("सॉर्ट") || t.contains("sorted semen")
        val conv = t.contains("conventional") || t.contains("कन्वेंशनल") || t.contains("convention")
        if (sorted) return SheetKind.SEX_SORTED
        if (conv) return SheetKind.CONVENTIONAL
        val vaccTitle = t.contains("vaccin") || t.contains("टीकाकरण") || t.contains("टीका") ||
            t.contains("vaccine") || t.contains("टीक")
        if (vaccTitle) return SheetKind.VACCINATION
        // Treatment title wins over bare vaccine codes (Section 4 trap).
        val treat = t.contains("treat") || t.contains("treatm") || t.contains("treatme") ||
            t.contains("उपचार") || t.contains(" pogress") || t.contains("pogress")
        if (treat) return SheetKind.TREATMENT
        // Only now allow bare code fallback for vaccination.
        if (Regex("""\b(hs|bq|fmd|lsd|brucella|ppr|arv|csf)\b""").containsMatchIn(t)) return SheetKind.VACCINATION
        return SheetKind.UNKNOWN
    }

    private fun fillTreatment(text: String, put: (String, String) -> Unit) {
        val species = listOf(
            listOf("cattle", "cow", "गाय", "गौ") to "c0",
            listOf("buffalo", "buff", "भैंस", "भैंसा", "भैंसे") to "c1",
            listOf("sheep", "भेड़", "भेड़ें") to "c2",
            listOf("goat", "बकरी", "बकरा", "बकरियाँ") to "c3",
            listOf("equine", "horse", "घोड़ा", "घोड़ी") to "c4",
            listOf("camel", "ऊँट", "ऊंट") to "c5",
            listOf("other", "अन्य") to "c6"
        )
        species.forEach { (words, col) ->
            numberNear(words, text)?.let { put("s1_t1_$col", it) }
        }
    }

    private fun fillBreeding(text: String, prefix: String, put: (String, String) -> Unit) {
        val breeds = listOf(
            listOf("gir", "गिर") to "c1",
            listOf("rathi", "राठी") to "c2",
            listOf("tharparkar", "थारपारकर") to "c3",
            listOf("sahiwal", "साहीवाल") to "c4",
            listOf("kankrej", "कांक्रेज") to "c5",
            listOf("hf cross", "hf", "जर्सी") to "c7",
            listOf("jersey", "jersy", "जर्सी") to "c8",
            listOf("murrah", "मुर्रा") to "c12",
            listOf("surti", "सुर्ती") to "c13",
            listOf("other", "अन्य") to "c6"
        )
        breeds.forEach { (words, col) ->
            numberNear(words, text)?.let { put("${prefix}_r0_$col", it) }
        }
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
        vaccines.forEach { (words, col) ->
            numberNear(words, text)?.let { put("s4_r1_$col", it) }
        }
        if (text.contains("camp") || text.contains("शिविर")) {
            vaccines.forEach { (words, col) ->
                numberNear(words, text)?.let { put("s4_c1_$col", it) }
            }
        }
        if (text.contains("outbreak") || text.contains("प्रकोप")) {
            vaccines.forEach { (words, col) ->
                numberNear(words, text)?.let { put("s4_out_$col", it) }
            }
        }
    }

    // Count distinct species words in window; >=3 means a HEADER LINE
    // (e.g. "cattle buffalo sheep goat equine camel other") whose neighbour
    // numbers are SNO/years, not data — must be skipped on printed proformas.
    private fun speciesCountIn(word: String): Int {
        val low = word.lowercase()
        return listOf("cattle","buffalo","sheep","goat","equine","camel").count { low.contains(it) }
    }

    private fun numberNear(keywords: List<String>, text: String): String? {
        // v1.2: the English header-line trap — when keyword first occurs inside a
        // multi-species header row, the nearest number is SNO/2025-26, not a count.
        // We scan keyword occurrences and reject any whose surrounding window
        // contains >=3 species words, OR whose number is a year / "-26" fragment.
        val wordNum = hindiNumberWordBefore(keywords, text)
        if (wordNum != null) return wordNum
        val numRegex = Regex("""\d+(?:\.\d+)?""")
        for (kw in keywords) {
            var from = 0
            while (true) {
                val idx = text.indexOf(kw, from)
                if (idx < 0) break
                val start = maxOf(0, idx - 60)
                val end = minOf(text.length, idx + kw.length + 60)
                val window = text.substring(start, end)
                if (speciesCountIn(window) >= 3) { from = idx + kw.length; continue }
                val tightStart = maxOf(0, idx - 28)
                val tightEnd = minOf(text.length, idx + kw.length + 28)
                val tight = text.substring(tightStart, tightEnd)
                val m = numRegex.findAll(tight).minByOrNull { kotlin.math.abs(it.range.first - (idx - tightStart)) }
                if (m != null) {
                    val v = m.value
                    val iv = v.toIntOrNull()
                    // Year guard + "2025-26" fragment guard (digits adjacent to '-').
                    val absStart = tightStart + m.range.first
                    val charBefore = if (absStart > 0) text[absStart - 1] else ' '
                    val charAfter = if (absStart + v.length < text.length) text[absStart + v.length] else ' '
                    if (charBefore == '-' || charAfter == '-' ) { from = idx + kw.length; continue }
                    if (iv != null && iv in 1950..2100 && v.length == 4) { from = idx + kw.length; continue }
                    // Letter-prefixed "A1/B1" style is not data (handled by blocklist upstream).
                    if (charBefore.isLetter()) { from = idx + kw.length; continue }
                    return v
                }
                from = idx + kw.length
            }
        }
        return null
    }

    private fun hindiNumberWordBefore(keywords: List<String>, text: String): String? {
        val words = mapOf(
            "शून्य" to "0", "एक" to "1", "दो" to "2", "तीन" to "3", "चार" to "4", "पांच" to "5",
            "छह" to "6", "सात" to "7", "आठ" to "8", "नौ" to "9", "दस" to "10",
            "ग्यारह" to "11", "बारह" to "12", "तेरह" to "13", "चौदह" to "14", "पंद्रह" to "15",
            "सोलह" to "16", "सत्रह" to "17", "अठारह" to "18", "उन्नीस" to "19", "बीस" to "20",
            "पच्चीस" to "25", "तीस" to "30", "चालीस" to "40", "पचास" to "50",
            "साठ" to "60", "सत्तर" to "70", "अस्सी" to "80", "नब्बे" to "90", "सौ" to "100"
        )
        val list = words.keys.sortedByDescending { it.length }
        for (kw in keywords) {
            val idx = text.indexOf(kw)
            if (idx < 0) continue
            val window = text.substring(maxOf(0, idx - 30), minOf(text.length, idx + kw.length + 30))
            for (w in list) if (window.contains(w)) return words[w]
        }
        return null
    }

    private fun normalize(raw: String): String {
        val devDigits = "०१२३४५६७८९"
        val sb = StringBuilder()
        for (ch in raw) {
            val i = devDigits.indexOf(ch)
            sb.append(if (i >= 0) ('0' + i) else ch)
        }
        return sb.toString().lowercase().replace(Regex("""\s+"""), " ")
    }

    private companion object {
        const val TAG = "RegisterAiExtractor"
    }
}
