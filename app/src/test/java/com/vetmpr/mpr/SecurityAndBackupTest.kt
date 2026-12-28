package com.vetmpr.mpr

import com.vetmpr.mpr.data.ArchiveBackupStore
import com.vetmpr.mpr.data.BackupImportResult
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.GeminiPhotoReader
import com.vetmpr.mpr.security.SecureVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityAndBackupTest {

    @Test
    fun sanitizeKeyStripsNoiseAndPrefixes() {
        assertEquals("AIzaTestKey12345", GeminiKeyStore.sanitizeKey("  \"GEMINI_API_KEY=AIzaTestKey12345\"\n "))
        assertEquals("AIzaTestKey12345", GeminiKeyStore.sanitizeKey("Bearer AIzaTestKey12345"))
    }

    @Test
    fun redactSecretsHidesApiKeysAndTokens() {
        val raw = "Failed with AIzaSyDummySecretToken1234567890 and Bearer eyJhbGciOiJIUzI1NiJ9"
        val clean = SecureVault.redactSecrets(raw)
        assertFalse(clean.contains("DummySecretToken"))
        assertFalse(clean.contains("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(clean.contains("REDACTED"))
    }

    @Test
    fun constantTimeEqualsWorksAccurately() {
        assertTrue(SecureVault.constantTimeEquals("abc123", "abc123"))
        assertFalse(SecureVault.constantTimeEquals("abc123", "abc124"))
        assertFalse(SecureVault.constantTimeEquals("abc", "abcd"))
    }

    @Test
    fun backupJsonRoundTripAndTamperRejection() {
        val cells = mapOf("meta_center" to "VH Demo", "s1_t1_c0" to "25")
        val json = ArchiveBackupStore.buildBackupJson(cells, emptyList())
        val ok = ArchiveBackupStore.parseBackupJson(json)
        assertTrue(ok is BackupImportResult.Success)
        ok as BackupImportResult.Success
        assertTrue(ok.checksumVerified)
        assertEquals("25", ok.activeCells["s1_t1_c0"])

        val tampered = json.replace("\"25\"", "\"999\"")
        val bad = ArchiveBackupStore.parseBackupJson(tampered)
        assertTrue(bad is BackupImportResult.Failure)
    }

    @Test
    fun csvExportIncludesUtf8BomAndLabels() {
        val csv = ArchiveBackupStore.buildCsvExport(mapOf("s1_t1_c0" to "42"))
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("s1_t1_c0"))
        assertTrue(csv.contains("42"))
    }

    @Test
    fun normalizeDateValueHandlesTwoDigitYearsAndRanges() {
        assertEquals("15/11/2026", GeminiPhotoReader.normalizeDateValue("16/10/26 to 15/11/26"))
        assertEquals("15/10/2026", GeminiPhotoReader.normalizeDateValue("16/9/26 - 15/10/26"))
    }
}
