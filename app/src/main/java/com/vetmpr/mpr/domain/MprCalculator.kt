package com.vetmpr.mpr.domain

import com.vetmpr.mpr.model.MprKpiSummary
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure deterministic calculation engine replicating 100% of the formulas
 * across all 4 official Rajasthan Animal Husbandry MPR (2025-26) sheets.
 */
object MprCalculator {

    private val s1TreatAutoCols = setOf(7, 12, 14, 18, 22, 23)
    private val s1OutbreakAutoCols = setOf(7, 9, 13, 17, 18)
    private val breedingAutoCols = setOf(11, 14, 15, 17)
    private val s4VacAutoCols = setOf(23, 27, 31, 32)

    val defaultInitialCells: Map<String, String> = mapOf(
        "s4_dist" to "Sri Ganganagar"
    )

    // v1.4: shared digit normalization. Devanagari digits (Hindi typing) must
    // parse the same as ASCII. Manual typing, OCR, Gemini and stored cells
    // all route through here so totals never silently become 0.
    fun normalizeDigits(input: String): String {
        val devDigits = "०१२३४५६७८९"
        val sb = StringBuilder(input.length)
        for (ch in input) {
            val idx = devDigits.indexOf(ch)
            sb.append(if (idx >= 0) ('0' + idx) else ch)
        }
        return sb.toString()
    }

    fun parseNumber(raw: String?): Double {
        if (raw.isNullOrBlank()) return 0.0
        val cleaned = normalizeDigits(raw.trim())
            .replace("₹", "")
            .replace(Regex("(?i)rs\\.?"), "")
            .replace("/-", "")
            .replace(",", "")
            .replace(" ", "")
        if (cleaned.isEmpty()) return 0.0
        if (cleaned.contains("+")) {
            val parts = cleaned.split("+").filter { it.isNotEmpty() }
            if (parts.isEmpty()) return 0.0
            var total = 0.0
            for (p in parts) {
                val v = p.toDoubleOrNull() ?: return 0.0
                total += v
            }
            return total
        }
        return cleaned.toDoubleOrNull() ?: 0.0
    }

    fun normalizeCellInput(input: String): String = normalizeDigits(input).trim()

    fun isReadOnlyId(id: String): Boolean {
        if (id.startsWith("s1_t1_c")) {
            val c = id.removePrefix("s1_t1_c").toIntOrNull() ?: return false
            return c in s1TreatAutoCols
        }
        if (id.startsWith("s1_t2_tot_")) return true
        if (id.startsWith("s1_t2_r")) {
            val idx = id.indexOf("_c")
            if (idx > 0) {
                val c = id.substring(idx + 2).toIntOrNull() ?: return false
                return c in s1TreatAutoCols
            }
        }
        if (id.startsWith("s1_t3_tot_")) return true
        if (id.startsWith("s1_t3_r")) {
            val idx = id.indexOf("_c")
            if (idx > 0) {
                val c = id.substring(idx + 2).toIntOrNull() ?: return false
                return c in s1OutbreakAutoCols
            }
        }
        if (id.startsWith("s1_t4_r3_")) return true
        if (id.startsWith("s1_t4_r")) {
            val c = id.substringAfterLast("_c").toIntOrNull()
            if (c != null && c >= 7) return true
        }
        if (id.startsWith("s2_r5_") || id.startsWith("s2_r11_")) return true
        if (id.startsWith("s2_r")) {
            val c = id.substringAfterLast("_c").toIntOrNull()
            if (c != null && c in breedingAutoCols) return true
        }
        if (id in setOf("s2_f2_dm", "s2_f2_um", "s2_f4_dm", "s2_f4_um")) return true
        if (id.startsWith("s2_ben_2_")) return true
        if (id.startsWith("s2_ben_") && (id.endsWith("_c3") || id.endsWith("_c7"))) return true

        if (id.startsWith("s3_r5_") || id.startsWith("s3_r9_")) return true
        if (id.startsWith("s3_r")) {
            val c = id.substringAfterLast("_c").toIntOrNull()
            if (c != null && c in breedingAutoCols) return true
        }
        if (id in setOf("s3_f2_dm", "s3_f2_um", "s3_f4_dm", "s3_f4_um")) return true
        if (id.startsWith("s3_ben_2_")) return true
        if (id.startsWith("s3_ben_") && (id.endsWith("_c3") || id.endsWith("_c7"))) return true

        if (id.startsWith("s4_tot_dm_") || id.startsWith("s4_tot_tm_")) return true
        if (id.startsWith("s4_st5_")) return true
        if (id.startsWith("s4_r1_c") || id.startsWith("s4_c") || id.startsWith("s4_out_c") || id.startsWith("s4_tot_lm_c")) {
            val c = id.substringAfterLast("_c").toIntOrNull()
            if (c != null && c in s4VacAutoCols) return true
        }
        if (id in setOf("s5_fee_total", "s5_c_tot", "s5_s_tot")) return true
        if (Regex("^s6_r[1-8]_cl_(tot|bal)$").matches(id)) return true
        return false
    }

