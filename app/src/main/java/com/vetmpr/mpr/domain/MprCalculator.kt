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
        return false
    }

    fun recalculate(editableCells: Map<String, String>): Map<String, String> {
        val m = editableCells.toMutableMap()

        fun num(id: String): Double = m[id]?.trim()?.toDoubleOrNull() ?: 0.0
        fun setNum(id: String, value: Double) {
            m[id] = formatNum(value)
        }

        // ==================== SHEET 1 ====================
        fun calcTreatOne(prefix: String) {
            var a1 = 0.0
            for (i in 0..6) a1 += num("${prefix}_c$i")
            setNum("${prefix}_c7", a1)
            val totDm = a1 + num("${prefix}_c8") + num("${prefix}_c10")
            setNum("${prefix}_c12", totDm)
            setNum("${prefix}_c14", totDm + num("${prefix}_c13"))
            val mTot = num("${prefix}_c15") + num("${prefix}_c16") + num("${prefix}_c17")
            val fTot = num("${prefix}_c19") + num("${prefix}_c20") + num("${prefix}_c21")
            setNum("${prefix}_c18", mTot)
            setNum("${prefix}_c22", fTot)
            setNum("${prefix}_c23", mTot + fTot)
        }

        calcTreatOne("s1_t1")
        for (r in 1..5) calcTreatOne("s1_t2_r$r")
        listOf("tgt", "cdm", "cum").forEach { k ->
            var s = 0.0
            for (r in 1..5) s += num("s1_t2_r${r}_$k")
            setNum("s1_t2_tot_$k", s)
        }
        for (c in 0 until 24) {
            var s = 0.0
            for (r in 1..5) s += num("s1_t2_r${r}_c$c")
            setNum("s1_t2_tot_c$c", s)
        }

        for (r in 1..4) {
            var sp = 0.0
            for (c in 0..6) sp += num("s1_t3_r${r}_c$c")
            setNum("s1_t3_r${r}_c7", sp)
            setNum("s1_t3_r${r}_c9", sp + num("s1_t3_r${r}_c8"))
            val mTot = num("s1_t3_r${r}_c10") + num("s1_t3_r${r}_c11") + num("s1_t3_r${r}_c12")
            val fTot = num("s1_t3_r${r}_c14") + num("s1_t3_r${r}_c15") + num("s1_t3_r${r}_c16")
            setNum("s1_t3_r${r}_c13", mTot)
            setNum("s1_t3_r${r}_c17", fTot)
            setNum("s1_t3_r${r}_c18", mTot + fTot)
        }
        listOf("mort", "morb").forEach { k ->
            var s = 0.0
            for (r in 1..4) s += num("s1_t3_r${r}_$k")
            setNum("s1_t3_tot_$k", s)
        }
        for (c in 0 until 19) {
            var s = 0.0
            for (r in 1..4) s += num("s1_t3_r${r}_c$c")
            setNum("s1_t3_tot_c$c", s)
        }

        for (r in 1..2) {
            setNum("s1_t4_r${r}_c7", num("s1_t4_r${r}_c1") + num("s1_t4_r${r}_c3") + num("s1_t4_r${r}_c5"))
            setNum("s1_t4_r${r}_c8", num("s1_t4_r${r}_c2") + num("s1_t4_r${r}_c4") + num("s1_t4_r${r}_c6"))
        }
        for (c in 1..8) {
            setNum("s1_t4_r3_c$c", num("s1_t4_r1_c$c") + num("s1_t4_r2_c$c"))
        }

        // ==================== SHEET 2 (SEX SORTED) ====================
        for (r in 0..11) {
            if (r == 5 || r == 11) continue
            var cow = 0.0
            for (c in 1..10) cow += num("s2_r${r}_c$c")
            setNum("s2_r${r}_c11", cow)
            val buff = num("s2_r${r}_c12") + num("s2_r${r}_c13")
            setNum("s2_r${r}_c14", buff)
            val gt = cow + buff
            setNum("s2_r${r}_c15", gt)
            setNum("s2_r${r}_c17", gt + num("s2_r${r}_c16"))
        }
        for (c in 1..17) {
            setNum("s2_r5_c$c", num("s2_r3_c$c") + num("s2_r4_c$c"))
            setNum(
                "s2_r11_c$c",
                num("s2_r6_c$c") + num("s2_r7_c$c") + num("s2_r8_c$c") - num("s2_r9_c$c") - num("s2_r10_c$c")
            )
        }
        setNum("s2_f2_dm", num("s2_f1_dm") * 70.0)
        setNum("s2_f2_um", num("s2_f1_um") * 70.0)
        setNum("s2_f4_dm", num("s2_f3_dm") * 10.0)
        setNum("s2_f4_um", num("s2_f3_um") * 10.0)

        // ==================== SHEET 3 (CONVENTIONAL) ====================
        for (r in 0..9) {
            if (r == 5 || r == 9) continue
            var cow = 0.0
            for (c in 1..10) cow += num("s3_r${r}_c$c")
            setNum("s3_r${r}_c11", cow)
            val buff = num("s3_r${r}_c12") + num("s3_r${r}_c13")
            setNum("s3_r${r}_c14", buff)
            val gt = cow + buff
            setNum("s3_r${r}_c15", gt)
            setNum("s3_r${r}_c17", gt + num("s3_r${r}_c16"))
        }
        for (c in 1..17) {
            setNum("s3_r5_c$c", num("s3_r3_c$c") + num("s3_r4_c$c"))
            setNum("s3_r9_c$c", num("s3_r6_c$c") + num("s3_r7_c$c") - num("s3_r8_c$c"))
        }
        setNum("s3_f2_dm", num("s3_f1_dm") * 50.0)
        setNum("s3_f2_um", num("s3_f1_um") * 50.0)
        setNum("s3_f4_dm", num("s3_f3_dm") * 10.0)
        setNum("s3_f4_um", num("s3_f3_um") * 10.0)

        // Beneficiaries for Sheets 2 & 3
        listOf("s2", "s3").forEach { p ->
            for (g in 0..1) {
                setNum("${p}_ben_${g}_c3", num("${p}_ben_${g}_c0") + num("${p}_ben_${g}_c1") + num("${p}_ben_${g}_c2"))
                setNum("${p}_ben_${g}_c7", num("${p}_ben_${g}_c4") + num("${p}_ben_${g}_c5") + num("${p}_ben_${g}_c6"))
            }
            for (c in 0..7) {
                setNum("${p}_ben_2_c$c", num("${p}_ben_0_c$c") + num("${p}_ben_1_c$c"))
            }
        }

        // ==================== SHEET 4 (VACCINATION) ====================
        val s4Prefixes = buildList {
            add("s4_r1")
            for (i in 1..15) add("s4_c$i")
            add("s4_out")
        }
        s4Prefixes.forEach { p ->
            var vacTot = 0.0
            for (c in 2..22) vacTot += num("${p}_c$c")
            setNum("${p}_c23", vacTot)
            val mTot = num("${p}_c24") + num("${p}_c25") + num("${p}_c26")
            val fTot = num("${p}_c28") + num("${p}_c29") + num("${p}_c30")
            setNum("${p}_c27", mTot)
            setNum("${p}_c31", fTot)
            setNum("${p}_c32", mTot + fTot)
        }
        // Also compute row totals for s4_tot_lm if user entered individual vaccine/farmer columns
        run {
            var vacLm = 0.0
            for (c in 2..22) vacLm += num("s4_tot_lm_c$c")
            setNum("s4_tot_lm_c23", vacLm)
            val mLm = num("s4_tot_lm_c24") + num("s4_tot_lm_c25") + num("s4_tot_lm_c26")
            val fLm = num("s4_tot_lm_c28") + num("s4_tot_lm_c29") + num("s4_tot_lm_c30")
            setNum("s4_tot_lm_c27", mLm)
            setNum("s4_tot_lm_c31", fLm)
            setNum("s4_tot_lm_c32", mLm + fLm)
        }

        for (c in 2..32) {
            var dm = 0.0
            s4Prefixes.forEach { p -> dm += num("${p}_c$c") }
            setNum("s4_tot_dm_c$c", dm)
            setNum("s4_tot_tm_c$c", dm + num("s4_tot_lm_c$c"))
        }

        for (c in 2..23) {
            setNum(
                "s4_st5_c$c",
                num("s4_st0_c$c") + num("s4_st1_c$c") + num("s4_st2_c$c") - num("s4_st3_c$c") - num("s4_st4_c$c")
            )
        }

        return m
    }

    fun computeKpiSummary(computed: Map<String, String>): MprKpiSummary {
        fun num(id: String): Double = computed[id]?.trim()?.toDoubleOrNull() ?: 0.0
        val treatedMonth = num("s1_t1_c12") + num("s1_t2_tot_c12") + num("s1_t3_tot_c7")
        val sexSortedMonth = num("s2_r0_c15")
        val conventionalMonth = num("s3_r0_c15")
        val vacMonth = num("s4_tot_dm_c23")
        val feesMonth = num("s2_f2_dm") + num("s2_f4_dm") + num("s3_f2_dm") + num("s3_f4_dm")
        return MprKpiSummary(
            treatedTotalMonth = formatNum(treatedMonth),
            sexSortedAiMonth = formatNum(sexSortedMonth),
            conventionalAiMonth = formatNum(conventionalMonth),
            vaccinationsMonth = formatNum(vacMonth),
            totalFeesDepositedRs = formatNum(feesMonth)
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
