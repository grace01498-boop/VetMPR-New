package com.vetmpr.mpr

import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.OfflineTableParser
import com.vetmpr.mpr.data.Token
import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies v3.2 fixes across all 4 official Rajasthan Veterinary MPR proformas:
 * Page 1: Treatment (s1_)
 * Page 2: Vaccination (s4_)
 * Page 3: Conventional Semen (s3_)
 * Page 4: Sex Sorted Semen (s2_)
 */
class FourProformaFillTest {

    @Test
    fun pageOrderMatchesUserRequirement() {
        assertEquals(
            listOf(
                MprSheet.TREATMENT,
                MprSheet.VACCINATION,
                MprSheet.CONVENTIONAL,
                MprSheet.SEX_SORTED,
                MprSheet.AMOUNT_DEPOSIT,
                MprSheet.ATTENDANCE
            ),
            MprSheet.entries.sortedBy { it.index }
        )
        assertEquals("1. Treatment", MprSheet.TREATMENT.shortTitle)
        assertEquals("2. Vaccination", MprSheet.VACCINATION.shortTitle)
        assertEquals("3. Conventional", MprSheet.CONVENTIONAL.shortTitle)
        assertEquals("4. Sex Sorted", MprSheet.SEX_SORTED.shortTitle)
        assertEquals("5. Amount Deposit", MprSheet.AMOUNT_DEPOSIT.shortTitle)
        assertEquals("6. Attendance", MprSheet.ATTENDANCE.shortTitle)
    }

    @Test
    fun treatmentSheetStripsFeeSnoAndReadsWrappedSpecies() {
        val tokens = listOf(
            // Header
            Token("Monthly", 100, 10, 50, 16), Token("Pogress", 160, 10, 50, 16),
            Token("HEALTH", 230, 10, 50, 16), Token("ACTIVITIES", 300, 10, 60, 16),
            Token("TREATMENT", 380, 10, 60, 16),
            // Species row (Camels wrapped slightly below)
            Token("Cattle", 200, 40, 40, 16), Token("Buffalo", 260, 40, 45, 16),
            Token("Sheep", 320, 40, 40, 16), Token("Goat", 380, 40, 40, 16),
            Token("Equine", 440, 40, 40, 16), Token("Camels", 500, 50, 45, 16),
            Token("Other", 560, 40, 40, 16),
            // Data row 1 (Institution)
            Token("1", 40, 80, 12, 16),
            Token("45", 200, 80, 20, 16), Token("18", 260, 80, 20, 16),
            Token("10", 320, 80, 20, 16), Token("12", 380, 80, 20, 16),
            Token("3", 440, 80, 14, 16), Token("2", 500, 80, 14, 16),
            Token("5", 560, 80, 14, 16),
            // Section 4 Fees header + row with leading SNO=1
            Token("CATTLE", 100, 140, 45, 16), Token("HEADS", 155, 140, 45, 16),
            Token("REGISTRATION", 230, 140, 75, 16), Token("FEES", 300, 140, 35, 16),
            Token("1", 20, 175, 10, 16), Token("DURING", 70, 175, 50, 16),
            Token("THE", 120, 175, 28, 16), Token("MONTH", 160, 175, 45, 16),
            Token("60", 240, 175, 22, 16), Token("15", 300, 175, 22, 16),
            Token("20", 360, 175, 22, 16), Token("5", 420, 175, 16, 16),
            Token("12", 480, 175, 22, 16), Token("4", 540, 175, 16, 16)
        )
        val raw = "Monthly Pogress Report HEALTH ACTIVITIES TREATMENT\nCattle Buffalo Sheep Goat Equine Camels Other\nCattle Heads Registration Fees\n1 DURING THE MONTH 60 15 20 5 12 4"
        val out = OfflineTableParser.parse(tokens, raw, MprSheet.TREATMENT)

        assertEquals("45", out.cells["s1_t1_c0"])
        assertEquals("18", out.cells["s1_t1_c1"])
        assertEquals("2", out.cells["s1_t1_c5"]) // Camels!
        assertEquals("5", out.cells["s1_t1_c6"]) // Other!
        // Leading SNO "1" MUST be stripped so c1=60 (Inst. Charged), not 1!
        assertEquals("60", out.cells["s1_t4_r1_c1"])
        assertEquals("15", out.cells["s1_t4_r1_c2"])
        assertEquals("20", out.cells["s1_t4_r1_c3"])
        assertEquals("4", out.cells["s1_t4_r1_c6"])
    }

