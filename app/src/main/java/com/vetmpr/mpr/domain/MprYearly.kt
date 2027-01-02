package com.vetmpr.mpr.domain

/**
 * Month archive + yearly cumulative logic (v1.6).
 *
 * After a month's PDF is exported the month is auto-saved into the in-app
 * archive, so the full financial-year record (April–March) stays in the app.
 * The yearly view sums the "during the month" figures of every archived
 * month; cumulative/upto/target/stock-opening cells are not summed (they
 * would double-count), and stock closing balance comes from the latest
 * archived month.
 */
data class MprMonthRecord(
    val id: String,                 // "2025-26|December"
    val financialYear: String,      // "2025-26"
    val month: String,              // "December"
    val monthIndex: Int,            // 0=January .. 11=December
    val savedAtEpochMs: Long,
    val cells: Map<String, String>  // editable cells only
) {
    val label: String get() = "$month $financialYear"
    /** April=0 .. March=11, for financial-year ordering. */
    val fyOrder: Int get() = (monthIndex + 9) % 12
}

object MprYearly {

    val monthNames = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )

    fun monthIndexOf(month: String): Int =
        monthNames.indexOfFirst { it.equals(month.trim(), ignoreCase = true) }

    /** Financial year (April–March) label for a calendar year + month index. */
    fun financialYearOf(calendarYear: Int, monthIndex: Int): String {
        val startYear = if (monthIndex >= 3) calendarYear else calendarYear - 1
        return "$startYear-${(startYear + 1) % 100}"
    }

    /**
     * Cells that must NOT be summed across months: text/meta, targets,
     * "upto last month" columns, upto-month fee/beneficiary columns and
     * stock opening balances (closing balance is taken from latest month).
     */
    fun isSummableCell(id: String): Boolean {
        if (id.endsWith("_month") || id.endsWith("_date") || id.endsWith("_lbl") ||
            id.endsWith("_office") || id.endsWith("_district") || id == "s4_dist" ||
            id.endsWith("_type") || id == "s5_kramank" || id == "s6_cl_quota"
        ) return false
        if (id.startsWith("s6_") && (id.endsWith("_name") || id.endsWith("_post") ||
                id.endsWith("_cl_lm") || Regex("^s6_r[1-8]_d\\d+$").matches(id))
        ) return false
        if (id.startsWith("s4_t_")) return false                 // vaccine targets
        if (id.endsWith("_tgt")) return false                    // camp annual target
        if (Regex("^s[23]_r0_c0$").matches(id)) return false     // AI target
        if (id == "s1_t1_c9" || id == "s1_t1_c11" || id == "s1_t1_c13") return false
        if (Regex("^s1_t2_r[1-5]_(cum|c9|c11|c13)$").matches(id)) return false
        if (Regex("^s1_t3_r[1-4]_c8$").matches(id)) return false // outbreak upto last
        if (id.startsWith("s1_t4_r2_")) return false             // fees upto last month
        if (Regex("^s[23]_r\\d+_c16$").matches(id)) return false // breeding upto last
        if (Regex("^s[23]_r6_c\\d+$").matches(id)) return false  // semen opening balance
        if (Regex("^s[23]_(f1|f3)_um$").matches(id)) return false
        if (Regex("^s[23]_ben_[01]_c[456]$").matches(id)) return false // beneficiaries upto
        if (Regex("^s[23]_bp[34]$").matches(id)) return false    // Bharat Pashudhan upto
        if (id.startsWith("s3_cas_") && id.endsWith("_um")) return false
        if (id.startsWith("s4_tot_lm_")) return false            // vacc upto last month
        if (id.startsWith("s4_st0_")) return false               // vaccine opening stock
        return true
    }

    /**
     * Yearly cumulative editable cells for one financial year.
     * Feed the result through MprCalculator.recalculate for totals, or
     * directly to the PDF exporter (which recalculates).
     */
    fun cumulativeCells(records: List<MprMonthRecord>): Map<String, String> {
        if (records.isEmpty()) return emptyMap()
        val sorted = records.sortedBy { it.fyOrder }
        val sums = LinkedHashMap<String, Double>()
        for (record in sorted) {
            for ((id, raw) in record.cells) {
                if (!isSummableCell(id)) continue
                val v = MprCalculator.parseNumber(raw)
                if (raw.isBlank()) continue
                sums[id] = (sums[id] ?: 0.0) + v
            }
        }
        val out = LinkedHashMap<String, String>()
        sums.forEach { (id, v) -> out[id] = MprCalculator.formatNum(v) }

        // Stock closing position: latest month's opening becomes the yearly
        // opening so that opening + received(year) - used(year) - issued(year)
        // is not used; instead carry the latest month's own stock rows for
        // opening, and let received/used/issued be the year sums. To make
        // Net Balance equal the latest closing balance, back-solve opening.
        val latest = sorted.last()
        val latestComputed = MprCalculator.recalculate(latest.cells)
        // Semen: net balance row s2_r11 / s3_r9, opening row r6
        for (prefix in listOf("s2", "s3")) {
            val netRow = if (prefix == "s2") 11 else 9
            val usedRow = if (prefix == "s2") 9 else 8
            for (c in 1..16) {
                val net = latestComputed["${prefix}_r${netRow}_c$c"] ?: continue
                val received = listOf(7, 8).sumOf { r ->
                    if (prefix == "s3" && r == 8) 0.0
                    else out["${prefix}_r${r}_c$c"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
                }
                val used = out["${prefix}_r${usedRow}_c$c"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
                val issued = if (prefix == "s2") out["s2_r10_c$c"]?.let { MprCalculator.parseNumber(it) } ?: 0.0 else 0.0
                val opening = MprCalculator.parseNumber(net) + used + issued - received
                out["${prefix}_r6_c$c"] = MprCalculator.formatNum(opening)
            }
        }
        // Vaccine stock: net s4_st5, opening s4_st0
        for (c in 2..23) {
            val net = latestComputed["s4_st5_c$c"] ?: continue
            val received = listOf("s4_st1_c$c", "s4_st2_c$c").sumOf {
                out[it]?.let { v -> MprCalculator.parseNumber(v) } ?: 0.0
            }
            val used = out["s4_st3_c$c"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            val issued = out["s4_st4_c$c"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            val opening = MprCalculator.parseNumber(net) + used + issued - received
            out["s4_st0_c$c"] = MprCalculator.formatNum(opening)
        }

        // Meta for the yearly PDF headings
        val fy = sorted.first().financialYear
        val yearlyLabel = "Yearly Cumulative $fy (Apr–Mar)"
        out["s1_month"] = yearlyLabel
        out["s2_month"] = yearlyLabel
        out["s3_month"] = yearlyLabel
        out["s4_month"] = yearlyLabel
        out["s5_month"] = yearlyLabel
        out["s6_month"] = yearlyLabel
        latest.cells["s1_date"]?.let { out["s1_date"] = it }
        latest.cells["s5_date"]?.let { out["s5_date"] = it }
        for (id in listOf("s1_t1_lbl", "s2_office", "s2_district", "s3_office", "s3_district", "s4_dist", "s5_office", "s6_office")) {
            latest.cells[id]?.let { out[id] = it }
        }
        for (r in 1..8) {
            latest.cells["s6_r${r}_name"]?.let { out["s6_r${r}_name"] = it }
            latest.cells["s6_r${r}_post"]?.let { out["s6_r${r}_post"] = it }
        }
        if (!out.containsKey("s4_dist")) out["s4_dist"] = "Sri Ganganagar"
        return out
    }
}

/**
 * Pure date / month / financial-year lookup for the Saved MPR Records tab.
 * Supports picking e.g. "June" + "16/06/2026" or just "February" to pull up
 * that exact month's saved 4-proforma MPR report immediately.
 */
object MprArchiveLookup {

    private val hindiMonthMap = mapOf(
        "जनवरी" to "January", "फरवरी" to "February", "फ़रवरी" to "February",
        "मार्च" to "March", "अप्रैल" to "April", "मई" to "May",
        "जून" to "June", "जुलाई" to "July", "अगस्त" to "August",
        "सितंबर" to "September", "सितम्बर" to "September",
        "अक्टूबर" to "October", "अक्तूबर" to "October",
        "नवंबर" to "November", "नवम्बर" to "November",
        "दिसंबर" to "December", "दिसम्बर" to "December"
    )

    fun normalizeDate(raw: String): String {
        val ascii = MprCalculator.normalizeDigits(raw.trim())
        val m = Regex("""(\d{1,2})[/\-.](\d{1,2})[/\-.](\d{2,4})""").find(ascii) ?: return ""
        val d = m.groupValues[1].toIntOrNull() ?: return ""
        val mo = m.groupValues[2].toIntOrNull() ?: return ""
        var y = m.groupValues[3].toIntOrNull() ?: return ""
        if (y < 100) y += 2000
        if (d !in 1..31 || mo !in 1..12 || y !in 1950..2100) return ""
        return "${d.toString().padStart(2, '0')}/${mo.toString().padStart(2, '0')}/$y"
    }

    fun normalizeMonth(raw: String): String {
        val clean = raw.trim()
        if (clean.isEmpty()) return ""
        hindiMonthMap[clean]?.let { return it }
        val idx = MprYearly.monthIndexOf(clean)
        if (idx >= 0) return MprYearly.monthNames[idx]
        return MprYearly.monthNames.firstOrNull { it.startsWith(clean, ignoreCase = true) }.orEmpty()
    }

    fun monthFromDate(dateStr: String): String {
        val norm = normalizeDate(dateStr)
        if (norm.isEmpty()) return ""
        val mo = norm.split("/").getOrNull(1)?.toIntOrNull() ?: return ""
        return MprYearly.monthNames.getOrNull(mo - 1).orEmpty()
    }

    fun filter(
        records: List<MprMonthRecord>,
        monthFilter: String = "",
        dateFilter: String = "",
        fyFilter: String = ""
    ): List<MprMonthRecord> {
        val normMonth = normalizeMonth(monthFilter)
        val normDate = normalizeDate(dateFilter)
        val normFy = fyFilter.trim()
        val inferredMonth = if (normMonth.isEmpty() && normDate.isNotEmpty()) monthFromDate(normDate) else ""
        val targetMonth = normMonth.ifEmpty { inferredMonth }

        return records.filter { rec ->
            if (normFy.isNotEmpty() && !rec.financialYear.equals(normFy, ignoreCase = true)) {
                return@filter false
            }
            if (targetMonth.isNotEmpty() && !rec.month.equals(targetMonth, ignoreCase = true)) {
                return@filter false
            }
            if (normDate.isNotEmpty()) {
                val recDate = normalizeDate(rec.cells["meta_date"].orEmpty().ifBlank { rec.cells["s1_date"].orEmpty() })
                if (recDate.isNotEmpty() && recDate != normDate) {
                    // If user picked e.g. 16/06/2026 and June record has a different day, still keep month match
                    // only when monthFilter is explicitly matching; exact date gets ranked first below!
                    val recMonth = rec.month
                    if (!recMonth.equals(monthFromDate(normDate), ignoreCase = true)) {
                        return@filter false
                    }
                }
            }
            true
        }.sortedWith(
            compareByDescending<MprMonthRecord> { rec ->
                if (normDate.isEmpty()) false
                else {
                    val recDate = normalizeDate(rec.cells["meta_date"].orEmpty().ifBlank { rec.cells["s1_date"].orEmpty() })
                    recDate == normDate
                }
            }.thenByDescending { it.financialYear }
                .thenByDescending { it.fyOrder }
        )
    }
}

