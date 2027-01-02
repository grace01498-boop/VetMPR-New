package com.vetmpr.mpr.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.domain.MprMonthRecord
import com.vetmpr.mpr.domain.MprYearly
import com.vetmpr.mpr.model.MprSchemaSpec
import com.vetmpr.mpr.model.MprSheet
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Printable & Downloadable A4-landscape (842×595) PDF generator for all 4
 * official Rajasthan Animal Husbandry MPR (2025-26) proformas.
 * - Prints Centre Name, Block/Tehsil, District, Month & Date on EVERY page.
 * - Adds Officer In-charge Signature & Seal line at bottom of every proforma.
 * - Supports: (1) Native Android PrintManager, (2) Direct save to Downloads folder, (3) Share.
 */
object MprPdfExporter {

    private const val PAGE_W = 842
    private const val PAGE_H = 595
    private const val MARGIN_X = 20f
    private const val TABLE_W = 802f

    private val borderPaint = Paint().apply {
        color = Color.rgb(60, 75, 100)
        style = Paint.Style.STROKE
        strokeWidth = 0.6f
    }
    private val headerBgPaint = Paint().apply {
        color = Color.rgb(217, 229, 255)
        style = Paint.Style.FILL
    }
    private val totalBgPaint = Paint().apply {
        color = Color.rgb(241, 245, 249)
        style = Paint.Style.FILL
    }
    private val sectionBgPaint = Paint().apply {
        color = Color.rgb(27, 59, 111)
        style = Paint.Style.FILL
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(10, 29, 64)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 11.2f
    }
    private val centrePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(27, 59, 111)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 8.4f
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(51, 65, 85)
        textSize = 7.8f
    }
    private val secTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 7.8f
    }
    private val hdrTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(10, 29, 64)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 5.5f
        textAlign = Paint.Align.CENTER
    }
    private val cellTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 23, 42)
        textSize = 6.1f
        textAlign = Paint.Align.CENTER
    }
    private val cellBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(27, 59, 111)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 6.1f
        textAlign = Paint.Align.CENTER
    }
    private val rowLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 23, 42)
        textSize = 5.9f
        textAlign = Paint.Align.LEFT
    }
    private val rowLabelBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(10, 29, 64)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 5.9f
        textAlign = Paint.Align.LEFT
    }
    private val signPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(30, 41, 59)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 7.5f
    }
    private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(100, 116, 139)
        textSize = 6.3f
    }

    fun buildFileName(cells: Map<String, String>, sheet: MprSheet? = null): String {
        val rawCentre = cells["meta_center"].orEmpty().ifBlank { "VetMPR" }
            .replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(24).ifBlank { "VetMPR" }
        val month = cells["meta_month"].orEmpty().ifBlank { cells["s1_month"].orEmpty() }
            .replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').take(12)
        val suffix = sheet?.name ?: "All_6_Proformas"
        return buildString {
            append("VetMPR_").append(rawCentre)
            if (month.isNotBlank()) append("_").append(month)
            append("_").append(suffix).append(".pdf")
        }
    }

    fun exportAll(context: Context, cells: Map<String, String>): File {
        val computed = MprCalculator.recalculate(cells)
        val doc = PdfDocument()
        var pageNum = 1
        MprSheet.entries.forEach { sheet ->
            pageNum = renderSheet(doc, sheet, computed, pageNum)
        }
        val f = File(context.cacheDir, buildFileName(cells, null))
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun exportOne(context: Context, sheet: MprSheet, cells: Map<String, String>): File {
        val computed = MprCalculator.recalculate(cells)
        val doc = PdfDocument()
        renderSheet(doc, sheet, computed, 1)
        val f = File(context.cacheDir, buildFileName(cells, sheet))
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    /** Yearly cumulative April–March PDF combining all archived months from MprArchiveStore. */
    fun exportYearly(context: Context, records: List<MprMonthRecord>): File {
        val sorted = records.sortedBy { it.fyOrder }
        val fy = sorted.firstOrNull()?.financialYear ?: "2025-26"
        val cumulative = MprYearly.cumulativeCells(sorted)
        val computed = MprCalculator.recalculate(cumulative)
        val doc = PdfDocument()
        var pageNum = renderYearlySummary(doc, sorted, computed, 1)
        MprSheet.entries.forEach { sheet ->
            pageNum = renderSheet(doc, sheet, computed, pageNum)
        }
        val f = File(context.cacheDir, "VetMPR_YearlyCumulative_$fy.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }

    fun saveYearlyToDownloads(context: Context, records: List<MprMonthRecord>): String {
        val tempFile = exportYearly(context, records)
        val displayName = tempFile.name
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads folder में file save नहीं हो पाई।")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("File stream नहीं खुल पाया।")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, displayName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
        }
        return displayName
    }

    private fun renderYearlySummary(
        doc: PdfDocument,
        records: List<MprMonthRecord>,
        yearlyComputed: Map<String, String>,
        startPage: Int
    ): Int {
        val fy = records.firstOrNull()?.financialYear ?: "2025-26"
        val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, startPage).create())
        val c = page.canvas
        c.drawText("Vet MPR — Yearly Cumulative Report $fy (April–March)", MARGIN_X, 24f, titlePaint)
        c.drawText(
            "Months in archive: ${records.size}  |  ${records.joinToString(", ") { it.month }}",
            MARGIN_X, 37f, metaPaint
        )
        c.drawText("Vet MPR ($fy) • Page $startPage • Yearly cumulative — during-month figures summed", MARGIN_X, PAGE_H - 12f, footerPaint)
        var y = 48f
        y = drawSectionBar(c, y, "Month-wise Summary (from in-app archive)")
        val widths = listOf(162f) + List(5) { (TABLE_W - 162f) / 5f }
        y = drawRow(
            c, y, 20f, widths,
            listOf("Month", "Treated (M)", "Sex Sorted AI", "Conventional AI", "Vaccination", "AI Fees Rs."),
            isHeader = true
        )
        for (record in records) {
            val kpi = MprCalculator.computeKpiSummary(MprCalculator.recalculate(record.cells))
            y = drawRow(
                c, y, 16f, widths,
                listOf(
                    record.month, kpi.treatedTotalMonth, kpi.sexSortedAiMonth,
                    kpi.conventionalAiMonth, kpi.vaccinationsMonth, kpi.totalFeesDepositedRs
                )
            )
        }
        val ykpi = MprCalculator.computeKpiSummary(yearlyComputed)
        y = drawRow(
            c, y, 17f, widths,
            listOf(
                "YEAR TOTAL $fy", ykpi.treatedTotalMonth, ykpi.sexSortedAiMonth,
                ykpi.conventionalAiMonth, ykpi.vaccinationsMonth, ykpi.totalFeesDepositedRs
            ),
            isTotal = true
        )
        y += 10f
        y = drawSectionBar(c, y, "Note")
        val notes = listOf(
            "Next pages: the 6 official proformas with yearly cumulative (April–March) figures.",
            "During-month figures of every archived month are summed. Targets, upto-last-month",
            "columns and opening stock are not summed; closing stock balance is from the latest month."
        )
        for (line in notes) {
            c.drawText(line, MARGIN_X + 6f, y + 12f, metaPaint)
            y += 14f
        }
        doc.finishPage(page)
        return startPage + 1
    }

    /** Saves the generated PDF directly into the phone's Downloads folder and returns the saved file name. */
    fun saveToDownloads(context: Context, cells: Map<String, String>, sheet: MprSheet? = null): String {
        val tempFile = if (sheet == null) exportAll(context, cells) else exportOne(context, sheet, cells)
        val displayName = buildFileName(cells, sheet)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads folder में file save नहीं हो पाई।")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("File stream नहीं खुल पाया।")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, displayName)
            FileInputStream(tempFile).use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
        }
        return displayName
    }

    /** Opens native Android Print dialog (Wi-Fi/USB/Bluetooth printer or Save as PDF). */
    fun printPdf(context: Context, cells: Map<String, String>, sheet: MprSheet? = null) {
        val file = if (sheet == null) exportAll(context, cells) else exportOne(context, sheet, cells)
        val jobName = buildFileName(cells, sheet).removeSuffix(".pdf")
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: throw IllegalStateException("इस डिवाइस पर Print सेवा उपलब्ध नहीं है।")
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape())
            .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
            .build()
        printManager.print(jobName, PdfFilePrintAdapter(file, jobName), attrs)
    }

    private class PdfFilePrintAdapter(
        private val file: File,
        private val docName: String
    ) : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback?,
            extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback?.onLayoutCancelled()
                return
            }
            val info = PrintDocumentInfo.Builder("$docName.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                .build()
            callback?.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>?,
            destination: ParcelFileDescriptor?,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback?
        ) {
            if (destination == null) {
                callback?.onWriteFailed("Print destination unavailable")
                return
            }
            try {
                FileInputStream(file).use { input ->
                    FileOutputStream(destination.fileDescriptor).use { output ->
                        input.copyTo(output)
                    }
                }
                callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback?.onWriteFailed(e.message ?: "Print write error")
            }
        }
    }

    private fun renderSheet(
        doc: PdfDocument,
        sheet: MprSheet,
        computed: Map<String, String>,
        startPage: Int
    ): Int = when (sheet) {
        MprSheet.TREATMENT -> renderTreatment(doc, computed, startPage)
        MprSheet.SEX_SORTED -> renderBreeding(doc, true, computed, startPage)
        MprSheet.CONVENTIONAL -> renderBreeding(doc, false, computed, startPage)
        MprSheet.VACCINATION -> renderVaccination(doc, computed, startPage)
        MprSheet.AMOUNT_DEPOSIT -> renderAmountDeposit(doc, computed, startPage)
        MprSheet.ATTENDANCE -> renderAttendance(doc, computed, startPage)
    }

    private fun beginPage(
        doc: PdfDocument,
        pageNum: Int,
        sheet: MprSheet,
        m: Map<String, String>,
        extraMeta: String,
        subNote: String = ""
    ): Pair<PdfDocument.Page, Float> {
        val page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
        val c = page.canvas
        c.drawText(sheet.officialTitle, MARGIN_X, 20f, titlePaint)

        // Official Centre / Institution banner line on EVERY printed page
        val centre = m["meta_center"].orEmpty().ifBlank { m["s1_t1_lbl"].orEmpty() }.ifBlank { "____________________" }
        val block = m["meta_block"].orEmpty().ifBlank { "___________" }
        val dist = m["meta_district"].orEmpty().ifBlank { m["s4_dist"].orEmpty() }.ifBlank { "___________" }
        val centreLine = "Centre / Institution: $centre    |    Block/Tehsil: $block    |    District: $dist"
        c.drawText(centreLine, MARGIN_X, 32f, centrePaint)

        val meta = if (subNote.isBlank()) extraMeta else "$extraMeta    |    $subNote"
        c.drawText(meta, MARGIN_X, 43f, metaPaint)

        // Official Signature & Seal Footer
        val sigY = PAGE_H - 24f
        c.drawLine(MARGIN_X, sigY - 12f, MARGIN_X + TABLE_W, sigY - 12f, borderPaint)
        val dateStr = m["meta_date"].orEmpty().ifBlank { m["s1_date"].orEmpty() }.ifBlank { "____/____/______" }
        c.drawText("Date: $dateStr", MARGIN_X, sigY, signPaint)
        c.drawText("Seal of Centre / मुहर", MARGIN_X + 330f, sigY, signPaint)
        c.drawText("Signature of Officer In-charge / प्रभारी के हस्ताक्षर", MARGIN_X + 575f, sigY, signPaint)
        c.drawText("Vet MPR (2025-26) • Page $pageNum • Official Proforma Print • Auto-calculated totals", MARGIN_X, PAGE_H - 9f, footerPaint)
        return page to 52f
    }

    private fun drawSectionBar(c: Canvas, y: Float, text: String): Float {
        c.drawRect(MARGIN_X, y, MARGIN_X + TABLE_W, y + 13.5f, sectionBgPaint)
        c.drawText(text, MARGIN_X + 6f, y + 9.5f, secTitlePaint)
        return y + 13.5f
    }

    private fun drawRow(
        c: Canvas,
        y: Float,
        h: Float,
        widths: List<Float>,
        values: List<String>,
        isHeader: Boolean = false,
        isTotal: Boolean = false
    ): Float {
        var x = MARGIN_X
        for (i in widths.indices) {
            val w = widths[i]
            val v = values.getOrElse(i) { "" }
            when {
                isHeader -> c.drawRect(x, y, x + w, y + h, headerBgPaint)
                isTotal -> c.drawRect(x, y, x + w, y + h, totalBgPaint)
            }
            c.drawRect(x, y, x + w, y + h, borderPaint)
            val clipped = clipText(v, if (i == 0 && !isHeader) (w / 3.4f).toInt().coerceAtLeast(4) else (w / 3.2f).toInt().coerceAtLeast(3))
            if (isHeader) {
                drawCenteredWrapped(c, clipped, x + w / 2f, y, h, hdrTextPaint)
            } else if (i == 0) {
                val p = if (isTotal) rowLabelBoldPaint else rowLabelPaint
                c.drawText(clipped, x + 3f, y + h / 2f + 2.1f, p)
            } else {
                val p = if (isTotal) cellBoldPaint else cellTextPaint
                c.drawText(clipped, x + w / 2f, y + h / 2f + 2.1f, p)
            }
            x += w
        }
        return y + h
    }

    private fun drawCenteredWrapped(c: Canvas, text: String, cx: Float, y: Float, h: Float, p: Paint) {
        val parts = text.split("\n").take(2)
        if (parts.size == 1) {
            c.drawText(parts[0], cx, y + h / 2f + 2f, p)
        } else {
            c.drawText(parts[0], cx, y + h / 2f - 1.5f, p)
            c.drawText(parts[1], cx, y + h / 2f + 5.2f, p)
        }
    }

    private fun clipText(s: String, maxChars: Int): String {
        val t = s.trim()
        return if (t.length <= maxChars || t.contains("\n")) t else t.take(maxChars - 1) + "…"
    }

    private fun renderTreatment(doc: PdfDocument, m: Map<String, String>, startPage: Int): Int {
        val month = m["s1_month"].orEmpty().ifBlank { m["meta_month"].orEmpty() }.ifBlank { "—" }
        val date = m["s1_date"].orEmpty().ifBlank { m["meta_date"].orEmpty() }.ifBlank { "—" }
        val (page, startY) = beginPage(doc, startPage, MprSheet.TREATMENT, m, "Month: $month    |    DN/Date: $date")
        val c = page.canvas
        var y = startY

        val labelW = 92f
        val colW = (TABLE_W - labelW) / 24f
        val widths = listOf(labelW) + List(24) { colW }
        val treatHdr = listOf(
            "Particulars", "Cattle", "Buff", "Sheep", "Goat", "Equine", "Camel", "Other",
            "Tot A1", "Dose\nDM", "Dose\nUM", "Dust\nDM", "Dust\nUM",
            "Tot M", "Upto\nLM", "Tot\nUM",
            "M\nSC", "M\nST", "M\nOTH", "M\nTot",
            "F\nSC", "F\nST", "F\nOTH", "F\nTot", "Grand\nTot"
        )
        y = drawSectionBar(c, y, "1. Animals Treated in Veterinary Institutions")
        y = drawRow(c, y, 21f, widths, treatHdr, isHeader = true)
        val instLabel = m["s1_t1_lbl"].orEmpty().ifBlank { m["meta_center"].orEmpty() }.ifBlank { "1. Vet Institution" }
        y = drawRow(c, y, 16f, widths, listOf(instLabel) + (0 until 24).map { m["s1_t1_c$it"].orEmpty() })

        y += 8f
        y = drawSectionBar(c, y, "2. Treatment in All Camps")
        val campWidths = listOf(80f, 26f, 24f, 24f) + List(24) { (TABLE_W - 154f) / 24f }
        val campHdr = listOf("Camp Category", "Tgt", "DM", "UM") + treatHdr.drop(1)
        y = drawRow(c, y, 21f, campWidths, campHdr, isHeader = true)
        MprSchemaSpec.s1CampRows.forEach { (prefix, label) ->
            val vals = listOf(
                label,
                m["${prefix}_tgt"].orEmpty(),
                m["${prefix}_cdm"].orEmpty(),
                m["${prefix}_cum"].orEmpty()
            ) + (0 until 24).map { m["${prefix}_c$it"].orEmpty() }
            y = drawRow(c, y, 15f, campWidths, vals)
        }
        val campTot = listOf(
            "TOTAL",
            m["s1_t2_tot_tgt"].orEmpty(),
            m["s1_t2_tot_cdm"].orEmpty(),
            m["s1_t2_tot_cum"].orEmpty()
        ) + (0 until 24).map { m["s1_t2_tot_c$it"].orEmpty() }
        y = drawRow(c, y, 15f, campWidths, campTot, isTotal = true)

        y += 8f
        y = drawSectionBar(c, y, "3. Animals Treated in Suspected Outbreaks")
        val obWidths = listOf(78f, 34f, 34f) + List(19) { (TABLE_W - 146f) / 19f }
        val obHdr = listOf(
            "Type of Outbreak", "Mort.", "Morb.",
            "Cattle", "Buff", "Sheep", "Goat", "Equine", "Camel", "Other",
            "Total", "Upto LM", "Upto M",
            "M SC", "M ST", "M OTH", "M Tot",
            "F SC", "F ST", "F OTH", "F Tot", "Grand"
        )
        y = drawRow(c, y, 20f, obWidths, obHdr, isHeader = true)
        for (r in 1..4) {
            val p = "s1_t3_r$r"
            val vals = listOf(
                m["${p}_type"].orEmpty().ifBlank { "Outbreak $r" },
                m["${p}_mort"].orEmpty(),
                m["${p}_morb"].orEmpty()
            ) + (0 until 19).map { m["${p}_c$it"].orEmpty() }
            y = drawRow(c, y, 15f, obWidths, vals)
        }
        val obTot = listOf(
            "TOTAL",
            m["s1_t3_tot_mort"].orEmpty(),
            m["s1_t3_tot_morb"].orEmpty()
        ) + (0 until 19).map { m["s1_t3_tot_c$it"].orEmpty() }
        y = drawRow(c, y, 15f, obWidths, obTot, isTotal = true)

        y += 8f
        y = drawSectionBar(c, y, "4. Cattle Heads & Registration Fees")
        val feeWidths = listOf(162f) + List(8) { (TABLE_W - 162f) / 8f }
        val feeHdr = listOf(
            "Period", "Inst. Chg", "Inst. Not Chg", "Camps Chg", "Camps Not Chg",
            "Vacc. Chg", "Vacc. Not Chg", "Total Chg", "Total Not Chg"
        )
        y = drawRow(c, y, 19f, feeWidths, feeHdr, isHeader = true)
        MprSchemaSpec.s1FeeRows.forEachIndexed { idx, (prefix, label) ->
            val vals = listOf(label) + (1..8).map { m["${prefix}_c$it"].orEmpty() }
            y = drawRow(c, y, 15f, feeWidths, vals, isTotal = idx == 2)
        }

        doc.finishPage(page)
        return startPage + 1
    }

    private fun renderBreeding(doc: PdfDocument, isSexSorted: Boolean, m: Map<String, String>, startPage: Int): Int {
        val p = if (isSexSorted) "s2" else "s3"
        val sheet = if (isSexSorted) MprSheet.SEX_SORTED else MprSheet.CONVENTIONAL
        val month = m["${p}_month"].orEmpty().ifBlank { m["meta_month"].orEmpty() }.ifBlank { "—" }
        val (page, startY) = beginPage(doc, startPage, sheet, m, "Month: $month")
        val c = page.canvas
        var y = startY

        y = drawSectionBar(c, y, "1–4. AI Progress, PD Follow up, Calf Born & Frozen Semen Status")
        val bWidths = listOf(128f, 34f) + List(17) { (TABLE_W - 162f) / 17f }
        val bHdr = listOf("Particulars", "Tgt") + MprSchemaSpec.breedingColHeaders.map { it.second.replace(" ", "\n") }
        y = drawRow(c, y, 21f, bWidths, bHdr, isHeader = true)

        val rowDefs = if (isSexSorted) MprSchemaSpec.s2RowDefs else MprSchemaSpec.s3RowDefs
        val autoRows = if (isSexSorted) setOf(5, 11) else setOf(5, 9)
        rowDefs.forEach { (rIdx, grp, sub) ->
            val lbl = if (rIdx == 0) grp else "$grp · $sub"
            val tgt = if (rIdx == 0) m["${p}_r0_c0"].orEmpty() else ""
            val vals = listOf(lbl, tgt) + (1..17).map { m["${p}_r${rIdx}_c$it"].orEmpty() }
            y = drawRow(c, y, 15f, bWidths, vals, isTotal = rIdx in autoRows)
        }

        y += 7f
        y = drawSectionBar(c, y, if (isSexSorted) "5. AI Fee Details (@Rs 70 & Pariseva @Rs 10)" else "5. AI Fee Details (@Rs 50 & Pariseva @Rs 10)")
        val fWidths = listOf(302f, 250f, 250f)
        y = drawRow(c, y, 15.5f, fWidths, listOf("AI Fee Head", "During Month", "Upto Month"), isHeader = true)
        y = drawRow(c, y, 14.5f, fWidths, listOf("Dept. AI Fee — No. of AI", m["${p}_f1_dm"].orEmpty(), m["${p}_f1_um"].orEmpty()))
        y = drawRow(c, y, 14.5f, fWidths, listOf("Amount Deposited (Auto ₹)", m["${p}_f2_dm"].orEmpty(), m["${p}_f2_um"].orEmpty()), isTotal = true)
        y = drawRow(c, y, 14.5f, fWidths, listOf("Doorstep AI (Pariseva) — No. of AI", m["${p}_f3_dm"].orEmpty(), m["${p}_f3_um"].orEmpty()))
        y = drawRow(c, y, 14.5f, fWidths, listOf("Doorstep Amount (Auto ₹)", m["${p}_f4_dm"].orEmpty(), m["${p}_f4_um"].orEmpty()), isTotal = true)

        y += 7f
        y = drawSectionBar(c, y, if (isSexSorted) "7. No. of AI Beneficiaries" else "6. No. of AI Beneficiaries")
        val benWidths = listOf(102f) + List(8) { (TABLE_W - 102f) / 8f }
        y = drawRow(c, y, 15f, benWidths, listOf("Gender", "DM ST", "DM SC", "DM Gen", "DM Tot", "UM ST", "UM SC", "UM Gen", "UM Tot"), isHeader = true)
        listOf("Male", "Female", "Total").forEachIndexed { gIdx, gLabel ->
            y = drawRow(c, y, 14f, benWidths, listOf(gLabel) + (0..7).map { m["${p}_ben_${gIdx}_c$it"].orEmpty() }, isTotal = gIdx == 2)
        }

        y += 7f
        y = drawSectionBar(c, y, if (isSexSorted) "6. Entry on Bharat Pashudhan" else "8. Entry on Bharat Pashudhan")
        val bpWidths = List(4) { TABLE_W / 4f }
        y = drawRow(c, y, 14.5f, bpWidths, listOf("DM: No. of AI", "DM: Uploaded", "UM: No. of AI", "UM: Uploaded"), isHeader = true)
        y = drawRow(c, y, 14f, bpWidths, (1..4).map { m["${p}_bp$it"].orEmpty() })

        if (!isSexSorted) {
            y += 7f
            y = drawSectionBar(c, y, "7. Castration")
            val casWidths = listOf(302f, 250f, 250f)
            y = drawRow(c, y, 14.5f, casWidths, listOf("Category", "During Month", "Upto Month"), isHeader = true)
            y = drawRow(c, y, 14f, casWidths, listOf("Small Animal", m["s3_cas_s_dm"].orEmpty(), m["s3_cas_s_um"].orEmpty()))
            y = drawRow(c, y, 14f, casWidths, listOf("Large Animal", m["s3_cas_l_dm"].orEmpty(), m["s3_cas_l_um"].orEmpty()))
        }

        doc.finishPage(page)
        return startPage + 1
    }

    private fun renderVaccination(doc: PdfDocument, m: Map<String, String>, startPage: Int): Int {
        var pageNum = startPage
        val month = m["s4_month"].orEmpty().ifBlank { m["meta_month"].orEmpty() }.ifBlank { "—" }

        // Page 1: Targets + Vaccination Grid Cols 2..17
        val (p1, y1Start) = beginPage(doc, pageNum++, MprSheet.VACCINATION, m, "Month: $month", "Part A: Targets & Cols 2–17")
        var y = y1Start
        val c1 = p1.canvas

        y = drawSectionBar(c1, y, "Disease-Wise Targets")
        val tWidths = List(MprSchemaSpec.s4TargetFields.size) { TABLE_W / MprSchemaSpec.s4TargetFields.size }
        y = drawRow(c1, y, 15f, tWidths, MprSchemaSpec.s4TargetFields.map { it.second }, isHeader = true)
        y = drawRow(c1, y, 14.5f, tWidths, MprSchemaSpec.s4TargetFields.map { m[it.first].orEmpty() })

        y += 8f
        y = drawSectionBar(c1, y, "Vaccination Done (Columns 2–17)")
        val colsA = MprSchemaSpec.s4VaccineCols.filter { it.first in 2..17 }
        val wA = listOf(146f) + List(colsA.size) { (TABLE_W - 146f) / colsA.size }
        y = drawRow(c1, y, 22f, wA, listOf("Activity / Camp") + colsA.map { "${it.first}.\n${it.second}" }, isHeader = true)
        val vacRows = buildList {
            add("s4_r1" to "A.(i) All Other Institutions" to false)
            MprSchemaSpec.s4CampLabels.forEach { add(it to false) }
            add("s4_out" to "C. Outbreak Vaccination" to false)
            add("s4_tot_dm" to "Total During Month" to true)
            add("s4_tot_lm" to "Total Upto Last Month" to false)
            add("s4_tot_tm" to "Total Upto This Month" to true)
        }
        vacRows.forEach { (pair, isTot) ->
            y = drawRow(c1, y, 14.5f, wA, listOf(pair.second) + colsA.map { m["${pair.first}_c${it.first}"].orEmpty() }, isTotal = isTot)
        }
        doc.finishPage(p1)

        // Page 2: Vaccination Grid Cols 18..32 + Stock Ledger
        val (p2, y2Start) = beginPage(doc, pageNum++, MprSheet.VACCINATION, m, "Month: $month", "Part B: Cols 18–32 & Vaccine Stock")
        var y2 = y2Start
        val c2 = p2.canvas

        y2 = drawSectionBar(c2, y2, "Vaccination Done & Farmers Benefitted (Columns 18–32)")
        val colsB = MprSchemaSpec.s4VaccineCols.filter { it.first in 18..32 }
        val wB = listOf(146f) + List(colsB.size) { (TABLE_W - 146f) / colsB.size }
        y2 = drawRow(c2, y2, 22f, wB, listOf("Activity / Camp") + colsB.map { "${it.first}.\n${it.second}" }, isHeader = true)
        vacRows.forEach { (pair, isTot) ->
            y2 = drawRow(c2, y2, 13f, wB, listOf(pair.second) + colsB.map { m["${pair.first}_c${it.first}"].orEmpty() }, isTotal = isTot)
        }

        y2 += 8f
        y2 = drawSectionBar(c2, y2, "Vaccine Stock & Net Balance (Cols 2–23)")
        val colsS = MprSchemaSpec.s4VaccineCols.filter { it.first <= 23 }
        val wS = listOf(110f) + List(colsS.size) { (TABLE_W - 110f) / colsS.size }
        y2 = drawRow(c2, y2, 22f, wS, listOf("Stock Item") + colsS.map { "${it.first}\n${it.second.take(8)}" }, isHeader = true)
        MprSchemaSpec.s4StockLabels.forEachIndexed { idx, (prefix, label) ->
            y2 = drawRow(c2, y2, 13.5f, wS, listOf(label) + colsS.map { m["${prefix}_c${it.first}"].orEmpty() }, isTotal = idx == 5)
        }

        doc.finishPage(p2)
        return pageNum
    }

    private fun renderAmountDeposit(doc: PdfDocument, m: Map<String, String>, startPage: Int): Int {
        val office = m["s5_office"].orEmpty().ifBlank { m["meta_center"].orEmpty() }.ifBlank { "—" }
        val kramank = m["s5_kramank"].orEmpty().ifBlank { "—" }
        val month = m["s5_month"].orEmpty().ifBlank { m["meta_month"].orEmpty() }.ifBlank { "—" }
        val date = m["s5_date"].orEmpty().ifBlank { m["meta_date"].orEmpty() }.ifBlank { "—" }
        val (page, yStart) = beginPage(
            doc = doc,
            pageNum = startPage,
            sheet = MprSheet.AMOUNT_DEPOSIT,
            m = m,
            extraMeta = "कार्यालय: $office  |  क्रमांक: $kramank  |  माह: $month",
            subNote = "दिनांक: $date"
        )
        val c = page.canvas
        var y = yStart

        val wMain = listOf(222f, 118f, 322f, 140f)
        fun drawAiBlock(paramTitle: String, prefix: String, totalId: String) {
            y = drawSectionBar(c, y, paramTitle)
            y = drawRow(
                c, y, 13.5f, wMain,
                listOf("MPR Parameter Name", "Item Name", "Item Sub Name", "NO. OF AI"),
                isHeader = true
            )
            MprSchemaSpec.s5CattleBreeds.forEachIndexed { idx, (colIdx, breed) ->
                y = drawRow(
                    c, y, 11.4f, wMain,
                    listOf(
                        if (idx == 0) paramTitle else "",
                        if (idx == 0) "Cattle" else "",
                        breed,
                        m["${prefix}_c$colIdx"].orEmpty()
                    )
                )
            }
            MprSchemaSpec.s5BuffaloBreeds.forEachIndexed { idx, (colIdx, breed) ->
                y = drawRow(
                    c, y, 11.4f, wMain,
                    listOf(
                        "",
                        if (idx == 0) "Buffalo" else "",
                        breed,
                        m["${prefix}_c$colIdx"].orEmpty()
                    )
                )
            }
            y = drawRow(
                c, y, 12.2f, wMain,
                listOf("$paramTitle Total AI", "", "Total NO. OF AI", m[totalId].orEmpty()),
                isTotal = true
            )
        }

        drawAiBlock("15-Artificial Insemination (Conventional Semen)", "s5_c", "s5_c_tot")
        y += 4f
        drawAiBlock("16-Artificial Insemination (Sex Sorted Semen)", "s5_s", "s5_s_tot")
        y += 4f

        y = drawSectionBar(c, y, "40-Artificial Insemination Fee (कृत्रिम गर्भाधान एवं परिसेवा शुल्क)")
        y = drawRow(
            c, y, 13.5f, wMain,
            listOf("MPR Parameter Name", "Parameter Item Name", "Parameter Item Sub Name", "Amount (Rs/-)"),
            isHeader = true
        )
        MprSchemaSpec.s5FeeRows.forEachIndexed { idx, (cellId, grp, sub) ->
            y = drawRow(
                c, y, 13f, wMain,
                listOf(
                    if (idx == 0) "40-Artificial Insemination Fee" else "",
                    grp,
                    sub,
                    m[cellId].orEmpty()
                )
            )
        }
        drawRow(
            c, y, 14f, wMain,
            listOf("TOTAL Rs/-", "", "Total Deposited Fee (Rs/-)", m["s5_fee_total"].orEmpty()),
            isTotal = true
        )

        doc.finishPage(page)
        return startPage + 1
    }

    private fun renderAttendance(doc: PdfDocument, m: Map<String, String>, startPage: Int): Int {
        val office = m["s6_office"].orEmpty().ifBlank { m["meta_center"].orEmpty() }.ifBlank { "—" }
        val month = m["s6_month"].orEmpty().ifBlank { m["meta_month"].orEmpty() }.ifBlank { "—" }
        val quota = m["s6_cl_quota"].orEmpty().ifBlank { MprSchemaSpec.s6DefaultClQuota.toString() }
        val (page, yStart) = beginPage(
            doc = doc,
            pageNum = startPage,
            sheet = MprSheet.ATTENDANCE,
            m = m,
            extraMeta = "राजस्थान सरकार  |  कार्यालय: $office  |  उपस्थिति प्रतिवेदन माह: $month",
            subNote = "वार्षिक CL सीमा: $quota (दिनांक 16 से 15)"
        )
        val c = page.canvas
        var y = yStart

        val activeMaxRow = (1..MprSchemaSpec.s6MaxStaffRows).lastOrNull { r ->
            !m["s6_r${r}_name"].isNullOrBlank() ||
                !m["s6_r${r}_post"].isNullOrBlank() ||
                MprSchemaSpec.s6AttendanceDays.any { d -> !m["s6_r${r}_d$d"].isNullOrBlank() } ||
                !m["s6_r${r}_cl_m"].isNullOrBlank() ||
                !m["s6_r${r}_cl_lm"].isNullOrBlank()
        } ?: MprSchemaSpec.s6DefaultStaffRows
        val rowCount = maxOf(MprSchemaSpec.s6DefaultStaffRows, activeMaxRow)

        y = drawSectionBar(c, y, "1. दैनिक उपस्थिति विवरण (तारीख 16 से 31 एवं 1 से 15 — 31 दिन)")
        val dayW = (TABLE_W - 151f) / MprSchemaSpec.s6AttendanceDays.size
        val wDaily = listOf(92f, 59f) + List(MprSchemaSpec.s6AttendanceDays.size) { dayW }
        y = drawRow(
            c, y, 17f, wDaily,
            listOf("कार्मिक का नाम", "पद") + MprSchemaSpec.s6AttendanceDays.map { it.toString() },
            isHeader = true
        )
        for (r in 1..rowCount) {
            y = drawRow(
                c, y, 18.5f, wDaily,
                listOf(
                    m["s6_r${r}_name"].orEmpty().ifBlank { "कार्मिक $r" },
                    m["s6_r${r}_post"].orEmpty()
                ) + MprSchemaSpec.s6AttendanceDays.map { d -> m["s6_r${r}_d$d"].orEmpty() }
            )
        }

        y += 8f
        y = drawSectionBar(c, y, "2. अवकाश का विवरण — आकस्मिक अवकाश (CL) एवं माह में अन्य अवकाश उपभोग")
        val wLeave = listOf(120f, 74f, 52f, 54f, 50f, 50f, 80f, 80f, 80f, 80f, 82f)
        y = drawRow(
            c, y, 22f, wLeave,
            listOf(
                "कार्मिक का नाम",
                "पद",
                "CL माह में",
                "CL गत माह",
                "CL कुल",
                "CL शेष",
                "राजकीय\n(GH)",
                "उपार्जित\n(PL)",
                "मेडिकल\n(ML)",
                "चाइल्ड केयर\n(CCL)",
                "साप्ताहिक\n(WO)"
            ),
            isHeader = true
        )
        for (r in 1..rowCount) {
            y = drawRow(
                c, y, 19.5f, wLeave,
                listOf(
                    m["s6_r${r}_name"].orEmpty().ifBlank { "कार्मिक $r" },
                    m["s6_r${r}_post"].orEmpty(),
                    m["s6_r${r}_cl_m"].orEmpty(),
                    m["s6_r${r}_cl_lm"].orEmpty(),
                    m["s6_r${r}_cl_tot"].orEmpty(),
                    m["s6_r${r}_cl_bal"].orEmpty()
                ) + MprSchemaSpec.s6OtherLeaveCols.map { (key, _) -> m["s6_r${r}_$key"].orEmpty() }
            )
        }

        doc.finishPage(page)
        return startPage + 1
    }
}
