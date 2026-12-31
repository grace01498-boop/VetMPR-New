package com.vetmpr.mpr.domain

/**
 * Rough-page parser (v1.6).
 *
 * Abhishek writes monthly data on a rough page in plain Hindi, e.g.
 *   "गाय इलाज 120, भैंस 80
 *    मालिक SC 40, OBC 60, महिला SC 10
 *    गिर सीमन उपयोग 40, बकाया 160"
 * This parser reads such clauses (from typed text, voice transcript or OCR
 * lines of a photo) and maps every number to the correct editable cell of
 * the 4 MPR proformas. Totals are NOT written here — MprCalculator derives
 * them, so the जोड़ (totals / net balance) always stays consistent.
 *
 * Context (sheet, gender, owner/semen mode, camp row) carries across lines,
 * because on a rough page the heading is written once and the lines below
 * it belong to that heading.
 */
data class RoughParseResult(
    val cells: Map<String, String>,
    val notes: List<String> = emptyList()
)

object RoughDataParser {

    private enum class Section { TREATMENT, BREEDING, VACCINATION, UNKNOWN }

    private data class Num(val value: Double, val start: Int, val end: Int)
    private data class Label(val cellId: String, val start: Int, val end: Int, val kind: String)

    private val hindiWords = mapOf(
        "शून्य" to 0, "एक" to 1, "दो" to 2, "तीन" to 3, "चार" to 4, "पांच" to 5, "पाँच" to 5,
        "छह" to 6, "छः" to 6, "सात" to 7, "आठ" to 8, "नौ" to 9, "दस" to 10,
        "ग्यारह" to 11, "बारह" to 12, "तेरह" to 13, "चौदह" to 14, "पंद्रह" to 15, "पन्द्रह" to 15,
        "सोलह" to 16, "सत्रह" to 17, "अठारह" to 18, "उन्नीस" to 19, "बीस" to 20,
        "इक्कीस" to 21, "बाईस" to 22, "तेईस" to 23, "चौबीस" to 24, "पच्चीस" to 25,
        "छब्बीस" to 26, "सत्ताईस" to 27, "अट्ठाईस" to 28, "उनतीस" to 29, "तीस" to 30,
        "इकतीस" to 31, "बत्तीस" to 32, "तैंतीस" to 33, "चौंतीस" to 34, "पैंतीस" to 35,
        "छत्तीस" to 36, "सैंतीस" to 37, "अड़तीस" to 38, "उनतालीस" to 39, "चालीस" to 40,
        "इकतालीस" to 41, "बयालीस" to 42, "तैंतालीस" to 43, "चवालीस" to 44, "पैंतालीस" to 45,
        "छियालीस" to 46, "सैंतालीस" to 47, "अड़तालीस" to 48, "उनचास" to 49, "पचास" to 50,
        "इक्यावन" to 51, "बावन" to 52, "तिरेपन" to 53, "चौवन" to 54, "पचपन" to 55,
        "छप्पन" to 56, "सत्तावन" to 57, "अट्ठावन" to 58, "उनसठ" to 59, "साठ" to 60,
        "इकसठ" to 61, "बासठ" to 62, "तिरेसठ" to 63, "चौंसठ" to 64, "पैंसठ" to 65,
        "छियासठ" to 66, "सड़सठ" to 67, "अड़सठ" to 68, "उनहत्तर" to 69, "सत्तर" to 70,
        "इकहत्तर" to 71, "बहत्तर" to 72, "तिहत्तर" to 73, "चौहत्तर" to 74, "पचहत्तर" to 75,
        "छिहत्तर" to 76, "सतहत्तर" to 77, "अठहत्तर" to 78, "उनासी" to 79, "अस्सी" to 80,
        "इक्यासी" to 81, "बयासी" to 82, "तिरासी" to 83, "चौरासी" to 84, "पचासी" to 85,
        "छियासी" to 86, "सत्तासी" to 87, "अट्ठासी" to 88, "नवासी" to 89, "नब्बे" to 90,
        "इक्यानवे" to 91, "बानवे" to 92, "तिरानवे" to 93, "चौरानवे" to 94, "पचानवे" to 95,
        "छियानवे" to 96, "सत्तानवे" to 97, "अट्ठानवे" to 98, "निन्यानवे" to 99,
        "सौ" to 100, "हजार" to 1000, "हज़ार" to 1000, "लाख" to 100000
    )

