package com.vetmpr.mpr.domain

import com.vetmpr.mpr.model.MprFieldLabels
import kotlin.math.abs

data class MprWarning(val cellId: String, val message: String)

data class TotalReconciliation(
    val cellId: String,
    val label: String,
    val appValue: String,
    val photoValue: String,
    val diff: Double,
    val matches: Boolean
)

/**
 * Deterministic validation & Photo-vs-App total reconciliation engine.
 * Works 100% offline — never guesses or silently alters user data.
 */
object MprValidator {

    /** Compares OCR-read printed/handwritten totals from the photo against MprCalculator totals. */
    fun reconcileOcrTotals(
        computed: Map<String, String>,
        ocrTotals: Map<String, String>
    ): List<TotalReconciliation> {
        if (ocrTotals.isEmpty()) return emptyList()
        val results = mutableListOf<TotalReconciliation>()
        ocrTotals.forEach { (cellId, photoRaw) ->
            val photoNum = MprCalculator.parseNumber(photoRaw)
            val appRaw = computed[cellId].orEmpty()
            val appNum = MprCalculator.parseNumber(appRaw)
            val diff = appNum - photoNum
            val matches = abs(diff) < 0.01
            results.add(
                TotalReconciliation(
                    cellId = cellId,
                    label = MprFieldLabels.labelFor(cellId),
                    appValue = appRaw.ifBlank { "0" },
                    photoValue = MprCalculator.formatNum(photoNum),
                    diff = diff,
                    matches = matches
                )
            )
        }
        return results.sortedWith(compareBy({ it.matches }, { it.cellId }))
    }