    @Test
    fun vaccinationSheetMapsSheepPoxOthersAndRkvyGushalaSafely() {
        val tokens = listOf(
            Token("Monthly", 100, 10, 50, 16), Token("Pogress", 160, 10, 50, 16),
            Token("VACCINATION", 250, 10, 70, 16),
            // Disease header row including Sheep Pox & Others
            Token("HS", 160, 40, 26, 16), Token("BQ", 230, 40, 26, 16),
            Token("FMD", 320, 40, 32, 16), Token("LSD", 440, 40, 30, 16),
            Token("ET", 510, 40, 24, 16), Token("Pox", 575, 40, 28, 16),
            Token("PPR", 640, 40, 30, 16), Token("ARV", 720, 40, 30, 16),
            Token("CSF", 790, 40, 28, 16), Token("Others", 850, 40, 42, 16),
            // Row 1.4 RKVY Gushala (must NOT collide with 2. GAUSHALA!)
            Token("1.4", 40, 80, 24, 16), Token("RKVY", 80, 80, 36, 16), Token("Gushala", 125, 80, 45, 16),
            Token("25", 142, 80, 20, 16), Token("11", 575, 80, 20, 16), Token("9", 850, 80, 16, 16),
            // Row 2. GAUSHALA
            Token("2.", 40, 115, 18, 16), Token("GAUSHALA", 90, 115, 60, 16),
            Token("40", 142, 115, 20, 16), Token("7", 575, 115, 16, 16)
        )
        val raw = "Monthly Pogress Report HEALTH ACTIVITIES VACCINATION\nHS BQ FMD LSD ET Sheep Pox PPR ARV CSF Others\n1.4 RKVY Gushala 25 11 9\n2. GAUSHALA 40 7"
        val out = OfflineTableParser.parse(tokens, raw, MprSheet.VACCINATION)

        assertEquals("25", out.cells["s4_c4_c2"])   // 1.4 RKVY Gushala -> HS Cattle
        assertEquals("11", out.cells["s4_c4_c15"])  // Sheep Pox!
        assertEquals("9", out.cells["s4_c4_c22"])   // Others!
        assertEquals("40", out.cells["s4_c5_c2"])   // 2. Gaushala -> separate row!
        assertEquals("7", out.cells["s4_c5_c15"])
    }

    @Test
    fun breedingDistinguishesHfCrossVsHf100AndSkipsPrintedFeeRates() {
        val tokens = listOf(
            Token("Conventional", 100, 10, 80, 16), Token("Semen", 180, 10, 50, 16),
            Token("Gir", 180, 40, 28, 16), Token("Rathi", 240, 40, 36, 16),
            Token("Sahiwal", 300, 40, 46, 16), Token("HF", 360, 40, 22, 16),
            Token("Cross", 392, 40, 34, 16), Token("HF", 455, 40, 22, 16),
            Token("100%", 490, 40, 34, 16), Token("Murrah", 560, 40, 42, 16),
            Token("Surti", 620, 40, 36, 16),
            // AI row
            Token("AI", 40, 80, 18, 16), Token("Done", 70, 80, 34, 16),
            Token("12", 180, 80, 20, 16), Token("8", 360, 80, 16, 16),
            Token("5", 455, 80, 16, 16), Token("14", 560, 80, 20, 16),
            // Fee row mentioning @Rs 50
            Token("NODAL", 40, 130, 42, 16), Token("OFFICE", 90, 130, 42, 16),
            Token("@Rs", 138, 130, 26, 16), Token("50", 168, 130, 20, 16),
            Token("39", 240, 130, 20, 16), Token("120", 300, 130, 26, 16),
            // Bharat Pashudhan row
            Token("Bharat", 40, 165, 44, 16), Token("Pashudhan", 100, 165, 62, 16),
            Token("39", 200, 165, 20, 16), Token("35", 260, 165, 20, 16)
        )
        val raw = "Monthly Progress Report Conventional Semen\nGir Rathi Sahiwal HF Cross HF 100% Murrah Surti\nAI Done by Department\nNODAL OFFICE @Rs 50 39 120\nBharat Pashudhan 39 35"
        val out = OfflineTableParser.parse(tokens, raw, MprSheet.CONVENTIONAL)

        assertEquals("12", out.cells["s3_r0_c1"])   // Gir
        assertEquals("8", out.cells["s3_r0_c7"])    // HF Cross
        assertEquals("5", out.cells["s3_r0_c9"])    // HF 100%
        assertEquals("14", out.cells["s3_r0_c12"])  // Murrah
        assertEquals("39", out.cells["s3_f1_dm"])   // Fee AI count (NOT 50!)
        assertEquals("120", out.cells["s3_f1_um"])
        assertEquals("39", out.cells["s3_bp1"])
        assertEquals("35", out.cells["s3_bp2"])
    }

    @Test
    fun ambiguousBreedOnlyDefaultsToConventionalAndProxyUrlSanitizerRejectsUnsafeSchemes() {
        val detected = OfflineTableParser.detectSheetFromText("gir rathi sahiwal murrah")
        assertEquals(MprSheet.CONVENTIONAL, detected)
        assertEquals("https://vetmpr-ai-proxy.a.run.app", GeminiKeyStore.sanitizeProxyUrl(" https://vetmpr-ai-proxy.a.run.app/ "))
        assertEquals("", GeminiKeyStore.sanitizeProxyUrl("javascript:alert(1)"))
        assertEquals("", GeminiKeyStore.sanitizeProxyUrl("file:///etc/passwd"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s4_c4_c15"))
        assertTrue(MprFieldLabels.isValidEditableCellId("s4_c4_c22"))
    }
}
