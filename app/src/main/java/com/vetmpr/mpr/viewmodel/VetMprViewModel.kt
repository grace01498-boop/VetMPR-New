package com.vetmpr.mpr.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vetmpr.mpr.data.AiThinkingMode
import com.vetmpr.mpr.data.ArchiveBackupStore
import com.vetmpr.mpr.data.ArchivedMonth
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore
import com.vetmpr.mpr.data.FormStore
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.GeminiPhotoReader
import com.vetmpr.mpr.data.MprArchiveStore
import com.vetmpr.mpr.data.OfflineImagePreprocessor
import com.vetmpr.mpr.data.RegisterAiExtractor
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprMonthRecord
import com.vetmpr.mpr.model.AiExtractionState
import com.vetmpr.mpr.model.CapturedRegisterPhoto
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprKpiSummary
import com.vetmpr.mpr.model.MprSchemaSpec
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
    val scanTargetSheet: MprSheet? = null, // null = Auto Detect across all 4 proformas
    val pendingReview: PendingReview? = null,
    val editableCells: Map<String, String> = MprCalculator.defaultInitialCells,
    val computedCells: Map<String, String> = MprCalculator.recalculate(MprCalculator.defaultInitialCells),
    val aiFilledKeys: Set<String> = emptySet(),
    val sheetFilledCounts: Map<MprSheet, Int> = emptyMap(),
    val kpiSummary: MprKpiSummary = MprKpiSummary(),
    val photos: List<CapturedRegisterPhoto> = emptyList(),
    val aiState: AiExtractionState = AiExtractionState.Idle,
    val progressText: String = "",
    val statusBanner: String = "रफ लिखे हुए पेज या रजिस्टर की फोटो खींचें / चुनें — डेटा चारों प्रपत्रों में अपने-आप भर जाएगा।",
    val statusIsError: Boolean = false,
    val geminiSaved: Boolean = false,
    val maskedKey: String = "",
    val keyVerified: Boolean = false,
    val verifiedModel: String = "",
    val thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
    val isTestingKey: Boolean = false,
    val serverProxyUrl: String = "",
    val serverProxyActive: Boolean = false,
    val archivedRecords: List<MprMonthRecord> = emptyList(),
    val canUndo: Boolean = false,
    val undoLabel: String = ""
)