    fun recalculate(editableCells: Map<String, String>): Map<String, String> {
        val m = editableCells.toMutableMap()

        fun num(id: String): Double = parseNumber(m[id])
        fun has(id: String): Boolean = !m[id].isNullOrBlank()
        fun anyHas(ids: List<String>): Boolean = ids.any { has(it) }
        // Auto cells are deterministic totals. v1.2: leave them EMPTY (absent)
        // until at least one component is present, so a blank form shows
        // blank totals instead of "0" and totals never tick a value without real data.
        fun setNum(id: String, value: Double) {
            m[id] = formatNum(value)
        }
        fun setIf(id: String, present: Boolean, value: Double) {
            if (present) m[id] = formatNum(value) else m.remove(id)
        }

        // ==================== SHEET 1 — TREATMENT ====================
        // Photo ground truth (blank Treatment proforma):
        //  Sec1: A1 = sum(Cattle..Other c0..c6); A2=Dosing(c8) A3=Dusting(c10)
        //        Total During M = A1+A2+A3 -> c12
        //        Total Upto Last M = B3 -> c13 (typed)
        //        Total Upto This M = A1+A2+A3+B3 -> c14  (only if c13 present)
        //        Male Total = SC+ST+OTH -> c18; Female Total -> c22; Grand = c18+c22 -> c23
        fun calcTreatOne(prefix: String) {
            val speciesIds = (0..6).map { "${prefix}_c$it" }
            val hasSpecies = anyHas(speciesIds)
            val a1 = speciesIds.sumOf { num(it) }
            setIf("${prefix}_c7", hasSpecies, a1)                       // A1 Total During Month (species)
            val hasAdm = anyHas(listOf("${prefix}_c8", "${prefix}_c10")) // A2/A3 typed
            val totDm = a1 + num("${prefix}_c8") + num("${prefix}_c10")
            setIf("${prefix}_c12", hasSpecies || hasAdm, totDm)          // A1+A2+A3
            // B3 (c13) is typed; Upto This Month computes whenever B3 is typed
            setIf("${prefix}_c14", has("${prefix}_c13"), totDm + num("${prefix}_c13"))
            val mIds = listOf("${prefix}_c15", "${prefix}_c16", "${prefix}_c17")
            val fIds = listOf("${prefix}_c19", "${prefix}_c20", "${prefix}_c21")
            val mTot = mIds.sumOf { num(it) }
            val fTot = fIds.sumOf { num(it) }
            setIf("${prefix}_c18", anyHas(mIds), mTot)
            setIf("${prefix}_c22", anyHas(fIds), fTot)
            setIf("${prefix}_c23", anyHas(mIds) || anyHas(fIds), mTot + fTot)
        }

        calcTreatOne("s1_t1")
        for (r in 1..5) calcTreatOne("s1_t2_r$r")
        listOf("tgt", "cdm", "cum").forEach { k ->
            val ids = (1..5).map { "s1_t2_r${it}_$k" }
            setIf("s1_t2_tot_$k", anyHas(ids), ids.sumOf { num(it) })
        }
        for (c in 0 until 24) {
            val ids = (1..5).map { "s1_t2_r${it}_c$c" }
            setIf("s1_t2_tot_c$c", anyHas(ids), ids.sumOf { num(it) })
        }

        for (r in 1..4) {
            val spIds = (0..6).map { "s1_t3_r${r}_c$it" }
            val sp = spIds.sumOf { num(it) }
            setIf("s1_t3_r${r}_c7", anyHas(spIds), sp)
            setIf("s1_t3_r${r}_c9", has("s1_t3_r${r}_c8"), sp + num("s1_t3_r${r}_c8"))
            val mIds = listOf("s1_t3_r${r}_c10", "s1_t3_r${r}_c11", "s1_t3_r${r}_c12")
            val fIds = listOf("s1_t3_r${r}_c14", "s1_t3_r${r}_c15", "s1_t3_r${r}_c16")
            val mTot = mIds.sumOf { num(it) }
            val fTot = fIds.sumOf { num(it) }
            setIf("s1_t3_r${r}_c13", anyHas(mIds), mTot)
            setIf("s1_t3_r${r}_c17", anyHas(fIds), fTot)
            setIf("s1_t3_r${r}_c18", anyHas(mIds) || anyHas(fIds), mTot + fTot)
        }
        listOf("mort", "morb").forEach { k ->
            val ids = (1..4).map { "s1_t3_r${it}_$k" }
            setIf("s1_t3_tot_$k", anyHas(ids), ids.sumOf { num(it) })
        }
        for (c in 0 until 19) {
            val ids = (1..4).map { "s1_t3_r${it}_c$c" }
            setIf("s1_t3_tot_c$c", anyHas(ids), ids.sumOf { num(it) })
        }

        // Section 4 fees: Totals c7/c8 and UPTO THIS MONTH row r3 only when present.
        for (r in 1..2) {
            val chgIds = listOf("s1_t4_r${r}_c1", "s1_t4_r${r}_c3", "s1_t4_r${r}_c5")
            val notIds = listOf("s1_t4_r${r}_c2", "s1_t4_r${r}_c4", "s1_t4_r${r}_c6")
            setIf("s1_t4_r${r}_c7", anyHas(chgIds), chgIds.sumOf { num(it) })
            setIf("s1_t4_r${r}_c8", anyHas(notIds), notIds.sumOf { num(it) })
        }
        for (c in 1..8) {
            val ids = listOf("s1_t4_r1_c$c", "s1_t4_r2_c$c")
            setIf("s1_t4_r3_c$c", anyHas(ids), ids.sumOf { num(it) })
        }

        // ==================== SHEET 2 (SEX SORTED) ====================
        for (r in 0..11) {
            if (r == 5 || r == 11) continue
            val cowIds = (1..10).map { "s2_r${r}_c$it" }
            val cow = cowIds.sumOf { num(it) }
            setIf("s2_r${r}_c11", anyHas(cowIds), cow)
            val buffIds = listOf("s2_r${r}_c12", "s2_r${r}_c13")
            val buff = buffIds.sumOf { num(it) }
            setIf("s2_r${r}_c14", anyHas(buffIds), buff)
            val gt = cow + buff
            setIf("s2_r${r}_c15", anyHas(cowIds) || anyHas(buffIds), gt)
            setIf("s2_r${r}_c17", has("s2_r${r}_c16"), gt + num("s2_r${r}_c16"))
        }
        for (c in 1..17) {
            setIf("s2_r5_c$c", anyHas(listOf("s2_r3_c$c", "s2_r4_c$c")), num("s2_r3_c$c") + num("s2_r4_c$c"))
            val netIds = listOf("s2_r6_c$c", "s2_r7_c$c", "s2_r8_c$c", "s2_r9_c$c", "s2_r10_c$c")
            setIf("s2_r11_c$c", anyHas(netIds), num("s2_r6_c$c") + num("s2_r7_c$c") + num("s2_r8_c$c") - num("s2_r9_c$c") - num("s2_r10_c$c"))
        }
        setIf("s2_f2_dm", has("s2_f1_dm"), num("s2_f1_dm") * 70.0)
        setIf("s2_f2_um", has("s2_f1_um"), num("s2_f1_um") * 70.0)
        setIf("s2_f4_dm", has("s2_f3_dm"), num("s2_f3_dm") * 10.0)
        setIf("s2_f4_um", has("s2_f3_um"), num("s2_f3_um") * 10.0)

        // ==================== SHEET 3 (CONVENTIONAL) ====================
        for (r in 0..9) {
            if (r == 5 || r == 9) continue
            val cowIds = (1..10).map { "s3_r${r}_c$it" }
            val cow = cowIds.sumOf { num(it) }
            setIf("s3_r${r}_c11", anyHas(cowIds), cow)
            val buffIds = listOf("s3_r${r}_c12", "s3_r${r}_c13")
            val buff = buffIds.sumOf { num(it) }
            setIf("s3_r${r}_c14", anyHas(buffIds), buff)
            val gt = cow + buff
            setIf("s3_r${r}_c15", anyHas(cowIds) || anyHas(buffIds), gt)
            setIf("s3_r${r}_c17", has("s3_r${r}_c16"), gt + num("s3_r${r}_c16"))
        }
        for (c in 1..17) {
            setIf("s3_r5_c$c", anyHas(listOf("s3_r3_c$c", "s3_r4_c$c")), num("s3_r3_c$c") + num("s3_r4_c$c"))
            val netIds = listOf("s3_r6_c$c", "s3_r7_c$c", "s3_r8_c$c")
            setIf("s3_r9_c$c", anyHas(netIds), num("s3_r6_c$c") + num("s3_r7_c$c") - num("s3_r8_c$c"))
        }
        setIf("s3_f2_dm", has("s3_f1_dm"), num("s3_f1_dm") * 50.0)
        setIf("s3_f2_um", has("s3_f1_um"), num("s3_f1_um") * 50.0)
        setIf("s3_f4_dm", has("s3_f3_dm"), num("s3_f3_dm") * 10.0)
        setIf("s3_f4_um", has("s3_f3_um"), num("s3_f3_um") * 10.0)

        // Beneficiaries for Sheets 2 & 3
        listOf("s2", "s3").forEach { p ->
            for (g in 0..1) {
                val mIds2 = listOf("${p}_ben_${g}_c0", "${p}_ben_${g}_c1", "${p}_ben_${g}_c2")
                val fIds2 = listOf("${p}_ben_${g}_c4", "${p}_ben_${g}_c5", "${p}_ben_${g}_c6")
                setIf("${p}_ben_${g}_c3", anyHas(mIds2), mIds2.sumOf { num(it) })
                setIf("${p}_ben_${g}_c7", anyHas(fIds2), fIds2.sumOf { num(it) })
            }
            for (c in 0..7) {
                setIf("${p}_ben_2_c$c", anyHas(listOf("${p}_ben_0_c$c", "${p}_ben_1_c$c")), num("${p}_ben_0_c$c") + num("${p}_ben_1_c$c"))
            }
        }

        // ==================== SHEET 4 (VACCINATION) ====================
        val s4Prefixes = buildList {
            add("s4_r1")
            for (i in 1..15) add("s4_c$i")
            add("s4_out")
        }
        s4Prefixes.forEach { p ->
            val vacIds = (2..22).map { "${p}_c$it" }
            val vacTot = vacIds.sumOf { num(it) }
            setIf("${p}_c23", anyHas(vacIds), vacTot)
            val mIds = listOf("${p}_c24", "${p}_c25", "${p}_c26")
            val fIds = listOf("${p}_c28", "${p}_c29", "${p}_c30")
            val mTot = mIds.sumOf { num(it) }
            val fTot = fIds.sumOf { num(it) }
            setIf("${p}_c27", anyHas(mIds), mTot)
            setIf("${p}_c31", anyHas(fIds), fTot)
            setIf("${p}_c32", anyHas(mIds) || anyHas(fIds), mTot + fTot)
        }
        run {
            val vacLmIds = (2..22).map { "s4_tot_lm_c$it" }
            val vacLm = vacLmIds.sumOf { num(it) }
            setIf("s4_tot_lm_c23", anyHas(vacLmIds), vacLm)
            val mIds = listOf("s4_tot_lm_c24", "s4_tot_lm_c25", "s4_tot_lm_c26")
            val fIds = listOf("s4_tot_lm_c28", "s4_tot_lm_c29", "s4_tot_lm_c30")
            val mTot = mIds.sumOf { num(it) }
            val fTot = fIds.sumOf { num(it) }
            setIf("s4_tot_lm_c27", anyHas(mIds), mTot)
            setIf("s4_tot_lm_c31", anyHas(fIds), fTot)
            setIf("s4_tot_lm_c32", anyHas(mIds) || anyHas(fIds), mTot + fTot)
        }

        for (c in 2..32) {
            val ids = s4Prefixes.map { "${it}_c$c" }
            val dm = ids.sumOf { num(it) }
            setIf("s4_tot_dm_c$c", anyHas(ids), dm)
            setIf("s4_tot_tm_c$c", has("s4_tot_lm_c$c"), dm + num("s4_tot_lm_c$c"))
        }

        for (c in 2..23) {
            val ids = listOf("s4_st0_c$c", "s4_st1_c$c", "s4_st2_c$c", "s4_st3_c$c", "s4_st4_c$c")
            setIf("s4_st5_c$c", anyHas(ids), num("s4_st0_c$c") + num("s4_st1_c$c") + num("s4_st2_c$c") - num("s4_st3_c$c") - num("s4_st4_c$c"))
        }

        // ==================== SHEET 5 — AMOUNT DEPOSIT (AI FEE) ====================
        val s5Cols = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 13, 14)
        val s5ConvIds = s5Cols.map { "s5_c_c$it" }
        val s5SsIds = s5Cols.map { "s5_s_c$it" }
        setIf("s5_c_tot", anyHas(s5ConvIds), s5ConvIds.sumOf { num(it) })
        setIf("s5_s_tot", anyHas(s5SsIds), s5SsIds.sumOf { num(it) })
        val s5FeeIds = listOf("s5_fee_conv_ai", "s5_fee_conv_ds", "s5_fee_ss_ai", "s5_fee_ss_ds")
        setIf("s5_fee_total", anyHas(s5FeeIds), s5FeeIds.sumOf { num(it) })

