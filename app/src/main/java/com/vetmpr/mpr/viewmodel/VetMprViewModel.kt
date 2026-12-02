package com.vetmpr.mpr.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vetmpr.mpr.data.FormStore
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.RegisterAiExtractor
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.AiExtractionState
import com.vetmpr.mpr.model.CapturedRegisterPhoto
import com.vetmpr.mpr.model.MprKpiSummary
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PendingReview(
    val recognizedText: String,
    val proposedCells: Map<String, String>,
    val detectedSheet: String
)

data class VetMprUiState(
    val activeSheet: MprSheet = MprSheet.TREATMENT,
    val pendingReview: PendingReview? = null,
    val editableCells: Map<String, String> = MprCalculator.defaultInitialCells,
    val computedCells: Map<String, String> = MprCalculator.recalculate(MprCalculator.defaultInitialCells),
    val aiFilledKeys: Set<String> = emptySet(),
    val kpiSummary: MprKpiSummary = MprKpiSummary(),
    val photos: List<CapturedRegisterPhoto> = emptyList(),
    val aiState: AiExtractionState = AiExtractionState.Idle,
    val statusBanner: String = "Sheedon mein data bharein ya register ki photo chunar \"Photo se sheet bharein\" dabayein.",
    val statusIsError: Boolean = false,
    val geminiSaved: Boolean = false
)

