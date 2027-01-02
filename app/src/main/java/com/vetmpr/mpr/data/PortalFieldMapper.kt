package com.vetmpr.mpr.data

import com.vetmpr.mpr.model.MprFieldLabels
import com.vetmpr.mpr.model.MprSheet
import org.json.JSONArray
import org.json.JSONObject

data class PortalWebField(
    val selector: String,
    val tag: String,
    val type: String,
    val name: String,
    val id: String,
    val label: String,
    val placeholder: String,
    val options: List<String> = emptyList()
) {
    fun searchableText(): String =
        listOf(label, placeholder, name, id).joinToString(" ").lowercase()
}

data class PortalFillEntry(
    val selector: String,
    val webLabel: String,
    val mprCellId: String,
    val mprLabel: String,
    val value: String,
    val source: String = "Offline Match",
    val enabled: Boolean = true
)

/**
 * Safe form-field parser & Hindi/English fuzzy matcher mapping VetMPR data
 * into arbitrary government/online portal <input>/<select>/<textarea> fields.
 * STRICT SECURITY: Always skips passwords, OTPs, CAPTCHAs, hidden, file & submit controls.
 */
object PortalFieldMapper {

    private val blockedTypes = setOf("password", "hidden", "file", "submit", "button", "reset", "image", "checkbox", "radio")
    private val blockedKeywords = listOf("captcha", "otp", "password", "passwd", "passcode", "pin", "cvv", "csrf", "token", "secret", "login_id", "username", "userid")

    fun isSafeField(field: PortalWebField): Boolean {
        val typeLow = field.type.lowercase()
        if (typeLow in blockedTypes) return false
        val hay = field.searchableText()
        if (blockedKeywords.any { hay.contains(it) }) return false
        if (field.selector.isBlank()) return false
        return true
    }

