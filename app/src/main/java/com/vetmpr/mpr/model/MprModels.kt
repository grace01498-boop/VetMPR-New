package com.vetmpr.mpr.model

import android.graphics.Bitmap

enum class MprSheet(
    val index: Int,
    val shortTitle: String,
    val hindiHint: String,
    val officialTitle: String
) {
    TREATMENT(
        index = 0,
        shortTitle = "1. Treatment",
        hindiHint = "उपचार",
        officialTitle = "Monthly Progress Report (HEALTH ACTIVITIES - TREATMENT) (2025-26)"
    ),
    SEX_SORTED(
        index = 1,
        shortTitle = "2. Sex Sorted",
        hindiHint = "सेक्स सॉर्टेड",
        officialTitle = "Monthly Progress Report (Breeding Activities with Sex Sorted Semen) (2025-26)"
    ),
    CONVENTIONAL(
        index = 2,
        shortTitle = "3. Conventional",
        hindiHint = "कन्वेंशनल",
        officialTitle = "Monthly Progress Report (Breeding Activities with Conventional Semen) (2025-26)"
    ),
    VACCINATION(
        index = 3,
        shortTitle = "4. Vaccination",
        hindiHint = "टीकाकरण",
        officialTitle = "Monthly Progress Report (HEALTH ACTIVITIES - VACCINATION) 2025-26"
    )
}

data class CapturedRegisterPhoto(
    val id: String,
    val bitmap: Bitmap,
    val label: String
)

sealed interface AiExtractionState {
    data object Idle : AiExtractionState
    data class Extracting(val photoCount: Int) : AiExtractionState
    data class Success(val filledCount: Int, val detectedSheet: String) : AiExtractionState
    data class Error(val message: String) : AiExtractionState
}

data class MprKpiSummary(
    val treatedTotalMonth: String = "0",
    val sexSortedAiMonth: String = "0",
    val conventionalAiMonth: String = "0",
    val vaccinationsMonth: String = "0",
    val totalFeesDepositedRs: String = "0"
)

object MprSchemaSpec {
    val s1CampRows = listOf(
        "s1_t2_r1" to "1. Camps in Gaushala",
        "s1_t2_r2" to "2. Camps by VHF/VH",
        "s1_t2_r3" to "3. Camps by Sub center",
        "s1_t2_r4" to "4. Camps by DMU",
        "s1_t2_r5" to "5. Other camps"
    )

    val s1FeeRows = listOf(
        "s1_t4_r1" to "1. DURING THE MONTH",
        "s1_t4_r2" to "2. UPTO LAST MONTH",
        "s1_t4_r3" to "3. UPTO THIS MONTH"
    )

    val s1SpeciesLabels = listOf(
        "Cattle", "Buffalo", "Sheep", "Goat", "Equine", "Camel", "Other"
    )

    val breedingColHeaders = listOf(
        1 to "Gir",
        2 to "Rathi",
        3 to "Tharparkar",
        4 to "Sahiwal",
        5 to "Kankrej",
        6 to "Others",
        7 to "HF Cross",
        8 to "Jersey Cross",
        9 to "HF 100%/Imp",
        10 to "JR 100%",
        11 to "Total Cow",
        12 to "Murrah Buff",
        13 to "Surti Buff",
        14 to "Total Buff",
        15 to "Grand Total (M)",
        16 to "Upto Last M",
        17 to "Total Upto M"
    )

    val s2RowDefs = listOf(
        Triple(0, "1. (A) A.I. Done by Dept.", "All Departmental Institutes"),
        Triple(1, "2. PD Follow up", "Total Follow up"),
        Triple(2, "2. PD Follow up", "Found +ve"),
        Triple(3, "3. Calf Born", "Male"),
        Triple(4, "3. Calf Born", "Female"),
        Triple(5, "3. Calf Born", "Total (Auto)"),
        Triple(6, "4. Frozen Semen", "1. Balance as on 1st April"),
        Triple(7, "4. Frozen Semen", "2. Received from Distt. HQ"),
        Triple(8, "4. Frozen Semen", "3. Received from Other Inst."),
        Triple(9, "4. Frozen Semen", "4. Used for AI during month"),
        Triple(10, "4. Frozen Semen", "5. Issued to Other Inst."),
        Triple(11, "4. Frozen Semen", "6. Net Balance (Auto)")
    )

