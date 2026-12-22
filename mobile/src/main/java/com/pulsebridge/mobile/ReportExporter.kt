package com.pulsebridge.mobile

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import com.pulsebridge.core.EcgSession
import com.pulsebridge.core.SignalJsonCodec
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Generates clinical-style millimeter-grid PDF strips and raw CSV exports for sharing with a physician.
 */
object ReportExporter {

    private val dateFmt = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())

    fun shareEcgCsv(context: Context, session: EcgSession) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "pulsebridge_${session.id}.csv")
        file.writeText(SignalJsonCodec.ecgSessionToCsv(session))
        shareFile(context, file, "text/csv", "Share ECG CSV")
    }

    fun shareEcgPdf(context: Context, session: EcgSession) {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(842, 595, 1).create() // A4 Landscape
        val page = doc.startPage(pageInfo)
        val c = page.canvas

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 20f
            isFakeBoldText = true
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 11.5f
        }
        val warnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B45309")
            textSize = 10f
            isFakeBoldText = true
        }
        val minorGrid = Paint().apply {
            color = Color.parseColor("#FEE2E2")
            strokeWidth = 0.6f
        }
        val majorGrid = Paint().apply {
            color = Color.parseColor("#FCA5A5")
            strokeWidth = 1.1f
        }
        val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            strokeWidth = 1.4f
            style = Paint.Style.STROKE
        }

        // Header
        c.drawText("PulseBridge — Single-Lead ECG Strip", 36f, 42f, titlePaint)
        c.drawText(
            "Recorded: ${dateFmt.format(Date(session.timestampEpochMs))}   |   Source: ${session.origin.label}   |   Wrist: ${session.wrist}",
            36f, 64f, metaPaint
        )
        val bpText = if (session.estimatedSystolic != null && session.estimatedDiastolic != null) {
            "${session.estimatedSystolic}/${session.estimatedDiastolic} mmHg (PAT Est.)"
        } else "Not calibrated"
        c.drawText(
            "Screening: ${session.rhythmStatus.displayName}   |   HR: ${session.heartRateBpm} BPM   |   SDNN: ${format1(session.sdnnMs)} ms   |   RMSSD: ${format1(session.rmssdMs)} ms   |   pNN50: ${format1(session.pnn50Percent)}%   |   BP: $bpText",
            36f, 84f, metaPaint
        )
        if (session.note.isNotBlank() || session.symptoms.isNotEmpty()) {
            c.drawText(
                "Symptoms: ${session.symptoms.joinToString(", ").ifBlank { "None" }}   |   Note: ${session.note}",
                36f, 102f, metaPaint
            )
        }

        // 3 rows of 10-second strips on classic pink ECG grid
        val gridLeft = 36f
        val gridRight = 806f
        val width = gridRight - gridLeft
        val stripHeight = 120f
        val stripGap = 24f
        val samplesPerRow = (session.samplesMv.size / 3).coerceAtLeast(1)

        for (row in 0 until 3) {
            val top = 122f + row * (stripHeight + stripGap)
            val bottom = top + stripHeight
            // Draw grid lines
            val cols = 50
            val dx = width / cols
            for (i in 0..cols) {
                val x = gridLeft + i * dx
                c.drawLine(x, top, x, bottom, if (i % 5 == 0) majorGrid else minorGrid)
            }
            val rows = 10
            val dy = stripHeight / rows
            for (i in 0..rows) {
                val y = top + i * dy
                c.drawLine(gridLeft, y, gridRight, y, if (i % 5 == 0) majorGrid else minorGrid)
            }

            // Label seconds
            c.drawText("${row * 10}s", gridLeft + 4f, top + 12f, metaPaint)

            // Draw trace
            val startIdx = row * samplesPerRow
            val endIdx = minOf(session.samplesMv.size, startIdx + samplesPerRow)
            if (endIdx - startIdx > 1) {
                val midY = top + stripHeight / 2f
                val mvScale = stripHeight * 0.36f
                val path = android.graphics.Path()
                val stepX = width / (endIdx - startIdx - 1).coerceAtLeast(1)
                for (i in startIdx until endIdx) {
                    val x = gridLeft + (i - startIdx) * stepX
                    val y = midY - session.samplesMv[i].coerceIn(-1.5f, 1.5f) * mvScale
                    if (i == startIdx) path.moveTo(x, y) else path.lineTo(x, y)
                }
                c.drawPath(path, tracePaint)
            }
        }

        c.drawText(
            "DISCLAIMER: Generated by PulseBridge for personal wellness tracking only. Not cleared as a medical device and not intended for diagnosis or treatment.",
            36f, 566f, warnPaint
        )

        doc.finishPage(page)
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "pulsebridge_${session.id}.pdf")
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()

        shareFile(context, file, "application/pdf", "Share ECG PDF Report")
    }

    private fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    private fun format1(d: Double): String = String.format(Locale.US, "%.1f", d)
}
