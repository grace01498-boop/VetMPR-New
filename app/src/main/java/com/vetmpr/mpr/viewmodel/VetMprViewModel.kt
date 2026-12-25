package com.vetmpr.mpr.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vetmpr.mpr.data.AiThinkingMode
import com.vetmpr.mpr.data.FormStore
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.GeminiPhotoReader
import com.vetmpr.mpr.data.OfflineImagePreprocessor
import com.vetmpr.mpr.data.RegisterAiExtractor
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.AiExtractionState
import com.vetmpr.mpr.model.CapturedRegisterPhoto
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprKpiSummary
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class MergeMode {
    REPLACE,
    ADD
}

data class PendingReview(
    val recognizedText: String,
    val proposedCells: Map<String, String>,
    val detectedSheet: String,
    val mergeMode: MergeMode = MergeMode.REPLACE,
    val ocrTotals: Map<String, String> = emptyMap(),
    val lowConfidenceKeys: Set<String> = emptySet()
)

data class VetMprUiState(
    val activeSheet: MprSheet = MprSheet.TREATMENT,
    val scanTargetSheet: MprSheet? = null, // null = Auto Detect
    val pendingReview: PendingReview? = null,
    val editableCells: Map<String, String> = MprCalculator.defaultInitialCells,
    val computedCells: Map<String, String> = MprCalculator.recalculate(MprCalculator.defaultInitialCells),
    val aiFilledKeys: Set<String> = emptySet(),
    val sheetFilledCounts: Map<MprSheet, Int> = emptyMap(),
    val kpiSummary: MprKpiSummary = MprKpiSummary(),
    val photos: List<CapturedRegisterPhoto> = emptyList(),
    val aiState: AiExtractionState = AiExtractionState.Idle,
    val progressText: String = "",
    val statusBanner: String = "बिना API Key के तैयार! फोटो (डायरी या चारों प्रपत्र) चुनें और \"फोटो से शीट भरें\" दबाएं।",
    val statusIsError: Boolean = false,
    val geminiSaved: Boolean = false,
    val maskedKey: String = "",
    val thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
    val isTestingKey: Boolean = false
)

