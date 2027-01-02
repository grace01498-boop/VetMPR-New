package com.vetmpr.mpr

import com.vetmpr.mpr.data.OfflineTableParser
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprValidator
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Proforma5And6Test {

    @Test
    fun amountDepositCalculatesBreedAndFeeTotalsAccurately() {
        val input = mapOf(
            "s5_c_c1" to "10",
            "s5_c_c2" to "5",
            "s5_c_c12" to "8",
            "s5_s_c1" to "4",
            "s5_s_c7" to "6",
            "s5_s_c12" to "3",
            "s5_fee_conv_ai" to "1150",
            "s5_fee_conv_ds" to "230",
            "s5_fee_ss_ai" to "910",
            "s5_fee_ss_ds" to "130"
        )
        val out = MprCalculator.recalculate(input)
        assertEquals("23", out["s5_c_tot"])
        assertEquals("13", out["s5_s_tot"])
        assertEquals("2420", out["s5_fee_total"])

        assertTrue(MprCalculator.isReadOnlyId("s5_c_tot"))
        assertTrue(MprCalculator.isReadOnlyId("s5_s_tot"))
        assertTrue(MprCalculator.isReadOnlyId("s5_fee_total"))
        assertFalse(MprCalculator.isReadOnlyId("s5_fee_conv_ai"))
    }

    @Test
    fun attendanceCalculatesCasualLeaveTotalAndRemainingBalance() {
        val input = mapOf(
            "s6_cl_quota" to "15",
            "s6_r1_name" to "Dr. Ramesh Sharma",
            "s6_r1_post" to "VO",
            "s6_r1_d16" to "P",
            "s6_r1_d17" to "CL",
            "s6_r1_cl_m" to "2",
            "s6_r1_cl_lm" to "4",
            "s6_r2_name" to "Suresh Kumar",
            "s6_r2_post" to "LSA",
            "s6_r2_cl_m" to "1",
            "s6_r2_cl_lm" to "16"
        )
        val out = MprCalculator.recalculate(input)
        assertEquals("6", out["s6_r1_cl_tot"])
        assertEquals("9", out["s6_r1_cl_bal"])
        assertEquals("17", out["s6_r2_cl_tot"])
        assertEquals("-2", out["s6_r2_cl_bal"])

        assertTrue(MprCalculator.isReadOnlyId("s6_r1_cl_tot"))
        assertTrue(MprCalculator.isReadOnlyId("s6_r1_cl_bal"))
        assertFalse(MprCalculator.isReadOnlyId("s6_r1_d16"))
        assertFalse(MprCalculator.isReadOnlyId("s6_r1_cl_m"))

        val kpi = MprCalculator.computeKpiSummary(out)
        assertEquals("2", kpi.staffPresentRows)

        val warnings = MprValidator.validate(out)
        assertTrue(warnings.any { it.contains("शेष") || it.contains("s6_r2") || it.contains("CL") })
    }

    @Test
    fun fieldLabelsAndOfflineDetectionRecognizeProforma5And6() {
        assertTrue(MprFieldLabels.isValidEditableCellId("s5_office"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s5_c_c1"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s5_fee_conv_ai"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s6_r1_name"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s6_r1_d16"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s6_r1_d1"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s6_r1_l_gh"))

        assertEquals(MprSheet.AMOUNT_DEPOSIT, MprFieldLabels.sheetFor("s5_fee_conv_ai"))
        assertEquals(MprSheet.ATTENDANCE, MprFieldLabels.sheetFor("s6_r1_cl_m"))

        assertEquals(
            MprSheet.AMOUNT_DEPOSIT,
            OfflineTableParser.detectSheetFromText("15-Artificial Insemination (Conventional Semen) 40-Artificial Insemination Fee TOTAL Rs/-")
        )
        assertEquals(
            MprSheet.ATTENDANCE,
            OfflineTableParser.detectSheetFromText("उपस्थिति प्रतिवेदन माह राजस्थान सरकार कार्मिक का नाम आकस्मिक अवकाश चाइल्ड केयर लीव")
        )
    }
}
