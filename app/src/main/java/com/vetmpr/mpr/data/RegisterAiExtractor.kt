package com.vetmpr.mpr.data

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import com.vetmpr.mpr.domain.MprCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class RegisterExtractionOutput(
    val detectedSheet: String,
    val extractedCells: Map<String, String>
)

/**
 * New app AI: direct Google Gemini REST only (no Firebase).
 * The user pastes their own Gemini API key once in the app; it is stored
 * on the phone (GeminiApiKeyStore) and reused.
 */
class RegisterAiExtractor(
    private val apiKeyProvider: () -> String? = { null }
) {

    suspend fun extractFromPhotos(photos: List<Bitmap>): Result<RegisterExtractionOutput> {
        if (photos.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle photo chunein ya camera se photo kheenchein."))
        }
        val key = try { apiKeyProvider()?.trim() } catch (e: Exception) { null }
        if (key.isNullOrBlank()) {
            return Result.failure(
                IllegalStateException("AI photo scanner ke liye Gemini API key chahiye. Upar apni Google AI Studio API key paste karke Save dabayein (aistudio.google.com).")
            )
        }
        return try {
            val rawJson = withTimeout(90_000L) { callDirectGemini(key, EXTRACTION_PROMPT, photos) }
            parseRawJson(rawJson)
        } catch (e: CancellationException) { throw e }
        catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Photo analysis timed out. Kam ya saaf photo ke saath phir try karein."))
        } catch (e: Exception) {
            Log.e(TAG, "Direct Gemini photo extraction failed", e)
            Result.failure(IllegalStateException("Gemini API se photo scan nahi hua: " + (e.message ?: "network error") + ". Key sahi paste karein aur internet check karein."))
        }
    }

    suspend fun extractFromVoice(transcript: String): Result<RegisterExtractionOutput> {
        val spoken = transcript.trim()
        if (spoken.isEmpty()) {
            return Result.failure(IllegalArgumentException("Pehle mic dabakar kuch bole — jaise \"Treatment mein 25 gay, 4 bhains\"."))
        }
        val key = try { apiKeyProvider()?.trim() } catch (e: Exception) { null }
        if (key.isNullOrBlank()) {
            return Result.failure(
                IllegalStateException("AI voice input ke liye Gemini API key chahiye. Upar apni Google AI Studio API key paste karke Save dabayein.")
            )
        }
        return try {
            val rawJson = withTimeout(60_000L) {
                callDirectGemini(key, VOICE_EXTRACTION_PROMPT + "\n\nSPOKEN TEXT (Hindi/English mixed):\n" + spoken, null)
            }
            parseRawJson(rawJson)
        } catch (e: CancellationException) { throw e }
        catch (e: TimeoutCancellationException) {
            Result.failure(IllegalStateException("Voice analysis timed out. Dobara dheere bolkar try karein."))
        } catch (e: Exception) {
            Log.e(TAG, "Direct Gemini voice extraction failed", e)
            Result.failure(IllegalStateException("Gemini API se voice scan nahi hua: " + (e.message ?: "network error") + ". Key sahi paste karein."))
        }
    }

    private fun parseRawJson(rawJson: String): Result<RegisterExtractionOutput> {
        var text = rawJson.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val firstBrace = text.indexOf('{')
        val lastBrace = text.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            text = text.substring(firstBrace, lastBrace + 1)
        }
        val root = JSONObject(text)
        val detectedSheet = root.optString("detectedSheet", root.optString("sheet", "MPR Register"))
        val extracted = LinkedHashMap<String, String>()
        fun addEntry(rawId: Any?, rawVal: Any?) {
            val id = rawId.toString().trim()
            val value = rawVal.toString().trim()
            if (id.isNotEmpty() && value.isNotEmpty() && value != "null" && !MprCalculator.isReadOnlyId(id)) {
                extracted[id] = value
            }
        }
        // Shape A: {"entries":[{"id":"...","value":"..."}]}
        val entriesArray = root.optJSONArray("entries")
        if (entriesArray != null) {
            for (i in 0 until entriesArray.length()) {
                val item = entriesArray.optJSONObject(i) ?: continue
                val id = item.optString("id", item.optString("cell", item.optString("cellId", ""))).trim()
                val value = item.optString("value", item.optString("val", "")).trim()
                addEntry(id, value)
            }
        }
        // Shape B: {"cells":{"s1_...":"25"}} or {"extractedCells":{...}}
        val cellsObj = root.optJSONObject("cells") ?: root.optJSONObject("extractedCells") ?: root.optJSONObject("values")
        if (cellsObj != null) {
            val keys = cellsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                addEntry(k, cellsObj.opt(k))
            }
        }
        // Shape C: flat {"s1_...":"25","s2_...":"19"}
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith("s1_") || k.startsWith("s2_") || k.startsWith("s3_") || k.startsWith("s4_")) {
                addEntry(k, root.opt(k))
            }
        }
        return Result.success(RegisterExtractionOutput(detectedSheet, extracted))
    }

    private suspend fun callDirectGemini(apiKey: String, prompt: String, photos: List<Bitmap>?): String {
        // 3.8-flash is primary (2.0-flash is retired per Google's own 404); 2.5-flash is the only fallback.
        // Fall back only on HTTP 404.
        val modelsToTry = listOf("gemini-3.8-flash", "gemini-2.5-flash")
        var lastError: Exception? = null
        for (modelName in modelsToTry) {
            try {
                return callDirectGeminiWithModel(apiKey, prompt, photos, modelName)
            } catch (e: IllegalStateException) {
                lastError = e
                if (e.message?.contains("404") != true) throw e
            }
        }
        throw IllegalStateException("All Gemini models failed. Last error: " + (lastError?.message ?: "unknown"))
    }

    private suspend fun callDirectGeminiWithModel(apiKey: String, prompt: String, photos: List<Bitmap>?, modelName: String): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/" + modelName + ":generateContent")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 30_000
                readTimeout = 90_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            val parts = org.json.JSONArray()
            parts.put(JSONObject().put("text", prompt))
            if (photos != null) {
                for (bmp in photos) {
                    val scaled = downscaleForUpload(bmp)
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                    val inline = JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", b64)
                    parts.put(JSONObject().put("inlineData", inline))
                }
            }
            val body = JSONObject().apply {
                val contents = org.json.JSONArray()
                contents.put(JSONObject().put("parts", parts))
                put("contents", contents)
                put("generationConfig", JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("temperature", 0.05))
            }
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(bytes) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream.use { String(it.readBytes(), Charsets.UTF_8) }
            conn.disconnect()
            if (code !in 200..299) {
                throw IllegalStateException("Gemini API error $code: $resp")
            }
            val root = JSONObject(resp)
            val cands = root.optJSONArray("candidates")
            if (cands == null || cands.length() == 0) throw IllegalStateException("Gemini returned no candidates: $resp")
            val content = cands.optJSONObject(0)?.optJSONObject("content") ?: throw IllegalStateException("Gemini empty content")
            val cparts = content.optJSONArray("parts") ?: throw IllegalStateException("Gemini empty parts")
            var text = ""
            for (i in 0 until cparts.length()) {
                val t = cparts.optJSONObject(i)?.optString("text")
                if (!t.isNullOrEmpty()) { text = t; break }
            }
            if (text.isBlank()) throw IllegalStateException("Gemini returned empty text")
            text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        }

    private fun downscaleForUpload(src: Bitmap, maxDim: Int = 1400): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val newW = (w * ratio).toInt().coerceAtLeast(1)
        val newH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    private companion object {
        const val TAG = "RegisterAiExtractor"

        val EXTRACTION_PROMPT = """
IMPORTANT SHEET ROUTING: Treatment data must go only to s1_* cells, Sex Sorted Semen data only to s2_* cells, Conventional Semen data only to s3_* cells, Vaccination data only to s4_* cells. Never mix sheets: do NOT put Treatment numbers into breeding or vaccination cells, and do NOT put breeding or vaccination numbers into Treatment cells. Each visible register page belongs to exactly one sheet — map every number on the page only to that sheet's cell IDs.
Analyze the uploaded handwritten or printed Rajasthan Animal Husbandry Department Monthly Progress Report (MPR 2025-26) / veterinary register photo(s).
Extract ALL visible values and map them accurately to the exact editable cell IDs below.
Do NOT emit readonly calculated totals (like row/column totals or net balances). Only emit non-empty editable cells.

SHEET 1 (HEALTH ACTIVITIES - TREATMENT):
- Metadata: "s1_month", "s1_date", "s1_t1_lbl"
- Section 1 Veterinary Institutions ("s1_t1"):
  "s1_t1_c0" (Cattle), "s1_t1_c1" (Buffalo), "s1_t1_c2" (Sheep), "s1_t1_c3" (Goat), "s1_t1_c4" (Equine), "s1_t1_c5" (Camels), "s1_t1_c6" (Other),
  "s1_t1_c8" (Dosing During month A2), "s1_t1_c9" (Dosing Upto month B1), "s1_t1_c10" (Dusting During month A3), "s1_t1_c11" (Dusting Upto month B2),
  "s1_t1_c13" (Total Up to Last Month B3),
  "s1_t1_c15" (Male SC), "s1_t1_c16" (Male ST), "s1_t1_c17" (Male OTH),
  "s1_t1_c19" (Female SC), "s1_t1_c20" (Female ST), "s1_t1_c21" (Female OTH)
- Section 2 Camps ("s1_t2_r1"=Gaushala, "s1_t2_r2"=VHF/VH, "s1_t2_r3"=Sub center, "s1_t2_r4"=DMU, "s1_t2_r5"=Other camps):
  For r=1..5: "s1_t2_r{r}_tgt", "s1_t2_r{r}_cdm", "s1_t2_r{r}_cum", "s1_t2_r{r}_c0".."s1_t2_r{r}_c6", "s1_t2_r{r}_c8".."s1_t2_r{r}_c11", "s1_t2_r{r}_c13", "s1_t2_r{r}_c15".."s1_t2_r{r}_c17", "s1_t2_r{r}_c19".."s1_t2_r{r}_c21"
- Section 3 Outbreaks ("s1_t3_r1".."s1_t3_r4"):
  "s1_t3_r{r}_type", "s1_t3_r{r}_mort", "s1_t3_r{r}_morb", "s1_t3_r{r}_c0".."s1_t3_r{r}_c6", "s1_t3_r{r}_c8", "s1_t3_r{r}_c10".."s1_t3_r{r}_c12", "s1_t3_r{r}_c14".."s1_t3_r{r}_c16"
- Section 4 Cattle Heads & Reg Fees ("s1_t4_r1"=DURING THE MONTH, "s1_t4_r2"=UPTO LAST MONTH):
  "s1_t4_r{r}_c1" (Inst Charged), "s1_t4_r{r}_c2" (Inst Not Charged), "s1_t4_r{r}_c3" (Camps Charged), "s1_t4_r{r}_c4" (Camps Not Charged), "s1_t4_r{r}_c5" (Vacc Charged), "s1_t4_r{r}_c6" (Vacc Not Charged)

SHEET 2 (BREEDING - SEX SORTED SEMEN):
- Metadata: "s2_office", "s2_district", "s2_month"
- Grid rows: r0=AI Done, r1=PD Total Follow up, r2=PD Found +ve, r3=Calf Male, r4=Calf Female, r6=1.Balance 1st April, r7=2.FS Received Distt HQ, r8=3.FS Received Other Inst, r9=4.FS Straws Used, r10=5.FS Straw Issued.
- Columns: c0=AI Target (only for r0), c1=Gir, c2=Rathi, c3=Tharparkar, c4=Sahiwal, c5=Kankrej, c6=Others, c7=HF Cross, c8=Jersy Cross, c9=HF 100%, c10=JR 100%, c12=Murrah Buff, c13=Surti buff, c16=Total upto last month. -> ID: "s2_r{r}_c{c}"
- Fees & Bharat Pashudhan: "s2_f1_dm" (No. AI @70 DM), "s2_f1_um" (UM), "s2_f3_dm" (Doorstep AI @10 DM), "s2_f3_um" (UM), "s2_bp1", "s2_bp2", "s2_bp3", "s2_bp4"
- Beneficiaries: "s2_ben_0_c0" (Male ST DM), "s2_ben_0_c1" (Male SC DM), "s2_ben_0_c2" (Male Gen DM), "s2_ben_0_c4" (Male ST UM), "s2_ben_0_c5" (Male SC UM), "s2_ben_0_c6" (Male Gen UM), "s2_ben_1_c0" (Female ST DM), "s2_ben_1_c1" (Female SC DM), "s2_ben_1_c2" (Female Gen DM), "s2_ben_1_c4" (Female ST UM), "s2_ben_1_c5" (Female SC UM), "s2_ben_1_c6" (Female Gen UM)

SHEET 3 (BREEDING - CONVENTIONAL SEMEN):
- Metadata: "s3_office", "s3_district", "s3_month"
- Grid rows: r0=AI Done, r1=PD Total Follow up, r2=PD Found +ve, r3=Calf Male, r4=Calf Female, r6=Balance 1st April, r7=FS Received during month, r8=FS Straws used during month.
- Columns: same c0..c16 -> ID: "s3_r{r}_c{c}"
- Fees, Castration & Bharat Pashudhan: "s3_f1_dm" (No. AI @50 DM), "s3_f1_um" (UM), "s3_f3_dm" (Doorstep AI @10 DM), "s3_f3_um" (UM), "s3_cas_s_dm", "s3_cas_s_um", "s3_cas_l_dm", "s3_cas_l_um", "s3_bp1", "s3_bp2", "s3_bp3", "s3_bp4"
- Beneficiaries: "s3_ben_0_c0".."s3_ben_1_c6"

SHEET 4 (HEALTH ACTIVITIES - VACCINATION 32-COLUMN):
- Metadata & Targets: "s4_dist", "s4_month", "s4_t_hs", "s4_t_bq", "s4_t_fmd", "s4_t_bru", "s4_t_lsd", "s4_t_et", "s4_t_ppr", "s4_t_arv", "s4_t_csf"
- Row prefixes: "s4_r1" (All Other Institutions), "s4_c1".."s4_c15" (15 camp rows), "s4_out" (In Outbreaks), "s4_tot_lm" (Total Vaccination upto last Month).
- Columns: c2=HS Cattle, c3=HS Buff, c4=BQ Cattle, c5=BQ Buff, c6=FMD Cattle, c7=FMD Buff, c8=FMD Sheep&Goat, c9=FMD Pigs, c10=Brucella Cattle, c11=Brucella Buff, c12=LSD Cattle, c13=ET Sheep, c14=ET Goat, c15=Sheep Pox, c16=PPR Sheep, c17=PPR Goat, c18=ARV Pre-Bite, c19=ARV Post-Bite, c20=ARV Other, c21=CSF Pigs, c22=Others, c24=Male SC, c25=Male ST, c26=Male OTH, c28=Female SC, c29=Female ST, c30=Female OTH. -> ID: "{prefix}_c{c}"
- Vaccine Stock (st0=Balance 1st April, st1=Received Nodal, st2=Received Other, st3=Vaccination during month, st4=Issued Other): "s4_st{s}_c{c}" (for c=2..22)

OUTPUT FORMAT (compulsory): Reply with ONLY valid JSON and nothing else — no markdown, no explanation, no extra text. Use exactly this shape: {"detectedSheet":"Treatment (Sheet 1)","entries":[{"id":"s1_t1_c0","value":"25"},{"id":"s1_t1_c1","value":"4"}]}. Every number you read must appear once in "entries" with its exact cell "id". If a page belongs to one sheet, all its entries use only that sheet's cell IDs (s1_* Treatment, s2_* Sex Sorted, s3_* Conventional, s4_* Vaccination).
        """.trimIndent()

        val VOICE_EXTRACTION_PROMPT = """
IMPORTANT SHEET ROUTING: Treatment data must go only to s1_* cells, Sex Sorted Semen data only to s2_* cells, Conventional Semen data only to s3_* cells, Vaccination data only to s4_* cells. Never mix sheets.
The user has SPOKEN their MPR data (Hindi/English mixed). Convert the spoken words into exact editable cell IDs and values.
Examples: "Treatment mein 25 gay, 4 bhains" -> s1_t1_c0=25, s1_t1_c1=4. "Sex sorted AI mein 19 gir semen" -> s2_r0_c1=19. "Vaccination mein HS 360" -> s4_r1_c2 + s4_r1_c3 etc. for HS cattle/buffalo — split only if the user gave both numbers, otherwise use the cattle column.
Rules:
- Only emit non-empty editable cells with exact IDs from: s1_* (Treatment), s2_* (Sex Sorted), s3_* (Conventional), s4_* (Vaccination), including the same IDs listed in the photo extraction prompt.
- Do NOT emit readonly calculated totals.
- If a spoken number is ambiguous, still map it to the most likely cell and note it in detectedSheet.
- detectedSheet should name the sheet(s) the spoken data belongs to, e.g. "Treatment (Sheet 1)" or "Vaccination (Sheet 4)".
- OUTPUT FORMAT (compulsory): Reply with ONLY valid JSON and nothing else — no markdown, no explanation. Use exactly: {"detectedSheet":"Treatment (Sheet 1)","entries":[{"id":"s1_t1_c0","value":"25"}]}. Every spoken number must appear once in "entries" with its exact cell "id".
        """.trimIndent()
    }
}
