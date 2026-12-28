package com.vetmpr.mpr

import com.vetmpr.mpr.domain.MprCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class MprCalculatorTest {

    @Test
    fun devanagariDigitsAndInlineSumsParseCorrectly() {
        assertEquals("25", MprCalculator.normalizeDigits("२५"))
        assertEquals(19.0, MprCalculator.parseNumber("13+6"), 0.001)
        assertEquals(12.0, MprCalculator.parseNumber("१०+२"), 0.001)
        assertEquals(1330.0, MprCalculator.parseNumber("₹ 1,330/-"), 0.001)
    }

    @Test
    fun sheet1TreatmentTotalsMatchRealProforma() {
        val cells = mapOf(
            "s1_t1_c0" to "50",
            "s1_t1_c1" to "9",
            "s1_t1_c3" to "13",
            "s1_t1_c9" to "366",
            "s1_t1_c11" to "390",
            "s1_t1_c13" to "1373",
            "s1_t1_c15" to "12",
            "s1_t1_c17" to "22",
            "s1_t1_c19" to "1",
            "s1_t1_c21" to "1"
        )
        val out = MprCalculator.recalculate(cells)
        assertEquals("72", out["s1_t1_c7"])
        assertEquals("72", out["s1_t1_c12"])
        assertEquals("1445", out["s1_t1_c14"])
        assertEquals("34", out["s1_t1_c18"])
        assertEquals("2", out["s1_t1_c22"])
        assertEquals("36", out["s1_t1_c23"])
    }

    @Test
    fun sheet2SexSortedNetBalanceAndFees() {
        val cells = mapOf(
            "s2_r0_c9" to "19",
            "s2_r6_c9" to "81",
            "s2_r9_c9" to "19",
            "s2_f1_dm" to "19",
            "s2_f3_dm" to "7"
        )
        val out = MprCalculator.recalculate(cells)
        assertEquals("19", out["s2_r0_c11"])
        assertEquals("19", out["s2_r0_c15"])
        assertEquals("62", out["s2_r11_c9"])
        assertEquals("1330", out["s2_f2_dm"])
        assertEquals("70", out["s2_f4_dm"])
    }

    @Test
    fun sheet4VaccinationAndStockLedgerMatchRealProforma() {
        val cells = mapOf(
            "s4_r1_c2" to "480",
            "s4_r1_c3" to "240",
            "s4_r1_c12" to "200",
            "s4_r1_c13" to "120",
            "s4_r1_c24" to "22",
            "s4_r1_c26" to "114",
            "s4_st0_c2" to "3990",
            "s4_st3_c2" to "720"
        )
        val out = MprCalculator.recalculate(cells)
        assertEquals("1040", out["s4_r1_c23"])
        assertEquals("136", out["s4_r1_c27"])
        assertEquals("136", out["s4_r1_c32"])
        assertEquals("1040", out["s4_tot_dm_c23"])
        assertEquals("3270", out["s4_st5_c2"])

        val kpi = MprCalculator.computeKpiSummary(out)
        assertEquals("1040", kpi.vaccinationsMonth)
    }
}
