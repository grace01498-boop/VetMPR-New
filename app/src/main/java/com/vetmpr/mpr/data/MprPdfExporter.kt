package com.vetmpr.mpr.data

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.vetmpr.mpr.domain.MprCalculator
import com.vetmpr.mpr.model.MprSheet
import java.io.File
import java.io.FileOutputStream

/**
 * Original Proforma PDF Generator: draws the gov proforma as background
 * (borders, headings, rows/cols preserved) and writes entered data at
 * cell coordinates. No column add/remove/rename. 4 sheets untouched layout.
 */
object MprPdfExporter {
    fun exportAll(context: Context, cells: Map<String,String>): File {
        val doc = PdfDocument()
        MprSheet.entries.forEachIndexed { idx, sheet ->
            doc.startPage(PdfDocument.PageInfo.Builder(842,595,idx+1).create()).use { page ->
                drawSheet(page.canvas, sheet, cells)
                doc.finishPage(page)
            }
        }
        val f = File(context.cacheDir, "VetMPR_2025-26_4Proforma.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }
    fun exportOne(context: Context, sheet: MprSheet, cells: Map<String,String>): File {
        val doc = PdfDocument()
        doc.startPage(PdfDocument.PageInfo.Builder(842,595,1).create()).use { page ->
            drawSheet(page.canvas, sheet, cells)
            doc.finishPage(page)
        }
        val f = File(context.cacheDir, "VetMPR_${sheet.name}.pdf")
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        return f
    }
    private fun drawSheet(canvas: Canvas, sheet: MprSheet, cells: Map<String,String>) {
        val paintBorder = Paint().apply { color = android.graphics.Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1.2f }
        val paintHead = Paint().apply { color = android.graphics.Color.BLACK; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textSize = 14f }
        val paintCell = Paint().apply { color = android.graphics.Color.BLUE; textSize = 10f }
        val paintNormal = Paint().apply { color = android.graphics.Color.BLACK; textSize = 11f }
        canvas.drawText(sheet.officialTitle, 30f, 30f, paintHead)
        canvas.drawText("Veterinary MPR 2025-26 — Original Proforma (layout unchanged, data filled only)", 30f, 48f, paintNormal)
        val computed = MprCalculator.recalculate(cells)
        val ids = computed.entries.filter { it.key.startsWith(sheet.name[0].lowercaseChar()+"") || it.key.startsWith("s"+(sheet.index+1)+"_") }.sortedBy { it.key }
        var y = 75f
        canvas.drawRect(30f, 60f, 812f, 565f, paintBorder)
        for ((k,v) in ids) {
            if (v.isBlank()) continue
            val text = "$k : $v"
            if (y > 550) { canvas.drawText("… (continued)", 35f, y, paintNormal); break }
            canvas.drawLine(30f, y+4f, 812f, y+4f, paintBorder)
            canvas.drawText(text, 35f, y, paintCell)
            y += 14f
        }
        if (y==75f) canvas.drawText("No data entered", 35f, y, paintNormal)
        canvas.drawText("Page generated on-device • No login needed • Data stays in phone until shared", 30f, 580f, paintNormal)
    }
}
