package com.vetmpr.mpr

import com.vetmpr.mpr.data.PortalFieldMapper
import com.vetmpr.mpr.data.PortalStore
import com.vetmpr.mpr.data.PortalWebField
import com.vetmpr.mpr.domain.MprMonthRecord
import com.vetmpr.mpr.domain.MprYearly
import com.vetmpr.mpr.model.MprSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalFeatureTest {

    @Test
    fun portalUrlSanitizerAllowsHttpHttpsAndBlocksDangerousSchemes() {
        assertEquals("https://portal.rajasthan.gov.in/mpr", PortalStore.sanitizeUrl("portal.rajasthan.gov.in/mpr"))
        assertEquals("http://example.com/form", PortalStore.sanitizeUrl("http://example.com/form"))
        assertNull(PortalStore.sanitizeUrl("javascript:alert(1)"))
        assertNull(PortalStore.sanitizeUrl("file:///etc/passwd"))
        assertNull(PortalStore.sanitizeUrl("content://com.vetmpr.mpr/secret"))
        assertNull(PortalStore.sanitizeUrl("data:text/html,<script>alert(1)</script>"))
        assertNull(PortalStore.sanitizeUrl(""))
    }

    @Test
    fun fieldMapperBlocksPasswordsOtpsAndCaptchas() {
        val pass = PortalWebField("#pwd", "input", "password", "pwd", "pwd", "Password", "")
        val otp = PortalWebField("#otp", "input", "text", "otp_code", "otp", "Enter OTP", "")
        val cap = PortalWebField("#cap", "input", "text", "captcha_text", "cap", "Captcha", "")
        val cow = PortalWebField("#cattle", "input", "number", "cattle_cnt", "cattle", "Cattle Treated", "")

        assertFalse(PortalFieldMapper.isSafeField(pass))
        assertFalse(PortalFieldMapper.isSafeField(otp))
        assertFalse(PortalFieldMapper.isSafeField(cap))
        assertTrue(PortalFieldMapper.isSafeField(cow))
    }

    @Test
    fun offlinePortalMatcherMapsHindiAndEnglishFields() {
        val fields = listOf(
            PortalWebField("#cattle", "input", "number", "cow_count", "cattle", "गाय (Cattle)", ""),
            PortalWebField("#buff", "input", "number", "buff_count", "buff", "Buffalo Treated", ""),
            PortalWebField("#pwd", "input", "password", "password", "pwd", "Password", "")
        )
        val computed = mapOf(
            "s1_t1_c0" to "50",
            "s1_t1_c1" to "9",
            "meta_district" to "Sri Ganganagar"
        )
        val matches = PortalFieldMapper.matchOffline(fields, computed, MprSheet.TREATMENT)
        assertEquals(2, matches.size)
        assertEquals("50", matches.first { it.selector == "#cattle" }.value)
        assertEquals("9", matches.first { it.selector == "#buff" }.value)

        val js = PortalFieldMapper.buildInjectJs(matches)
        assertTrue(js.contains("#cattle"))
        assertTrue(js.contains("dispatchEvent"))
    }

    @Test
    fun yearlyCumulativeSumsDuringMonthWithoutDoubleCountingOpeningStock() {
        val apr = MprMonthRecord(
            id = "2025-26|April", financialYear = "2025-26", month = "April",
            monthIndex = 3, savedAtEpochMs = 1L,
            cells = mapOf("s1_t1_c0" to "10", "s4_st0_c2" to "100", "s4_st3_c2" to "20")
        )
        val may = MprMonthRecord(
            id = "2025-26|May", financialYear = "2025-26", month = "May",
            monthIndex = 4, savedAtEpochMs = 2L,
            cells = mapOf("s1_t1_c0" to "15", "s4_st0_c2" to "80", "s4_st3_c2" to "30")
        )
        val cum = MprYearly.cumulativeCells(listOf(apr, may))
        assertEquals("25", cum["s1_t1_c0"])
        assertEquals("50", cum["s4_st3_c2"])
    }
}