class VetMprViewModel(
    private val appContext: Context,
    private val aiExtractor: RegisterAiExtractor
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        VetMprUiState(
            geminiSaved = GeminiKeyStore.load(appContext).isNotEmpty(),
            maskedKey = GeminiKeyStore.maskedPreview(GeminiKeyStore.load(appContext)),
            thinkingMode = GeminiKeyStore.loadMode(appContext),
            sheetFilledCounts = computeSheetCounts(MprCalculator.defaultInitialCells)
        )
    )
    val uiState: StateFlow<VetMprUiState> = _uiState.asStateFlow()

    init {
        val saved = FormStore.load(appContext)
        if (!saved.isNullOrEmpty()) {
            val merged = MprCalculator.defaultInitialCells.toMutableMap()
            merged.putAll(saved)
            val computed = MprCalculator.recalculate(merged)
            _uiState.update {
                it.copy(
                    editableCells = merged,
                    computedCells = computed,
                    sheetFilledCounts = computeSheetCounts(merged),
                    kpiSummary = MprCalculator.computeKpiSummary(computed)
                )
            }
        }
    }

    fun selectSheet(sheet: MprSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
    }

    fun selectScanTargetSheet(sheet: MprSheet?) {
        _uiState.update {
            it.copy(
                scanTargetSheet = sheet,
                statusBanner = if (sheet == null) {
                    "Scan mode: Auto Detect (चारों प्रपत्र अपने-आप पहचानेंगे)"
                } else {
                    "Scan target set: ${sheet.shortTitle} (${sheet.hindiHint})"
                },
                statusIsError = false
            )
        }
    }

    fun updateCell(cellId: String, rawValue: String) {
        if (MprCalculator.isReadOnlyId(cellId)) return
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            val cleanedValue = MprCalculator.normalizeDigits(rawValue).trim()
            if (cleanedValue.isEmpty()) merged.remove(cellId) else merged[cellId] = cleanedValue
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            state.copy(
                editableCells = merged,
                computedCells = computed,
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(computed)
            )
        }
    }

    fun saveGeminiKey(key: String) {
        val trimmed = key.trim()
        GeminiKeyStore.save(appContext, trimmed)
        val saved = trimmed.isNotEmpty()
        _uiState.update {
            it.copy(
                geminiSaved = saved,
                maskedKey = GeminiKeyStore.maskedPreview(trimmed),
                statusBanner = if (saved) {
                    "✅ Optional Cloud AI Key saved (${GeminiKeyStore.maskedPreview(trimmed)}) — photo, voice aur text mein Gemini 3.8 AI bhi active hai!"
                } else {
                    "Offline Table AI active (bina API key ke Hindi + English + Total Check)."
                },
                statusIsError = false
            )
        }
    }

    fun clearGeminiKey() {
        GeminiKeyStore.clear(appContext)
        _uiState.update {
            it.copy(
                geminiSaved = false,
                maskedKey = "",
                statusBanner = "Cloud AI Key hata di gayi. Ab offline 2D Table + Diary AI chalega.",
                statusIsError = false
            )
        }
    }

    fun setThinkingMode(mode: AiThinkingMode) {
        GeminiKeyStore.saveMode(appContext, mode)
        _uiState.update {
            it.copy(
                thinkingMode = mode,
                statusBanner = "Cloud AI Mode set: ${mode.label}",
                statusIsError = false
            )
        }
    }

    fun testGeminiKey() {
        val key = GeminiKeyStore.load(appContext)
        if (key.isEmpty()) {
            _uiState.update {
                it.copy(statusBanner = "Pehle optional Gemini API key paste karke Save karein.", statusIsError = true)
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingKey = true,
                    statusBanner = "Gemini API key verify ki ja rahi hai...",
                    statusIsError = false
                )
            }
            val result = GeminiPhotoReader.testApiKey(key)
            result.fold(
                onSuccess = { modelUsed ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            statusBanner = "✅ Key sahi hai! Connected model: $modelUsed",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            statusBanner = "❌ Key test fail: ${err.message}",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun setStatusMessage(message: String, isError: Boolean) {
        _uiState.update { it.copy(statusBanner = message, statusIsError = isError) }
    }

    fun onPhotosAdded(bitmaps: List<Bitmap>) {
        if (bitmaps.isEmpty()) return
        val newPhotos = bitmaps.map { bmp ->
            CapturedRegisterPhoto(
                id = UUID.randomUUID().toString(),
                bitmap = bmp,
                label = "Register photo"
            )
        }
        _uiState.update { state ->
            val combined = (state.photos + newPhotos).takeLast(8)
            state.copy(
                photos = combined,
                statusBanner = "${combined.size} फोटो तैयार हैं — अब \"${if (combined.size > 1) "${combined.size} फोटो से चारों शीट भरें" else "फोटो से शीट भरें"}\" दबाएं।",
                statusIsError = false
            )
        }
    }

    fun rotatePhoto90(photoId: String) {
        _uiState.update { state ->
            val updated = state.photos.map { p ->
                if (p.id == photoId) p.copy(bitmap = OfflineImagePreprocessor.rotate(p.bitmap, 90f)) else p
            }
            state.copy(
                photos = updated,
                statusBanner = "फोटो 90° घुमा दी गई।",
                statusIsError = false
            )
        }
    }

    fun onPhotoRemoved(photoId: String) {
        _uiState.update { state ->
            val remaining = state.photos.filterNot { it.id == photoId }
            state.copy(photos = remaining)
        }
    }

    fun clearPhotos() {
        _uiState.update {
            it.copy(
                photos = emptyList(),
                statusBanner = "Photos hata diye gaye. Naye photo chunein.",
                statusIsError = false
            )
        }
    }

    fun analyzePhotosAndFill() {
        val currentPhotos = _uiState.value.photos
        if (currentPhotos.isEmpty()) {
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Error("Pehle photo chunein ya camera se photo kheenchein."),
                    statusBanner = "Pehle photo chunein ya camera se photo kheenchein.",
                    statusIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            val apiKey = GeminiKeyStore.load(appContext)
            val mode = _uiState.value.thinkingMode
            val target = _uiState.value.scanTargetSheet
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(currentPhotos.size),
                    progressText = if (apiKey.isNotEmpty()) {
                        "Cloud AI: फ़ोटो 1/${currentPhotos.size}..."
                    } else {
                        "Offline Table AI: फ़ोटो 1/${currentPhotos.size}..."
                    },
                    statusBanner = "${currentPhotos.size} फोटो साफ/सीधी करके पढ़ी जा रही हैं और चारों प्रपत्रों के टोटल चेक हो रहे हैं...",
                    statusIsError = false
                )
            }

            val result = aiExtractor.extractFromPhotosSmart(
                photos = currentPhotos.map { it.bitmap },
                apiKey = apiKey,
                thinkingMode = mode,
                targetSheet = target,
                onProgress = { curr, total ->
                    _uiState.update { st ->
                        st.copy(
                            progressText = if (apiKey.isNotEmpty()) {
                                "Cloud AI: फ़ोटो $curr/$total..."
                            } else {
                                "Offline Table AI: फ़ोटो $curr/$total..."
                            }
                        )
                    }
                }
            )
            result.fold(
                onSuccess = { output ->
                    applyExtraction(
                        extractedCells = output.extractedCells,
                        detectedSheet = output.detectedSheet,
                        recognizedText = output.recognizedText,
                        ocrTotals = output.ocrTotals,
                        lowConfidenceKeys = output.lowConfidenceKeys
                    )
                },
                onFailure = { err -> applyFailure(err) }
            )
        }
    }

    fun analyzeTextAndReview(text: String) {
        if (text.trim().isEmpty()) {
            _uiState.update { it.copy(statusBanner = "Pehle kuch likhein ya paste karein.", statusIsError = true) }
            return
        }
        viewModelScope.launch {
            val apiKey = GeminiKeyStore.load(appContext)
            val target = _uiState.value.scanTargetSheet
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(0),
                    progressText = if (apiKey.isNotEmpty()) "Cloud AI text padh raha hai..." else "Text padha ja raha hai...",
                    statusBanner = "Likha text padha ja raha hai aur sahi proforma mein Review banaya ja raha hai...",
                    statusIsError = false
                )
            }
            val result = aiExtractor.extractFromTextSmart(text, apiKey, target)
            result.fold(
                onSuccess = { out ->
                    applyExtraction(
                        extractedCells = out.extractedCells,
                        detectedSheet = out.detectedSheet,
                        recognizedText = out.recognizedText,
                        ocrTotals = out.ocrTotals,
                        lowConfidenceKeys = out.lowConfidenceKeys
                    )
                },
                onFailure = { e -> applyFailure(e) }
            )
        }
    }

    fun analyzeVoiceAndFill(transcript: String) {
        if (transcript.trim().isEmpty()) {
            _uiState.update {
                it.copy(
                    statusBanner = "Pehle mic dabakar kuch bole, phir \"बोलकर सही शीट में भरें\" दबाएं।",
                    statusIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            val apiKey = GeminiKeyStore.load(appContext)
            val target = _uiState.value.scanTargetSheet
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(0),
                    progressText = if (apiKey.isNotEmpty()) "Cloud AI voice padh raha hai..." else "Voice padhi ja rahi hai...",
                    statusBanner = "Boli hui baat padhi ja rahi hai aur sahi sheet mein data banaya ja raha hai...",
                    statusIsError = false
                )
            }

            val result = aiExtractor.extractFromTextSmart(transcript, apiKey, target)
            result.fold(
                onSuccess = { output ->
                    applyExtraction(
                        extractedCells = output.extractedCells,
                        detectedSheet = output.detectedSheet,
                        recognizedText = output.recognizedText,
                        ocrTotals = output.ocrTotals,
                        lowConfidenceKeys = output.lowConfidenceKeys
                    )
                },
                onFailure = { err -> applyFailure(err) }
            )
        }
    }

    private fun applyExtraction(
        extractedCells: Map<String, String>,
        detectedSheet: String,
        recognizedText: String = "",
        ocrTotals: Map<String, String> = emptyMap(),
        lowConfidenceKeys: Set<String> = emptySet()
    ) {
        val validCells = extractedCells.filterKeys { MprFieldLabels.isValidEditableCellId(it) }
        if (validCells.isEmpty()) {
            val textSnippet = recognizedText.take(300)
            val errMsg = "फ़ोटो से कोई आंकड़ा नहीं मिला। साफ़ फोटो चुनें, घुमी हो तो ↻ Rotate करें, या ऊपर Sheet chip से प्रपत्र चुनकर दोबारा दबाएं।" +
                if (textSnippet.isNotBlank()) "\n---\n$textSnippet" else ""
            _uiState.update {
                it.copy(
                    progressText = "",
                    aiState = AiExtractionState.Error(errMsg),
                    statusBanner = errMsg,
                    statusIsError = true
                )
            }
            return
        }
        val grouped = validCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }
            .groupingBy { it }.eachCount()
            .entries.sortedBy { it.key.index }
            .joinToString(", ") { "${it.key.shortTitle} (${it.value})" }
        _uiState.update { state ->
            state.copy(
                progressText = "",
                pendingReview = PendingReview(
                    recognizedText = recognizedText,
                    proposedCells = validCells,
                    detectedSheet = detectedSheet,
                    mergeMode = MergeMode.REPLACE,
                    ocrTotals = ocrTotals,
                    lowConfidenceKeys = lowConfidenceKeys
                ),
                aiState = AiExtractionState.Success(0, detectedSheet),
                statusBanner = "${validCells.size} खाने मिले: $grouped — Review में Photo-vs-App टोटल जांचकर Apply दबाएं।",
                statusIsError = false
            )
        }
    }

    fun updatePendingCell(cellId: String, value: String) {
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            val m = pr.proposedCells.toMutableMap()
            val cleanedValue = if (MprFieldLabels.isTextField(cellId)) {
                MprCalculator.normalizeDigits(value).trim()
            } else {
                MprCalculator.normalizeDigits(value).filter { it.isDigit() || it == '.' || it == '-' || it == '+' }.trim()
            }
            if (cleanedValue.isEmpty()) m.remove(cellId) else m[cellId] = cleanedValue
            val remainingLow = pr.lowConfidenceKeys - cellId
            state.copy(pendingReview = pr.copy(proposedCells = m, lowConfidenceKeys = remainingLow))
        }
    }

    fun removePendingCell(cellId: String) {
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            val m = pr.proposedCells.toMutableMap()
            m.remove(cellId)
            state.copy(pendingReview = pr.copy(proposedCells = m, lowConfidenceKeys = pr.lowConfidenceKeys - cellId))
        }
    }

    fun setPendingMergeMode(mode: MergeMode) {
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            state.copy(pendingReview = pr.copy(mergeMode = mode))
        }
    }

    /** Allows 1-tap swap between Sex Sorted (s2_) and Conventional (s3_) inside Review dialog. */
    fun remapPendingBreedingSheet(toSheet: MprSheet) {
        val toPrefix = when (toSheet) {
            MprSheet.SEX_SORTED -> "s2"
            MprSheet.CONVENTIONAL -> "s3"
            else -> return
        }
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            val updated = LinkedHashMap<String, String>()
            val updatedTotals = LinkedHashMap<String, String>()
            val updatedLow = LinkedHashSet<String>()
            pr.proposedCells.forEach { (id, v) ->
                if (id.startsWith("s2_") || id.startsWith("s3_")) {
                    val mapped = MprFieldLabels.remapBreedingCell(id, toPrefix)
                    if (mapped != null && MprFieldLabels.isValidEditableCellId(mapped)) {
                        updated[mapped] = v
                        if (id in pr.lowConfidenceKeys) updatedLow.add(mapped)
                    }
                } else {
                    updated[id] = v
                    if (id in pr.lowConfidenceKeys) updatedLow.add(id)
                }
            }
            pr.ocrTotals.forEach { (id, v) ->
                if (id.startsWith("s2_") || id.startsWith("s3_")) {
                    val mapped = MprFieldLabels.remapBreedingCell(id, toPrefix)
                    if (mapped != null) updatedTotals[mapped] = v else updatedTotals[id] = v
                } else {
                    updatedTotals[id] = v
                }
            }
            val sheets = updated.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
                .sortedBy { it.index }.joinToString(" + ") { it.shortTitle }
            state.copy(
                pendingReview = pr.copy(
                    proposedCells = updated,
                    ocrTotals = updatedTotals,
                    lowConfidenceKeys = updatedLow,
                    detectedSheet = sheets.ifBlank { toSheet.shortTitle }
                )
            )
        }
    }

    fun discardPending() {
        _uiState.update {
            it.copy(
                pendingReview = null,
                statusBanner = "Review रद्द कर दिया गया — Sheet में कुछ नहीं बदला।",
                statusIsError = false
            )
        }
    }

    fun applyPendingReview() {
        val pr = _uiState.value.pendingReview ?: return
        if (pr.proposedCells.isEmpty()) {
            discardPending()
            return
        }
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            val appliedKeys = LinkedHashSet<String>()

            pr.proposedCells.forEach { (id, rawVal) ->
                if (!MprFieldLabels.isValidEditableCellId(id)) return@forEach
                val cleaned = MprCalculator.normalizeDigits(rawVal).trim()
                if (cleaned.isEmpty()) return@forEach
                if (pr.mergeMode == MergeMode.ADD && !MprFieldLabels.isTextField(id)) {
                    val existing = MprCalculator.parseNumber(merged[id])
                    val incoming = MprCalculator.parseNumber(cleaned)
                    merged[id] = MprCalculator.formatNum(existing + incoming)
                } else {
                    merged[id] = if (MprFieldLabels.isTextField(id)) cleaned else MprCalculator.formatNum(MprCalculator.parseNumber(cleaned))
                }
                appliedKeys.add(id)
            }

            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)

            val sheetBreakdown = appliedKeys
                .mapNotNull { MprFieldLabels.sheetFor(it) }
                .groupingBy { it }.eachCount()
                .entries.sortedBy { it.key.index }

            val targetSheet = sheetBreakdown.firstOrNull()?.key
                ?: detectSheet(pr.detectedSheet)
                ?: state.activeSheet
            val breakdownText = sheetBreakdown.joinToString(", ") { "${it.key.shortTitle} (${it.value})" }
            val modeText = if (pr.mergeMode == MergeMode.ADD) "जोड़कर (+)" else "अपडेट करके"

            state.copy(
                activeSheet = targetSheet,
                editableCells = merged,
                computedCells = computed,
                aiFilledKeys = state.aiFilledKeys + appliedKeys,
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                pendingReview = null,
                aiState = AiExtractionState.Success(appliedKeys.size, breakdownText),
                statusBanner = "✅ ${appliedKeys.size} खाने $modeText भरे गए — $breakdownText।",
                statusIsError = false
            )
        }
    }

    private fun applyFailure(err: Throwable) {
        if (err is CancellationException) throw err
        val rawMsg = err.localizedMessage ?: "Photo extraction failed. Please try again."
        Log.e(TAG, "AI extraction failed", err)
        _uiState.update {
            it.copy(
                progressText = "",
                aiState = AiExtractionState.Error(rawMsg),
                statusBanner = rawMsg,
                statusIsError = true
            )
        }
    }

    fun clearAllData() {
        FormStore.clear(appContext)
        val freshEditable = MprCalculator.defaultInitialCells
        val computed = MprCalculator.recalculate(freshEditable)
        _uiState.update {
            it.copy(
                editableCells = freshEditable,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(freshEditable),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                photos = emptyList(),
                pendingReview = null,
                progressText = "",
                aiState = AiExtractionState.Idle,
                statusBanner = "Saara data saaf kar diya gaya hai. Naya bharna shuru karein.",
                statusIsError = false
            )
        }
    }

    private fun computeSheetCounts(cells: Map<String, String>): Map<MprSheet, Int> {
        val counts = mutableMapOf<MprSheet, Int>()
        MprSheet.entries.forEach { counts[it] = 0 }
        cells.forEach { (k, v) ->
            if (v.isBlank()) return@forEach
            val sheet = MprFieldLabels.sheetFor(k) ?: return@forEach
            if (k == "s4_dist" && v == "Sri Ganganagar") return@forEach
            counts[sheet] = (counts[sheet] ?: 0) + 1
        }
        return counts
    }

    private fun detectSheet(detectedSheet: String): MprSheet? {
        val s = detectedSheet.lowercase()
        return when {
            s.contains("vacc") || s.contains("टीका") || s.contains("टीकाकरण") -> MprSheet.VACCINATION
            s.contains("sex") || s.contains("sorted") || s.contains("सॉर्ट") -> MprSheet.SEX_SORTED
            s.contains("conventional") || s.contains("कन्वेंशनल") -> MprSheet.CONVENTIONAL
            s.contains("treat") || s.contains("उपचार") -> MprSheet.TREATMENT
            else -> null
        }
    }

    companion object {
        private const val TAG = "VetMprViewModel"
    }
}
