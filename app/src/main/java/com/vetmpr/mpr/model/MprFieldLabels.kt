package com.vetmpr.mpr.model

import com.vetmpr.mpr.domain.MprCalculator

/**
 * Single source of truth for cell validation, sheet routing, text-vs-number
 * classification, and human-readable Hindi/English labels across all 4 MPR sheets.
 */
object MprFieldLabels {

    private val s1TreatCols = listOf(
        "Cattle (गाय)", "Buffalo (भैंस)", "Sheep (भेड़)", "Goat (बकरी)",
        "Equine (घोड़ा)", "Camel (ऊँट)", "Other (अन्य)",
        "Total (A1)", "Dosing During (A2)", "Dosing Upto (B1)",
        "Dusting During (A3)", "Dusting Upto (B2)",
        "Total M (A1+A2+A3)", "Upto Last M (B3)", "Total Upto M",
        "Male SC", "Male ST", "Male OTH", "Male Total",
        "Female SC", "Female ST", "Female OTH", "Female Total",
        "Grand Total (M+F)"
    )

    private val s1OutbreakCols = listOf(
        "Cattle (गाय)", "Buffalo (भैंस)", "Sheep (भेड़)", "Goat (बकरी)",
        "Equine (घोड़ा)", "Camel (ऊँट)", "Other (अन्य)",
        "Total (M)", "Upto Last M", "Upto This M",
        "Male SC", "Male ST", "Male OTH", "Male Total",
        "Female SC", "Female ST", "Female OTH", "Female Total",
        "Grand Total (M+F)"
    )

    private val s1FeeCols = mapOf(
        1 to "Inst. Charged",
        2 to "Inst. Not Charged",
        3 to "Camps Charged",
        4 to "Camps Not Charged",
        5 to "Vacc. Charged",
        6 to "Vacc. Not Charged",
        7 to "Total Charged",
        8 to "Total Not Charged"
    )

    private val breedingCols: Map<Int, String> =
        (mapOf(0 to "AI Target") + MprSchemaSpec.breedingColHeaders.toMap())

    private val s4Cols: Map<Int, String> = MprSchemaSpec.s4VaccineCols.toMap()

    private val s1CampNames: Map<String, String> = MprSchemaSpec.s1CampRows.toMap()
    private val s4CampNames: Map<String, String> = MprSchemaSpec.s4CampLabels.toMap()
    private val s4StockNames: Map<String, String> = MprSchemaSpec.s4StockLabels.toMap()
    private val s4TargetNames: Map<String, String> = MprSchemaSpec.s4TargetFields.toMap()

    private val benCols = mapOf(
        0 to "DM ST", 1 to "DM SC", 2 to "DM Gen", 3 to "DM Total",
        4 to "UM ST", 5 to "UM SC", 6 to "UM Gen", 7 to "UM Total"
    )

    fun sheetFor(cellId: String): MprSheet? = when {
        cellId.startsWith("s1_") -> MprSheet.TREATMENT
        cellId.startsWith("s2_") -> MprSheet.SEX_SORTED
        cellId.startsWith("s3_") -> MprSheet.CONVENTIONAL
        cellId.startsWith("s4_") -> MprSheet.VACCINATION
        cellId.startsWith("s5_") -> MprSheet.AMOUNT_DEPOSIT
        cellId.startsWith("s6_") -> MprSheet.ATTENDANCE
        else -> null
    }

    fun isTextField(cellId: String): Boolean {
        if (cellId in setOf(
                "s1_month", "s1_date", "s1_t1_lbl",
                "s2_office", "s2_district", "s2_month",
                "s3_office", "s3_district", "s3_month",
                "s4_dist", "s4_month",
                "s5_office", "s5_kramank", "s5_month", "s5_date",
                "s6_office", "s6_month"
            )
        ) return true
        if (Regex("^s1_t3_r[1-4]_type$").matches(cellId)) return true
        if (Regex("^s6_r[1-8]_(name|post)$").matches(cellId)) return true
        if (Regex("^s6_r[1-8]_d([1-9]|[12][0-9]|3[01])$").matches(cellId)) return true
        return false
    }