    fun validate(computed: Map<String, String>): List<MprWarning> {
        val out = mutableListOf<MprWarning>()
        fun num(id: String): Double = MprCalculator.parseNumber(computed[id])
        fun has(id: String): Boolean = !computed[id].isNullOrBlank()
        fun close(a: Double, b: Double): Boolean = abs(a - b) < 0.01
        fun mismatch(cellId: String, expected: Double, actual: Double, what: String) {
            if (!close(expected, actual)) {
                out.add(
                    MprWarning(
                        cellId,
                        "$what mismatch: expected ${MprCalculator.formatNum(expected)}, mila ${MprCalculator.formatNum(actual)}"
                    )
                )
            }
        }

        // --- Sheet 1: Treatment (s1_t1 + camps rows) ---
        val treatPrefixes = mutableListOf("s1_t1")
        for (r in 1..5) treatPrefixes.add("s1_t2_r$r")
        for (p in treatPrefixes) {
            val spIds = (0..6).map { "${p}_c$it" }
            if (has("${p}_c7") && spIds.any { has(it) }) {
                mismatch("${p}_c7", spIds.sumOf { num(it) }, num("${p}_c7"), "A1 Species Total")
            }
            if (has("${p}_c12")) {
                mismatch("${p}_c12", num("${p}_c7") + num("${p}_c8") + num("${p}_c10"), num("${p}_c12"), "Total During Month (A1+A2+A3)")
            }
            if (has("${p}_c12") && !has("${p}_c13")) {
                out.add(MprWarning("${p}_c14", "Total Upto Last Month (B3) khaali hai — isliye Total Upto This Month khaali rakha hai"))
            }
            if (has("${p}_c14") && has("${p}_c12") && has("${p}_c13")) {
                mismatch("${p}_c14", num("${p}_c12") + num("${p}_c13"), num("${p}_c14"), "Total Upto This Month")
            }
            val mIds = listOf("${p}_c15", "${p}_c16", "${p}_c17")
            val fIds = listOf("${p}_c19", "${p}_c20", "${p}_c21")
            if (has("${p}_c18")) mismatch("${p}_c18", mIds.sumOf { num(it) }, num("${p}_c18"), "Male Total")
            if (has("${p}_c22")) mismatch("${p}_c22", fIds.sumOf { num(it) }, num("${p}_c22"), "Female Total")
            if (has("${p}_c23")) mismatch("${p}_c23", num("${p}_c18") + num("${p}_c22"), num("${p}_c23"), "Grand Total (M+F)")
        }

        // Outbreak rows
        for (r in 1..4) {
            val p = "s1_t3_r$r"
            val spIds = (0..6).map { "${p}_c$it" }
            if (has("${p}_c7") && spIds.any { has(it) }) mismatch("${p}_c7", spIds.sumOf { num(it) }, num("${p}_c7"), "Outbreak Species Total")
            if (has("${p}_c9") && has("${p}_c8")) mismatch("${p}_c9", num("${p}_c7") + num("${p}_c8"), num("${p}_c9"), "Outbreak Upto This Month")
            val mIds = listOf("${p}_c10", "${p}_c11", "${p}_c12")
            val fIds = listOf("${p}_c14", "${p}_c15", "${p}_c16")
            if (has("${p}_c13")) mismatch("${p}_c13", mIds.sumOf { num(it) }, num("${p}_c13"), "Outbreak Male Total")
            if (has("${p}_c17")) mismatch("${p}_c17", fIds.sumOf { num(it) }, num("${p}_c17"), "Outbreak Female Total")
            if (has("${p}_c18")) mismatch("${p}_c18", num("${p}_c13") + num("${p}_c17"), num("${p}_c18"), "Outbreak Grand Total")
        }

        // Section 4 fees
        for (c in 1..8) {
            val id = "s1_t4_r3_c$c"
            if (has(id) && has("s1_t4_r1_c$c") && has("s1_t4_r2_c$c")) {
                mismatch(id, num("s1_t4_r1_c$c") + num("s1_t4_r2_c$c"), num(id), "Fees Upto This Month")
            }
        }

        // --- Sheet 2 (Sex Sorted) & Sheet 3 (Conventional) ---
        listOf("s2" to 11, "s3" to 9).forEach { (p, netRow) ->
            for (r in 0..netRow) {
                if (r == 5 || r == netRow) continue
                val cowIds = (1..10).map { "${p}_r${r}_c$it" }
                val buffIds = listOf("${p}_r${r}_c12", "${p}_r${r}_c13")
                if (has("${p}_r${r}_c11") && cowIds.any { has(it) }) {
                    mismatch("${p}_r${r}_c11", cowIds.sumOf { num(it) }, num("${p}_r${r}_c11"), "Total Cow")
                }
                if (has("${p}_r${r}_c14") && buffIds.any { has(it) }) {
                    mismatch("${p}_r${r}_c14", buffIds.sumOf { num(it) }, num("${p}_r${r}_c14"), "Total Buff")
                }
                if (has("${p}_r${r}_c15") && (has("${p}_r${r}_c11") || has("${p}_r${r}_c14"))) {
                    mismatch("${p}_r${r}_c15", num("${p}_r${r}_c11") + num("${p}_r${r}_c14"), num("${p}_r${r}_c15"), "Grand Total (M)")
                }
                if (has("${p}_r${r}_c17") && has("${p}_r${r}_c16")) {
                    mismatch("${p}_r${r}_c17", num("${p}_r${r}_c15") + num("${p}_r${r}_c16"), num("${p}_r${r}_c17"), "Total Upto M")
                }
            }
            val netId = "${p}_r${netRow}_c15"
            if (has(netId) && num(netId) < 0) {
                out.add(MprWarning(netId, "Frozen Semen Net Balance negative hai (${computed[netId]}) — Opening/Received/Used check karein"))
            }
        }

        // --- Sheet 4 (Vaccination) ---
        for (c in 2..23) {
            val id = "s4_st5_c$c"
            if (has(id) && num(id) < 0) out.add(MprWarning(id, "Vaccination Net Balance negative hai (${computed[id]}) — Stock check karein"))
        }
        val s4Prefixes = buildList {
            add("s4_r1")
            for (i in 1..15) add("s4_c$i")
            add("s4_out")
            add("s4_tot_lm")
        }
        s4Prefixes.forEach { p ->
            if (has("${p}_c23")) {
                val vacIds = (2..22).map { "${p}_c$it" }
                mismatch("${p}_c23", vacIds.sumOf { num(it) }, num("${p}_c23"), "Total Vaccination")
            }
            if (has("${p}_c27")) {
                mismatch("${p}_c27", num("${p}_c24") + num("${p}_c25") + num("${p}_c26"), num("${p}_c27"), "Vacc Male Total")
            }
            if (has("${p}_c31")) {
                mismatch("${p}_c31", num("${p}_c28") + num("${p}_c29") + num("${p}_c30"), num("${p}_c31"), "Vacc Female Total")
            }
            if (has("${p}_c32")) {
                mismatch("${p}_c32", num("${p}_c27") + num("${p}_c31"), num("${p}_c32"), "Vacc Grand Total")
            }
        }

        // --- Sheet 5 (Amount Deposit) ---
        if (has("s5_fee_total")) {
            val s5FeeSum = listOf("s5_fee_conv_ai", "s5_fee_conv_ds", "s5_fee_ss_ai", "s5_fee_ss_ds").sumOf { num(it) }
            mismatch("s5_fee_total", s5FeeSum, num("s5_fee_total"), "Fee Deposit TOTAL Rs/-")
        }

        // --- Sheet 6 (Staff Attendance) ---
        for (r in 1..8) {
            val balId = "s6_r${r}_cl_bal"
            if (has(balId) && num(balId) < 0) {
                val staffName = computed["s6_r${r}_name"].orEmpty().ifBlank { "Staff $r" }
                out.add(MprWarning(balId, "$staffName ka Casual Leave शेष (Balance) negative hai (${computed[balId]}) — CL जांचें"))
            }
        }

        // Month missing when core numeric data present
        val hasData = computed.entries.any { (k, v) ->
            !k.endsWith("_month") && k != "s1_date" && k != "s5_date" &&
                MprCalculator.normalizeDigits(v.trim()).replace(",", "").toDoubleOrNull() != null &&
                MprCalculator.parseNumber(v) != 0.0
        }
        if (hasData) {
            val months = listOf("s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")
            if (months.none { has(it) }) {
                out.add(MprWarning("s1_month", "Month select nahi kiya — Month picker se January–December chunein"))
            }
        }
        return out
    }
}
