package com.vetmpr.mpr.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoughDataParserTest {

    @Test
    fun roughPage_treatmentOwnersAndSemenBalance() {
        val result = RoughDataParser.parse(
            """
            गाय इलाज 120, भैंस 80, बकरी 30
            मालिक SC 40, OBC 60, महिला SC 10, महिला OBC 15
            गिर सीमन उपयोग 40, बकाया 160
            """.trimIndent()
        )
        val c = result.cells
        assertEquals("120", c["s1_t1_c0"])
        assertEquals("80", c["s1_t1_c1"])
        assertEquals("30", c["s1_t1_c3"])
        assertEquals("40", c["s1_t1_c15"])  // Male SC
        assertEquals("60", c["s1_t1_c17"])  // Male OBC -> OTH
        assertEquals("10", c["s1_t1_c19"])  // Female SC
        assertEquals("15", c["s1_t1_c21"])  // Female OBC -> OTH
        assertEquals("40", c["s3_r8_c1"])   // Gir semen used (conventional default)
        // बकाया 160 + उपयोग 40 = शुरुआती 200, so auto Net Balance = 160
        assertEquals("200", c["s3_r6_c1"])
        val computed = MprCalculator.recalculate(c)
        assertEquals("230", computed["s1_t1_c7"])   // species total auto
        assertEquals("100", computed["s1_t1_c18"])  // male total auto
        assertEquals("25", computed["s1_t1_c22"])   // female total auto
        assertEquals("125", computed["s1_t1_c23"])  // grand total auto
        assertEquals("160", computed["s3_r9_c1"])   // net balance = बकाया
        assertTrue(result.notes.any { it.contains("OBC") })
    }

    @Test
    fun numberBeforeLabelAndHindiWords() {
        val result = RoughDataParser.parse("120 गाय इलाज, भैंस एक सौ पच्चीस")
        assertEquals("120", result.cells["s1_t1_c0"])
        assertEquals("125", result.cells["s1_t1_c1"])
    }

    @Test
    fun sexSortedSemenReceivedUsedBalance() {
        val result = RoughDataParser.parse(
            """
            सेक्स सॉर्टेड सीमन
            राठी शुरुआती 100, प्राप्त 50, उपयोग 30, बकाया 120
            """.trimIndent()
        )
        val c = result.cells
        assertEquals("100", c["s2_r6_c2"])
        assertEquals("50", c["s2_r7_c2"])
        assertEquals("30", c["s2_r9_c2"])
        val computed = MprCalculator.recalculate(c)
        assertEquals("120", computed["s2_r11_c2"])
    }

    @Test
    fun vaccinationDiseaseSpecies() {
        val result = RoughDataParser.parse("टीकाकरण HS गाय 300, HS भैंस 200, FMD बकरी 50")
        assertEquals("300", result.cells["s4_r1_c2"])
        assertEquals("200", result.cells["s4_r1_c3"])
        assertEquals("50", result.cells["s4_r1_c8"])
        val computed = MprCalculator.recalculate(result.cells)
        assertEquals("550", computed["s4_r1_c23"])
    }

    @Test
    fun yearlyCumulativeSumsDuringMonthOnly() {
        val dec = MprMonthRecord(
            "2025-26|December", "2025-26", "December", 11, 1L,
            mapOf(
                "s1_month" to "December", "s1_t1_c0" to "120", "s1_t1_c13" to "5000",
                "s3_r8_c1" to "40", "s3_r6_c1" to "200", "s4_t_hs" to "1000", "s4_r1_c2" to "300"
            )
        )
        val jan = MprMonthRecord(
            "2025-26|January", "2025-26", "January", 0, 2L,
            mapOf(
                "s1_month" to "January", "s1_t1_c0" to "80", "s1_t1_c13" to "5120",
                "s3_r8_c1" to "10", "s3_r6_c1" to "160", "s4_t_hs" to "1000", "s4_r1_c2" to "100"
            )
        )
        val yearly = MprYearly.cumulativeCells(listOf(dec, jan))
        assertEquals("200", yearly["s1_t1_c0"])       // 120+80 summed
        assertEquals(null, yearly["s1_t1_c13"])       // upto-last not summed
        assertEquals(null, yearly["s4_t_hs"])         // target not summed
        assertEquals("400", yearly["s4_r1_c2"])
        assertEquals("50", yearly["s3_r8_c1"])        // semen used summed
        val computed = MprCalculator.recalculate(yearly)
        // Latest closing balance: Jan opening 160 - used 10 = 150
        assertEquals("150", computed["s3_r9_c1"])
        assertTrue(yearly["s1_month"]!!.contains("Yearly Cumulative"))
    }
}
