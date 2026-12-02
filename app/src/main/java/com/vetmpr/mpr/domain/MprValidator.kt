package com.vetmpr.mpr.domain

data class MprWarning(val cellId: String, val message: String)

/**
 * Deterministic checks only - never guesses, never auto-corrects.
 * v1.2: Total mismatch, Male+Female vs Grand, SC+ST+OTH vs Total,
 * fees Upto, incomplete-Upto flags, negative nets.
 */
object MprValidator {
    fun validate(computed: Map<String, String>): List<MprWarning> {
        val out = mutableListOf<MprWarning>()
        fun num(id: String): Double = MprCalculator.parseNumber(computed[id])
        fun has(id: String): Boolean = !computed[id].isNullOrBlank()
        fun close(a: Double, b: Double): Boolean = kotlin.math.abs(a - b) < 0.01
        fun mismatch(cellId: String, expected: Double, actual: Double, what: String) {
            if (!close(expected, actual)) out.add(MprWarning(cellId, "$what mismatch: expected $expected, mila ${MprCalculator.formatNum(actual)}"))
        }

        // --- Treatment (s1_t1 + camps rows): A1 / Male-Female / Grand / Upto ---
        val treatPrefixes = mutableListOf("s1_t1")
        for (r in 1..5) treatPrefixes.add("s1_t2_r$r")
        for (p in treatPrefixes) {
            val spIds = (0..6).map { "${p}_c$it" }
            if (has("${p}_c7") && spIds.any { has(it) }) {
                mismatch("${p}_c7", spIds.sumOf { num(it) }, num("${p}_c7"), "A1 Species Total")
            }
            if (has("${p}_c12")) {
                val a1 = num("${p}_c7")
                mismatch("${p}_c12", a1 + num("${p}_c8") + num("${p}_c10"), num("${p}_c12"), "Total During Month (A1+A2+A3)")
            }
            // incomplete Upto: During present but Last Month (B3) blank -> c14 empty on purpose
            if (has("${p}_c12") && !has("${p}_c13")) {
                out.add(MprWarning("${p}_c14", "Total Upto Last Month (B3) khaali hai isliye Total Upto This Month khaali rakha hai"))
            }
            if (has("${p}_c14") && has("${p}_c12") && has("${p}_c13")) {
                mismatch("${p}_c14", num("${p}_c12") + num("${p}_c13"), num("${p}_c14"), "Total Upto This Month")
            }
            val mIds = listOf("${p}_c15", "${p}_c16", "${p}_c17")
            val fIds = listOf("${p}_c19", "${p}_c20", "${p}_c21")
            if (has("${p}_c18")) mismatch("${p}_c18", mIds.sumOf { num(it) }, num("${p}_c18"), "Male Total (SC+ST+OTH)")
            if (has("${p}_c22")) mismatch("${p}_c22", fIds.sumOf { num(it) }, num("${p}_c22"), "Female Total (SC+ST+OTH)")
            if (has("${p}_c23")) {
                mismatch("${p}_c23", num("${p}_c18") + num("${p}_c22"), num("${p}_c23"), "Grand Total (M+F)")
            }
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
        // Section 4 fees: Upto This Month = During + Upto Last
        for (c in 1..8) {
            val id = "s1_t4_r3_c$c"
            if (has(id) && has("s1_t4_r1_c$c") && has("s1_t4_r2_c$c")) {
                mismatch(id, num("s1_t4_r1_c$c") + num("s1_t4_r2_c$c"), num(id), "Fees Upto This Month")
            }
        }
        // Frozen semen net balance negative
        listOf("s2","s3").forEach { p ->
            val netId = if (p=="s2") "s2_r11_c15" else "s3_r9_c15"
            if (has(netId) && num(netId) < 0) out.add(MprWarning(netId, "Net Balance negative hai (${computed[netId]}) - Opening/Received/Used/Issued check karein"))
        }
        // Vaccination net negative
        for (c in 2..23) {
            val id = "s4_st5_c$c"
            if (has(id) && num(id) < 0) out.add(MprWarning(id, "Vaccination Net Balance negative hai - Stock check karein"))
        }
        // Vaccination row totals mismatch
        val s4Prefixes = buildList {
            add("s4_r1")
            for (i in 1..15) add("s4_c$i")
            add("s4_out")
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
        // Month missing when any core data present
        val hasData = computed.values.any { v -> MprCalculator.normalizeDigits(v.trim()).replace(",", "").toDoubleOrNull() != null && MprCalculator.parseNumber(v) != 0.0 }
        if (hasData) {
            val months = listOf("s1_month","s2_month","s3_month","s4_month")
            if (months.none { has(it) }) out.add(MprWarning("s1_month", "Month select nahi kiya - Month picker se January-December chunein"))
        }
        return out
    }
}
