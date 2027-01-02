package com.vetmpr.mpr.data

import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import kotlin.math.abs

data class ParsedOfflineResult(
    val detectedSheet: String,
    val cells: Map<String, String>,
    val ocrTotals: Map<String, String>,
    val lowConfidenceKeys: Set<String>,
    val modeUsed: String,
    val debugSummary: String
)

/**
 * Zero-API, 100% on-device structured parser built specifically for the
 * 4 Rajasthan Animal Husbandry MPR (2025-26) proformas AND handwritten
 * monthly diary/notebook summary pages.
 *
 * Pure Kotlin (zero Android framework imports) so it can be unit-tested on JVM.
 */
object OfflineTableParser {

    data class TableRow(
        val y: Int,
        val tokens: List<Token>
    ) {
        val text: String get() = tokens.joinToString(" ") { it.text }
        val lower: String get() = MprCalculator.normalizeDigits(text).lowercase()
    }

    private data class ColumnSlot(
        val colKey: String,   // e.g. "c0", "c15", "tgt", "mort"
        val centerX: Int,
        val isAutoTotal: Boolean = false
    )

    private data class ColumnBound(
        val slot: ColumnSlot,
        val minX: Int,
        val maxX: Int
    )

    fun parse(
        tokens: List<Token>,
        rawFullText: String,
        targetSheet: MprSheet? = null
    ): ParsedOfflineResult {
        if (tokens.isEmpty() && rawFullText.isBlank()) {
            return ParsedOfflineResult("Register", emptyMap(), emptyMap(), emptySet(), "empty", "")
        }

        val cells = LinkedHashMap<String, String>()
        val ocrTotals = LinkedHashMap<String, String>()
        val lowConf = LinkedHashSet<String>()
        val notes = mutableListOf<String>()

        val normalizedFull = MprCalculator.normalizeDigits(rawFullText).lowercase()
        val sheetHint = targetSheet ?: detectSheetFromText(normalizedFull)

        // Extract date / date range / month first (handles 16/10/26 to 15/11/26 and 16/9/26 - 15/10/26!)
        val (foundDate, foundMonth) = extractDateAndMonth(rawFullText)

        // Decide whether this image is a printed proforma table OR a handwritten diary/notebook page
        val rows = clusterIntoRows(tokens)
        val looksLikeProforma = isPrintedProforma(normalizedFull, rows)

        var modeUsed = "table"
        if (looksLikeProforma && sheetHint != null) {
            modeUsed = "2D Table Grid (${sheetHint.shortTitle})"
            val parsedGrid = when (sheetHint) {
                MprSheet.TREATMENT -> parseSheet1Table(rows, cells, ocrTotals, lowConf, notes)
                MprSheet.SEX_SORTED -> parseBreedingTable(rows, "s2", 11, cells, ocrTotals, lowConf, notes)
                MprSheet.CONVENTIONAL -> parseBreedingTable(rows, "s3", 9, cells, ocrTotals, lowConf, notes)
                MprSheet.VACCINATION -> parseSheet4Table(rows, cells, ocrTotals, lowConf, notes)
                MprSheet.AMOUNT_DEPOSIT -> parseAmountDepositTable(rows, cells, ocrTotals, notes)
                MprSheet.ATTENDANCE -> parseAttendanceTable(rows, cells, notes)
            }
            if (!parsedGrid) {
                notes.add("Header band partial — diary/section fallback applied")
                modeUsed = "Hybrid Diary+Table"
                parseDiaryPages(tokens, targetSheet, cells, ocrTotals, lowConf, notes)
            }
        } else {
            modeUsed = "Handwritten Diary (Multi-Section)"
            parseDiaryPages(tokens, targetSheet, cells, ocrTotals, lowConf, notes)
        }

        // Inject date & month on detected sheets (only if not already populated)
        val presentSheets = cells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toMutableSet()
        if (presentSheets.isEmpty() && sheetHint != null) presentSheets.add(sheetHint)
        if (!foundMonth.isNullOrBlank()) {
            presentSheets.forEach { sh ->
                val mId = when (sh) {
                    MprSheet.TREATMENT -> "s1_month"
                    MprSheet.SEX_SORTED -> "s2_month"
                    MprSheet.CONVENTIONAL -> "s3_month"
                    MprSheet.VACCINATION -> "s4_month"
                    MprSheet.AMOUNT_DEPOSIT -> "s5_month"
                    MprSheet.ATTENDANCE -> "s6_month"
                }
                cells.putIfAbsent(mId, foundMonth)
            }
        }
        if (!foundDate.isNullOrBlank() && (MprSheet.TREATMENT in presentSheets || cells.isNotEmpty())) {
            if (MprSheet.AMOUNT_DEPOSIT in presentSheets && MprSheet.TREATMENT !in presentSheets) {
                cells.putIfAbsent("s5_date", foundDate)
            } else {
                cells.putIfAbsent("s1_date", foundDate)
            }
        }

        // Clean pass: drop any invalid or read-only keys from editable cells
        val safeCells = LinkedHashMap<String, String>()
        cells.forEach { (k, v) ->
            if (MprFieldLabels.isValidEditableCellId(k) && v.isNotBlank()) safeCells[k] = v
        }

        val finalSheets = safeCells.keys.mapNotNull { MprFieldLabels.sheetFor(it) }.toSet()
        val sheetLabel = when {
            finalSheets.size > 1 -> finalSheets.sortedBy { it.index }.joinToString(" + ") { it.shortTitle }
            finalSheets.size == 1 -> finalSheets.first().shortTitle
            sheetHint != null -> sheetHint.shortTitle
            else -> "Register"
        }

        val summary = buildString {
            append("Offline Engine: ").append(modeUsed).append("\n")
            append("Detected: ").append(sheetLabel).append(" (").append(safeCells.size).append(" fields)\n")
            if (foundMonth != null || foundDate != null) {
                append("Period: ").append(foundDate ?: "—").append(" | Month: ").append(foundMonth ?: "—").append("\n")
            }
            if (ocrTotals.isNotEmpty()) {
                append("Photo Totals found for check: ").append(ocrTotals.size).append("\n")
            }
            if (notes.isNotEmpty()) {
                notes.take(4).forEach { append("• ").append(it).append("\n") }
            }
        }.trim()

        return ParsedOfflineResult(
            detectedSheet = sheetLabel,
            cells = safeCells,
            ocrTotals = ocrTotals,
            lowConfidenceKeys = lowConf.filter { it in safeCells }.toSet(),
            modeUsed = modeUsed,
            debugSummary = summary
        )
    }

    // ==================== DATE & SHEET DETECTION ====================

    /**
     * Handles:
     * - "16/10/26 To 15/11/26" -> date="15/11/2026", month="November"
     * - "16/9/26 - 15/10/26"   -> date="15/10/2026", month="October"
     * - "24/12/2026"           -> date="24/12/2026", month="December"
     * - Explicit English/Hindi month names ("अक्टूबर", "November", etc.)
     */
    internal fun extractDateAndMonth(raw: String): Pair<String?, String?> {
        val ascii = MprCalculator.normalizeDigits(raw)
        val monthNames = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )
        val dateRegex = Regex("""(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2,4})""")
        val matches = dateRegex.findAll(ascii).mapNotNull { m ->
            val d = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val mo = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            var y = m.groupValues[3].toIntOrNull() ?: return@mapNotNull null
            if (y < 100) y += 2000
            if (d in 1..31 && mo in 1..12 && y in 1950..2100) Triple(d, mo, y) else null
        }.toList()

        // Prefer the END date of a billing/reporting range (e.g. 16/10/26 to 15/11/26 -> 15/11/2026, November)
        var outDate: String? = null
        var outMonth: String? = null
        if (matches.isNotEmpty()) {
            val chosen = if (matches.size >= 2) matches.last() else matches.first()
            outDate = "${chosen.first.toString().padStart(2, '0')}/${chosen.second.toString().padStart(2, '0')}/${chosen.third}"
            outMonth = monthNames.getOrNull(chosen.second - 1)
        }