    val s3RowDefs = listOf(
        Triple(0, "1. AI Done by Dept.", "All Departmental Institutes"),
        Triple(1, "2. PD/ Follow up", "Total Follow up"),
        Triple(2, "2. PD/ Follow up", "Found +ve"),
        Triple(3, "3. Calf Born", "Male"),
        Triple(4, "3. Calf Born", "Female"),
        Triple(5, "3. Calf Born", "Total (Auto)"),
        Triple(6, "4. Frozen Semen", "Balance as on 1st April"),
        Triple(7, "4. Frozen Semen", "FS Straw received (month)"),
        Triple(8, "4. Frozen Semen", "FS straws used (month)"),
        Triple(9, "4. Frozen Semen", "Net Balance (Auto)")
    )

    val s4CampLabels = listOf(
        "s4_c1" to "1.1 Combat Infertility (SCP)",
        "s4_c2" to "1.2 Combat Infertility (TSP)",
        "s4_c3" to "1.3 C.Infertility (RKVY Genral)",
        "s4_c4" to "1.4. C.Infertility (RKVY Gushala)",
        "s4_c5" to "2. GAUSHALA",
        "s4_c6" to "3.1 Bhed Nishkarman",
        "s4_c7" to "3.2 kharif abhiyan",
        "s4_c8" to "4. ASCAD",
        "s4_c9" to "5.1 District Mobile",
        "s4_c10" to "5.2 Tehsil Mobile",
        "s4_c11" to "6. RLDB/Gopalan Dept. Sponsored",
        "s4_c12" to "7. SURRA",
        "s4_c13" to "8. TADA/MADA",
        "s4_c14" to "9. Other Deptt. Camp",
        "s4_c15" to "10. Any other (mass one day camp)"
    )

    val s4VaccineCols = listOf(
        2 to "HS Cattle",
        3 to "HS Buff",
        4 to "BQ Cattle",
        5 to "BQ Buff",
        6 to "FMD Cattle",
        7 to "FMD Buff",
        8 to "FMD Sh&Gt",
        9 to "FMD Pigs",
        10 to "Bruc Cattle",
        11 to "Bruc Buff",
        12 to "LSD Cattle",
        13 to "ET Sheep",
        14 to "ET Goat",
        15 to "Sheep Pox",
        16 to "PPR Sheep",
        17 to "PPR Goat",
        18 to "ARV Pre-Bite",
        19 to "ARV Post-Bite",
        20 to "ARV Other",
        21 to "CSF Pigs",
        22 to "Others",
        23 to "Total Vacc",
        24 to "Male SC",
        25 to "Male ST",
        26 to "Male OTH",
        27 to "Male Total",
        28 to "Female SC",
        29 to "Female ST",
        30 to "Female OTH",
        31 to "Female Total",
        32 to "Grand Total"
    )

    val s4StockLabels = listOf(
        "s4_st0" to "Balance as on 1st April / Prev. month",
        "s4_st1" to "Received A. From Nodal Office",
        "s4_st2" to "Received B. From Other Institute",
        "s4_st3" to "Vaccination during the month",
        "s4_st4" to "Issued to Other Institute",
        "s4_st5" to "Net Balance (Auto)"
    )

    val s4TargetFields = listOf(
        "s4_t_hs" to "HS",
        "s4_t_bq" to "BQ",
        "s4_t_fmd" to "FMD",
        "s4_t_bru" to "BRUCELLA",
        "s4_t_lsd" to "LSD",
        "s4_t_et" to "ET",
        "s4_t_ppr" to "PPR",
        "s4_t_arv" to "ARV",
        "s4_t_csf" to "CSF"
    )
}
