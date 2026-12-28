package com.vetmpr.mpr

import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MprValidatorTest {

    @Test
    fun reconcileOcrTotalsDetectsMatchAndMismatch() {
        val computed = MprCalculator.recalculate(
            mapOf(
                "s1_t1_c0" to "25",
                "s1_t1_c1" to "4"
            )
        )
        val rec = MprValidator.reconcileOcrTotals(
            computed = computed,
            ocrTotals = mapOf(
                "s1_t1_c7" to "29",
                "s1_t1_c12" to "35"
            )
        )
        assertEquals(2, rec.size)
        val mismatch = rec.first { it.cellId == "s1_t1_c12" }
        val match = rec.first { it.cellId == "s1_t1_c7" }
        assertFalse(mismatch.matches)
        assertEquals(-6.0, mismatch.diff, 0.001)
        assertTrue(match.matches)
    }

    @Test
    fun validateFlagsTamperedAutoTotal() {
        val tampered = mapOf(
            "s1_t1_c0" to "10",
            "s1_t1_c1" to "5",
            "s1_t1_c7" to "99"
        )
        val warnings = MprValidator.validate(tampered)
        assertTrue(warnings.any { it.cellId == "s1_t1_c7" })
    }
}