    fun isMonthField(cellId: String): Boolean =
        cellId in setOf("s1_month", "s2_month", "s3_month", "s4_month", "s5_month", "s6_month")

    fun isDateField(cellId: String): Boolean = cellId in setOf("s1_date", "s5_date")

    /** True only for real, editable cell IDs belonging to the 6 official MPR schemas. */
    fun isValidEditableCellId(id: String): Boolean {
        if (MprCalculator.isReadOnlyId(id)) return false
        // Sheet 1
        if (id in setOf("s1_month", "s1_date", "s1_t1_lbl")) return true
        Regex("^s1_t1_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[1].toIntOrNull() ?: return false
            return c in 0..23
        }
        Regex("^s1_t2_r([1-5])_(tgt|cdm|cum)$").matchEntire(id)?.let { return true }
        Regex("^s1_t2_r([1-5])_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[2].toIntOrNull() ?: return false
            return c in 0..23
        }
        Regex("^s1_t3_r([1-4])_(type|mort|morb)$").matchEntire(id)?.let { return true }
        Regex("^s1_t3_r([1-4])_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[2].toIntOrNull() ?: return false
            return c in 0..18
        }
        Regex("^s1_t4_r([1-2])_c([1-6])$").matchEntire(id)?.let { return true }

        // Sheet 2 (Sex Sorted)
        if (id in setOf("s2_office", "s2_district", "s2_month")) return true
        Regex("^s2_r(\\d+)_c(\\d+)$").matchEntire(id)?.let {
            val r = it.groupValues[1].toIntOrNull() ?: return false
            val c = it.groupValues[2].toIntOrNull() ?: return false
            if (r !in 0..11 || r == 5 || r == 11) return false
            if (c == 0) return r == 0
            return c in 1..17
        }
        if (id in setOf("s2_f1_dm", "s2_f1_um", "s2_f3_dm", "s2_f3_um")) return true
        if (id in setOf("s2_bp1", "s2_bp2", "s2_bp3", "s2_bp4")) return true
        Regex("^s2_ben_([0-1])_c([0-24-6])$").matchEntire(id)?.let { return true }

        // Sheet 3 (Conventional)
        if (id in setOf("s3_office", "s3_district", "s3_month")) return true
        Regex("^s3_r(\\d+)_c(\\d+)$").matchEntire(id)?.let {
            val r = it.groupValues[1].toIntOrNull() ?: return false
            val c = it.groupValues[2].toIntOrNull() ?: return false
            if (r !in 0..9 || r == 5 || r == 9) return false
            if (c == 0) return r == 0
            return c in 1..17
        }
        if (id in setOf("s3_f1_dm", "s3_f1_um", "s3_f3_dm", "s3_f3_um")) return true
        if (id in setOf("s3_bp1", "s3_bp2", "s3_bp3", "s3_bp4")) return true
        if (id in setOf("s3_cas_s_dm", "s3_cas_s_um", "s3_cas_l_dm", "s3_cas_l_um")) return true
        Regex("^s3_ben_([0-1])_c([0-24-6])$").matchEntire(id)?.let { return true }

        // Sheet 4 (Vaccination)
        if (id in setOf("s4_dist", "s4_month")) return true
        if (id in s4TargetNames.keys) return true
        Regex("^s4_(r1|c([1-9]|1[0-5])|out|tot_lm)_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[3].toIntOrNull() ?: return false
            return c in 2..32
        }
        Regex("^s4_st([0-4])_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[2].toIntOrNull() ?: return false
            return c in 2..23
        }

        // Sheet 5 (Amount Deposit — AMOUNT_DEPOSITE PDF)
        if (id in setOf("s5_office", "s5_kramank", "s5_month", "s5_date")) return true
        if (id in setOf("s5_fee_conv_ai", "s5_fee_conv_ds", "s5_fee_ss_ai", "s5_fee_ss_ds")) return true
        Regex("^s5_[cs]_c([1-9]|10|12|13|14)$").matchEntire(id)?.let { return true }

        // Sheet 6 (Staff Attendance 16..31 to 1..15 — ATTENDENCE_FORMATE_NEW PDF)
        if (id in setOf("s6_office", "s6_month", "s6_cl_quota")) return true
        Regex("^s6_r([1-8])_(name|post|cl_m|cl_lm|l_gh|l_pl|l_med|l_ccl|l_wo)$").matchEntire(id)?.let { return true }
        Regex("^s6_r([1-8])_d([1-9]|[12][0-9]|3[01])$").matchEntire(id)?.let { return true }

        return false
    }

