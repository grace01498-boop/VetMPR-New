package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.vetmpr.mpr.domain.MprCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RegisterExtractionOutput(
    val detectedSheet: String,
    val extractedCells: Map<String, String>
)

/**
 * NEW APP scanner: fully ON-DEVICE. No Gemini, no Firebase, no API key,
 * no internet. Photos are read with ML Kit Text Recognition (Latin model,
 * bundled with the app), then a local keyword + number parser maps the
 * numbers to the right sheet's cell IDs (s1_* Treatment, s2_* Sex Sorted,
 * s3_* Conventional, s4_* Vaccination). Voice transcripts go through the
 * same local parser.
 *
 * Limitation (stated honestly): on-device OCR reads printed/clear text
 * best; handwritten Hindi pages may need the user to verify/edit cells
 * after filling — every cell stays editable.
 */
class RegisterAiExtractor {

    suspend fun extractFromPhotos(photos: List<Bitmap>): Result<RegisterExtractionOutput> {
        if (photos.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein."))
        }
        return try {
            val allText = withTimeout(120_000L) {
                val sb = StringBuilder()
                for (bmp in photos) {
                    sb.append(runOcr(downscale(bmp))).append("\n")
                }
                sb.toString()
            }
            val parsed = parseTextToCells(allText)
            if (parsed.extractedCells.isEmpty()) {
                Result.success(parsed)
            } else {
                Result.success(parsed)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Photo padhne mein samay laga — saaf photo ke saath phir try karein."))
        } catch (e: Exception) {
            Log.e(TAG, "On-device OCR failed", e)
            Result.failure(IllegalStateException("Photo padhi nahi ja payi: " + (e.message ?: "OCR error") + ". Saaf, seedhi photo phir try karein."))
        }
    }

    suspend fun extractFromVoice(transcript: String): Result<RegisterExtractionOutput> {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle mic dabakar kuch bole — jaise \"Treatment mein 25 gay, 4 bhains\"."))
        }
        return Result.success(parseTextToCells(spoken))
    }

    private suspend fun runOcr(bitmap: Bitmap): String = withContext(kotlinx.coroutines.Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        suspendCancellableCoroutine { cont ->
            recognizer.process(image)
                .addOnSuccessListener { text -> cont.resume(text.text) }
                .addOnFailureListener { err -> cont.resumeWithException(err) }
        }.also { recognizer.close() }
    }

    private fun downscale(src: Bitmap, maxDim: Int = 1600): Bitmap {
        val w = src.width; val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    // ---------- Local keyword + number parser (shared by OCR text and voice) ----------

    fun parseTextToCells(rawText: String): RegisterExtractionOutput {
        val text = normalize(rawText)
        val sheet = detectSheet(text)
        val cells = LinkedHashMap<String, String>()
        fun put(id: String, value: String) {
            if (value.isNotEmpty() && !MprCalculator.isReadOnlyId(id)) cells[id] = value
        }
        // Month: January..December / जनवरी..दिसंबर -> sheet month cell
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
        // Date dd/mm/yyyy -> Treatment date cell
        Regex("""(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{4})""").find(text)?.let { m ->
            put("s1_date", "${m.groupValues[1].padStart(2, '0')}/${m.groupValues[2].padStart(2, '0')}/${m.groupValues[3]}")
        }
        when (sheet) {
            SheetKind.TREATMENT -> fillTreatment(text, ::put)
            SheetKind.SEX_SORTED -> fillBreeding(text, "s2", ::put)
            SheetKind.CONVENTIONAL -> fillBreeding(text, "s3", ::put)
            SheetKind.VACCINATION -> fillVaccination(text, ::put)
            SheetKind.UNKNOWN -> {
                // No sheet keyword: try every sheet's species keywords so a bare
                // "25 gay, 4 bhains" still lands in Treatment, "HS 360" in Vaccination.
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
        return RegisterExtractionOutput(sheetLabel, cells)
    }

    private enum class SheetKind { TREATMENT, SEX_SORTED, CONVENTIONAL, VACCINATION, UNKNOWN }

    private fun detectSheet(text: String): SheetKind {
        val t = text.lowercase()
        val vacc = t.contains("vacc") || t.contains("टीकाकरण") || t.contains("टीका") ||
            t.contains("vaccine") || t.contains("hs") && t.contains("vacc") ||
            Regex("""\b(hs|bq|fmd|lsd|brucella|ppr|arv|csf)\b""").containsMatchIn(t)
        val sorted = t.contains("sex sorted") || t.contains("sexsorted") || t.contains("sex-sorted") ||
            t.contains("सॉर्ट") || t.contains("sex sorted semen")
        val conv = t.contains("conventional") || t.contains("कन्वेंशनल")
        val treat = t.contains("treat") || t.contains("उपचार")
        return when {
            vacc -> SheetKind.VACCINATION
            sorted -> SheetKind.SEX_SORTED
            conv -> SheetKind.CONVENTIONAL
            treat -> SheetKind.TREATMENT
            else -> SheetKind.UNKNOWN
        }
    }

    private fun fillTreatment(text: String, put: (String, String) -> Unit) {
        // s1_t1 species columns: c0 Cattle, c1 Buffalo, c2 Sheep, c3 Goat, c4 Equine, c5 Camel, c6 Other
        val species = listOf(
            listOf("cattle", "cow", "गाय", "गौ") to "c0",
            listOf("buffalo", "buff", "भैंस", "भैंसा", "भैंसे") to "c1",
            listOf("sheep", "भेड़", "भेड़ें") to "c2",
            listOf("goat", "बकरी", "बकरा", "बकरियाँ") to "c3",
            listOf("equine", "horse", "घोड़ा", "घोड़ी", "ऊंट") to "c4",
            listOf("camel", "ऊँट", "ऊंट") to "c5",
            listOf("other", "अन्य") to "c6"
        )
        species.forEach { (words, col) ->
            numberNear(words, text)?.let { put("s1_t1_$col", it) }
        }
    }

    private fun fillBreeding(text: String, prefix: String, put: (String, String) -> Unit) {
        // AI Done row r0: c1 Gir, c2 Rathi, c3 Tharparkar, c4 Sahiwal, c5 Kankrej,
        // c6 Others, c7 HF Cross, c8 Jersey Cross, c9 HF 100%, c10 JR 100%, c12 Murrah, c13 Surti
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
        // s4_r1 (All Other Institutions), cattle column is the default single number:
        // c2 HS, c4 BQ, c6 FMD, c10 Brucella, c12 LSD, c13 ET, c16 PPR, c18 ARV, c21 CSF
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
        // row suffixes other than r1 exist too (camps/outbreak/total) — OCR lines rarely
        // say which; fill r1 and only fill extra rows when the text names them.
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

    /** Finds the first number adjacent (either side, within ~24 chars) to any keyword. */
    private fun numberNear(keywords: List<String>, text: String): String? {
        // Hindi/English number words first (voice transcripts)
        val wordNum = hindiNumberWordBefore(keywords, text)
        if (wordNum != null) return wordNum
        val numRegex = Regex("""\d+(?:\.\d+)?""")
        for (kw in keywords) {
            var from = 0
            while (true) {
                val idx = text.indexOf(kw, from)
                if (idx < 0) break
                val start = maxOf(0, idx - 28)
                val end = minOf(text.length, idx + kw.length + 28)
                val window = text.substring(start, end)
                val m = numRegex.findAll(window).minByOrNull { kotlin.math.abs(it.range.first - (idx - start)) }
                if (m != null) return m.value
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