class VetMprViewModel(
    private val appContext: Context,
    private val aiExtractor: RegisterAiExtractor
) : ViewModel() {

    private val _uiState = MutableStateFlow(VetMprUiState(geminiSaved = GeminiKeyStore.load(appContext).isNotEmpty()))
    val uiState: StateFlow<VetMprUiState> = _uiState.asStateFlow()

    init {
        // Restore previously saved form data from the phone (new-app persistence).
        val saved = FormStore.load(appContext)
        if (!saved.isNullOrEmpty()) {
            val merged = MprCalculator.defaultInitialCells.toMutableMap()
            merged.putAll(saved)
            val computed = MprCalculator.recalculate(merged)
            _uiState.update {
                it.copy(
                    editableCells = merged,
                    computedCells = computed,
                    kpiSummary = MprCalculator.computeKpiSummary(computed)
                )
            }
        }
    }

    fun selectSheet(sheet: MprSheet) {
        _uiState.update { it.copy(activeSheet = sheet) }
    }

    fun updateCell(cellId: String, rawValue: String) {
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            // v1.4: normalize Devanagari digits to ASCII before storing.
            val cleanedValue = MprCalculator.normalizeDigits(rawValue).trim()
            if (cleanedValue.isEmpty()) merged.remove(cellId) else merged[cellId] = cleanedValue
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            state.copy(
                editableCells = merged,
                computedCells = computed,
                kpiSummary = MprCalculator.computeKpiSummary(computed)
            )
        }
    }

    fun saveGeminiKey(key: String) {
        GeminiKeyStore.save(appContext, key.trim())
        val saved = GeminiKeyStore.load(appContext).isNotEmpty()
        _uiState.update {
            it.copy(
                geminiSaved = saved,
                statusBanner = if (saved) "✅ Key saved — ab photo scan direct Google AI se chalega" else "Key khali hai — offline reader chalega.",
                statusIsError = false
            )
        }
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
                statusBanner = "${combined.size} photo taiyaar hai — ab \"Photo se sheet bharein\" dabayein.",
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
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(currentPhotos.size),
                    statusBanner = "Photo ko padha ja raha hai aur sahi sheet mein data bhara ja raha hai...",
                    statusIsError = false
                )
            }

            val result = aiExtractor.extractFromPhotosSmart(currentPhotos.map { it.bitmap }, GeminiKeyStore.load(appContext))
            result.fold(
                onSuccess = { output -> applyExtraction(output.extractedCells, output.detectedSheet, output.recognizedText) },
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
            _uiState.update { it.copy(aiState = AiExtractionState.Extracting(0), statusBanner = "Likha text padha ja raha hai aur Review banaya ja raha hai...") }
            val result = aiExtractor.extractFromVoice(text)
            result.fold(onSuccess = { out -> applyExtraction(out.extractedCells, out.detectedSheet, out.recognizedText) }, onFailure = { e -> applyFailure(e) })
        }
    }

    fun analyzeVoiceAndFill(transcript: String) {
        if (transcript.trim().isEmpty()) {
            _uiState.update {
                it.copy(
                    statusBanner = "Pehle mic dabakar kuch bole, phir \"Bolkar sahi sheet mein bharein\" dabayein.",
                    statusIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(0),
                    statusBanner = "Boli hui baat padhi ja rahi hai aur sahi sheet mein data bhara ja raha hai...",
                    statusIsError = false
                )
            }

            val result = aiExtractor.extractFromVoice(transcript)
            result.fold(
                onSuccess = { output -> applyExtraction(output.extractedCells, output.detectedSheet, output.recognizedText) },
                onFailure = { err -> applyFailure(err) }
            )
        }
    }

    private fun applyExtraction(extractedCells: Map<String, String>, detectedSheet: String, recognizedText: String = "") {
        if (extractedCells.isEmpty()) {
            val textSnippet = recognizedText.take(300)
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Error("फ़ोटो से कोई आंकड़ा नहीं मिला। दोबारा खींचें या बोलकर भरें।" + if (textSnippet.trim().isNotEmpty()) "\n---\nपढ़ा गया पाठ:\n$textSnippet" else ""),
                    statusBanner = "फ़ोटो से कोई आंकड़ा नहीं मिला — पहले Review खुलेगा, वहाँ आप सही करके Apply दबाएं।",
                    statusIsError = true
                )
            }
            return
        }
        // Expert: review-before-fill — do NOT write to sheet yet
        _uiState.update { state ->
            state.copy(
                pendingReview = PendingReview(recognizedText, extractedCells, detectedSheet),
                aiState = AiExtractionState.Success(0, detectedSheet),
                statusBanner = "${extractedCells.size} खाने मिले — Review में देखें, गलत हो तो सुधारें, फिर Apply दबाएं। अभी Sheet में कुछ नहीं भरा गया है।",
                statusIsError = false
            )
        }
    }

    fun updatePendingCell(cellId: String, value: String) {
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            val m = pr.proposedCells.toMutableMap()
            val cleanedValue = MprCalculator.normalizeDigits(value).trim()
            if (cleanedValue.isEmpty()) m.remove(cellId) else m[cellId]=cleanedValue
            state.copy(pendingReview = pr.copy(proposedCells=m))
        }
    }
    fun removePendingCell(cellId: String) {
        _uiState.update { state ->
            val pr = state.pendingReview ?: return@update state
            val m = pr.proposedCells.toMutableMap(); m.remove(cellId)
            state.copy(pendingReview = pr.copy(proposedCells=m))
        }
    }
    fun discardPending() {
        _uiState.update { it.copy(pendingReview=null, statusBanner="Review रद्द कर दिया गया — Sheet में कुछ नहीं बदला।", statusIsError=false) }
    }
    fun applyPendingReview() {
        val pr = _uiState.value.pendingReview ?: return
        if (pr.proposedCells.isEmpty()) { discardPending(); return }
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            pr.proposedCells.forEach { (id, value) -> merged[id]=MprCalculator.normalizeDigits(value).trim() }
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            val targetSheet = detectSheet(pr.detectedSheet) ?: inferSheetFromCells(pr.proposedCells) ?: state.activeSheet
            val count = pr.proposedCells.size
            state.copy(
                activeSheet = targetSheet,
                editableCells = merged,
                computedCells = computed,
                aiFilledKeys = state.aiFilledKeys + pr.proposedCells.keys,
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                pendingReview = null,
                aiState = AiExtractionState.Success(count, pr.detectedSheet),
                statusBanner = "$count खानों में डेटा भर दिया गया है (Sheet: ${targetSheet.shortTitle})। ${targetSheet.shortTitle} sheet kholi gayi hai — ek baar check karke zaroorat ho to khane sudhaar sakte hain.",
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
                aiState = AiExtractionState.Error(rawMsg),
                statusBanner = rawMsg,
                statusIsError = true
            )
        }
    }

    /** Clears every cell (keeps the default district) and wipes phone storage. */
    fun clearAllData() {
        FormStore.clear(appContext)
        val freshEditable = MprCalculator.defaultInitialCells
        val computed = MprCalculator.recalculate(freshEditable)
        _uiState.update {
            it.copy(
                editableCells = freshEditable,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                photos = emptyList(),
                pendingReview = null,
                aiState = AiExtractionState.Idle,
                statusBanner = "Saara data saaf kar diya gaya hai. Naya bhara shuru karein.",
                statusIsError = false
            )
        }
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

    private fun inferSheetFromCells(cells: Map<String, String>): MprSheet? {
        if (cells.isEmpty()) return null
        val counts = mapOf(
            MprSheet.TREATMENT to cells.keys.count { it.startsWith("s1_") },
            MprSheet.SEX_SORTED to cells.keys.count { it.startsWith("s2_") },
            MprSheet.CONVENTIONAL to cells.keys.count { it.startsWith("s3_") },
            MprSheet.VACCINATION to cells.keys.count { it.startsWith("s4_") }
        )
        val best = counts.maxByOrNull { it.value }?.value ?: 0
        return if (best > 0) counts.entries.first { it.value == best }.key else null
    }

    companion object {
        private const val TAG = "VetMprViewModel"
    }
}