    /** Human-readable English + Hindi label for Review Dialog & PDF. */
    fun labelFor(id: String): String {
        // Common meta
        when (id) {
            "s1_month" -> return "Month (माह)"
            "s1_date" -> return "DN / Date (दिनांक)"
            "s1_t1_lbl" -> return "Inst. Name (संस्था का नाम)"
            "s2_office", "s3_office" -> return "Office (कार्यालय)"
            "s2_district", "s3_district", "s4_dist" -> return "District (ज़िला)"
            "s2_month", "s3_month", "s4_month" -> return "Month (माह)"
            "s2_f1_dm", "s3_f1_dm" -> return "AI Fee — No. of AI (During M)"
            "s2_f1_um", "s3_f1_um" -> return "AI Fee — No. of AI (Upto M)"
            "s2_f2_dm", "s3_f2_dm" -> return "AI Fee — Amount ₹ (During M)"
            "s2_f2_um", "s3_f2_um" -> return "AI Fee — Amount ₹ (Upto M)"
            "s2_f3_dm", "s3_f3_dm" -> return "Pariseva Doorstep AI (During M)"
            "s2_f3_um", "s3_f3_um" -> return "Pariseva Doorstep AI (Upto M)"
            "s2_f4_dm", "s3_f4_dm" -> return "Pariseva Amount ₹ (During M)"
            "s2_f4_um", "s3_f4_um" -> return "Pariseva Amount ₹ (Upto M)"
            "s2_bp1", "s3_bp1" -> return "Bharat Pashudhan · DM AI Count"
            "s2_bp2", "s3_bp2" -> return "Bharat Pashudhan · DM Uploaded"
            "s2_bp3", "s3_bp3" -> return "Bharat Pashudhan · UM AI Count"
            "s2_bp4", "s3_bp4" -> return "Bharat Pashudhan · UM Uploaded"
            "s3_cas_s_dm" -> return "Castration · Small Animal (DM)"
            "s3_cas_s_um" -> return "Castration · Small Animal (UM)"
            "s3_cas_l_dm" -> return "Castration · Large Animal (DM)"
            "s3_cas_l_um" -> return "Castration · Large Animal (UM)"
        }
        // Sheet 1
        Regex("^s1_t1_c(\\d+)$").matchEntire(id)?.let {
            val c = it.groupValues[1].toIntOrNull() ?: return id
            return "Sec 1 Inst · ${s1TreatCols.getOrNull(c) ?: "Col $c"}"
        }
        Regex("^s1_t2_r([1-5])_(tgt|cdm|cum)$").matchEntire(id)?.let {
            val camp = s1CampNames["s1_t2_r${it.groupValues[1]}"] ?: "Camp ${it.groupValues[1]}"
            val k = when (it.groupValues[2]) {
                "tgt" -> "Annual Target"
                "cdm" -> "Camps (During M)"
                else -> "Camps (Upto M)"
            }
            return "$camp · $k"
        }
        Regex("^s1_t2_r([1-5])_c(\\d+)$").matchEntire(id)?.let {
            val camp = s1CampNames["s1_t2_r${it.groupValues[1]}"] ?: "Camp ${it.groupValues[1]}"
            val c = it.groupValues[2].toIntOrNull() ?: return id
            return "$camp · ${s1TreatCols.getOrNull(c) ?: "Col $c"}"
        }
        Regex("^s1_t3_r([1-4])_(type|mort|morb)$").matchEntire(id)?.let {
            val r = it.groupValues[1]
            val k = when (it.groupValues[2]) {
                "type" -> "Disease Type"
                "mort" -> "Mortality (मृत्यु)"
                else -> "Morbidity (रोगग्रस्त)"
            }
            return "Outbreak $r · $k"
        }
        Regex("^s1_t3_r([1-4])_c(\\d+)$").matchEntire(id)?.let {
            val r = it.groupValues[1]
            val c = it.groupValues[2].toIntOrNull() ?: return id
            return "Outbreak $r · ${s1OutbreakCols.getOrNull(c) ?: "Col $c"}"
        }
        Regex("^s1_t4_r([1-3])_c([1-8])$").matchEntire(id)?.let {
            val period = when (it.groupValues[1]) {
                "1" -> "During Month"
                "2" -> "Upto Last M"
                else -> "Upto This M"
            }
            val c = it.groupValues[2].toIntOrNull() ?: return id
            return "Fees ($period) · ${s1FeeCols[c] ?: "Col $c"}"
        }
        // Sheet 2 & 3
        Regex("^(s2|s3)_r(\\d+)_c(\\d+)$").matchEntire(id)?.let {
            val p = it.groupValues[1]
            val r = it.groupValues[2].toIntOrNull() ?: return id
            val c = it.groupValues[3].toIntOrNull() ?: return id
            val defs = if (p == "s2") MprSchemaSpec.s2RowDefs else MprSchemaSpec.s3RowDefs
            val rowDef = defs.firstOrNull { d -> d.first == r }
            val rowLabel = if (rowDef != null) "${rowDef.second} (${rowDef.third})" else "Row $r"
            return "$rowLabel · ${breedingCols[c] ?: "Col $c"}"
        }
        Regex("^(s2|s3)_ben_([0-2])_c([0-7])$").matchEntire(id)?.let {
            val g = when (it.groupValues[2]) {
                "0" -> "Male"
                "1" -> "Female"
                else -> "Total"
            }
            val c = it.groupValues[3].toIntOrNull() ?: return id
            return "Beneficiaries ($g) · ${benCols[c] ?: "Col $c"}"
        }
        // Sheet 4
        s4TargetNames[id]?.let { return "Target · $it" }
        Regex("^s4_(r1|c([1-9]|1[0-5])|out|tot_lm|tot_dm|tot_tm)_c(\\d+)$").matchEntire(id)?.let {
            val rowKey = it.groupValues[1]
            val c = it.groupValues[3].toIntOrNull() ?: return id
            val rowLabel = when {
                rowKey == "r1" -> "Inst."
                rowKey == "out" -> "Outbreak"
                rowKey == "tot_lm" -> "Upto Last M"
                rowKey == "tot_dm" -> "Total (DM)"
                rowKey == "tot_tm" -> "Total (Upto M)"
                else -> s4CampNames["s4_$rowKey"] ?: rowKey
            }
            return "$rowLabel · ${s4Cols[c] ?: "Col $c"}"
        }
        Regex("^s4_st([0-5])_c(\\d+)$").matchEntire(id)?.let {
            val st = s4StockNames["s4_st${it.groupValues[1]}"] ?: "Stock ${it.groupValues[1]}"
            val c = it.groupValues[2].toIntOrNull() ?: return id
            return "Stock ($st) · ${s4Cols[c] ?: "Col $c"}"
        }
        // Sheet 5 (Amount Deposit)
        when (id) {
            "s5_office" -> return "कार्यालय (Office)"
            "s5_kramank" -> return "क्रमांक (Order No.)"
            "s5_month" -> return "माह (Month)"
            "s5_date" -> return "दिनांक (Date)"
            "s5_fee_conv_ai" -> return "40. Conv. AI Fee @Rs50"
            "s5_fee_conv_ds" -> return "40. Conv. Doorstep @Rs10"
            "s5_fee_ss_ai" -> return "40. Sex Sorted Fee @Rs70"
            "s5_fee_ss_ds" -> return "40. Sex Sorted Doorstep @Rs10"
            "s5_fee_total" -> return "40. TOTAL Rs/-"
            "s5_c_tot" -> return "15. Conventional AI Total"
            "s5_s_tot" -> return "16. Sex Sorted AI Total"
        }
        Regex("^s5_([cs])_c(\\d+)$").matchEntire(id)?.let {
            val sec = if (it.groupValues[1] == "c") "15. Conv AI" else "16. Sex Sorted"
            val c = it.groupValues[2].toIntOrNull() ?: return id
            val breed = (MprSchemaSpec.s5CattleBreeds + MprSchemaSpec.s5BuffaloBreeds).toMap()[c] ?: "Col $c"
            return "$sec · $breed"
        }
        // Sheet 6 (Staff Attendance)
        when (id) {
            "s6_office" -> return "कार्यालय (Office)"
            "s6_month" -> return "उपस्थिति माह"
            "s6_cl_quota" -> return "वार्षिक आकस्मिक अवकाश सीमा"
        }
        Regex("^s6_r([1-8])_name$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · कार्मिक का नाम" }
        Regex("^s6_r([1-8])_post$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · पद" }
        Regex("^s6_r([1-8])_d(\\d+)$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · तारीख ${it.groupValues[2]}" }
        Regex("^s6_r([1-8])_cl_m$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · CL (माह में)" }
        Regex("^s6_r([1-8])_cl_lm$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · CL (गत माह तक)" }
        Regex("^s6_r([1-8])_cl_tot$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · CL (कुल)" }
        Regex("^s6_r([1-8])_cl_bal$").matchEntire(id)?.let { return "Staff ${it.groupValues[1]} · CL (शेष)" }
        Regex("^s6_r([1-8])_(l_gh|l_pl|l_med|l_ccl|l_wo)$").matchEntire(id)?.let {
            val lbl = MprSchemaSpec.s6OtherLeaveCols.toMap()[it.groupValues[2]] ?: it.groupValues[2]
            return "Staff ${it.groupValues[1]} · $lbl"
        }
        return id
    }

