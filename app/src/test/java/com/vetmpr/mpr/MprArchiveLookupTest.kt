package com.vetmpr.mpr

import com.vetmpr.mpr.domain.MprArchiveLookup
import com.vetmpr.mpr.domain.MprMonthRecord
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies month and date-based lookup inside the Saved MPR Archive tab
 * (e.g., entering 16/06/2026 + June pulls up June's saved MPR; entering
 * February pulls up February's saved MPR).
 */
class MprArchiveLookupTest {

    private val juneRecord = MprMonthRecord(
        id = "2026-27|June",
        financialYear = "2026-27",
        month = "June",
        monthIndex = 5,
        savedAtEpochMs = 1L,
        cells = mapOf("meta_date" to "16/06/2026", "meta_month" to "June", "s1_t1_c0" to "45")
    )
    private val febRecord = MprMonthRecord(
        id = "2025-26|February",
        financialYear = "2025-26",
        month = "February",
        monthIndex = 1,
        savedAtEpochMs = 2L,
        cells = mapOf("meta_date" to "15/02/2026", "meta_month" to "February", "s1_t1_c0" to "32")
    )
    private val juneLastYear = MprMonthRecord(
        id = "2025-26|June",
        financialYear = "2025-26",
        month = "June",
        monthIndex = 5,
        savedAtEpochMs = 3L,
        cells = mapOf("meta_date" to "16/06/2025", "meta_month" to "June", "s1_t1_c0" to "28")
    )
    private val all = listOf(juneRecord, febRecord, juneLastYear)

    @Test
    fun findsJuneByExactDateAndMonth() {
        val out = MprArchiveLookup.filter(all, monthFilter = "June", dateFilter = "16/06/2026")
        assertEquals(2, out.size)
        // Exact date match (16/06/2026) MUST rank first!
        assertEquals("2026-27|June", out.first().id)
    }

    @Test
    fun findsJuneByDateOnly() {
        val out = MprArchiveLookup.filter(all, dateFilter = "16/6/26")
        assertEquals("2026-27|June", out.first().id)
    }

    @Test
    fun findsFebruaryByEnglishOrHindiMonthName() {
        val en = MprArchiveLookup.filter(all, monthFilter = "February")
        val hi = MprArchiveLookup.filter(all, monthFilter = "फरवरी")
        assertEquals(listOf("2025-26|February"), en.map { it.id })
        assertEquals(listOf("2025-26|February"), hi.map { it.id })
    }

    @Test
    fun filtersByFinancialYear() {
        val fy25 = MprArchiveLookup.filter(all, monthFilter = "June", fyFilter = "2025-26")
        assertEquals(listOf("2025-26|June"), fy25.map { it.id })
    }
}