    /** Parses the JSON array returned by our WebView JS DOM extractor. */
    fun parseExtractedFields(rawJson: String): List<PortalWebField> {
        return try {
            val cleaned = rawJson.trim().let {
                // evaluateJavascript wraps string results in quotes with escaped chars
                if (it.startsWith("\"") && it.endsWith("\"")) {
                    JSONArray(JSONObject("{\"s\":$it}").getString("s"))
                } else {
                    JSONArray(it)
                }
            }
            val out = mutableListOf<PortalWebField>()
            for (i in 0 until cleaned.length()) {
                val o = cleaned.optJSONObject(i) ?: continue
                val opts = mutableListOf<String>()
                val optArr = o.optJSONArray("options")
                if (optArr != null) {
                    for (j in 0 until optArr.length()) {
                        val s = optArr.optString(j, "").trim()
                        if (s.isNotEmpty()) opts.add(s)
                    }
                }
                val f = PortalWebField(
                    selector = o.optString("selector", "").trim(),
                    tag = o.optString("tag", "input").lowercase(),
                    type = o.optString("type", "text").lowercase(),
                    name = o.optString("name", "").trim(),
                    id = o.optString("id", "").trim(),
                    label = o.optString("label", "").trim(),
                    placeholder = o.optString("placeholder", "").trim(),
                    options = opts.take(30)
                )
                if (isSafeField(f)) out.add(f)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private data class HeuristicRule(val keywords: List<String>, val mprId: String, val exclude: List<String> = emptyList())

    private fun rulesFor(targetSheet: MprSheet?): List<HeuristicRule> {
        val common = listOf(
            HeuristicRule(listOf("centre", "center", "institution", "hospital", "sanstha", "केंद्र", "संस्था"), "meta_center"),
            HeuristicRule(listOf("block", "tehsil", "taluka", "ब्लॉक", "तहसील"), "meta_block"),
            HeuristicRule(listOf("district", "distt", "zila", "जिला", "ज़िला"), "meta_district"),
            HeuristicRule(listOf("month", "maah", "माह", "महीना"), "meta_month"),
            HeuristicRule(listOf("date", "dinank", "दिनांक", "तारीख"), "meta_date")
        )
        val s1 = listOf(
            HeuristicRule(listOf("cattle", "cow", "gay", "गाय", "गौवंश"), "s1_t1_c0", listOf("hs", "fmd", "lsd", "bq", "bruc", "vacc")),
            HeuristicRule(listOf("buffalo", "buff", "bhains", "भैंस"), "s1_t1_c1", listOf("hs", "fmd", "bq", "bruc", "vacc")),
            HeuristicRule(listOf("sheep", "bhed", "भेड़"), "s1_t1_c2", listOf("ppr", "et", "pox", "vacc")),
            HeuristicRule(listOf("goat", "bakri", "बकरी"), "s1_t1_c3", listOf("ppr", "et", "vacc")),
            HeuristicRule(listOf("equine", "horse", "ghoda", "घोड़ा"), "s1_t1_c4"),
            HeuristicRule(listOf("camel", "oont", "ऊंट", "ऊँट"), "s1_t1_c5"),
            HeuristicRule(listOf("dosing", "deworm", "कृमिनाशक"), "s1_t1_c8", listOf("upto", "total", "last")),
            HeuristicRule(listOf("dusting", "ectoparasite"), "s1_t1_c10", listOf("upto", "total", "last")),
            HeuristicRule(listOf("male sc", "sc male", "m_sc"), "s1_t1_c15"),
            HeuristicRule(listOf("male st", "st male", "m_st"), "s1_t1_c16"),
            HeuristicRule(listOf("male obc", "male gen", "male oth", "m_oth", "m_obc"), "s1_t1_c17"),
            HeuristicRule(listOf("female sc", "sc female", "f_sc"), "s1_t1_c19"),
            HeuristicRule(listOf("female st", "st female", "f_st"), "s1_t1_c20"),
            HeuristicRule(listOf("female obc", "female gen", "female oth", "f_oth", "f_obc"), "s1_t1_c21"),
            HeuristicRule(listOf("treatment total", "treated total", "total treated"), "s1_t1_c12")
        )
        val s2 = listOf(
            HeuristicRule(listOf("gir"), "s2_r0_c1"),
            HeuristicRule(listOf("rathi"), "s2_r0_c2"),
            HeuristicRule(listOf("tharparkar", "thar-parkar"), "s2_r0_c3"),
            HeuristicRule(listOf("sahiwal"), "s2_r0_c4"),
            HeuristicRule(listOf("kankrej"), "s2_r0_c5"),
            HeuristicRule(listOf("hf cross", "hfc"), "s2_r0_c7"),
            HeuristicRule(listOf("jersey cross", "jersy cross"), "s2_r0_c8"),
            HeuristicRule(listOf("hf 100", "hf100", "hf imp"), "s2_r0_c9"),
            HeuristicRule(listOf("murrah"), "s2_r0_c12"),
            HeuristicRule(listOf("surti"), "s2_r0_c13"),
            HeuristicRule(listOf("pd total", "pd follow"), "s2_r1_c15"),
            HeuristicRule(listOf("pd positive", "pd +ve", "pregnant"), "s2_r2_c15"),
            HeuristicRule(listOf("bharat pashudhan", "bp upload", "online ai"), "s2_bp2"),
            HeuristicRule(listOf("sex sorted ai", "ss ai", "total ai"), "s2_r0_c15"),
            HeuristicRule(listOf("jdah", "sex sorted fee"), "s2_f2_dm"),
            HeuristicRule(listOf("pariseva"), "s2_f4_dm")
        )
        val s3 = listOf(
            HeuristicRule(listOf("conv gir", "gir"), "s3_r0_c1"),
            HeuristicRule(listOf("conv rathi", "rathi"), "s3_r0_c2"),
            HeuristicRule(listOf("conv murrah", "murrah"), "s3_r0_c12"),
            HeuristicRule(listOf("castration small", "small castr"), "s3_cas_s_dm"),
            HeuristicRule(listOf("castration large", "large castr"), "s3_cas_l_dm"),
            HeuristicRule(listOf("conventional ai", "total ai"), "s3_r0_c15")
        )
        val s4 = listOf(
            HeuristicRule(listOf("hs cattle", "hs cow", "hs_cattle"), "s4_r1_c2"),
            HeuristicRule(listOf("hs buff", "hs_buff"), "s4_r1_c3"),
            HeuristicRule(listOf("bq cattle", "bq cow"), "s4_r1_c4"),
            HeuristicRule(listOf("bq buff"), "s4_r1_c5"),
            HeuristicRule(listOf("fmd cattle", "fmd cow"), "s4_r1_c6"),
            HeuristicRule(listOf("fmd buff"), "s4_r1_c7"),
            HeuristicRule(listOf("lsd", "lumpy"), "s4_r1_c12"),
            HeuristicRule(listOf("et sheep"), "s4_r1_c13"),
            HeuristicRule(listOf("et goat"), "s4_r1_c14"),
            HeuristicRule(listOf("ppr sheep"), "s4_r1_c16"),
            HeuristicRule(listOf("ppr goat"), "s4_r1_c17"),
            HeuristicRule(listOf("arv pre", "rabies pre"), "s4_r1_c18"),
            HeuristicRule(listOf("arv post", "rabies post"), "s4_r1_c19"),
            HeuristicRule(listOf("total vacc", "vaccination total", "टीकाकरण कुल"), "s4_tot_dm_c23")
        )
        val s5 = listOf(
            HeuristicRule(listOf("kramank", "क्रमांक", "order no"), "s5_kramank"),
            HeuristicRule(listOf("conv fee", "conventional ai fee", "50/straw"), "s5_fee_conv_ai"),
            HeuristicRule(listOf("conv doorstep", "conv pariseva"), "s5_fee_conv_ds"),
            HeuristicRule(listOf("ss fee", "sex sorted ai fee", "70/straw"), "s5_fee_ss_ai"),
            HeuristicRule(listOf("ss doorstep", "sex sorted doorstep"), "s5_fee_ss_ds"),
            HeuristicRule(listOf("total fee", "total rs", "कुल शुल्क"), "s5_fee_total")
        )
        val s6 = listOf(
            HeuristicRule(listOf("cl quota", "casual leave limit"), "s6_cl_quota"),
            HeuristicRule(listOf("staff name", "कार्मिक का नाम", "employee name"), "s6_r1_name"),
            HeuristicRule(listOf("post", "designation", "पद"), "s6_r1_post"),
            HeuristicRule(listOf("cl during month", "cl माह में"), "s6_r1_cl_m"),
            HeuristicRule(listOf("cl balance", "cl शेष"), "s6_r1_cl_bal")
        )
        return when (targetSheet) {
            MprSheet.TREATMENT -> common + s1
            MprSheet.SEX_SORTED -> common + s2
            MprSheet.CONVENTIONAL -> common + s3
            MprSheet.VACCINATION -> common + s4
            MprSheet.AMOUNT_DEPOSIT -> common + s5
            MprSheet.ATTENDANCE -> common + s6
            null -> common + s1 + s4 + s2 + s3 + s5 + s6
        }
    }

    /** Offline deterministic mapper matching MPR values to extracted webpage fields. */
    fun matchOffline(
        fields: List<PortalWebField>,
        computedCells: Map<String, String>,
        targetSheet: MprSheet? = null
    ): List<PortalFillEntry> {
        val rules = rulesFor(targetSheet)
        val out = mutableListOf<PortalFillEntry>()
        val usedSelectors = mutableSetOf<String>()

        for (field in fields) {
            if (!isSafeField(field) || field.selector in usedSelectors) continue
            val hay = field.searchableText()
            if (hay.isBlank()) continue
            var bestRule: HeuristicRule? = null
            var bestLen = 0
            for (r in rules) {
                val valStr = computedCells[r.mprId].orEmpty()
                if (valStr.isBlank()) continue
                if (r.exclude.any { hay.contains(it) }) continue
                val matchedKw = r.keywords.firstOrNull { hay.contains(it) } ?: continue
                if (matchedKw.length > bestLen) {
                    bestLen = matchedKw.length
                    bestRule = r
                }
            }
            if (bestRule != null) {
                val rawVal = computedCells[bestRule.mprId].orEmpty()
                val valueToFill = pickBestSelectOption(field, rawVal)
                out.add(
                    PortalFillEntry(
                        selector = field.selector,
                        webLabel = field.label.ifBlank { field.placeholder.ifBlank { field.name.ifBlank { field.id } } },
                        mprCellId = bestRule.mprId,
                        mprLabel = MprFieldLabels.labelFor(bestRule.mprId),
                        value = valueToFill,
                        source = "Offline Match"
                    )
                )
                usedSelectors.add(field.selector)
            }
        }
        return out
    }

    private fun pickBestSelectOption(field: PortalWebField, rawValue: String): String {
        if (field.tag != "select" || field.options.isEmpty()) return rawValue
        val exact = field.options.firstOrNull { it.equals(rawValue, ignoreCase = true) }
        if (exact != null) return exact
        return field.options.firstOrNull {
            it.contains(rawValue, ignoreCase = true) || rawValue.contains(it, ignoreCase = true)
        } ?: rawValue
    }

    /** Generates safe JavaScript that extracts visible form inputs, skipping passwords/CAPTCHAs/hidden fields. */
    val EXTRACT_FIELDS_JS: String = """
        (function() {
          function cssSel(el) {
            if (el.id) return '#' + CSS.escape(el.id);
            if (el.name) return el.tagName.toLowerCase() + '[name="' + el.name.replace(/"/g, '\\"') + '"]';
            var all = Array.from(document.querySelectorAll('input,select,textarea'));
            var idx = all.indexOf(el);
            return el.tagName.toLowerCase() + ':nth-of-type(' + (idx + 1) + ')';
          }
          function findLabel(el) {
            if (el.id) {
              var lbl = document.querySelector('label[for="' + CSS.escape(el.id) + '"]');
              if (lbl && lbl.innerText) return lbl.innerText.trim().slice(0, 80);
            }
            var parentLabel = el.closest('label');
            if (parentLabel && parentLabel.innerText) return parentLabel.innerText.trim().slice(0, 80);
            var tr = el.closest('tr');
            if (tr && tr.cells && tr.cells.length > 1) {
              return (tr.cells[0].innerText || '').trim().slice(0, 80);
            }
            var prev = el.previousElementSibling;
            if (prev && prev.innerText) return prev.innerText.trim().slice(0, 80);
            return (el.getAttribute('aria-label') || '').trim().slice(0, 80);
          }
          var blocked = ['password','hidden','file','submit','button','reset','image','checkbox','radio'];
          var nodes = document.querySelectorAll('input,select,textarea');
          var out = [];
          for (var i = 0; i < nodes.length && out.length < 120; i++) {
            var el = nodes[i];
            if (el.disabled || el.readOnly) continue;
            var rect = el.getBoundingClientRect();
            if (rect.width === 0 || rect.height === 0) continue;
            var t = (el.type || 'text').toLowerCase();
            if (blocked.indexOf(t) >= 0) continue;
            var opts = [];
            if (el.tagName.toLowerCase() === 'select') {
              for (var j = 0; j < el.options.length && j < 25; j++) {
                var txt = (el.options[j].text || el.options[j].value || '').trim();
                if (txt) opts.push(txt.slice(0, 40));
              }
            }
            out.push({
              selector: cssSel(el),
              tag: el.tagName.toLowerCase(),
              type: t,
              name: (el.name || '').slice(0, 60),
              id: (el.id || '').slice(0, 60),
              label: findLabel(el),
              placeholder: (el.placeholder || '').slice(0, 60),
              options: opts
            });
          }
          return JSON.stringify(out);
        })();
    """.trimIndent()

    /** Generates safe JSON-escaped JS to inject approved values and highlight filled inputs in green. */
    fun buildInjectJs(entries: List<PortalFillEntry>): String {
        val arr = JSONArray()
        entries.filter { it.enabled && it.selector.isNotBlank() && it.value.isNotBlank() }.forEach { e ->
            arr.put(JSONObject().put("selector", e.selector).put("value", e.value))
        }
        val payloadLiteral = JSONObject.quote(arr.toString())
        return """
            (function() {
              var items = JSON.parse($payloadLiteral);
              var filled = 0;
              for (var i = 0; i < items.length; i++) {
                var el = null;
                try { el = document.querySelector(items[i].selector); } catch (err) { continue; }
                if (!el) continue;
                var val = String(items[i].value);
                if (el.tagName.toLowerCase() === 'select') {
                  var matched = false;
                  for (var j = 0; j < el.options.length; j++) {
                    var o = el.options[j];
                    if (o.value.toLowerCase() === val.toLowerCase() || o.text.trim().toLowerCase() === val.toLowerCase()) {
                      el.selectedIndex = j;
                      matched = true;
                      break;
                    }
                  }
                  if (!matched) {
                    for (var k = 0; k < el.options.length; k++) {
                      if (el.options[k].text.toLowerCase().indexOf(val.toLowerCase()) >= 0) {
                        el.selectedIndex = k;
                        matched = true;
                        break;
                      }
                    }
                  }
                  if (!matched) continue;
                } else {
                  var proto = el.tagName.toLowerCase() === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                  var setter = Object.getOwnPropertyDescriptor(proto, 'value');
                  if (setter && setter.set) setter.set.call(el, val);
                  else el.value = val;
                }
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
                el.dispatchEvent(new Event('blur', { bubbles: true }));
                el.style.outline = '2px solid #16a34a';
                el.style.backgroundColor = 'rgba(22, 163, 74, 0.08)';
                filled++;
              }
              return filled;
            })();
        """.trimIndent()
    }

    /** Plain-text clipboard fallback for portals that disallow mobile WebView login/autofill. */
    fun buildCopySummary(computedCells: Map<String, String>): String {
        val sb = StringBuilder()
        sb.append("Vet MPR Data Summary\n")
        listOf(
            "meta_center" to "Centre",
            "meta_block" to "Block",
            "meta_district" to "District",
            "meta_month" to "Month",
            "meta_date" to "Date"
        ).forEach { (k, label) ->
            computedCells[k]?.takeIf { it.isNotBlank() }?.let { sb.append("$label: $it\n") }
        }
        MprSheet.entries.forEach { sh ->
            val rows = computedCells.entries.filter {
                MprFieldLabels.sheetFor(it.key) == sh && it.value.isNotBlank()
            }.sortedBy { it.key }
            if (rows.isNotEmpty()) {
                sb.append("\n--- ${sh.shortTitle} ---\n")
                rows.forEach { (id, v) ->
                    sb.append("${MprFieldLabels.labelFor(id)}: $v\n")
                }
            }
        }
        return sb.toString().trim()
    }
}