        // Explicit month word overrides date-inferred month
        val low = ascii.lowercase()
        monthNames.forEach { mn ->
            if (Regex("""\b${mn.lowercase()}\b""").containsMatchIn(low)) outMonth = mn
        }
        val hindiMonths = listOf(
            "जनवरी" to "January", "फरवरी" to "February", "फ़रवरी" to "February",
            "मार्च" to "March", "अप्रैल" to "April", "मई" to "May",
            "जून" to "June", "जुलाई" to "July", "अगस्त" to "August",
            "सितंबर" to "September", "सितम्बर" to "September",
            "अक्टूबर" to "October", "अक्तूबर" to "October",
            "नवंबर" to "November", "नवम्बर" to "November",
            "दिसंबर" to "December", "दिसम्बर" to "December"
        )
        hindiMonths.forEach { (hi, en) ->
            if (low.contains(hi)) outMonth = en
        }
        return outDate to outMonth
    }

    internal fun detectSheetFromText(low: String): MprSheet? {
        if (low.contains("उपस्थिति") || low.contains("आकस्मिक अवकाश") || low.contains("चाइल्ड केयर") ||
            low.contains("साप्ताहिक अवकाश") || low.contains("कार्मिक का नाम") ||
            (low.contains("attendance") && (low.contains("staff") || low.contains("16") || low.contains("15")))
        ) return MprSheet.ATTENDANCE

        if (low.contains("mpr parameter name") || low.contains("artificial insemination fee") ||
            low.contains("परिसेवा शुल्क") || low.contains("कृत्रिम गर्भाधान एवं") ||
            (low.contains("15-artificial insemination") && low.contains("16-artificial insemination")) ||
            low.contains("doorstep fee")
        ) return MprSheet.AMOUNT_DEPOSIT

        if (low.contains("sex sorted") || low.contains("sexsorted") || low.contains("sex-sorted") ||
            low.contains("jdah") || low.contains("सेक्स सॉर्ट") || low.contains("सॉर्टेड")
        ) return MprSheet.SEX_SORTED

        if (low.contains("conventional") || low.contains("कन्वेंशनल") || low.contains("castration") ||
            (low.contains("nodal office") && low.contains("semen"))
        ) return MprSheet.CONVENTIONAL

        if (low.contains("health activities") && (low.contains("vaccin") || low.contains("टीका"))) {
            return MprSheet.VACCINATION
        }
        if (low.contains("combat infertility") || low.contains("bhed nishkarman") || low.contains("kharif abhiyan") ||
            low.contains("ascad") || low.contains("tada/mada") || low.contains("instiutions")
        ) return MprSheet.VACCINATION

        if (low.contains("health activities") && (low.contains("treat") || low.contains("उपचार"))) {
            return MprSheet.TREATMENT
        }
        if (low.contains("animals treated") || (low.contains("dosing") && low.contains("dusting")) ||
            low.contains("camps in gaushala") || low.contains("suspected outbreaks")
        ) return MprSheet.TREATMENT

        // Fallback cues when header is cropped
        val hasVaccWords = low.contains("vaccination") || low.contains("टीकाकरण")
        val hasTreatWords = low.contains("treatment") || low.contains("उपचार")
        val hasBreedWords = listOf("gir", "rathi", "sahiwal", "tharparkar", "kankrej", "murrah", "surti").any {
            Regex("""\b$it\b""").containsMatchIn(low)
        }
        return when {
            hasVaccWords && !hasTreatWords && !hasBreedWords -> MprSheet.VACCINATION
            hasTreatWords && !hasVaccWords && !hasBreedWords -> MprSheet.TREATMENT
            hasBreedWords && !hasTreatWords && !hasVaccWords -> MprSheet.CONVENTIONAL
            else -> null
        }
    }

    private fun isPrintedProforma(low: String, rows: List<TableRow>): Boolean {
        val proformaCues = listOf(
            "monthly progress", "monthly pogress", "progress of ai",
            "health activities", "indegineous", "indigenous", "frozen semen",
            "bharat pashudhan", "farmers benefitted", "all other inst",
            "suspected outbreak", "cattle heads", "vaccination done",
            "treatment during", "camps in gaushala", "combat infertility",
            "balance as on 1st april", "rkvy", "ascad", "bhed nishkarman",
            "sheep pox", "jdah", "mpr parameter name", "artificial insemination fee",
            "doorstep fee", "परिसेवा शुल्क", "उपस्थिति प्रतिवेदन", "आकस्मिक अवकाश",
            "कार्मिक का नाम", "चाइल्ड केयर"
        )
        val hits = proformaCues.count { low.contains(it) }
        if (hits >= 2 || (hits >= 1 && rows.size >= 5)) return true
        // Cropped proforma header row check (even if only 3-7 rows are visible in photo!)
        val hasTreatHdr = rows.any { r ->
            listOf("cattle", "buffalo", "sheep", "goat", "equine", "camel").count { r.lower.contains(it) } >= 3
        }
        val hasBreedHdr = rows.any { r ->
            listOf("gir", "rathi", "sahiwal", "kankrej", "murrah", "surti").count { r.lower.contains(it) } >= 3
        }
        val hasVaccHdr = rows.any { r ->
            listOf("hs", "bq", "fmd", "lsd", "et", "ppr", "arv", "csf").count {
                Regex("""\b$it\b""").containsMatchIn(r.lower)
            } >= 4
        }
        return hasTreatHdr || hasBreedHdr || hasVaccHdr
    }

    // ==================== ROW CLUSTERING ====================

    internal fun clusterIntoRows(tokens: List<Token>): List<TableRow> {
        if (tokens.isEmpty()) return emptyList()
        val positioned = tokens.filter { it.height > 0 || it.centerY > 0 }
        if (positioned.isEmpty()) return listOf(TableRow(0, tokens))

        val heights = positioned.map { it.height }.filter { it > 0 }.sorted()
        val medianH = if (heights.isNotEmpty()) heights[heights.size / 2] else 20
        val yTol = (medianH * 0.58f).toInt().coerceIn(8, 36)

        val sorted = positioned.sortedBy { it.centerY }
        val groups = mutableListOf<MutableList<Token>>()
        val groupCenters = mutableListOf<Float>()

        for (tok in sorted) {
            var placed = false
            for (i in groups.indices.reversed()) {
                if (abs(tok.centerY - groupCenters[i]) <= yTol) {
                    groups[i].add(tok)
                    groupCenters[i] = groups[i].map { it.centerY }.average().toFloat()
                    placed = true
                    break
                }
            }
            if (!placed) {
                groups.add(mutableListOf(tok))
                groupCenters.add(tok.centerY.toFloat())
            }
        }
        return groups.indices.map { i ->
            TableRow(
                y = groupCenters[i].toInt(),
                tokens = groups[i].sortedBy { it.centerX }
            )
        }.sortedBy { it.y }
    }

    /** Detects a printed column-index row like "1 2 3 4 5 6 ..." or "2 3 4 5 6 7 ...". */
    private fun isColumnIndexRow(row: TableRow): Boolean {
        val nums = row.tokens.mapNotNull { it.text.trim().removeSurrounding("(", ")").toIntOrNull() }
        if (nums.size < 5) return false
        var ascending = 0
        for (i in 1 until nums.size) {
            val d = nums[i] - nums[i - 1]
            if (d in 1..2) ascending++
        }
        return ascending >= (nums.size - 1) * 0.65 && nums.max() <= 35
    }

    private fun buildBounds(slots: List<ColumnSlot>): List<ColumnBound> {
        val sorted = slots.sortedBy { it.centerX }
        if (sorted.isEmpty()) return emptyList()
        val avgGap = if (sorted.size >= 2) {
            ((sorted.last().centerX - sorted.first().centerX) / (sorted.size - 1).coerceAtLeast(1)).coerceIn(25, 160)
        } else 80
        return sorted.mapIndexed { idx, slot ->
            val minX = if (idx == 0) slot.centerX - avgGap / 2 else (sorted[idx - 1].centerX + slot.centerX) / 2
            val maxX = if (idx == sorted.lastIndex) slot.centerX + avgGap / 2 else (slot.centerX + sorted[idx + 1].centerX) / 2
            ColumnBound(slot, minX, maxX)
        }
    }

    private fun matchColumn(bounds: List<ColumnBound>, x: Int): ColumnSlot? =
        bounds.firstOrNull { x in it.minX..it.maxX }?.slot

    // ==================== SHEET 1: TREATMENT 2D TABLE ====================

    private fun parseSheet1Table(
        rows: List<TableRow>,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        notes: MutableList<String>
    ): Boolean {
        // Locate species header row(s) containing Cattle + Buffalo + Sheep/Goat
        val hdrIdx = rows.indexOfFirst { r ->
            val l = r.lower
            (l.contains("cattle") || l.contains("catte")) &&
                (l.contains("buffalo") || l.contains("buff")) &&
                (l.contains("sheep") || l.contains("goat"))
        }
        if (hdrIdx < 0) return false

        val slots = buildSheet1Columns(rows, hdrIdx)
        if (slots.size < 4) return false
        val bounds = buildBounds(slots)
        notes.add("Treatment columns mapped: ${slots.size}")

        var section = 1 // 1=Inst, 2=Camps, 3=Outbreak, 4=Fees
        var instFilled = false
        for (i in hdrIdx + 1 until rows.size) {
            val row = rows[i]
            val l = row.lower
            if (isColumnIndexRow(row)) continue
            if (l.contains("treatment in all camps") || l.contains("camps in gaushala")) {
                section = 2
                if (!l.contains("gaushala")) continue
            }
            if (l.contains("suspected outbreak") || l.contains("type of outbreak")) {
                section = 3
                continue
            }
            if (l.contains("cattle heads") || l.contains("registration fees")) {
                section = 4
                continue
            }
            // Skip repeated header bands
            if (l.contains("cattle") && l.contains("buffalo") && l.contains("goat")) continue
            if (l.contains("a1+a2+a3") || (l.contains("sc") && l.contains("st") && l.contains("oth"))) continue

            when (section) {
                1 -> {
                    if (instFilled) continue
                    val countAssigned = assignNumericTokens(row, bounds, "s1_t1", setOf("c7", "c12", "c14", "c18", "c22", "c23"), cells, ocrTotals, lowConf)
                    if (countAssigned > 0) instFilled = true
                }
                2 -> {
                    val campPrefix = when {
                        l.contains("gaushala") -> "s1_t2_r1"
                        l.contains("vhf") || Regex("""\bvh\b""").containsMatchIn(l) -> "s1_t2_r2"
                        l.contains("sub center") || l.contains("subcenter") || l.contains("sub-center") -> "s1_t2_r3"
                        l.contains("dmu") || l.contains("mobile") -> "s1_t2_r4"
                        l.contains("other camp") -> "s1_t2_r5"
                        l.trim().startsWith("total") || l.contains(" total ") -> {
                            assignNumericTokens(row, bounds, "s1_t2_tot", setOf("c0", "c1", "c2", "c3", "c4", "c5", "c6", "c7", "c8", "c9", "c10", "c11", "c12", "c13", "c14", "c15", "c16", "c17", "c18", "c19", "c20", "c21", "c22", "c23"), cells, ocrTotals, lowConf, allTotalsOnly = true)
                            continue
                        }
                        else -> null
                    }
                    if (campPrefix != null) {
                        assignNumericTokens(row, bounds, campPrefix, setOf("c7", "c12", "c14", "c18", "c22", "c23"), cells, ocrTotals, lowConf)
                    }
                }
                3 -> {
                    val obMatch = Regex("""^\s*([1-4])\b""").find(l)
                    if (obMatch != null && !l.contains("total")) {
                        val rNum = obMatch.groupValues[1]
                        val obPrefix = "s1_t3_r$rNum"
                        // Grab outbreak disease type if present
                        val typeTok = row.tokens.firstOrNull {
                            it.text.uppercase() in setOf("HS", "BQ", "FMD", "SPV", "ETV", "PPR", "LSD", "ARV")
                        }
                        if (typeTok != null) cells["${obPrefix}_type"] = typeTok.text.uppercase()
                        assignNumericTokens(row, bounds, obPrefix, setOf("c7", "c9", "c13", "c17", "c18"), cells, ocrTotals, lowConf)
                    }
                }
                4 -> {
                    val feePrefix = when {
                        l.contains("during the month") -> "s1_t4_r1"
                        l.contains("upto last") || l.contains("last month") -> "s1_t4_r2"
                        else -> null
                    }
                    if (feePrefix != null) {
                        val allNums = row.tokens.mapNotNull { t -> cleanTableNumber(t.text)?.let { t to it } }
                            .filter { it.second.length <= 6 }
                        // Skip printed leading SNO token ("1", "2", "3") before fee columns!
                        val snoMatch = Regex("""^\s*([1-3])\s*$""").find(row.tokens.firstOrNull()?.text.orEmpty())
                        val cleanedNums = if (snoMatch != null && allNums.size > 6) {
                            allNums.drop(1).map { it.second }
                        } else if (snoMatch != null && allNums.isNotEmpty() && allNums.first().second == snoMatch.groupValues[1]) {
                            allNums.drop(1).map { it.second }
                        } else {
                            allNums.map { it.second }
                        }
                        cleanedNums.take(6).forEachIndexed { idx, v ->
                            cells["${feePrefix}_c${idx + 1}"] = v
                        }
                    }
                }
            }
        }
        return cells.isNotEmpty()
    }

    private fun buildSheet1Columns(rows: List<TableRow>, hdrIdx: Int): List<ColumnSlot> {
        val slots = mutableListOf<ColumnSlot>()
        val hdrRow = rows[hdrIdx]
        val nextRow = rows.getOrNull(hdrIdx + 1)

        val speciesMap = listOf(
            listOf("cattle", "catte") to "c0",
            listOf("buffalo", "buff") to "c1",
            listOf("sheep") to "c2",
            listOf("goat") to "c3",
            listOf("equine") to "c4",
            listOf("camels", "camel") to "c5",
            listOf("other") to "c6"
        )
        listOfNotNull(hdrRow, nextRow).flatMap { it.tokens }.forEach { tok ->
            val l = tok.text.lowercase()
            speciesMap.firstOrNull { (keys, _) -> keys.any { l.startsWith(it) } }?.let { (_, key) ->
                if (slots.none { it.colKey == key }) slots.add(ColumnSlot(key, tok.centerX))
            }
        }

        // Look at sub-header tokens (A1, A2, B1, A3, B2, B3, SC, ST, OTH, Total)
        val band = listOfNotNull(rows.getOrNull(hdrIdx), nextRow, rows.getOrNull(hdrIdx + 2))
            .flatMap { it.tokens }
        val sortedBand = band.sortedBy { it.centerX }

        fun findCodeX(code: String): Int? = sortedBand.firstOrNull {
            it.text.trim().lowercase().removeSurrounding("(", ")") == code
        }?.centerX

        findCodeX("a1")?.let { slots.add(ColumnSlot("c7", it, isAutoTotal = true)) }
        findCodeX("a2")?.let { slots.add(ColumnSlot("c8", it)) }
        findCodeX("b1")?.let { slots.add(ColumnSlot("c9", it)) }
        findCodeX("a3")?.let { slots.add(ColumnSlot("c10", it)) }
        findCodeX("b2")?.let { slots.add(ColumnSlot("c11", it)) }
        sortedBand.firstOrNull { it.text.lowercase().contains("a1+a2+a3") && !it.text.lowercase().contains("b3") }
            ?.let { slots.add(ColumnSlot("c12", it.centerX, isAutoTotal = true)) }
        findCodeX("b3")?.let { slots.add(ColumnSlot("c13", it)) }
        sortedBand.firstOrNull { it.text.lowercase().contains("a1+a2+a3+b3") }
            ?.let { slots.add(ColumnSlot("c14", it.centerX, isAutoTotal = true)) }

        // Farmers Benefitted: SC ST OTH Total (Male) then SC ST OTH Total (Female) then Grand
        val scToks = sortedBand.filter { it.text.trim().lowercase() == "sc" }
        val stToks = sortedBand.filter { it.text.trim().lowercase() == "st" }
        val othToks = sortedBand.filter { it.text.trim().lowercase() == "oth" }
        if (scToks.isNotEmpty()) slots.add(ColumnSlot("c15", scToks[0].centerX))
        if (stToks.isNotEmpty()) slots.add(ColumnSlot("c16", stToks[0].centerX))
        if (othToks.isNotEmpty()) slots.add(ColumnSlot("c17", othToks[0].centerX))
        if (scToks.size >= 2) slots.add(ColumnSlot("c19", scToks[1].centerX))
        if (stToks.size >= 2) slots.add(ColumnSlot("c20", stToks[1].centerX))
        if (othToks.size >= 2) slots.add(ColumnSlot("c21", othToks[1].centerX))

        return slots.distinctBy { it.colKey }.sortedBy { it.centerX }
    }

    // ==================== SHEET 2 & 3: BREEDING 2D TABLE ====================

    private fun parseBreedingTable(
        rows: List<TableRow>,
        prefix: String,
        netRow: Int,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        notes: MutableList<String>
    ): Boolean {
        val hdrIdx = rows.indexOfFirst { r ->
            val l = r.lower
            listOf("gir", "rathi", "sahiwal", "kankrej", "murrah", "surti").count { l.contains(it) } >= 2
        }
        if (hdrIdx < 0) return false

        val slots = buildBreedingColumns(rows, hdrIdx)
        if (slots.size < 4) return false
        val bounds = buildBounds(slots)
        notes.add("Breeding ($prefix) columns mapped: ${slots.size}")

        val autoCols = setOf("c11", "c14", "c15", "c17")
        var inCalfSection = false
        var inFsSection = false
        var inBottomSection = false

        for (i in hdrIdx + 1 until rows.size) {
            val row = rows[i]
            val l = row.lower
            if (isColumnIndexRow(row)) continue
            if (l.contains("calf born")) inCalfSection = true
            if (l.contains("frozen semen") || l.contains("1st april") || l.contains("balance as on")) {
                inFsSection = true
                inCalfSection = false
            }
            if (l.contains("ai fee") || l.contains("jdah") || l.contains("nodal office") ||
                l.contains("beneficiar") || l.contains("bharat pashudhan") || l.contains("castration")
            ) {
                inBottomSection = true
            }

            if (inBottomSection) {
                // Parse Castration rows (Sheet 3)
                if (prefix == "s3") {
                    if (l.contains("small") && l.contains("animal")) {
                        val nums = row.tokens.mapNotNull { cleanTableNumber(it.text) }
                        if (nums.isNotEmpty()) cells["s3_cas_s_dm"] = nums[0]
                        if (nums.size >= 2) cells["s3_cas_s_um"] = nums[1]
                    } else if (l.contains("large") && l.contains("animal")) {
                        val nums = row.tokens.mapNotNull { cleanTableNumber(it.text) }
                        if (nums.isNotEmpty()) cells["s3_cas_l_dm"] = nums[0]
                        if (nums.size >= 2) cells["s3_cas_l_um"] = nums[1]
                    }
                }
                // Parse AI Fee No. of AI (Jdah / Nodal / Pariseva), ignoring printed rate amounts (50/70/10)
                if (l.contains("jdah") || l.contains("nodal")) {
                    val sanitizedLine = row.tokens.filterNot {
                        val t = it.text.lowercase()
                        t.contains("rs") || t.contains("@") || t in setOf("50)", "70)", "50", "70")
                    }
                    val nums = sanitizedLine.mapNotNull { cleanTableNumber(it.text) }.filter { it.toDoubleOrNull()?.let { d -> d < 10000 } == true }
                    if (nums.isNotEmpty()) cells.putIfAbsent("${prefix}_f1_dm", nums[0])
                    if (nums.size >= 2) cells.putIfAbsent("${prefix}_f1_um", nums[1])
                }
                if (l.contains("pariseva") || l.contains("doorstep")) {
                    val sanitizedLine = row.tokens.filterNot {
                        val t = it.text.lowercase()
                        t.contains("rs") || t.contains("@") || t in setOf("10)", "10")
                    }
                    val nums = sanitizedLine.mapNotNull { cleanTableNumber(it.text) }.filter { it.toDoubleOrNull()?.let { d -> d < 10000 } == true }
                    if (nums.isNotEmpty()) cells.putIfAbsent("${prefix}_f3_dm", nums[0])
                    if (nums.size >= 2) cells.putIfAbsent("${prefix}_f3_um", nums[1])
                }
                // Parse Bharat Pashudhan row (DM AI, DM Uploaded, UM AI, UM Uploaded)
                if (l.contains("bharat pashudhan") || (l.contains("uploaded") && !l.contains("total"))) {
                    val nextNums = rows.getOrNull(i + 1)?.tokens?.mapNotNull { cleanTableNumber(it.text) }.orEmpty()
                    val rowNums = row.tokens.mapNotNull { cleanTableNumber(it.text) }
                    val bpNums = if (rowNums.size >= 2) rowNums else nextNums
                    if (bpNums.isNotEmpty()) cells.putIfAbsent("${prefix}_bp1", bpNums[0])
                    if (bpNums.size >= 2) cells.putIfAbsent("${prefix}_bp2", bpNums[1])
                    if (bpNums.size >= 3) cells.putIfAbsent("${prefix}_bp3", bpNums[2])
                    if (bpNums.size >= 4) cells.putIfAbsent("${prefix}_bp4", bpNums[3])
                }
                // Parse AI Beneficiaries Male/Female rows (ST, SC, Gen [skip Total], UM ST, UM SC, UM Gen)
                if (Regex("""^\s*male\b""").containsMatchIn(l) || Regex("""^\s*female\b""").containsMatchIn(l)) {
                    val gIdx = if (l.trimStart().startsWith("female")) 1 else 0
                    val nums = row.tokens.mapNotNull { cleanTableNumber(it.text) }
                    if (nums.size >= 3) {
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c0", nums[0])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c1", nums[1])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c2", nums[2])
                    }
                    if (nums.size >= 7) {
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c4", nums[4])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c5", nums[5])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c6", nums[6])
                    } else if (nums.size == 6) {
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c4", nums[3])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c5", nums[4])
                        cells.putIfAbsent("${prefix}_ben_${gIdx}_c6", nums[5])
                    }
                }
                continue
            }

            val rowIdx = when {
                l.contains("ai done") || l.contains("departmental inst") -> 0
                l.contains("follow up") || l.contains("total follow") -> 1
                l.contains("+ve") || l.contains("found") || l.contains("positive") -> 2
                inCalfSection && l.contains("female") -> 4
                inCalfSection && l.contains("male") -> 3
                inCalfSection && l.contains("total") -> 5
                inFsSection && (l.contains("1st april") || l.contains("balance as on")) -> 6
                inFsSection && l.contains("distt") -> 7
                inFsSection && l.contains("received") && prefix == "s3" -> 7
                inFsSection && l.contains("received") && l.contains("other") && prefix == "s2" -> 8
                inFsSection && l.contains("used") -> if (prefix == "s2") 9 else 8
                inFsSection && l.contains("issued") && prefix == "s2" -> 10
                inFsSection && l.contains("net") -> netRow
                else -> -1
            }
            if (rowIdx >= 0) {
                val isAutoRow = rowIdx == 5 || rowIdx == netRow
                assignNumericTokens(
                    row = row,
                    bounds = bounds,
                    rowPrefix = "${prefix}_r$rowIdx",
                    autoCols = autoCols,
                    cells = cells,
                    ocrTotals = ocrTotals,
                    lowConf = lowConf,
                    allTotalsOnly = isAutoRow
                )
            }
        }
        return cells.isNotEmpty()
    }

    private fun buildBreedingColumns(rows: List<TableRow>, hdrIdx: Int): List<ColumnSlot> {
        val slots = mutableListOf<ColumnSlot>()
        val hdrTokens = listOfNotNull(rows.getOrNull(hdrIdx - 1), rows.getOrNull(hdrIdx), rows.getOrNull(hdrIdx + 1))
            .flatMap { it.tokens }.sortedBy { it.centerX }

        val matchers = listOf(
            "gir" to "c1", "rathi" to "c2", "thar" to "c3", "parkar" to "c3",
            "sahiwal" to "c4", "kankrej" to "c5", "others" to "c6",
            "hf cross" to "c7", "jersy" to "c8", "jersey" to "c8",
            "imp" to "c9", "100%" to "c9", "murrah" to "c12", "surti" to "c13"
        )
        hdrTokens.forEachIndexed { idx, tok ->
            val l = tok.text.lowercase()
            matchers.firstOrNull { (k, _) -> l.contains(k) }?.let { (_, col) ->
                if (col == "c9" && slots.any { it.colKey == "c9" } && slots.none { it.colKey == "c10" }) {
                    slots.add(ColumnSlot("c10", tok.centerX))
                } else if (slots.none { it.colKey == col }) {
                    slots.add(ColumnSlot(col, tok.centerX))
                }
            }
            if (l == "hf") {
                val neighbor = (hdrTokens.getOrNull(idx + 1)?.text.orEmpty() + " " + hdrTokens.getOrNull(idx - 1)?.text.orEmpty()).lowercase()
                if (neighbor.contains("100") || neighbor.contains("imp")) {
                    if (slots.none { it.colKey == "c9" }) slots.add(ColumnSlot("c9", tok.centerX))
                } else if (slots.none { it.colKey == "c7" }) {
                    slots.add(ColumnSlot("c7", tok.centerX))
                }
            } else if ((l == "jr" || l.contains("jr")) && slots.none { it.colKey == "c10" }) {
                slots.add(ColumnSlot("c10", tok.centerX))
            }
        }
        // Auto total columns (for ocrTotals cross-check)
        hdrTokens.firstOrNull { it.text.lowercase().contains("cow") && it.text.lowercase().contains("total") }
            ?.let { slots.add(ColumnSlot("c11", it.centerX, isAutoTotal = true)) }
        hdrTokens.firstOrNull { it.text.lowercase().contains("grand") }
            ?.let { slots.add(ColumnSlot("c15", it.centerX, isAutoTotal = true)) }
        return slots.distinctBy { it.colKey }.sortedBy { it.centerX }
    }

    // ==================== SHEET 4: VACCINATION 2D TABLE ====================

    private fun parseSheet4Table(
        rows: List<TableRow>,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        notes: MutableList<String>
    ): Boolean {
        val hdrIdx = rows.indexOfFirst { r ->
            val l = r.lower
            listOf("hs", "bq", "fmd", "lsd", "et", "ppr", "arv", "csf").count {
                Regex("""\b$it\b""").containsMatchIn(l)
            } >= 3
        }
        if (hdrIdx < 0) return false

        val slots = buildSheet4Columns(rows, hdrIdx)
        if (slots.size < 4) return false
        val bounds = buildBounds(slots)
        notes.add("Vaccination columns mapped: ${slots.size}")

        val autoCols = setOf("c23", "c27", "c31", "c32")
        var inStock = false

        for (i in hdrIdx + 1 until rows.size) {
            val row = rows[i]
            val l = row.lower
            if (isColumnIndexRow(row)) continue
            // Skip grey shaded "Amount deposite" rows printed between Totals and Stock!
            if (l.contains("amount deposite") || l.contains("registration fees will be shown")) continue
            if (l.contains("balance as on 1st april") || l.contains("previous month")) inStock = true

            val rowPrefix = if (inStock) {
                when {
                    l.contains("1st april") || l.contains("previous month") -> "s4_st0"
                    l.contains("nodal") -> "s4_st1"
                    l.contains("from other inst") -> "s4_st2"
                    l.contains("vaccination during") -> "s4_st3"
                    l.contains("issued") -> "s4_st4"
                    l.contains("net balance") -> "s4_st5"
                    else -> null
                }
            } else {
                when {
                    l.contains("all other inst") || l.contains("instiutions") -> "s4_r1"
                    l.contains("1.1") || l.contains("scp") -> "s4_c1"
                    l.contains("1.2") || l.contains("tsp") -> "s4_c2"
                    l.contains("1.3") || (l.contains("rkvy") && l.contains("gen")) -> "s4_c3"
                    l.contains("1.4") || l.contains("gushala") || (l.contains("rkvy") && l.contains("gau")) -> "s4_c4"
                    Regex("""\b2\.?\s*gaushala""").containsMatchIn(l) && !l.contains("rkvy") -> "s4_c5"
                    l.contains("3.1") || l.contains("bhed") -> "s4_c6"
                    l.contains("3.2") || l.contains("kharif") -> "s4_c7"
                    l.contains("4.") && l.contains("ascad") -> "s4_c8"
                    l.contains("5.1") || l.contains("district mobile") -> "s4_c9"
                    l.contains("5.2") || l.contains("tehsil mobile") -> "s4_c10"
                    l.contains("6.") && (l.contains("rldb") || l.contains("gopalan")) -> "s4_c11"
                    l.contains("surra") -> "s4_c12"
                    l.contains("tada") || l.contains("mada") -> "s4_c13"
                    l.contains("other deptt") -> "s4_c14"
                    l.contains("mass") || l.contains("one day camp") -> "s4_c15"
                    l.contains("outbreak") -> "s4_out"
                    l.contains("total vaccination during") -> "s4_tot_dm"
                    l.contains("upto last") || l.contains("uptolast") -> "s4_tot_lm"
                    l.contains("upto this") -> "s4_tot_tm"
                    else -> null
                }
            }
            if (rowPrefix != null) {
                val isAutoRow = rowPrefix in setOf("s4_tot_dm", "s4_tot_tm", "s4_st5")
                val rowAutoCols = if (inStock) emptySet() else autoCols
                assignNumericTokens(row, bounds, rowPrefix, rowAutoCols, cells, ocrTotals, lowConf, allTotalsOnly = isAutoRow)
            }
        }
        return cells.isNotEmpty()
    }

    private fun buildSheet4Columns(rows: List<TableRow>, hdrIdx: Int): List<ColumnSlot> {
        val slots = mutableListOf<ColumnSlot>()
        val topToks = rows[hdrIdx].tokens.sortedBy { it.centerX }
        val subToks = listOfNotNull(rows.getOrNull(hdrIdx + 1), rows.getOrNull(hdrIdx + 2))
            .flatMap { it.tokens }.sortedBy { it.centerX }

        fun findDiseaseX(name: String): Int? = topToks.firstOrNull {
            it.text.trim().lowercase().startsWith(name)
        }?.centerX

        val hsX = findDiseaseX("hs")
        val bqX = findDiseaseX("bq")
        val fmdX = findDiseaseX("fmd")
        val bruX = findDiseaseX("bruc")
        val lsdX = findDiseaseX("lsd")
        val etX = findDiseaseX("et")
        val poxX = findDiseaseX("pox") ?: topToks.firstOrNull { it.text.lowercase().contains("pox") }?.centerX
            ?: subToks.firstOrNull { it.text.lowercase().contains("pox") }?.centerX
        val pprX = findDiseaseX("ppr")
        val arvX = findDiseaseX("arv")
        val csfX = findDiseaseX("csf")
        val othDiseaseX = topToks.firstOrNull {
            val tl = it.text.trim().lowercase()
            (tl == "others" || tl == "other") && (csfX == null || it.centerX > csfX)
        }?.centerX

        if (hsX != null) {
            slots.add(ColumnSlot("c2", hsX - 18))
            slots.add(ColumnSlot("c3", hsX + 24))
        }
        if (bqX != null) {
            slots.add(ColumnSlot("c4", bqX - 18))
            slots.add(ColumnSlot("c5", bqX + 24))
        }
        if (fmdX != null) {
            slots.add(ColumnSlot("c6", fmdX - 28))
            slots.add(ColumnSlot("c7", fmdX + 4))
            slots.add(ColumnSlot("c8", fmdX + 34))
            slots.add(ColumnSlot("c9", fmdX + 58))
        }
        if (bruX != null) {
            slots.add(ColumnSlot("c10", bruX - 18))
            slots.add(ColumnSlot("c11", bruX + 24))
        }
        if (lsdX != null) slots.add(ColumnSlot("c12", lsdX))
        if (etX != null) {
            slots.add(ColumnSlot("c13", etX - 18))
            slots.add(ColumnSlot("c14", etX + 22))
        }
        if (poxX != null) slots.add(ColumnSlot("c15", poxX))
        if (pprX != null) {
            slots.add(ColumnSlot("c16", pprX - 16))
            slots.add(ColumnSlot("c17", pprX + 18))
        }
        if (arvX != null) {
            slots.add(ColumnSlot("c18", arvX - 20))
            slots.add(ColumnSlot("c19", arvX))
            slots.add(ColumnSlot("c20", arvX + 20))
        }
        if (csfX != null) slots.add(ColumnSlot("c21", csfX))
        if (othDiseaseX != null) slots.add(ColumnSlot("c22", othDiseaseX))

        // Refine using sub-row Cattle/Buffalo/Sheep/Goat headers for ALL diseases
        val cattleToks = subToks.filter { it.text.lowercase().startsWith("cattle") }
        val buffToks = subToks.filter { it.text.lowercase().startsWith("buff") }
        val sheepToks = subToks.filter { it.text.lowercase().startsWith("sheep") }
        val goatToks = subToks.filter { it.text.lowercase().startsWith("goat") }

        fun refinePair(anchorX: Int?, firstCol: String, secondCol: String, firstToks: List<Token>, secondToks: List<Token>) {
            if (anchorX == null) return
            firstToks.minByOrNull { abs(it.centerX - anchorX) }?.let { t ->
                if (abs(t.centerX - anchorX) < 120) {
                    slots.removeAll { it.colKey == firstCol }
                    slots.add(ColumnSlot(firstCol, t.centerX))
                }
            }
            secondToks.minByOrNull { abs(it.centerX - anchorX) }?.let { t ->
                if (abs(t.centerX - anchorX) < 150) {
                    slots.removeAll { it.colKey == secondCol }
                    slots.add(ColumnSlot(secondCol, t.centerX))
                }
            }
        }
        refinePair(hsX, "c2", "c3", cattleToks, buffToks)
        refinePair(bqX, "c4", "c5", cattleToks, buffToks)
        refinePair(fmdX, "c6", "c7", cattleToks, buffToks)
        refinePair(bruX, "c10", "c11", cattleToks, buffToks)
        refinePair(etX, "c13", "c14", sheepToks, goatToks)
        refinePair(pprX, "c16", "c17", sheepToks, goatToks)

        // Total, Male SC/ST/OTH/Tot, Female SC/ST/OTH/Tot, Grand
        val scToks = subToks.filter { it.text.trim().lowercase() == "sc" }
        val stToks = subToks.filter { it.text.trim().lowercase() == "st" }
        val othToks = subToks.filter { it.text.trim().lowercase() == "oth" }
        if (scToks.isNotEmpty()) slots.add(ColumnSlot("c24", scToks[0].centerX))
        if (stToks.isNotEmpty()) slots.add(ColumnSlot("c25", stToks[0].centerX))
        if (othToks.isNotEmpty()) slots.add(ColumnSlot("c26", othToks[0].centerX))
        if (scToks.size >= 2) slots.add(ColumnSlot("c28", scToks[1].centerX))
        if (stToks.size >= 2) slots.add(ColumnSlot("c29", stToks[1].centerX))
        if (othToks.size >= 2) slots.add(ColumnSlot("c30", othToks[1].centerX))

        subToks.firstOrNull { it.text.trim().lowercase() == "total" && (scToks.isEmpty() || it.centerX < scToks[0].centerX) }
            ?.let { slots.add(ColumnSlot("c23", it.centerX, isAutoTotal = true)) }

        return slots.distinctBy { it.colKey }.sortedBy { it.centerX }
    }

    private fun assignNumericTokens(
        row: TableRow,
        bounds: List<ColumnBound>,
        rowPrefix: String,
        autoCols: Set<String>,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        allTotalsOnly: Boolean = false
    ): Int {
        var count = 0
        for (tok in row.tokens) {
            val cleaned = cleanTableNumber(tok.text) ?: continue
            val slot = matchColumn(bounds, tok.centerX) ?: continue
            val id = "${rowPrefix}_${slot.colKey}"
            if (allTotalsOnly || slot.isAutoTotal || slot.colKey in autoCols) {
                ocrTotals[id] = cleaned
            } else if (MprFieldLabels.isValidEditableCellId(id)) {
                cells[id] = cleaned
                if (tok.confidence in 0.01f..0.64f) lowConf.add(id)
                count++
            }
        }
        return count
    }

    // ==================== HANDWRITTEN DIARY / NOTEBOOK PARSER ====================

    /**
     * Handles real user diary photos like:
     * - glvet7.jpg (single page: Vaccination HS 6V, Cow 256, Buff 104 = 360, Owner OBC M 22 F 13, SC M 10 F 7)
     * - b69qr7.jpg (open 2-page notebook: LEFT Vaccination + RIGHT AI 13+6=19 GIR, Online=13, OBC(m) 10+2=12, SC(m) 7)
     * - 46mqai.jpg (single page with 2 sections: TOP AI 13+6=19 GIR + BOTTOM Treatment Cow 25, Buff 4, Owner OBC 12, SC 4)
     */
    private fun parseDiaryPages(
        tokens: List<Token>,
        targetSheet: MprSheet?,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        notes: MutableList<String>
    ) {
        val pages = splitOpenNotebookPages(tokens)
        if (pages.size == 2) {
            notes.add("Open 2-page diary detected (Left & Right parsed separately)")
        }
        for ((pIdx, pageTokens) in pages.withIndex()) {
            val rows = clusterIntoRows(pageTokens)
            parseSingleDiaryPage(rows, targetSheet, cells, ocrTotals, lowConf, notes, pIdx + 1)
        }
    }

    /** Detects a vertical gutter separating Left & Right pages in an open notebook photo. */
    private fun splitOpenNotebookPages(tokens: List<Token>): List<List<Token>> {
        if (tokens.size < 12) return listOf(tokens)
        val xs = tokens.map { it.centerX }.sorted()
        val minX = xs.first()
        val maxX = xs.last()
        val span = maxX - minX
        if (span < 400) return listOf(tokens)

        // Search middle 30%..70% of horizontal span for the biggest empty vertical gap
        var bestGap = 0
        var bestSplitX = -1
        for (i in 1 until xs.size) {
            val mid = (xs[i - 1] + xs[i]) / 2
            val rel = (mid - minX).toFloat() / span.toFloat()
            if (rel !in 0.30f..0.70f) continue
            val gap = xs[i] - xs[i - 1]
            if (gap > bestGap) {
                bestGap = gap
                bestSplitX = mid
            }
        }
        if (bestSplitX > 0 && bestGap > span * 0.14f) {
            val left = tokens.filter { it.centerX < bestSplitX }
            val right = tokens.filter { it.centerX >= bestSplitX }
            if (left.size >= 4 && right.size >= 4) {
                // Confirm it's genuinely 2 pages (e.g. different section cues or second "Date:")
                val leftTxt = left.joinToString(" ") { it.text.lowercase() }
                val rightTxt = right.joinToString(" ") { it.text.lowercase() }
                val leftHasHeader = listOf("vaccin", "treat", "ai", "date", "owner", "obc", "sc").any { leftTxt.contains(it) }
                val rightHasHeader = listOf("vaccin", "treat", "ai", "date", "owner", "obc", "sc").any { rightTxt.contains(it) }
                if (leftHasHeader && rightHasHeader) {
                    return listOf(left, right)
                }
            }
        }
        return listOf(tokens)
    }

    private fun parseSingleDiaryPage(
        rows: List<TableRow>,
        targetSheet: MprSheet?,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        lowConf: MutableSet<String>,
        notes: MutableList<String>,
        pageNo: Int
    ) {
        var activeSheet: MprSheet? = targetSheet
        var activeVaccine = "hs"
        var inOwnerBlock = false
        var activeCategory: String? = null // "obc" | "sc" | "st"
        var aiTotalCount: Int? = null
        var ownerTreeParsed = false

        // Pre-scan for inline 2-column Owner trees (like glvet7.jpg / b69qr7.jpg: OBC on left, SC on right!)
        val ownerRowIdx = rows.indexOfFirst { it.lower.contains("owner") || it.lower.contains("farmer") }

        for (idx in rows.indices) {
            val row = rows[idx]
            val l = row.lower
            if (l.contains("date:") || Regex("""\d{1,2}/\d{1,2}/\d{2,4}\s*(to|-)\s*\d{1,2}/\d{1,2}/\d{2,4}""").containsMatchIn(l)) {
                continue
            }

            // Section switches inside a single diary page (e.g., 46mqai.jpg: AI top, Treatment bottom!)
            when {
                l.contains("vaccin") || l.contains("टीकाकरण") -> {
                    activeSheet = MprSheet.VACCINATION
                    inOwnerBlock = false
                    activeCategory = null
                    notes.add("Page $pageNo: Vaccination section")
                    continue
                }
                l.contains("treat") || l.contains("उपचार") -> {
                    activeSheet = MprSheet.TREATMENT
                    inOwnerBlock = false
                    activeCategory = null
                    notes.add("Page $pageNo: Treatment section")
                    continue
                }
                Regex("""\bsex\s*sorted\b""").containsMatchIn(l) -> {
                    activeSheet = MprSheet.SEX_SORTED
                    inOwnerBlock = false
                    activeCategory = null
                    notes.add("Page $pageNo: Sex Sorted AI section")
                    continue
                }
                Regex("""\bconventional\b""").containsMatchIn(l) -> {
                    activeSheet = MprSheet.CONVENTIONAL
                    inOwnerBlock = false
                    activeCategory = null
                    notes.add("Page $pageNo: Conventional AI section")
                    continue
                }
                Regex("""\bai\b""").containsMatchIn(l) && !l.contains("detail") && !l.contains("benefic") -> {
                    val aiSheet = if (targetSheet == MprSheet.CONVENTIONAL) MprSheet.CONVENTIONAL
                    else if (targetSheet == MprSheet.SEX_SORTED) MprSheet.SEX_SORTED
                    else MprSheet.CONVENTIONAL
                    activeSheet = aiSheet
                    inOwnerBlock = false
                    activeCategory = null
                    val prefix = if (aiSheet == MprSheet.SEX_SORTED) "s2" else "s3"

                    // Handle "AI -> 13+6 = 19 GIR"
                    val aiCount = extractFirstCountOrSum(l)
                    if (aiCount != null) {
                        aiTotalCount = aiCount.toIntOrNull()
                        val breedCol = detectBreedCol(l) ?: "c1"
                        cells["${prefix}_r0_$breedCol"] = aiCount
                        cells["${prefix}_f1_dm"] = aiCount
                        notes.add("Page $pageNo: AI=$aiCount ($breedCol) -> $prefix")
                    }
                    continue
                }
            }

            // Handle "Online = 13" / "Bharat Pashudhan" (b69qr7.jpg!)
            if (l.contains("online") || l.contains("upload") || l.contains("bharat pashudhan")) {
                val aiSheet = activeSheet.takeIf { it == MprSheet.SEX_SORTED || it == MprSheet.CONVENTIONAL }
                    ?: if (targetSheet == MprSheet.SEX_SORTED) MprSheet.SEX_SORTED else MprSheet.CONVENTIONAL
                val p = if (aiSheet == MprSheet.SEX_SORTED) "s2" else "s3"
                val up = extractFirstCountOrSum(l)
                if (up != null) {
                    cells["${p}_bp2"] = up
                    if (aiTotalCount != null) cells["${p}_bp1"] = aiTotalCount.toString()
                    notes.add("Page $pageNo: Online/BP Uploaded=$up -> ${p}_bp2")
                }
                continue
            }

            // Owner / Farmers tree header
            if (l.contains("owner") || l.contains("farmer") || (l.contains("obc") && l.contains("sc"))) {
                inOwnerBlock = true
                if (!ownerTreeParsed && activeSheet != null) {
                    val consumed = parseOwnerTreeBlock(rows, idx, activeSheet!!, cells, ocrTotals, notes, pageNo)
                    if (consumed) {
                        ownerTreeParsed = true
                        continue
                    }
                }
                continue
            }

            // Skip remaining lines already parsed by column-aware owner tree
            if (ownerTreeParsed && inOwnerBlock) {
                if (l.contains("obc") || l.contains("sc") || l.contains("st") || l.contains("gen") ||
                    Regex("""^[mf]\b""").containsMatchIn(l.trim()) ||
                    row.tokens.all { cleanTableNumber(it.text) != null || it.text.lowercase() in setOf("m", "f", "obc", "sc", "st", "gen", "→", "->", "-") }
                ) continue
            }

            // Inside Vaccination section
            if (activeSheet == MprSheet.VACCINATION && !inOwnerBlock) {
                detectVaccineKey(l)?.let { activeVaccine = it }
                val cowVal = valueAfterKeyword(listOf("cow", "cattle", "गाय"), l)
                val buffVal = valueAfterKeyword(listOf("buff", "buffalo", "भैंस"), l)
                val sheepVal = valueAfterKeyword(listOf("sheep", "भेड़"), l)
                val goatVal = valueAfterKeyword(listOf("goat", "बकरी"), l)
                if (cowVal != null) cells[vaccineColId(activeVaccine, "cow")] = cowVal
                if (buffVal != null) cells[vaccineColId(activeVaccine, "buff")] = buffVal
                if (sheepVal != null) cells[vaccineColId(activeVaccine, "sheep")] = sheepVal
                if (goatVal != null) cells[vaccineColId(activeVaccine, "goat")] = goatVal

                // Capture underlined vaccine total (e.g., "360" or "HS -> 6V -> 360")
                val stripped = l
                    .replace(Regex("""\d+\s*v\b"""), "")
                    .replace(Regex("""\b(hs|bq|fmd|lsd|et|ppr|arv|csf)\b"""), "")
                    .replace("->", "")
                    .replace("→", "")
                    .trim()
                if (cowVal == null && buffVal == null && sheepVal == null && goatVal == null) {
                    val onlyNum = cleanTableNumber(stripped)
                    if (onlyNum != null && (onlyNum.toIntOrNull() ?: 0) > 0) {
                        ocrTotals.putIfAbsent("s4_r1_c23", onlyNum)
                    }
                }
                continue
            }

            // Inside Treatment section
            if (activeSheet == MprSheet.TREATMENT && !inOwnerBlock) {
                valueAfterKeyword(listOf("cow", "cattle", "गाय"), l)?.let { cells["s1_t1_c0"] = it }
                valueAfterKeyword(listOf("buff", "buffalo", "भैंस"), l)?.let { cells["s1_t1_c1"] = it }
                valueAfterKeyword(listOf("sheep", "भेड़"), l)?.let { cells["s1_t1_c2"] = it }
                valueAfterKeyword(listOf("goat", "बकरी"), l)?.let { cells["s1_t1_c3"] = it }
                valueAfterKeyword(listOf("equine", "horse", "घोड़ा"), l)?.let { cells["s1_t1_c4"] = it }
                valueAfterKeyword(listOf("camel", "ऊँट", "ऊंट"), l)?.let { cells["s1_t1_c5"] = it }
                valueAfterKeyword(listOf("dosing", "dose", "डोजिंग"), l)?.let { cells["s1_t1_c8"] = it }
                valueAfterKeyword(listOf("dusting", "dust", "डस्टिंग"), l)?.let { cells["s1_t1_c10"] = it }
                continue
            }

            // Inside Breeding AI section
            if ((activeSheet == MprSheet.SEX_SORTED || activeSheet == MprSheet.CONVENTIONAL) && !inOwnerBlock) {
                val p = if (activeSheet == MprSheet.SEX_SORTED) "s2" else "s3"
                val breedCol = detectBreedCol(l)
                if (breedCol != null) {
                    val v = extractFirstCountOrSum(l)
                    if (v != null) {
                        cells["${p}_r0_$breedCol"] = v
                        cells.putIfAbsent("${p}_f1_dm", v)
                    }
                }
            }

            // Single-category fallback inside owner block
            if (inOwnerBlock && activeSheet != null) {
                if (l.contains("obc") || l.contains("gen") || l.contains("oth")) activeCategory = "obc"
                if (Regex("""\bsc\b""").containsMatchIn(l)) activeCategory = "sc"
                if (Regex("""\bst\b""").containsMatchIn(l)) activeCategory = "st"
                if (activeCategory != null) {
                    val mVal = valueAfterKeyword(listOf("male", "m"), l)
                    val fVal = valueAfterKeyword(listOf("female", "f"), l)
                    if (mVal != null) putFarmerCell(activeSheet!!, activeCategory!!, isMale = true, mVal, cells)
                    if (fVal != null) putFarmerCell(activeSheet!!, activeCategory!!, isMale = false, fVal, cells)
                }
            }
        }
        // Keep compiler happy about ownerRowIdx (useful reference for diagnostics)
        if (ownerRowIdx >= 0 && !ownerTreeParsed) {
            notes.add("Page $pageNo: Owner/Farmers row seen — verify counts in Review")
        }
    }

    /**
     * Parses side-by-side handwritten Owner trees seen in glvet7.jpg, b69qr7.jpg, and 46mqai.jpg:
     *   OBC (m)    SC (m)
     *   M -> 22    M -> 10
     *   F -> 13    F -> 7
     *   -------    ------
     *   35         17
     */
    private fun parseOwnerTreeBlock(
        rows: List<TableRow>,
        startIdx: Int,
        sheet: MprSheet,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        notes: MutableList<String>,
        pageNo: Int
    ): Boolean {
        val catColumns = mutableListOf<Pair<String, Int>>() // (cat, centerX)
        var hdrRowIdx = -1
        for (i in startIdx until minOf(rows.size, startIdx + 3)) {
            val found = mutableListOf<Pair<String, Int>>()
            for (tok in rows[i].tokens) {
                val t = tok.text.trim().lowercase().removeSurrounding("(", ")")
                when {
                    t == "obc" || t == "gen" || t == "general" || t == "oth" -> found.add("obc" to tok.centerX)
                    t == "sc" -> found.add("sc" to tok.centerX)
                    t == "st" -> found.add("st" to tok.centerX)
                }
            }
            if (found.isNotEmpty()) {
                catColumns.addAll(found.sortedBy { it.second })
                hdrRowIdx = i
                break
            }
        }
        if (catColumns.isEmpty() || hdrRowIdx < 0) return false

        val bounds = buildBounds(catColumns.map { ColumnSlot(it.first, it.second) })
        val mByCat = mutableMapOf<String, String>()
        val fByCat = mutableMapOf<String, String>()

        // Detect "(m)" header hint (e.g. b69qr7.jpg: "OBC (m) 10+2=12   SC (m) 7")
        val hdrText = rows[hdrRowIdx].lower
        val hdrSaysMale = hdrText.contains("(m)")

        var sawAny = false
        for (rIdx in hdrRowIdx + 1 until minOf(rows.size, hdrRowIdx + 6)) {
            val r = rows[rIdx]
            val l = r.lower
            if (l.contains("treatment") || l.contains("vaccination") || l.contains("ai ")) break

            val hasM = Regex("""\b(m|male)\b""").containsMatchIn(l)
            val hasF = Regex("""\b(f|female)\b""").containsMatchIn(l)
            val toks = r.tokens

            if (hasM && hasF) {
                // "M   F   M   F" row (e.g. 46mqai.jpg!) followed by values on next row
                val genderToks = toks.filter { it.text.lowercase() in setOf("m", "f", "male", "female") }
                val next = rows.getOrNull(rIdx + 1)
                if (next != null && genderToks.size >= 2) {
                    val gBounds = buildBounds(genderToks.mapIndexed { gi, g ->
                        val cat = matchColumn(bounds, g.centerX)?.colKey ?: catColumns.first().first
                        val isM = g.text.lowercase().startsWith("m")
                        ColumnSlot("${cat}_${if (isM) "m" else "f"}", g.centerX)
                    })
                    next.tokens.forEach { nt ->
                        val v = cleanTableNumber(nt.text) ?: return@forEach
                        val slot = matchColumn(gBounds, nt.centerX) ?: return@forEach
                        val parts = slot.colKey.split("_")
                        if (parts.size == 2) {
                            putFarmerCell(sheet, parts[0], parts[1] == "m", v, cells)
                            sawAny = true
                        }
                    }
                    break
                }
            } else if (hasM && !hasF) {
                // Row of Male counts across categories
                for (tok in toks) {
                    val v = cleanTableNumber(tok.text) ?: continue
                    val cat = matchColumn(bounds, tok.centerX)?.colKey ?: continue
                    if (cat !in mByCat) {
                        mByCat[cat] = v
                        putFarmerCell(sheet, cat, true, v, cells)
                        sawAny = true
                    }
                }
            } else if (hasF && !hasM) {
                // Row of Female counts across categories
                for (tok in toks) {
                    val v = cleanTableNumber(tok.text) ?: continue
                    val cat = matchColumn(bounds, tok.centerX)?.colKey ?: continue
                    if (cat !in fByCat) {
                        fByCat[cat] = v
                        putFarmerCell(sheet, cat, false, v, cells)
                        sawAny = true
                    }
                }
            } else {
                // Pure numbers row: if M & F already seen -> subtotal check! Else assign sequentially (M then F, or M if "(m)")
                val nums = toks.mapNotNull { t -> cleanTableNumber(t.text)?.let { t to it } }
                if (nums.isEmpty()) continue
                if (mByCat.isEmpty() && hdrSaysMale) {
                    nums.forEach { (tok, v) ->
                        val cat = matchColumn(bounds, tok.centerX)?.colKey ?: return@forEach
                        val sumV = extractFirstCountOrSum(v) ?: v
                        mByCat[cat] = sumV
                        putFarmerCell(sheet, cat, true, sumV, cells)
                        sawAny = true
                    }
                } else if (mByCat.isEmpty()) {
                    nums.forEach { (tok, v) ->
                        val cat = matchColumn(bounds, tok.centerX)?.colKey ?: return@forEach
                        mByCat[cat] = v
                        putFarmerCell(sheet, cat, true, v, cells)
                        sawAny = true
                    }
                } else if (fByCat.isEmpty()) {
                    nums.forEach { (tok, v) ->
                        val cat = matchColumn(bounds, tok.centerX)?.colKey ?: return@forEach
                        fByCat[cat] = v
                        putFarmerCell(sheet, cat, false, v, cells)
                        sawAny = true
                    }
                } else if (nums.size == 1 && nums[0].second.toIntOrNull()?.let { it > 0 } == true) {
                    // Grand total farmers check (e.g. "52" at bottom of glvet7.jpg!)
                    val gtId = when (sheet) {
                        MprSheet.TREATMENT -> "s1_t1_c23"
                        MprSheet.VACCINATION -> "s4_r1_c32"
                        else -> null
                    }
                    gtId?.let { ocrTotals.putIfAbsent(it, nums[0].second) }
                }
            }
        }
        if (sawAny) notes.add("Page $pageNo: Owner/Farmers tree parsed (${catColumns.joinToString(",") { it.first.uppercase() }})")
        return sawAny
    }

    private fun putFarmerCell(
        sheet: MprSheet,
        cat: String,
        isMale: Boolean,
        value: String,
        cells: MutableMap<String, String>
    ) {
        val id = when (sheet) {
            MprSheet.TREATMENT -> when (cat) {
                "sc" -> if (isMale) "s1_t1_c15" else "s1_t1_c19"
                "st" -> if (isMale) "s1_t1_c16" else "s1_t1_c20"
                else -> if (isMale) "s1_t1_c17" else "s1_t1_c21"
            }
            MprSheet.VACCINATION -> when (cat) {
                "sc" -> if (isMale) "s4_r1_c24" else "s4_r1_c28"
                "st" -> if (isMale) "s4_r1_c25" else "s4_r1_c29"
                else -> if (isMale) "s4_r1_c26" else "s4_r1_c30"
            }
            MprSheet.SEX_SORTED -> when (cat) {
                "st" -> if (isMale) "s2_ben_0_c0" else "s2_ben_1_c0"
                "sc" -> if (isMale) "s2_ben_0_c1" else "s2_ben_1_c1"
                else -> if (isMale) "s2_ben_0_c2" else "s2_ben_1_c2"
            }
            MprSheet.CONVENTIONAL -> when (cat) {
                "st" -> if (isMale) "s3_ben_0_c0" else "s3_ben_1_c0"
                "sc" -> if (isMale) "s3_ben_0_c1" else "s3_ben_1_c1"
                else -> if (isMale) "s3_ben_0_c2" else "s3_ben_1_c2"
            }
            MprSheet.AMOUNT_DEPOSIT, MprSheet.ATTENDANCE -> null
        } ?: return
        cells[id] = value
    }

    // ==================== HELPERS ====================

    private fun detectVaccineKey(l: String): String? = when {
        Regex("""\bhs\b""").containsMatchIn(l) -> "hs"
        Regex("""\bbq\b""").containsMatchIn(l) -> "bq"
        Regex("""\bfmd\b""").containsMatchIn(l) -> "fmd"
        l.contains("bruc") -> "bru"
        Regex("""\blsd\b""").containsMatchIn(l) -> "lsd"
        Regex("""\bet\b""").containsMatchIn(l) -> "et"
        Regex("""\bppr\b""").containsMatchIn(l) -> "ppr"
        Regex("""\barv\b""").containsMatchIn(l) -> "arv"
        Regex("""\bcsf\b""").containsMatchIn(l) -> "csf"
        else -> null
    }

    private fun vaccineColId(vaccine: String, species: String): String = when (vaccine) {
        "hs" -> if (species == "buff") "s4_r1_c3" else "s4_r1_c2"
        "bq" -> if (species == "buff") "s4_r1_c5" else "s4_r1_c4"
        "fmd" -> when (species) {
            "buff" -> "s4_r1_c7"
            "sheep", "goat" -> "s4_r1_c8"
            else -> "s4_r1_c6"
        }
        "bru" -> if (species == "buff") "s4_r1_c11" else "s4_r1_c10"
        "lsd" -> "s4_r1_c12"
        "et" -> if (species == "goat") "s4_r1_c14" else "s4_r1_c13"
        "ppr" -> if (species == "goat") "s4_r1_c17" else "s4_r1_c16"
        "arv" -> "s4_r1_c18"
        "csf" -> "s4_r1_c21"
        else -> "s4_r1_c22"
    }

    private fun parseAmountDepositTable(
        rows: List<TableRow>,
        cells: MutableMap<String, String>,
        ocrTotals: MutableMap<String, String>,
        notes: MutableList<String>
    ): Boolean {
        var inSexSorted = false
        var inFeeSection = false
        var count = 0
        for (row in rows) {
            val l = row.lower
            if (l.contains("16-artificial") || l.contains("16 - artificial") || l.contains("sex sorted semen")) {
                inSexSorted = true
            } else if (l.contains("15-artificial") || l.contains("15 - artificial") || l.contains("conventional semen")) {
                inSexSorted = false
            }
            if (l.contains("40-artificial") || l.contains("40 - artificial") || l.contains("insemination fee")) {
                inFeeSection = true
            }

            // Rightmost numeric token on the row corresponds to NO. O AI / Rs
            val numTok = row.tokens.sortedBy { it.centerX }.lastOrNull { cleanTableNumber(it.text) != null }
                ?.let { cleanTableNumber(it.text) }

            if (l.contains("total rs") || (inFeeSection && l.startsWith("total"))) {
                if (numTok != null) ocrTotals["s5_fee_total"] = numTok
                continue
            }
            if (numTok == null) continue

            when {
                inFeeSection || l.contains("fee@") || l.contains("doorstep fee") || l.contains("rs50") || l.contains("rs70") -> {
                    when {
                        l.contains("70") || (inSexSorted && l.contains("sorted")) -> {
                            cells["s5_fee_ss_ai"] = numTok; count++
                        }
                        l.contains("50") || l.contains("conventional ai fee") -> {
                            cells["s5_fee_conv_ai"] = numTok; count++
                        }
                        l.contains("doorstep") && inSexSorted -> {
                            cells["s5_fee_ss_ds"] = numTok; count++
                        }
                        l.contains("doorstep") -> {
                            if (!cells.containsKey("s5_fee_conv_ds")) {
                                cells["s5_fee_conv_ds"] = numTok
                            } else {
                                cells["s5_fee_ss_ds"] = numTok
                            }
                            count++
                        }
                    }
                }
                else -> {
                    val col = when {
                        l.contains("other") && l.contains("buff") -> "c14"
                        l.contains("other") && l.contains("cattle") -> "c6"
                        l.contains("hf") && l.contains("100") -> "c9"
                        (l.contains("jr") || l.contains("jersey") || l.contains("jersy")) && l.contains("100") -> "c10"
                        l.contains("hf") && (l.contains("50") || l.contains("cross")) -> "c7"
                        (l.contains("jr") || l.contains("jersey") || l.contains("jersy")) && (l.contains("50") || l.contains("cross")) -> "c8"
                        else -> detectBreedCol(l)
                    }
                    if (col != null) {
                        val sec = if (inSexSorted) "s" else "c"
                        cells["s5_${sec}_$col"] = numTok
                        count++
                    }
                }
            }
        }
        if (count > 0) notes.add("Amount Deposit matched $count entries")
        return count > 0
    }

    private fun parseAttendanceTable(
        rows: List<TableRow>,
        cells: MutableMap<String, String>,
        notes: MutableList<String>
    ): Boolean {
        val dayNums = (16..31).toList() + (1..15).toList()
        var dayColMap: List<Pair<Int, Int>>? = null // Pair(dayNumber, centerX)
        var staffIdx = 1
        var count = 0
        for (row in rows) {
            val l = row.lower
            // Detect 16 17 18 ... 31 1 2 ... 15 header row
            val numsInRow = row.tokens.mapNotNull { t ->
                val v = t.text.trim().toIntOrNull()
                if (v != null && v in 1..31) v to t.centerX else null
            }
            if (numsInRow.size >= 15 && numsInRow.any { it.first == 16 } && numsInRow.any { it.first == 15 }) {
                dayColMap = numsInRow
                continue
            }
            if (l.contains("कार्मिक") || l.contains("अवकाश") || l.contains("उपस्थिति") || l.contains("राजस्थान")) continue

            if (dayColMap != null && staffIdx <= 8 && row.tokens.size >= 4) {
                val sorted = row.tokens.sortedBy { it.centerX }
                val firstDayX = dayColMap.minOf { it.second }
                val leftWords = sorted.filter { it.centerX < firstDayX - 15 }.map { it.text }
                if (leftWords.isNotEmpty() && !leftWords.joinToString("").all { it.isDigit() }) {
                    cells["s6_r${staffIdx}_name"] = leftWords.first()
                    if (leftWords.size > 1) cells["s6_r${staffIdx}_post"] = leftWords.drop(1).joinToString(" ")
                    dayColMap.forEach { (dNum, cx) ->
                        val tok = sorted.minByOrNull { abs(it.centerX - cx) }
                        if (tok != null && abs(tok.centerX - cx) < 28 && tok.text.length <= 4) {
                            cells["s6_r${staffIdx}_d$dNum"] = tok.text.uppercase()
                            count++
                        }
                    }
                    staffIdx++
                }
            }
        }
        if (count > 0) notes.add("Attendance matched $count day marks across ${staffIdx - 1} staff")
        return count > 0 || staffIdx > 1
    }

    private fun detectBreedCol(l: String): String? = when {
        l.contains("gir") || l.contains("गिर") -> "c1"
        l.contains("rathi") || l.contains("राठी") -> "c2"
        l.contains("thar") || l.contains("थार") -> "c3"
        l.contains("sahiwal") || l.contains("साहीवाल") -> "c4"
        l.contains("kankrej") || l.contains("कांक्रेज") -> "c5"
        l.contains("hf cross") || Regex("""\bhf\b""").containsMatchIn(l) -> "c7"
        l.contains("jersy") || l.contains("jersey") || l.contains("जर्सी") -> "c8"
        l.contains("murrah") || l.contains("मुर्रा") -> "c12"
        l.contains("surti") || l.contains("सुर्ती") -> "c13"
        else -> null
    }

    /** Evaluates inline sum "13+6" -> "19" or returns first clean count, skipping vials like "6V". */
    internal fun extractFirstCountOrSum(text: String): String? {
        val clean = MprCalculator.normalizeDigits(text)
            .replace(Regex("""(?i)\b\d+\s*v(ials?)?\b"""), " ")
        // Explicit sum like "13+6=19" or "13+6"
        Regex("""(\d+)\s*\+\s*(\d+)(?:\s*=\s*(\d+))?""").find(clean)?.let { m ->
            val a = m.groupValues[1].toIntOrNull()
            val b = m.groupValues[2].toIntOrNull()
            val eq = m.groupValues[3].toIntOrNull()
            if (eq != null) return eq.toString()
            if (a != null && b != null) return (a + b).toString()
        }
        return Regex("""\b(\d+(?:\.\d+)?)\b""").find(clean)?.groupValues?.get(1)?.let {
            val d = it.toDoubleOrNull() ?: return null
            if (d in 1950.0..2100.0 && it.length == 4) null else MprCalculator.formatNum(d)
        }
    }

    private fun valueAfterKeyword(keywords: List<String>, lineLower: String): String? {
        val cleaned = lineLower.replace(Regex("""(?i)\b\d+\s*v(ials?)?\b"""), " ")
        for (kw in keywords) {
            val regex = if (kw.length <= 2 && kw.all { it in 'a'..'z' }) {
                Regex("""\b$kw\b\s*[-:=→>]*\s*(\d+(?:\s*\+\s*\d+)?(?:\.\d+)?)""")
            } else {
                Regex("""$kw\s*[-:=→>]*\s*(\d+(?:\s*\+\s*\d+)?(?:\.\d+)?)""")
            }
            regex.find(cleaned)?.let { m ->
                val raw = m.groupValues[1].replace(" ", "")
                val d = MprCalculator.parseNumber(raw)
                return MprCalculator.formatNum(d)
            }
        }
        return null
    }

    /** Cleans a single OCR cell token into a numeric string, fixing common handwriting mistakes. */
    internal fun cleanTableNumber(raw: String): String? {
        var t = MprCalculator.normalizeDigits(raw.trim())
            .trim('|', '[', ']', '(', ')', ',', ';', ':', ' ', '-', '—', '_', '.', '₹')
        if (t.isEmpty()) return null
        val low = t.lowercase()
        if (low in setOf("nil", "na", "n/a", "null", "none", "sc", "st", "oth", "m", "f")) return null
        // Skip vial markers like "6v", "10v"
        if (Regex("""^\d+v$""").matches(low)) return null
        // Skip dates & year ranges
        if (t.contains("/") || Regex("""\d{4}-\d{2}""").containsMatchIn(t)) return null

        // Single-char or digit-only handwriting confusion repair
        val mapped = t.map { ch ->
            when (ch) {
                'O', 'o', 'Q', 'D' -> '0'
                'l', 'I', '|', '!' -> '1'
                'Z', 'z' -> '2'
                'S', 's' -> '5'
                'B' -> '8'
                else -> ch
            }
        }.joinToString("")

        if (mapped.contains("+")) {
            val parts = mapped.split("+").filter { it.isNotEmpty() }
            if (parts.size >= 2 && parts.all { it.toDoubleOrNull() != null }) {
                return MprCalculator.formatNum(parts.sumOf { it.toDouble() })
            }
            return null
        }
        if (!Regex("""^\d+(?:\.\d+)?$""").matches(mapped)) return null
        val d = mapped.toDoubleOrNull() ?: return null
        if (d < 0) return null
        if (mapped.length == 4 && d.toInt() in 1950..2100) return null
        return MprCalculator.formatNum(d)
    }
}