    /** Remaps a breeding cell between Sex Sorted (s2_) and Conventional (s3_) if user corrects sheet in Review. */
    fun remapBreedingCell(id: String, toPrefix: String): String? {
        val fromPrefix = when {
            id.startsWith("s2_") -> "s2"
            id.startsWith("s3_") -> "s3"
            else -> return id
        }
        if (fromPrefix == toPrefix) return id
        // Frozen semen row indices differ between s2 (6..10) and s3 (6..8)
        Regex("^${fromPrefix}_r(\\d+)_c(\\d+)$").matchEntire(id)?.let {
            val r = it.groupValues[1].toIntOrNull() ?: return null
            val c = it.groupValues[2].toIntOrNull() ?: return null
            val mappedRow = if (fromPrefix == "s2" && toPrefix == "s3") {
                when (r) {
                    in 0..4 -> r
                    6 -> 6
                    7 -> 7
                    9 -> 8
                    else -> return null
                }
            } else {
                when (r) {
                    in 0..4 -> r
                    6 -> 6
                    7 -> 7
                    8 -> 9
                    else -> return null
                }
            }
            return "${toPrefix}_r${mappedRow}_c$c"
        }
        if (id.startsWith("${fromPrefix}_cas_")) return null
        return id.replaceFirst("${fromPrefix}_", "${toPrefix}_")
    }
}