    fun parse(raw: String): RoughParseResult {
        val cells = LinkedHashMap<String, String>()
        val notes = LinkedHashSet<String>()
        // Closing balances the user stated directly (बकाया). Net Balance is an
        // auto cell, so these are reconciled after the whole page is read.
        val semenBalance = LinkedHashMap<String, Double>()   // "s3_c1" -> balance
        val vaccineBalance = LinkedHashMap<String, Double>() // "c2" -> balance

        var section = Section.UNKNOWN
        var breedingPrefix = "s3" // conventional unless "sex sorted" is written
        var breedingPrefixExplicit = false
        var female = false
        var ownerMode = false
        var semenMode = false
        var lastSemenAction = "used"
        var treatRow = "s1_t1"
        var vaccRow = "s4_r1"
        var lastBreedCol: Int? = null

        fun put(id: String, value: Double) {
            val v = MprCalculator.formatNum(value)
            val prev = cells[id]
            if (prev != null && prev != v) {
                notes.add("एक ही खाने में दो आंकड़े मिले ($id: $prev / $v) — बाद वाला रखा, Review में जांचें।")
            }
            cells[id] = v
        }

        for (clause in splitClauses(raw)) {
            val t = clause
            if (t.isBlank()) continue

            // ---- context updates (heading written once, lines below follow it) ----
            when {
                containsAny(t, "sex sorted", "sexsorted", "सेक्स सॉर्ट", "सॉर्टेड सीमन", "sorted semen") -> {
                    section = Section.BREEDING; breedingPrefix = "s2"; breedingPrefixExplicit = true
                }
                containsAny(t, "conventional", "कन्वेंशनल", "कन्वेन्शनल") -> {
                    section = Section.BREEDING; breedingPrefix = "s3"; breedingPrefixExplicit = true
                }
                containsAny(t, "टीकाकरण", "vaccin", "टीका लगाया", "टीके लगाए") -> section = Section.VACCINATION
                containsAny(t, "इलाज", "उपचार", "treatment", "treated", "ट्रिटमेंट") -> section = Section.TREATMENT
                containsAny(t, "सीमन", "semen", "straw", "स्ट्रॉ", "कृत्रिम गर्भाधान", "गर्भाधान") -> {
                    section = Section.BREEDING; semenMode = true
                }
            }
            if (containsAny(t, "महिला", "औरत", "female", "स्त्री")) female = true
            else if (containsAny(t, "पुरुष", "male", "आदमी")) female = false
            if (containsAny(t, "मालिक", "किसान", "owner", "farmer", "लाभार्थी", "beneficiar", "पशुपालक")) ownerMode = true
            if (containsAny(t, "सीमन", "semen", "straw", "स्ट्रॉ")) semenMode = true

            // camp / institution row context
            val campTreatRow = when {
                containsAny(t, "गौशाला शिविर", "gaushala camp") -> "s1_t2_r1"
                containsAny(t, "vhf", "पशु चिकित्सालय शिविर") -> "s1_t2_r2"
                containsAny(t, "उपकेंद्र", "उपकेन्द्र", "sub center", "sub centre") -> "s1_t2_r3"
                containsAny(t, "dmu", "जिला चल", "district mobile") -> "s1_t2_r4"
                containsAny(t, "शिविर", "camp") && section == Section.TREATMENT -> "s1_t2_r5"
                else -> null
            }
            if (campTreatRow != null) treatRow = campTreatRow
            if (containsAny(t, "संस्था पर", "संस्थान पर", "अस्पताल पर", "institution")) treatRow = "s1_t1"
            val campVaccRow = when {
                containsAny(t, "गौशाला") && section == Section.VACCINATION -> "s4_c5"
                containsAny(t, "भेड़ निष्क्रमण", "bhed nishkarman") -> "s4_c6"
                containsAny(t, "खरीफ", "kharif") -> "s4_c7"
                containsAny(t, "ascad") -> "s4_c8"
                containsAny(t, "district mobile", "जिला मोबाइल") -> "s4_c9"
                containsAny(t, "tehsil mobile", "तहसील मोबाइल") -> "s4_c10"
                containsAny(t, "surra", "सुर्रा") -> "s4_c12"
                containsAny(t, "tada", "mada", "टाडा", "माडा") -> "s4_c13"
                containsAny(t, "प्रकोप", "outbreak") && section == Section.VACCINATION -> "s4_out"
                containsAny(t, "शिविर", "camp") && section == Section.VACCINATION -> "s4_c14"
                else -> null
            }
            if (campVaccRow != null) vaccRow = campVaccRow
            if (containsAny(t, "संस्था पर", "संस्थान पर", "institution") && section == Section.VACCINATION) vaccRow = "s4_r1"

            val numbers = extractNumbers(t)
            if (numbers.isEmpty()) continue
            val labels = mutableListOf<Label>()

            // ---- category / owner labels: SC, ST, OBC, GEN, OTH ----
            val categoryWords = listOf(
                listOf("अनुसूचित जनजाति", "st") to "ST",
                listOf("अनुसूचित जाति", "sc") to "SC",
                listOf("पिछड़ा वर्ग", "पिछड़ी जाति", "obc", "ओबीसी") to "OBC",
                listOf("सामान्य वर्ग", "सामान्य", "general", "gen") to "GEN",
                listOf("अन्य वर्ग", "oth", "other") to "OTH"
            )
            val hasCategory = categoryWords.any { (words, _) -> words.any { findWord(t, it) >= 0 } }
            if (hasCategory && (ownerMode || section != Section.UNKNOWN)) {
                for ((words, cat) in categoryWords) {
                    for (w in words) {
                        val idx = findWord(t, w)
                        if (idx < 0) continue
                        val cell = when (section) {
                            Section.BREEDING -> {
                                val g = if (female) 1 else 0
                                val c = when (cat) { "ST" -> 0; "SC" -> 1; else -> 2 } // OBC/GEN/OTH -> Gen
                                if (cat == "OBC") notes.add("OBC लाभार्थी Breeding शीट के Gen खाने में रखे गए (प्रोफॉर्मा में OBC खाना नहीं है)।")
                                "${breedingPrefix}_ben_${g}_c$c"
                            }
                            Section.VACCINATION -> {
                                val base = if (female) 28 else 24
                                val c = base + when (cat) { "SC" -> 0; "ST" -> 1; else -> 2 }
                                if (cat == "OBC" || cat == "GEN") notes.add("OBC/सामान्य किसान Vaccination शीट के OTH खाने में रखे गए।")
                                "${vaccRow}_c$c"
                            }
                            else -> {
                                val base = if (female) 19 else 15
                                val c = base + when (cat) { "SC" -> 0; "ST" -> 1; else -> 2 }
                                if (cat == "OBC" || cat == "GEN") notes.add("OBC/सामान्य मालिक Treatment शीट के OTH खाने में रखे गए (प्रोफॉर्मा में OBC खाना नहीं है)।")
                                if (!female && !containsAny(t, "पुरुष", "male")) {
                                    notes.add("मालिक/किसान में महिला नहीं लिखा था, इसलिए Male खाने में रखा — Review में जांचें।")
                                }
                                "${treatRow}_c$c"
                            }
                        }
                        labels.add(Label(cell, idx, idx + w.length, "category"))
                        break
                    }
                }
            }

            // ---- breeding: breed + action (AI / semen used / balance / received...) ----
            val breedWords = listOf(
                listOf("थारपारकर", "tharparkar") to 3,
                listOf("कांक्रेज", "kankrej") to 5,
                listOf("साहीवाल", "sahiwal") to 4,
                listOf("hf cross", "एचएफ क्रॉस") to 7,
                listOf("jersey cross", "जर्सी क्रॉस", "जर्सी", "jersey") to 8,
                listOf("hf 100", "एचएफ 100") to 9,
                listOf("jr 100") to 10,
                listOf("मुर्रा", "murrah") to 12,
                listOf("सुर्ती", "surti") to 13,
                listOf("राठी", "rathi") to 2,
                listOf("गिर", "gir") to 1,
                listOf("अन्य नस्ल", "other breed") to 6
            )
            val breedHits = mutableListOf<Pair<Int, Int>>() // col to index
            for ((words, col) in breedWords) {
                for (w in words) {
                    val idx = findWord(t, w)
                    if (idx >= 0) { breedHits.add(col to idx); break }
                }
            }
            // "गिर सीमन उपयोग 40, बकाया 160" — second clause has no breed name;
            // it belongs to the breed just written above it.
            if (breedHits.isEmpty() && semenMode && lastBreedCol != null &&
                containsAny(t, "बकाया", "शेष", "बचा", "उपयोग", "इस्तेमाल", "प्राप्त", "जारी", "balance", "used", "received")
            ) {
                breedHits.add(lastBreedCol!! to 0)
            }
            if (breedHits.isNotEmpty()) {
                lastBreedCol = breedHits.last().first
                if (section == Section.UNKNOWN) section = Section.BREEDING
                if (!breedingPrefixExplicit) {
                    notes.add("Sex Sorted नहीं लिखा था, इसलिए नस्ल/सीमन Conventional शीट में रखा — Review में एक टैप से Sex Sorted में बदल सकते हैं।")
                }
                val action = semenAction(t, lastSemenAction)
                if (semenMode || action != "ai") lastSemenAction = action
                for ((col, idx) in breedHits) {
                    val cell = when (action) {
                        "opening" -> "${breedingPrefix}_r6_c$col"
                        "receivedOther" -> if (breedingPrefix == "s2") "s2_r8_c$col" else "s3_r7_c$col"
                        "received" -> "${breedingPrefix}_r7_c$col"
                        "issued" -> if (breedingPrefix == "s2") "s2_r10_c$col" else null
                        "used" -> if (breedingPrefix == "s2") "s2_r9_c$col" else "s3_r8_c$col"
                        "pdPositive" -> "${breedingPrefix}_r2_c$col"
                        "pd" -> "${breedingPrefix}_r1_c$col"
                        "calfMale" -> "${breedingPrefix}_r3_c$col"
                        "calfFemale" -> "${breedingPrefix}_r4_c$col"
                        "balance" -> "BALANCE:${breedingPrefix}_c$col"
                        else -> "${breedingPrefix}_r0_c$col"
                    }
                    if (cell != null) labels.add(Label(cell, idx, idx + 3, "breed"))
                }
            }

            // ---- vaccination diseases ----
            val diseaseWords = listOf(
                listOf("brucella", "ब्रुसेला", "bruc") to "bruc",
                listOf("fmd", "एफएमडी", "खुरपका") to "fmd",
                listOf("hs", "एचएस", "गलघोंटू") to "hs",
                listOf("bq", "बीक्यू", "लंगड़ी") to "bq",
                listOf("lsd", "एलएसडी", "लंपी") to "lsd",
                listOf("ppr", "पीपीआर") to "ppr",
                listOf("arv", "एआरवी", "रेबीज", "rabies") to "arv",
                listOf("csf", "सीएसएफ") to "csf",
                listOf("et", "ईटी") to "et",
                listOf("sheep pox", "भेड़ चेचक") to "spox"
            )
            val diseaseHits = mutableListOf<Pair<String, Int>>()
            for ((words, code) in diseaseWords) {
                for (w in words) {
                    val idx = findWord(t, w)
                    if (idx >= 0) { diseaseHits.add(code to idx); break }
                }
            }
            if (diseaseHits.isNotEmpty() && section != Section.BREEDING) {
                if (section == Section.UNKNOWN) section = Section.VACCINATION
                val stockAction = when {
                    containsAny(t, "स्टॉक", "stock") || containsAny(t, "बकाया", "शेष", "बचा", "balance") -> "balance"
                    containsAny(t, "वैक्सीन प्राप्त", "वैक्सीन आया", "vaccine received") -> "received"
                    containsAny(t, "वैक्सीन जारी", "vaccine issued") -> "issued"
                    else -> null
                }
                for ((code, idx) in diseaseHits) {
                    val col = vaccineColumn(code, t)
                    val cell = when (stockAction) {
                        "balance" -> "VBALANCE:c$col"
                        "received" -> "s4_st1_c$col"
                        "issued" -> "s4_st4_c$col"
                        else -> "${vaccRow}_c$col"
                    }
                    labels.add(Label(cell, idx, idx + 2, "disease"))
                }
            }

            // ---- treatment species (not when a breed/disease already claimed the clause) ----
            if (breedHits.isEmpty() && diseaseHits.isEmpty() && section != Section.BREEDING && section != Section.VACCINATION) {
                val speciesWords = listOf(
                    listOf("गाय", "गौवंश", "cattle", "cow") to 0,
                    listOf("भैंस", "भैंसा", "buffalo", "buff") to 1,
                    listOf("भेड़", "sheep") to 2,
                    listOf("बकरी", "बकरा", "goat") to 3,
                    listOf("घोड़ा", "घोड़ी", "equine", "horse") to 4,
                    listOf("ऊँट", "ऊंट", "camel") to 5,
                    listOf("अन्य पशु", "other animal") to 6
                )
                for ((words, col) in speciesWords) {
                    for (w in words) {
                        val idx = findWord(t, w)
                        if (idx >= 0) {
                            labels.add(Label("${treatRow}_c$col", idx, idx + w.length, "species"))
                            if (section == Section.UNKNOWN) section = Section.TREATMENT
                            break
                        }
                    }
                }
            }

            // ---- dosing / dusting / upto-last / castration / Bharat Pashudhan ----
            findWord(t, "डोजिंग").takeIf { it >= 0 }?.let { labels.add(Label("${treatRow}_c8", it, it + 6, "dose")) }
                ?: findWord(t, "dosing").takeIf { it >= 0 }?.let { labels.add(Label("${treatRow}_c8", it, it + 6, "dose")) }
            findWord(t, "डस्टिंग").takeIf { it >= 0 }?.let { labels.add(Label("${treatRow}_c10", it, it + 7, "dust")) }
                ?: findWord(t, "dusting").takeIf { it >= 0 }?.let { labels.add(Label("${treatRow}_c10", it, it + 7, "dust")) }
            if (containsAny(t, "पिछले माह तक", "upto last month", "up to last month") &&
                containsAny(t, "इलाज", "उपचार", "treatment", "कुल")
            ) {
                labels.add(Label("s1_t1_c13", 0, 4, "upto"))
            }
            if (containsAny(t, "बधियाकरण", "castration", "खस्सी")) {
                val cell = if (containsAny(t, "छोटा", "छोटे", "small")) "s3_cas_s_dm" else "s3_cas_l_dm"
                labels.add(Label(cell, 0, 4, "cas"))
            }
            if (containsAny(t, "भारत पशुधन", "bharat pashudhan")) {
                val cell = if (containsAny(t, "अपलोड", "upload")) "${breedingPrefix}_bp2" else "${breedingPrefix}_bp1"
                labels.add(Label(cell, 0, 4, "bp"))
            }
            if (containsAny(t, "लक्ष्य", "target") && section == Section.BREEDING && breedHits.isEmpty()) {
                labels.add(Label("${breedingPrefix}_r0_c0", 0, 4, "target"))
            }

            if (labels.isEmpty()) continue
            // A printed table header row has many labels and column numbers —
            // leave those to the layout-aware OCR parser.
            if (labels.size >= 6 && numbers.size != labels.size) continue

            assignNumbers(labels, numbers) { cell, value ->
                when {
                    cell.startsWith("BALANCE:") -> semenBalance[cell.removePrefix("BALANCE:")] = value
                    cell.startsWith("VBALANCE:") -> vaccineBalance[cell.removePrefix("VBALANCE:")] = value
                    else -> put(cell, value)
                }
            }
        }

        // ---- reconcile stated closing balances (बकाया) ----
        for ((key, balance) in semenBalance) {
            val prefix = key.substringBefore("_")
            val col = key.substringAfter("_c")
            fun cell(row: Int) = "${prefix}_r${row}_c$col"
            val usedRow = if (prefix == "s2") 9 else 8
            val opening = cells[cell(6)]?.let { MprCalculator.parseNumber(it) }
            val received = listOf(7, 8).sumOf { r ->
                if (prefix == "s3" && r == 8) 0.0 else cells[cell(r)]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            }
            val used = cells[cell(usedRow)]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            val issued = if (prefix == "s2") cells[cell(10)]?.let { MprCalculator.parseNumber(it) } ?: 0.0 else 0.0
            if (opening == null) {
                val derived = balance + used + issued - received
                cells[cell(6)] = MprCalculator.formatNum(derived)
                notes.add("बकाया ${MprCalculator.formatNum(balance)} से शुरुआती बैलेंस ${MprCalculator.formatNum(derived)} निकाला गया, ताकि Net Balance बकाया के बराबर आए — Review में जांचें।")
            } else {
                val net = opening + received - used - issued
                if (net != balance) {
                    notes.add("लिखा बकाया ${MprCalculator.formatNum(balance)} है, पर शुरुआती+प्राप्त−उपयोग से Net Balance ${MprCalculator.formatNum(net)} बनता है — Review में जांचें।")
                }
            }
        }
        for ((colKey, balance) in vaccineBalance) {
            val opening = cells["s4_st0_$colKey"]?.let { MprCalculator.parseNumber(it) }
            val received = listOf("s4_st1_$colKey", "s4_st2_$colKey").sumOf {
                cells[it]?.let { v -> MprCalculator.parseNumber(v) } ?: 0.0
            }
            val used = cells["s4_st3_$colKey"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            val issued = cells["s4_st4_$colKey"]?.let { MprCalculator.parseNumber(it) } ?: 0.0
            if (opening == null) {
                val derived = balance + used + issued - received
                cells["s4_st0_$colKey"] = MprCalculator.formatNum(derived)
                notes.add("वैक्सीन बकाया ${MprCalculator.formatNum(balance)} से शुरुआती स्टॉक ${MprCalculator.formatNum(derived)} निकाला गया — Review में जांचें।")
            }
        }

        return RoughParseResult(cells, notes.toList())
    }

    private fun semenAction(t: String, last: String): String = when {
        containsAny(t, "1 अप्रैल", "शुरुआती", "opening", "पहले का बैलेंस") -> "opening"
        containsAny(t, "अन्य संस्था से प्राप्त", "दूसरी संस्था से", "received from other") -> "receivedOther"
        containsAny(t, "प्राप्त", "आया", "आए", "received", "मिला", "मिले") -> "received"
        containsAny(t, "जारी", "issued", "दूसरी संस्था को दिया") -> "issued"
        containsAny(t, "बकाया", "शेष", "बचा", "बचे", "balance", "remaining") -> "balance"
        containsAny(t, "उपयोग", "इस्तेमाल", "used", "खर्च", "लगा", "लगे") -> "used"
        containsAny(t, "pd", "गर्भ जांच", "गर्भजांच") && containsAny(t, "पॉजिटिव", "positive", "+ve", "सकारात्मक") -> "pdPositive"
        containsAny(t, "pd", "गर्भ जांच", "गर्भजांच", "follow up", "फॉलो") -> "pd"
        containsAny(t, "बछड़ा", "बछड़ी", "calf", "बच्चा हुआ") && containsAny(t, "मादा", "female", "बछड़ी") -> "calfFemale"
        containsAny(t, "बछड़ा", "calf", "बच्चा हुआ") -> "calfMale"
        containsAny(t, "सीमन", "semen", "straw", "स्ट्रॉ") &&
            !containsAny(t, "गर्भाधान", "ai", "एआई") -> last
        else -> "ai"
    }

    private fun vaccineColumn(code: String, t: String): Int {
        val buff = containsAny(t, "भैंस", "buffalo", "buff")
        val sheepGoat = containsAny(t, "भेड़", "बकरी", "sheep", "goat")
        val goat = containsAny(t, "बकरी", "goat")
        val pig = containsAny(t, "सूअर", "pig")
        return when (code) {
            "hs" -> if (buff) 3 else 2
            "bq" -> if (buff) 5 else 4
            "fmd" -> when { pig -> 9; sheepGoat -> 8; buff -> 7; else -> 6 }
            "bruc" -> if (buff) 11 else 10
            "lsd" -> 12
            "et" -> if (goat) 14 else 13
            "spox" -> 15
            "ppr" -> if (goat) 17 else 16
            "arv" -> when {
                containsAny(t, "post", "पोस्ट", "काटने के बाद") -> 19
                containsAny(t, "other", "अन्य") -> 20
                else -> 18
            }
            "csf" -> 21
            else -> 22
        }
    }

    /** Each label takes the nearest unused number, preferring one written after it. */
    private fun assignNumbers(labels: List<Label>, numbers: List<Num>, put: (String, Double) -> Unit) {
        val used = BooleanArray(numbers.size)
        // Longest / most specific labels first so "अन्य नस्ल" beats "अन्य".
        val ordered = labels.sortedWith(compareByDescending<Label> { it.end - it.start }.thenBy { it.start })
        val chosen = mutableListOf<Pair<Label, Num>>()
        for (label in ordered) {
            var best = -1
            var bestScore = Int.MAX_VALUE
            for (i in numbers.indices) {
                if (used[i]) continue
                val n = numbers[i]
                val score = when {
                    n.start >= label.end -> (n.start - label.end)          // "गाय 120"
                    n.end <= label.start -> 30 + (label.start - n.end)     // "120 गाय"
                    else -> 10                                             // overlapping
                }
                if (score < bestScore) { bestScore = score; best = i }
            }
            if (best >= 0 && (bestScore <= 60 || labels.size == 1)) {
                used[best] = true
                chosen.add(label to numbers[best])
            }
        }
        chosen.sortedBy { it.first.start }.forEach { (label, num) -> put(label.cellId, num.value) }
    }

    private fun extractNumbers(t: String): List<Num> {
        val out = mutableListOf<Num>()
        val digitRegex = Regex("""\d+(?:\.\d+)?""")
        for (m in digitRegex.findAll(t)) {
            val v = m.value.toDoubleOrNull() ?: continue
            if (m.value.length == 4 && v.toInt() in 1950..2100) continue // year
            val before = if (m.range.first > 0) t[m.range.first - 1] else ' '
            if (before.isLetter()) continue // part of a code like c12 / s1
            out.add(Num(v, m.range.first, m.range.last + 1))
        }
        // Hindi number words, incl. compounds: एक सौ पच्चीस = 125, दो हजार = 2000
        val tokens = Regex("""\S+""").findAll(t).toList()
        var i = 0
        while (i < tokens.size) {
            val w = tokens[i].value.trim('.', ':', '(', ')')
            if (w !in hindiWords) { i++; continue }
            var result = 0
            var current = 0
            var j = i
            while (j < tokens.size) {
                val tw = tokens[j].value.trim('.', ':', '(', ')')
                val v = hindiWords[tw] ?: break
                when {
                    v == 100 -> current = maxOf(current, 1) * 100
                    v >= 1000 -> { result += maxOf(current, 1) * v; current = 0 }
                    else -> current += v
                }
                j++
            }
            val total = result + current
            out.add(Num(total.toDouble(), tokens[i].range.first, tokens[j - 1].range.last + 1))
            i = j
        }
        return out.sortedBy { it.start }
    }

    private fun splitClauses(raw: String): List<String> {
        var t = MprCalculator.normalizeDigits(raw).lowercase()
        t = t.replace(Regex("""(\d),(\d)"""), "$1$2") // 1,200 -> 1200
        t = t.replace("sex-sorted", "sex sorted")
        return t.split(Regex("""[\n;।,]+|\s+और\s+|\s+तथा\s+|\s+and\s+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun containsAny(t: String, vararg words: String): Boolean = words.any { t.contains(it) }

    /** Word-boundary search for short ASCII codes (sc/st/hs/ai...), plain search for Hindi. */
    private fun findWord(t: String, word: String): Int {
        if (word.length <= 3 && word.all { it in 'a'..'z' }) {
            var from = 0
            while (true) {
                val idx = t.indexOf(word, from)
                if (idx < 0) return -1
                val before = if (idx > 0) t[idx - 1] else ' '
                val after = if (idx + word.length < t.length) t[idx + word.length] else ' '
                if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return idx
                from = idx + word.length
            }
        }
        return t.indexOf(word)
    }
}
