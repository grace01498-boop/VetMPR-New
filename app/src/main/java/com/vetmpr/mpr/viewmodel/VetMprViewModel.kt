package com.vetmpr.mpr.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vetmpr.mpr.data.FormStore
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

data class VetMprUiState(
    val activeSheet: MprSheet = MprSheet.TREATMENT,
    val editableCells: Map<String, String> = MprCalculator.defaultInitialCells,
    val computedCells: Map<String, String> = MprCalculator.recalculate(MprCalculator.defaultInitialCells),
    val aiFilledKeys: Set<String> = emptySet(),
    val kpiSummary: MprKpiSummary = MprKpiSummary(),
    val photos: List<CapturedRegisterPhoto> = emptyList(),
    val aiState: AiExtractionState = AiExtractionState.Idle,
    val statusBanner: String = "Sheedon mein data bharein ya register ki photo chunar \"Photo se sheet bharein\" dabayein.",
    val statusIsError: Boolean = false
)

class VetMprViewModel(
    private val appContext: Context,
    private val aiExtractor: RegisterAiExtractor
) : ViewModel() {

    private val _uiState = MutableStateFlow(VetMprUiState())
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
            if (rawValue.trim().isEmpty()) merged.remove(cellId) else merged[cellId] = rawValue
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            state.copy(
                editableCells = merged,
                computedCells = computed,
                kpiSummary = MprCalculator.computeKpiSummary(computed)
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

            val result = aiExtractor.extractFromPhotos(currentPhotos.map { it.bitmap })
            result.fold(
                onSuccess = { output -> applyExtraction(output.extractedCells, output.detectedSheet) },
                onFailure = { err -> applyFailure(err) }
            )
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
                onSuccess = { output -> applyExtraction(output.extractedCells, output.detectedSheet) },
                onFailure = { err -> applyFailure(err) }
            )
        }
    }

    private fun applyExtraction(extractedCells: Map<String, String>, detectedSheet: String) {
        if (extractedCells.isEmpty()) {
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Error("Photo mein koi data padha nahi gaya. Saaf photo phir try karein."),
                    statusBanner = "Photo mein koi data padha nahi gaya. Saaf, seedhi photo phir try karein — ya sheet mein seedha bhar dein.",
                    statusIsError = true
                )
            }
            return
        }
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            extractedCells.forEach { (id, value) ->
                merged[id] = value
            }
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            val targetSheet = detectSheet(detectedSheet)
                ?: inferSheetFromCells(extractedCells)
                ?: state.activeSheet
            val count = extractedCells.size
            state.copy(
                activeSheet = targetSheet,
                editableCells = merged,
                computedCells = computed,
                aiFilledKeys = state.aiFilledKeys + extractedCells.keys,
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                aiState = AiExtractionState.Success(count, detectedSheet),
                statusBanner = "Ho gaya! $count khaanon mein data bhar diya gaya hai. ${targetSheet.shortTitle} sheet kholi gayi hai — baki bharap bhi sabhi sheeton mein hai.",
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