        // ==================== SHEET 6 — STAFF ATTENDANCE (16 TO 15) ====================
        val clQuota = if (has("s6_cl_quota")) num("s6_cl_quota") else 15.0
        for (r in 1..8) {
            val hasCl = anyHas(listOf("s6_r${r}_cl_m", "s6_r${r}_cl_lm"))
            val clTot = num("s6_r${r}_cl_m") + num("s6_r${r}_cl_lm")
            setIf("s6_r${r}_cl_tot", hasCl, clTot)
            setIf("s6_r${r}_cl_bal", hasCl, clQuota - clTot)
        }

        return m
    }

    fun computeKpiSummary(computed: Map<String, String>): MprKpiSummary {
        fun num(id: String): Double = parseNumber(computed[id])
        val treatedMonth = num("s1_t1_c12") + num("s1_t2_tot_c12") + num("s1_t3_tot_c7")
        val sexSortedMonth = num("s2_r0_c15")
        val conventionalMonth = num("s3_r0_c15")
        val vacMonth = num("s4_tot_dm_c23")
        val feeBreeding = num("s2_f2_dm") + num("s2_f4_dm") + num("s3_f2_dm") + num("s3_f4_dm")
        val feeDeposit = num("s5_fee_total")
        val feesMonth = if (feeDeposit > 0.0) feeDeposit else feeBreeding
        val staffRows = (1..8).count { !computed["s6_r${it}_name"].isNullOrBlank() }
        return MprKpiSummary(
            treatedTotalMonth = formatNum(treatedMonth),
            sexSortedAiMonth = formatNum(sexSortedMonth),
            conventionalAiMonth = formatNum(conventionalMonth),
            vaccinationsMonth = formatNum(vacMonth),
            totalFeesDepositedRs = formatNum(feesMonth),
            staffPresentRows = staffRows.toString()
        )
    }

    fun formatNum(value: Double): String {
        val rounded = value.roundToLong()
        return if (abs(value - rounded.toDouble()) < 1e-9) {
            rounded.toString()
        } else {
            String.format(java.util.Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        }
    }
}