class VetMprViewModel(
    private val appContext: Context,
    private val aiExtractor: RegisterAiExtractor
) : ViewModel() {

    private var undoSnapshot: Pair<Map<String, String>, Set<String>>? = null

    private val initialKey = GeminiKeyStore.load(appContext)
    private val initialProxy = GeminiKeyStore.loadProxyUrl(appContext)
    private val _uiState = MutableStateFlow(
        VetMprUiState(
            geminiSaved = initialKey.isNotEmpty(),
            maskedKey = GeminiKeyStore.maskedPreview(initialKey),
            keyVerified = GeminiKeyStore.isVerified(appContext),
            verifiedModel = GeminiKeyStore.verifiedModel(appContext),
            thinkingMode = GeminiKeyStore.loadMode(appContext),
            serverProxyUrl = initialProxy,
            serverProxyActive = initialProxy.isNotEmpty(),
            archivedRecords = MprArchiveStore.list(appContext),
            sheetFilledCounts = computeSheetCounts(MprCalculator.defaultInitialCells)
        )
    )
    val uiState: StateFlow<VetMprUiState> = _uiState.asStateFlow()

    init {
        val saved = FormStore.load(appContext)
        if (!saved.isNullOrEmpty()) {
            val merged = MprCalculator.defaultInitialCells.toMutableMap()
            merged.putAll(saved)
            // Backfill shared meta fields if older saved data exists
            if (merged["meta_district"].isNullOrBlank()) {
                val d = merged["s4_dist"].orEmpty().ifBlank { merged["s2_district"].orEmpty() }.ifBlank { merged["s3_district"].orEmpty() }
                if (d.isNotBlank()) merged["meta_district"] = d
            }
            if (merged["meta_center"].isNullOrBlank()) {
                val c = merged["s1_t1_lbl"].orEmpty().ifBlank { merged["s2_office"].orEmpty() }.ifBlank { merged["s3_office"].orEmpty() }
                if (c.isNotBlank()) merged["meta_center"] = c
            }
            // Ensure current loaded month is also indexed in the monthly archive
            MprArchiveStore.saveCurrentMonth(appContext, merged)
            val computed = MprCalculator.recalculate(merged)
            _uiState.update {
                it.copy(
                    editableCells = merged,
                    computedCells = computed,
                    archivedRecords = MprArchiveStore.list(appContext),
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
                    "Scan target: ${sheet.shortTitle} (${sheet.hindiHint})"
                },
                statusIsError = false
            )
        }
    }

    // ==================== SHARED CENTRE PROFILE (SYNCS ALL 4 SHEETS) ====================

    fun updateCenterName(value: String) = updateSyncedMeta(
        primaryKey = "meta_center",
        value = value,
        mirrorKeys = listOf("s1_t1_lbl", "s2_office", "s3_office", "s5_office", "s6_office")
    )

    fun updateDistrict(value: String) = updateSyncedMeta(
        primaryKey = "meta_district",
        value = value,
        mirrorKeys = listOf("s2_district", "s3_district", "s4_dist")
    )

    fun updateBlock(value: String) = updateSyncedMeta(
        primaryKey = "meta_block",
        value = value,
        mirrorKeys = emptyList()
    )

    fun updateAllMonths(month: String) = updateSyncedMeta(
        primaryKey = "meta_month",
        value = month,
        mirrorKeys = listOf("s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")
    )

    fun updateSharedDate(date: String) = updateSyncedMeta(
        primaryKey = "meta_date",
        value = date,
        mirrorKeys = listOf("s1_date", "s5_date")
    )

    private fun updateSyncedMeta(primaryKey: String, value: String, mirrorKeys: List<String>) {
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            val cleaned = value.trim()
            if (cleaned.isEmpty()) {
                merged.remove(primaryKey)
                mirrorKeys.forEach { merged.remove(it) }
            } else {
                merged[primaryKey] = cleaned
                mirrorKeys.forEach { merged[it] = cleaned }
            }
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

    fun updateCell(cellId: String, rawValue: String) {
        if (MprCalculator.isReadOnlyId(cellId)) return
        _uiState.update { state ->
            val merged = state.editableCells.toMutableMap()
            val cleanedValue = MprCalculator.normalizeDigits(rawValue).trim()
            if (cleanedValue.isEmpty()) merged.remove(cellId) else merged[cellId] = cleanedValue
            // Keep shared meta mirror in sync when edited from individual sheet header
            when (cellId) {
                "s1_t1_lbl", "s2_office", "s3_office", "s5_office", "s6_office" -> {
                    if (cleanedValue.isNotEmpty()) merged["meta_center"] = cleanedValue
                }
                "s2_district", "s3_district", "s4_dist" -> {
                    if (cleanedValue.isNotEmpty()) merged["meta_district"] = cleanedValue
                }
                "s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month" -> {
                    if (cleanedValue.isNotEmpty()) merged["meta_month"] = cleanedValue
                }
                "s1_date", "s5_date" -> {
                    if (cleanedValue.isNotEmpty()) merged["meta_date"] = cleanedValue
                }
            }
            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            MprArchiveStore.saveCurrentMonth(appContext, merged)
            val updatedAiKeys = if (cleanedValue.isEmpty()) state.aiFilledKeys - cellId else state.aiFilledKeys
            state.copy(
                editableCells = merged,
                computedCells = computed,
                aiFilledKeys = updatedAiKeys,
                archivedRecords = MprArchiveStore.list(appContext),
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(computed)
            )
        }
    }

    // ==================== ONE-TIME CLOUD AI KEY (SAVES PERMANENTLY) ====================

    fun saveGeminiKey(key: String) {
        val clean = GeminiKeyStore.save(appContext, key)
        if (clean.isEmpty()) {
            _uiState.update {
                it.copy(
                    geminiSaved = false,
                    maskedKey = "",
                    keyVerified = false,
                    verifiedModel = "",
                    isTestingKey = false,
                    statusBanner = "API Key खाली है — कृपया Google AI Studio से Key कॉपी करके पेस्ट करें।",
                    statusIsError = true
                )
            }
            return
        }
        val masked = GeminiKeyStore.maskedPreview(clean)
        _uiState.update {
            it.copy(
                geminiSaved = true,
                maskedKey = masked,
                keyVerified = false,
                verifiedModel = "",
                isTestingKey = true,
                statusBanner = "Key स्थायी रूप से सेव हो गई ($masked) — ऑटो-वेरिफाई हो रहा है...",
                statusIsError = false
            )
        }
        // Auto-verify right away in the same tap; NEVER clear the saved key on network errors.
        viewModelScope.launch {
            val result = GeminiPhotoReader.testApiKey(clean)
            result.fold(
                onSuccess = { modelUsed ->
                    GeminiKeyStore.markVerified(appContext, modelUsed)
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = true,
                            verifiedModel = modelUsed,
                            statusBanner = "✅ AI चालू हो गया ($modelUsed • $masked) — अब बार-बार Key डालने की ज़रूरत नहीं!",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = false,
                            statusBanner = "Key सेव है ($masked), पर अभी वेरिफाई नहीं हुई: ${err.message}",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun clearGeminiKey() {
        GeminiKeyStore.clear(appContext)
        _uiState.update {
            it.copy(
                geminiSaved = false,
                maskedKey = "",
                keyVerified = false,
                verifiedModel = "",
                isTestingKey = false,
                statusBanner = "Cloud AI Key हटा दी गई। Server AI URL या नई Key सेव करें, या Offline Table AI इस्तेमाल करें।",
                statusIsError = false
            )
        }
    }

    fun saveServerProxyUrl(url: String) {
        val clean = GeminiKeyStore.saveProxyUrl(appContext, url)
        if (clean.isEmpty()) {
            _uiState.update {
                it.copy(
                    serverProxyUrl = "",
                    serverProxyActive = false,
                    statusBanner = "सही https:// Server URL डालें (उदाहरण: https://vetmpr-ai-proxy-xxx.a.run.app)।",
                    statusIsError = true
                )
            }
            return
        }
        _uiState.update {
            it.copy(
                serverProxyUrl = clean,
                serverProxyActive = true,
                isTestingKey = true,
                statusBanner = "Server AI URL सेव हो गया — कनेक्शन जाँचा जा रहा है...",
                statusIsError = false
            )
        }
        viewModelScope.launch {
            val res = GeminiPhotoReader.testProxy(clean)
            res.fold(
                onSuccess = { label ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = true,
                            verifiedModel = label,
                            statusBanner = "✅ $label चालू है — अब फोन में कभी API Key डालने की ज़रूरत नहीं!",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = false,
                            statusBanner = "Server URL सेव है, पर जाँच असफल: ${err.message}",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun clearServerProxyUrl() {
        GeminiKeyStore.clearProxyUrl(appContext)
        val defaultProxy = GeminiKeyStore.loadProxyUrl(appContext)
        _uiState.update {
            it.copy(
                serverProxyUrl = defaultProxy,
                serverProxyActive = defaultProxy.isNotEmpty(),
                statusBanner = if (defaultProxy.isNotEmpty()) {
                    "कस्टम URL हटाया गया — डिफ़ॉल्ट Server AI फिर सक्रिय।"
                } else {
                    "Server AI URL हटाया गया।"
                },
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
                it.copy(statusBanner = "पहले Google AI API Key पेस्ट करके Save & Activate दबाएं।", statusIsError = true)
            }
            return
        }
        val masked = GeminiKeyStore.maskedPreview(key)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingKey = true,
                    statusBanner = "AI Key ($masked) वेरिफाई की जा रही है...",
                    statusIsError = false
                )
            }
            val result = GeminiPhotoReader.testApiKey(key)
            result.fold(
                onSuccess = { modelUsed ->
                    GeminiKeyStore.markVerified(appContext, modelUsed)
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = true,
                            verifiedModel = modelUsed,
                            statusBanner = "✅ Key वेरिफाइड है! Connected model: $modelUsed ($masked)",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTestingKey = false,
                            keyVerified = false,
                            statusBanner = "⚠ Key सेव है ($masked), जाँच असफल: ${err.message}",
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

    // ==================== SINGLE ENTRY: PHOTO CAPTURE & UPLOAD ====================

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
                statusBanner = "Photos hata diye gaye. Naye photo kheenchein ya chunein.",
                statusIsError = false
            )
        }
    }

    fun analyzePhotosAndFill() {
        val currentPhotos = _uiState.value.photos
        if (currentPhotos.isEmpty()) {
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Error("Pehle photo kheenchein ya gallery se chunein."),
                    statusBanner = "Pehle photo kheenchein ya gallery se chunein.",
                    statusIsError = true
                )
            }
            return
        }

        viewModelScope.launch {
            val apiKey = GeminiKeyStore.load(appContext)
            val proxyUrl = GeminiKeyStore.loadProxyUrl(appContext)
            val hasCloud = proxyUrl.isNotEmpty() || apiKey.isNotEmpty()
            val mode = _uiState.value.thinkingMode
            val target = _uiState.value.scanTargetSheet
            val progressPrefix = when {
                proxyUrl.isNotEmpty() -> "Server AI"
                apiKey.isNotEmpty() -> "Cloud AI"
                else -> "Offline Table AI"
            }
            _uiState.update {
                it.copy(
                    aiState = AiExtractionState.Extracting(currentPhotos.size),
                    progressText = "$progressPrefix: फ़ोटो 1/${currentPhotos.size}...",
                    statusBanner = if (hasCloud) {
                        "${currentPhotos.size} फोटो AI से पढ़ी जा रही हैं और चारों प्रपत्रों के टोटल चेक हो रहे हैं..."
                    } else {
                        "${currentPhotos.size} फोटो साफ/सीधी करके पढ़ी जा रही हैं और चारों प्रपत्रों के टोटल चेक हो रहे हैं..."
                    },
                    statusIsError = false
                )
            }

            val result = aiExtractor.extractFromPhotosSmart(
                photos = currentPhotos.map { it.bitmap },
                apiKey = apiKey,
                thinkingMode = mode,
                targetSheet = target,
                proxyUrl = proxyUrl,
                onProgress = { curr, total ->
                    _uiState.update { st ->
                        st.copy(progressText = "$progressPrefix: फ़ोटो $curr/$total...")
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
            val errMsg = "फ़ोटो से कोई आंकड़ा नहीं मिला। साफ़ फोटो लें, तिरछी हो तो ↻ Rotate करें, या ऊपर Sheet chip से प्रपत्र चुनकर दोबारा दबाएं।" +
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
            undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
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

            // If photo extracted a month/date, sync it to shared Centre header too
            val anyMonth = listOf("s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")
                .firstNotNullOfOrNull { merged[it]?.takeIf { v -> v.isNotBlank() && it in appliedKeys } }
            if (anyMonth != null) {
                merged["meta_month"] = anyMonth
            }
            val anyDate = listOf("s1_date", "s5_date")
                .firstNotNullOfOrNull { merged[it]?.takeIf { v -> v.isNotBlank() && it in appliedKeys } }
            if (anyDate != null) {
                merged["meta_date"] = anyDate
            }

            val computed = MprCalculator.recalculate(merged)
            FormStore.save(appContext, merged)
            val savedRec = MprArchiveStore.saveCurrentMonth(appContext, merged)
            val updatedArchive = MprArchiveStore.list(appContext)

            val sheetBreakdown = appliedKeys
                .mapNotNull { MprFieldLabels.sheetFor(it) }
                .groupingBy { it }.eachCount()
                .entries.sortedBy { it.key.index }

            val targetSheet = if (sheetBreakdown.any { it.key == state.activeSheet }) {
                state.activeSheet
            } else {
                sheetBreakdown.firstOrNull()?.key
                    ?: detectSheet(pr.detectedSheet)
                    ?: state.activeSheet
            }
            val breakdownText = sheetBreakdown.joinToString(", ") { "${it.key.shortTitle} (${it.value})" }
            val modeText = if (pr.mergeMode == MergeMode.ADD) "जोड़कर (+)" else "अपडेट करके"
            val archNote = savedRec?.let { " • रिकॉर्ड सेव: ${it.label}" }.orEmpty()

            state.copy(
                activeSheet = targetSheet,
                editableCells = merged,
                computedCells = computed,
                aiFilledKeys = state.aiFilledKeys + appliedKeys,
                archivedRecords = updatedArchive,
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                pendingReview = null,
                canUndo = true,
                undoLabel = "पिछला डेटा वापस लाएं (फ़ोटो से पहले वाला)",
                aiState = AiExtractionState.Success(appliedKeys.size, breakdownText),
                statusBanner = "✅ ${appliedKeys.size} खाने $modeText भरे गए — $breakdownText$archNote।",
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

    /** Clears ONLY the currently selected sheet while preserving all other 5 sheets & Centre profile. */
    fun clearActiveSheet() {
        val state = _uiState.value
        val sheet = state.activeSheet
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val prefix = when (sheet) {
            MprSheet.TREATMENT -> "s1_"
            MprSheet.SEX_SORTED -> "s2_"
            MprSheet.CONVENTIONAL -> "s3_"
            MprSheet.VACCINATION -> "s4_"
            MprSheet.AMOUNT_DEPOSIT -> "s5_"
            MprSheet.ATTENDANCE -> "s6_"
        }
        val kept = state.editableCells.toMutableMap()
        val keysToRemove = kept.keys.filter { it.startsWith(prefix) }
        keysToRemove.forEach { kept.remove(it) }

        // Restore synced Centre header fields so PDF/sheet headers stay consistent.
        val center = kept["meta_center"].orEmpty()
        val district = kept["meta_district"].orEmpty()
        val month = kept["meta_month"].orEmpty()
        val date = kept["meta_date"].orEmpty()
        when (sheet) {
            MprSheet.TREATMENT -> {
                if (center.isNotBlank()) kept["s1_t1_lbl"] = center
                if (month.isNotBlank()) kept["s1_month"] = month
                if (date.isNotBlank()) kept["s1_date"] = date
            }
            MprSheet.SEX_SORTED -> {
                if (center.isNotBlank()) kept["s2_office"] = center
                if (district.isNotBlank()) kept["s2_district"] = district
                if (month.isNotBlank()) kept["s2_month"] = month
            }
            MprSheet.CONVENTIONAL -> {
                if (center.isNotBlank()) kept["s3_office"] = center
                if (district.isNotBlank()) kept["s3_district"] = district
                if (month.isNotBlank()) kept["s3_month"] = month
            }
            MprSheet.VACCINATION -> {
                if (district.isNotBlank()) kept["s4_dist"] = district
                if (month.isNotBlank()) kept["s4_month"] = month
            }
            MprSheet.AMOUNT_DEPOSIT -> {
                if (center.isNotBlank()) kept["s5_office"] = center
                if (month.isNotBlank()) kept["s5_month"] = month
                if (date.isNotBlank()) kept["s5_date"] = date
            }
            MprSheet.ATTENDANCE -> {
                if (center.isNotBlank()) kept["s6_office"] = center
                if (month.isNotBlank()) kept["s6_month"] = month
                kept["s6_cl_quota"] = MprSchemaSpec.s6DefaultClQuota.toString()
            }
        }
        val remainingAi = state.aiFilledKeys.filterNot { it.startsWith(prefix) }.toSet()
        FormStore.save(appContext, kept)
        val computed = MprCalculator.recalculate(kept)
        _uiState.update {
            it.copy(
                editableCells = kept,
                computedCells = computed,
                aiFilledKeys = remainingAi,
                sheetFilledCounts = computeSheetCounts(kept),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                canUndo = true,
                undoLabel = "${sheet.shortTitle} का डेटा वापस लाएं",
                statusBanner = "🗑 सिर्फ़ ${sheet.shortTitle} (${sheet.hindiHint}) का डेटा साफ़ हो गया — बाकी 5 प्रपत्र सुरक्षित हैं।",
                statusIsError = false
            )
        }
    }

    /** Clears monthly data across all 6 sheets while keeping saved Centre Name, Block & District intact! */
    fun clearAllData() {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val prev = state.editableCells
        val kept = LinkedHashMap<String, String>(MprCalculator.defaultInitialCells)
        val center = prev["meta_center"].orEmpty()
        val district = prev["meta_district"].orEmpty()
        val block = prev["meta_block"].orEmpty()
        if (center.isNotBlank()) {
            kept["meta_center"] = center
            kept["s1_t1_lbl"] = center
            kept["s2_office"] = center
            kept["s3_office"] = center
            kept["s5_office"] = center
            kept["s6_office"] = center
        }
        if (district.isNotBlank()) {
            kept["meta_district"] = district
            kept["s2_district"] = district
            kept["s3_district"] = district
            kept["s4_dist"] = district
        }
        if (block.isNotBlank()) {
            kept["meta_block"] = block
        }
        FormStore.save(appContext, kept)
        val computed = MprCalculator.recalculate(kept)
        _uiState.update {
            it.copy(
                editableCells = kept,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(kept),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                photos = emptyList(),
                pendingReview = null,
                progressText = "",
                canUndo = true,
                undoLabel = "सभी 6 प्रपत्रों का डेटा वापस लाएं",
                aiState = AiExtractionState.Idle,
                statusBanner = "🗑 सभी 6 प्रपत्रों का डेटा साफ़ कर दिया गया है (केंद्र का विवरण सुरक्षित है)। गलती से हुआ हो तो 'वापस लाएं' दबाएं।",
                statusIsError = false
            )
        }
    }

    /** Full factory reset of all 6 sheets AND Centre Name, Block, District, Month, Date (keeps saved API key safe!). */
    fun clearAllIncludingCentre() {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        FormStore.clear(appContext)
        val empty = emptyMap<String, String>()
        val computed = MprCalculator.recalculate(empty)
        _uiState.update {
            it.copy(
                editableCells = empty,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(empty),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                photos = emptyList(),
                pendingReview = null,
                progressText = "",
                canUndo = true,
                undoLabel = "पूरा डेटा वापस लाएं",
                aiState = AiExtractionState.Idle,
                statusBanner = "🗑 सब कुछ साफ़ हो गया (केंद्र विवरण सहित)। आपकी saved API Key सुरक्षित है।",
                statusIsError = false
            )
        }
        AuditLogStore.log(appContext, AuditCategory.DATA, "Full reset (including centre details)")
    }

    /** Saves current 4-proforma state as a SHA-256 verified monthly archive snapshot. */
    fun saveArchiveSnapshot(customLabel: String): String {
        val snap = ArchiveBackupStore.saveSnapshot(appContext, _uiState.value.editableCells, customLabel)
        MprArchiveStore.saveCurrentMonth(appContext, _uiState.value.editableCells)
        _uiState.update { it.copy(archivedRecords = MprArchiveStore.list(appContext)) }
        AuditLogStore.log(appContext, AuditCategory.BACKUP, "Archive snapshot saved", snap.label)
        return snap.label
    }

    /** Manually saves the active month into the Date/Month searchable archive. */
    fun saveCurrentMonthToArchive() {
        val rec = MprArchiveStore.saveCurrentMonth(appContext, _uiState.value.editableCells)
        val refreshed = MprArchiveStore.list(appContext)
        _uiState.update {
            if (rec != null) {
                it.copy(
                    archivedRecords = refreshed,
                    statusBanner = "✅ ${rec.label} का पूरा रिकॉर्ड सेव हो गया — अब आप कभी भी तारीख या माह डालकर निकाल सकते हैं।",
                    statusIsError = false
                )
            } else {
                it.copy(
                    archivedRecords = refreshed,
                    statusBanner = "पहले किसी प्रपत्र में कम-से-कम एक आँकड़ा भरें, तभी माह सेव होगा।",
                    statusIsError = true
                )
            }
        }
    }

    /** Loads a saved monthly MPR record back into all 6 proformas (with 1-tap Undo!). */
    fun loadArchivedMonth(record: MprMonthRecord) {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val restored = LinkedHashMap<String, String>(MprCalculator.defaultInitialCells)
        restored.putAll(record.cells)
        // Ensure synced meta header stays consistent on restore
        if (restored["meta_month"].isNullOrBlank()) restored["meta_month"] = record.month
        if (restored["meta_center"].isNullOrBlank()) {
            val c = restored["s1_t1_lbl"].orEmpty()
                .ifBlank { restored["s3_office"].orEmpty() }
                .ifBlank { restored["s2_office"].orEmpty() }
                .ifBlank { restored["s5_office"].orEmpty() }
                .ifBlank { restored["s6_office"].orEmpty() }
            if (c.isNotBlank()) restored["meta_center"] = c
        }
        if (restored["meta_district"].isNullOrBlank()) {
            val d = restored["s4_dist"].orEmpty().ifBlank { restored["s3_district"].orEmpty() }.ifBlank { restored["s2_district"].orEmpty() }
            if (d.isNotBlank()) restored["meta_district"] = d
        }
        FormStore.save(appContext, restored)
        val computed = MprCalculator.recalculate(restored)
        _uiState.update {
            it.copy(
                activeSheet = MprSheet.TREATMENT,
                editableCells = restored,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(restored),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                canUndo = true,
                undoLabel = "पिछले माह पर वापस लाएं",
                statusBanner = "✅ ${record.label} की पूरी MPR सभी 6 प्रपत्रों में खुल गई!",
                statusIsError = false
            )
        }
        AuditLogStore.log(appContext, AuditCategory.BACKUP, "Loaded saved MPR month", record.label)
    }

    fun deleteArchivedMonth(id: String) {
        MprArchiveStore.delete(appContext, id)
        _uiState.update {
            it.copy(
                archivedRecords = MprArchiveStore.list(appContext),
                statusBanner = "🗑 चयनित मासिक रिकॉर्ड हटा दिया गया।",
                statusIsError = false
            )
        }
    }

    fun refreshArchive() {
        _uiState.update { it.copy(archivedRecords = MprArchiveStore.list(appContext)) }
    }

    /** Restores a previously archived month snapshot into the active workspace (with Undo!). */
    fun restoreArchiveSnapshot(snap: ArchivedMonth) {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val restored = LinkedHashMap<String, String>(snap.cells)
        FormStore.save(appContext, restored)
        val computed = MprCalculator.recalculate(restored)
        _uiState.update {
            it.copy(
                editableCells = restored,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(restored),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                canUndo = true,
                undoLabel = "रीस्टोर से पहले वाला डेटा वापस लाएं",
                statusBanner = "✅ आर्काइव खुल गया: ${snap.label}",
                statusIsError = false
            )
        }
        AuditLogStore.log(appContext, AuditCategory.BACKUP, "Archive restored", snap.label)
    }

    /** Imports verified JSON backup cells into the active workspace (with Undo!). */
    fun importBackupCells(cells: Map<String, String>, addedArchives: Int) {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val restored = LinkedHashMap<String, String>(cells)
        FormStore.save(appContext, restored)
        val computed = MprCalculator.recalculate(restored)
        _uiState.update {
            it.copy(
                editableCells = restored,
                computedCells = computed,
                aiFilledKeys = emptySet(),
                sheetFilledCounts = computeSheetCounts(restored),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                canUndo = true,
                undoLabel = "बैकअप इम्पोर्ट से पहले वाला डेटा वापस लाएं",
                statusBanner = "✅ बैकअप रीस्टोर हुआ (${restored.size} खाने, $addedArchives नए आर्काइव) — SHA-256 सत्यापित।",
                statusIsError = false
            )
        }
    }

    /** Restores the exact form state before the last Clear or Photo Apply action. */
    fun undoLastAction() {
        val snap = undoSnapshot ?: return
        val (prevCells, prevAiKeys) = snap
        undoSnapshot = null
        FormStore.save(appContext, prevCells)
        val computed = MprCalculator.recalculate(prevCells)
        _uiState.update {
            it.copy(
                editableCells = prevCells,
                computedCells = computed,
                aiFilledKeys = prevAiKeys,
                sheetFilledCounts = computeSheetCounts(prevCells),
                kpiSummary = MprCalculator.computeKpiSummary(computed),
                canUndo = false,
                undoLabel = "",
                statusBanner = "↩ पिछला डेटा वापस आ गया है।",
                statusIsError = false
            )
        }
        AuditLogStore.log(appContext, AuditCategory.DATA, "Undo restored previous form state")
    }

    /** Copies breedwise AI counts & deposited fee amounts from Proforma 3 (Conv) & Proforma 4 (Sex Sorted) into Proforma 5. */
    fun syncAmountDepositFromBreeding() {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val merged = state.editableCells.toMutableMap()
        val computed = state.computedCells
        val updatedKeys = mutableSetOf<String>()

        // Conventional AI counts from Proforma 3 (s3_r0_c1..10 & c12..13)
        ((1..10) + listOf(12, 13)).forEach { col ->
            val v = computed["s3_r0_c$col"].orEmpty().trim()
            val target = "s5_c_c$col"
            if (v.isNotEmpty() && v != "0") {
                merged[target] = v
                updatedKeys += target
            }
        }
        // Sex Sorted AI counts from Proforma 4 (s2_r0_c1..10 & c12..13)
        ((1..10) + listOf(12, 13)).forEach { col ->
            val v = computed["s2_r0_c$col"].orEmpty().trim()
            val target = "s5_s_c$col"
            if (v.isNotEmpty() && v != "0") {
                merged[target] = v
                updatedKeys += target
            }
        }
        // Fee heads from Proforma 3 & 4 during-month calculated rupees
        listOf(
            "s3_f2_dm" to "s5_fee_conv_ai",
            "s3_f4_dm" to "s5_fee_conv_ds",
            "s2_f2_dm" to "s5_fee_ss_ai",
            "s2_f4_dm" to "s5_fee_ss_ds"
        ).forEach { (src, dst) ->
            val v = computed[src].orEmpty().trim()
            if (v.isNotEmpty()) {
                merged[dst] = v
                updatedKeys += dst
            }
        }
        val center = merged["meta_center"].orEmpty()
        val month = merged["meta_month"].orEmpty()
        val date = merged["meta_date"].orEmpty()
        if (center.isNotBlank() && merged["s5_office"].isNullOrBlank()) merged["s5_office"] = center
        if (month.isNotBlank() && merged["s5_month"].isNullOrBlank()) merged["s5_month"] = month
        if (date.isNotBlank() && merged["s5_date"].isNullOrBlank()) merged["s5_date"] = date

        val newComputed = MprCalculator.recalculate(merged)
        FormStore.save(appContext, merged)
        val savedRec = MprArchiveStore.saveCurrentMonth(appContext, merged)
        val archNote = savedRec?.let { " • रिकॉर्ड सेव: ${it.label}" }.orEmpty()
        _uiState.update {
            it.copy(
                editableCells = merged,
                computedCells = newComputed,
                archivedRecords = MprArchiveStore.list(appContext),
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(newComputed),
                canUndo = true,
                undoLabel = "प्रपत्र 5 सिंक से पहले वाला डेटा वापस लाएं",
                statusBanner = if (updatedKeys.isEmpty()) {
                    "प्रपत्र 3 (Conventional) या प्रपत्र 4 (Sex Sorted) में अभी AI/शुल्क डेटा खाली है।"
                } else {
                    "✅ प्रपत्र 3 व 4 से ${updatedKeys.size} AI व शुल्क मान प्रपत्र 5 में भर दिए गए$archNote।"
                },
                statusIsError = false
            )
        }
    }

    /** Fills all empty attendance day cells (16..31 & 1..15) for the given staff row with "P". */
    fun fillAllPresentForRow(rowIdx: Int) {
        if (rowIdx !in 1..MprSchemaSpec.s6MaxStaffRows) return
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val merged = state.editableCells.toMutableMap()
        var changed = 0
        MprSchemaSpec.s6AttendanceDays.forEach { d ->
            val key = "s6_r${rowIdx}_d$d"
            if (merged[key].isNullOrBlank()) {
                merged[key] = "P"
                changed++
            }
        }
        val newComputed = MprCalculator.recalculate(merged)
        FormStore.save(appContext, merged)
        MprArchiveStore.saveCurrentMonth(appContext, merged)
        val staffLabel = merged["s6_r${rowIdx}_name"].orEmpty().ifBlank { "कार्मिक $rowIdx" }
        _uiState.update {
            it.copy(
                editableCells = merged,
                computedCells = newComputed,
                archivedRecords = MprArchiveStore.list(appContext),
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(newComputed),
                canUndo = true,
                undoLabel = "उपस्थिति बदलाव वापस लाएं",
                statusBanner = if (changed > 0) {
                    "✅ $staffLabel के $changed खाली दिनों में 'P' भर दिया गया।"
                } else {
                    "$staffLabel के सभी 31 दिन पहले से भरे हुए हैं।"
                },
                statusIsError = false
            )
        }
    }

    /** Counts CL, GH, PL, ML/MED, CCL, and WO marks from the 31-day attendance grid into Leave Summary cells. */
    fun countAttendanceLeavesFromGrid() {
        val state = _uiState.value
        undoSnapshot = Pair(state.editableCells.toMap(), state.aiFilledKeys.toSet())
        val merged = state.editableCells.toMutableMap()
        var updatedRows = 0
        for (r in 1..MprSchemaSpec.s6MaxStaffRows) {
            val marks = MprSchemaSpec.s6AttendanceDays.mapNotNull { d ->
                merged["s6_r${r}_d$d"]?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            }
            if (marks.isEmpty()) continue
            var cl = 0
            var gh = 0
            var pl = 0
            var med = 0
            var ccl = 0
            var wo = 0
            marks.forEach { tok ->
                when (tok) {
                    "CL" -> cl++
                    "GH" -> gh++
                    "PL" -> pl++
                    "ML", "MED" -> med++
                    "CCL" -> ccl++
                    "WO" -> wo++
                }
            }
            merged["s6_r${r}_cl_m"] = cl.toString()
            merged["s6_r${r}_l_gh"] = gh.toString()
            merged["s6_r${r}_l_pl"] = pl.toString()
            merged["s6_r${r}_l_med"] = med.toString()
            merged["s6_r${r}_l_ccl"] = ccl.toString()
            merged["s6_r${r}_l_wo"] = wo.toString()
            updatedRows++
        }
        val newComputed = MprCalculator.recalculate(merged)
        FormStore.save(appContext, merged)
        MprArchiveStore.saveCurrentMonth(appContext, merged)
        _uiState.update {
            it.copy(
                editableCells = merged,
                computedCells = newComputed,
                archivedRecords = MprArchiveStore.list(appContext),
                sheetFilledCounts = computeSheetCounts(merged),
                kpiSummary = MprCalculator.computeKpiSummary(newComputed),
                canUndo = true,
                undoLabel = "अवकाश गणना से पहले वाला डेटा वापस लाएं",
                statusBanner = if (updatedRows > 0) {
                    "✅ $updatedRows कार्मिकों के CL व अन्य अवकाश दैनिक ग्रिड से स्वतः गिन लिए गए (शेष CL ऑटो-अपडेट)।"
                } else {
                    "दैनिक उपस्थिति ग्रिड (16 से 15) में अभी कोई उपस्थिति चिह्न नहीं भरा है।"
                },
                statusIsError = false
            )
        }
    }

    private fun computeSheetCounts(cells: Map<String, String>): Map<MprSheet, Int> {
        val counts = mutableMapOf<MprSheet, Int>()
        MprSheet.entries.forEach { counts[it] = 0 }
        val center = cells["meta_center"].orEmpty()
        val district = cells["meta_district"].orEmpty()
        cells.forEach { (k, v) ->
            if (v.isBlank()) return@forEach
            val sheet = MprFieldLabels.sheetFor(k) ?: return@forEach
            // Exclude synced default centre/district labels & default CL quota from filled count
            if (k in setOf("s1_t1_lbl", "s2_office", "s3_office", "s5_office", "s6_office") && v == center) return@forEach
            if (k in setOf("s2_district", "s3_district", "s4_dist") && (v == district || v == "Sri Ganganagar")) return@forEach
            if (k == "s6_cl_quota" && v == MprSchemaSpec.s6DefaultClQuota.toString()) return@forEach
            counts[sheet] = (counts[sheet] ?: 0) + 1
        }
        return counts
    }

    private fun detectSheet(detectedSheet: String): MprSheet? {
        val s = detectedSheet.lowercase()
        return when {
            s.contains("attend") || s.contains("उपस्थिति") || s.contains("leave") || s.contains("अवकाश") -> MprSheet.ATTENDANCE
            s.contains("amount") || s.contains("deposit") || s.contains("fee") || s.contains("शुल्क") -> MprSheet.AMOUNT_DEPOSIT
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
