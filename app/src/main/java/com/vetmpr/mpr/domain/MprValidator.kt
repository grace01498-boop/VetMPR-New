package com.vetmpr.mpr.domain

data class MprWarning(val cellId: String, val message: String)

/** Deterministic checks only — never guesses, never auto-corrects. */
object MprValidator {
    fun validate(computed: Map<String, String>): List<MprWarning> {
        val out = mutableListOf<MprWarning>()
        fun num(id: String): Double = computed[id]?.trim()?.toDoubleOrNull() ?: 0.0
        fun has(id: String): Boolean = !computed[id].isNullOrBlank()
        // Frozen semen net balance negative
        listOf("s2","s3").forEach { p ->
            val netId = if (p=="s2") "s2_r11_c15" else "s3_r9_c15"
            if (num(netId) < 0) out.add(MprWarning(netId, "Net Balance negative hai (${computed[netId]}) — Opening/Received/Used/Issued check karein"))
        }
        // Vaccination net negative
        for (c in 2..23) {
            val id = "s4_st5_c$c"
            if (num(id) < 0) out.add(MprWarning(id, "Vaccination Net Balance negative hai — Stock check karein"))
        }
        // Month missing when any core data present
        val hasData = computed.values.any { v -> v.trim().toDoubleOrNull()!=null && v.toDouble()!=0.0 }
        if (hasData) {
            val months = listOf("s1_month","s2_month","s3_month","s4_month")
            if (months.none { has(it) }) out.add(MprWarning("s1_month", "Month select nahi kiya — Month picker se January-December chunein"))
        }
        return out
    }
}
