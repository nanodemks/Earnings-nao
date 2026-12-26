package az.pdr.earning

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import java.io.File
import java.io.FileOutputStream

internal object PdfExporter {
    private const val PAGE_W = 595 // A4 pt @ 72dpi
    private const val PAGE_H = 842
    private const val MARGIN = 36f
    private const val CONTENT_W = PAGE_W - MARGIN * 2
    private const val BOTTOM_LIMIT = PAGE_H - 46f

    private fun toneColor(tone: PdfTone, p: Palette): Int = when (tone) {
        PdfTone.POSITIVE -> p.money.toArgb()
        PdfTone.NEGATIVE -> p.red.toArgb()
        PdfTone.WARN -> p.warnInk.toArgb()
        PdfTone.NEUTRAL -> p.ink.toArgb()
    }

    private fun makePaint(typeface: Typeface, sizeSp: Float, color: Int, bold: Boolean = false): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = if (bold) Typeface.create(typeface, Typeface.BOLD) else typeface
            textSize = sizeSp
            this.color = color
            fontFeatureSettings = "tnum"
        }

    private fun staticRtlLayout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(10))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .setIncludePad(false)
            .build()

    private fun drawStatic(canvas: Canvas, layout: StaticLayout, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun cleanShareDir(context: Context): File {
        val dir = File(context.cacheDir, "share")
        if (!dir.exists()) dir.mkdirs()
        // Keep cache tidy: remove older exports (> 1 day)
        val cutoff = System.currentTimeMillis() - 86_400_000L
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) f.delete()
        }
        return dir
    }

    fun generatePdf(context: Context, report: PdfReportData, palette: Palette): File {
        val baseTypeface = runCatching {
            ResourcesCompat.getFont(context, R.font.ibm_plex_sans_arabic)
        }.getOrNull() ?: Typeface.DEFAULT

        val pdfPalette = if (AppColorPalette.relativeLuminance(palette.bg.toArgb()) < 0.35) {
            Palette(
                bg = androidx.compose.ui.graphics.Color(0xFFF4F2EB),
                card = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
                ink = androidx.compose.ui.graphics.Color(0xFF151515),
                sub = androidx.compose.ui.graphics.Color(0xFF52504A),
                line = androidx.compose.ui.graphics.Color(0xFFE3E1DA),
                edge = androidx.compose.ui.graphics.Color(0xFFC8C6BE),
                chip = androidx.compose.ui.graphics.Color(0xFFE4E2DA),
                band = androidx.compose.ui.graphics.Color(0xFFEEECE4),
                tint = androidx.compose.ui.graphics.Color(0xFFF7F5EE),
                red = androidx.compose.ui.graphics.Color(0xFFB82E18),
                money = androidx.compose.ui.graphics.Color(0xFF006B38),
                warn = androidx.compose.ui.graphics.Color(0xFFFCF0D0),
                warnInk = androidx.compose.ui.graphics.Color(0xFF6B4600),
                green = androidx.compose.ui.graphics.Color(0xFF00B862),
                onGreen = androidx.compose.ui.graphics.Color(0xFF07190F),
                amber = androidx.compose.ui.graphics.Color(0xFFD99800),
                disabledBg = androidx.compose.ui.graphics.Color(0xFFE9E7E0),
                disabledInk = androidx.compose.ui.graphics.Color(0xFF5F5D56),
                accent = palette.accent,
                onAccent = palette.onAccent,
                accentSoft = androidx.compose.ui.graphics.Color(0xFFE4E2DA),
                accentText = androidx.compose.ui.graphics.Color(0xFF151515)
            )
        } else {
            palette
        }
        val bgArgb = pdfPalette.bg.toArgb()
        val cardArgb = pdfPalette.card.toArgb()
        val tintArgb = pdfPalette.tint.toArgb()
        val bandArgb = pdfPalette.band.toArgb()
        val lineArgb = pdfPalette.line.toArgb()
        val edgeArgb = pdfPalette.edge.toArgb()
        val inkArgb = pdfPalette.ink.toArgb()
        val subArgb = pdfPalette.sub.toArgb()
        val greenArgb = pdfPalette.green.toArgb()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
        }

        val titlePaint = makePaint(baseTypeface, 19f, inkArgb, bold = true)
        val subPaint = makePaint(baseTypeface, 10.5f, subArgb)
        val sectionPaint = makePaint(baseTypeface, 12f, inkArgb, bold = true)
        val labelPaint = makePaint(baseTypeface, 9.5f, subArgb)
        val valuePaint = makePaint(baseTypeface, 12.5f, inkArgb, bold = true)
        val bodyPaint = makePaint(baseTypeface, 10.2f, inkArgb, bold = true)
        val bodySubPaint = makePaint(baseTypeface, 8.8f, subArgb)
        val footerPaint = makePaint(baseTypeface, 8.5f, subArgb)

        val doc = PdfDocument()
        var pageNum = 0
        lateinit var page: PdfDocument.Page
        lateinit var canvas: Canvas
        var y = MARGIN

        fun finishCurrentPage(showFooter: Boolean = true) {
            if (showFooter) {
                strokePaint.color = lineArgb
                canvas.drawLine(MARGIN, PAGE_H - 34f, PAGE_W - MARGIN, PAGE_H - 34f, strokePaint)
                val fl = staticRtlLayout(report.footerNote, footerPaint, (CONTENT_W * 0.65f).toInt())
                drawStatic(canvas, fl, PAGE_W - MARGIN - (CONTENT_W * 0.65f), PAGE_H - 27f)
                val pl = staticRtlLayout(ltr("$pageNum"), footerPaint, 80)
                drawStatic(canvas, pl, MARGIN, PAGE_H - 27f)
            }
            doc.finishPage(page)
        }

        fun startPage() {
            if (pageNum > 0) finishCurrentPage()
            pageNum++
            page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNum).create())
            canvas = page.canvas
            fillPaint.color = bgArgb
            canvas.drawRect(0f, 0f, PAGE_W.toFloat(), PAGE_H.toFloat(), fillPaint)
            // Subtle accent bar at top
            fillPaint.color = greenArgb
            canvas.drawRect(0f, 0f, PAGE_W.toFloat(), 4f, fillPaint)
            y = MARGIN
        }

        fun ensureSpace(needed: Float) {
            if (y + needed > BOTTOM_LIMIT) startPage()
        }

        startPage()

        // Header block
        val headerInnerW = (CONTENT_W - 28f).toInt()
        val titleLayout = staticRtlLayout(report.title, titlePaint, headerInnerW)
        val subLayout = staticRtlLayout(report.subtitle, subPaint, headerInnerW)
        val headerH = titleLayout.height + subLayout.height + 28f
        fillPaint.color = cardArgb
        strokePaint.color = edgeArgb
        val headerRect = RectF(MARGIN, y, PAGE_W - MARGIN, y + headerH)
        canvas.drawRoundRect(headerRect, 12f, 12f, fillPaint)
        canvas.drawRoundRect(headerRect, 12f, 12f, strokePaint)
        drawStatic(canvas, titleLayout, MARGIN + 14f, y + 11f)
        drawStatic(canvas, subLayout, MARGIN + 14f, y + 16f + titleLayout.height)
        y += headerH + 12f

        // Metrics grid (2 columns RTL)
        if (report.metrics.isNotEmpty()) {
            val cols = 2
            val gap = 10f
            val cardW = (CONTENT_W - gap) / cols
            var i = 0
            while (i < report.metrics.size) {
                val rowMetrics = report.metrics.subList(i, minOf(i + cols, report.metrics.size))
                val cardH = 50f
                ensureSpace(cardH + 8f)
                rowMetrics.forEachIndexed { col, m ->
                    // RTL: col 0 on the right, col 1 on the left
                    val left = if (rowMetrics.size == 1) MARGIN else if (col == 0) MARGIN + cardW + gap else MARGIN
                    val w = if (rowMetrics.size == 1) CONTENT_W else cardW
                    val rect = RectF(left, y, left + w, y + cardH)
                    fillPaint.color = cardArgb
                    strokePaint.color = lineArgb
                    canvas.drawRoundRect(rect, 10f, 10f, fillPaint)
                    canvas.drawRoundRect(rect, 10f, 10f, strokePaint)

                    val lp = staticRtlLayout(m.label, labelPaint, (w - 22f).toInt())
                    val vp = staticRtlLayout(m.value, makePaint(baseTypeface, 12.5f, toneColor(m.tone, palette), bold = true), (w - 22f).toInt())
                    drawStatic(canvas, lp, left + 11f, y + 9f)
                    drawStatic(canvas, vp, left + 11f, y + 25f)
                }
                y += cardH + 8f
                i += cols
            }
            y += 4f
        }

        // Extra statement rows (carry, received subpays, adjustments, remain)
        if (report.extraRows.isNotEmpty()) {
            val rowH = 22f
            val boxH = report.extraRows.size * rowH + 16f
            ensureSpace(boxH + 8f)
            val rect = RectF(MARGIN, y, PAGE_W - MARGIN, y + boxH)
            fillPaint.color = cardArgb
            strokePaint.color = lineArgb
            canvas.drawRoundRect(rect, 10f, 10f, fillPaint)
            canvas.drawRoundRect(rect, 10f, 10f, strokePaint)
            var ry = y + 9f
            report.extraRows.forEachIndexed { idx, (k, v) ->
                if (idx > 0) {
                    strokePaint.color = lineArgb
                    canvas.drawLine(MARGIN + 12f, ry - 3f, PAGE_W - MARGIN - 12f, ry - 3f, strokePaint)
                }
                val kl = staticRtlLayout(k, labelPaint, (CONTENT_W * 0.58f - 12f).toInt())
                val vl = staticRtlLayout(v, bodyPaint, (CONTENT_W * 0.36f - 12f).toInt())
                drawStatic(canvas, kl, MARGIN + CONTENT_W * 0.40f, ry + 1f)
                drawStatic(canvas, vl, MARGIN + 12f, ry + 1f)
                ry += rowH
            }
            y += boxH + 10f
        }

        // Key highlight banner (Due / Net / Total received)
        if (report.keyLabel != null && report.keyValue != null) {
            val keyH = 44f
            ensureSpace(keyH + 10f)
            val rect = RectF(MARGIN, y, PAGE_W - MARGIN, y + keyH)
            fillPaint.color = tintArgb
            strokePaint.color = edgeArgb
            canvas.drawRoundRect(rect, 10f, 10f, fillPaint)
            canvas.drawRoundRect(rect, 10f, 10f, strokePaint)
            val kl = staticRtlLayout(report.keyLabel, sectionPaint, (CONTENT_W * 0.5f).toInt())
            val vl = staticRtlLayout(report.keyValue, makePaint(baseTypeface, 15f, toneColor(report.keyTone, palette), bold = true), (CONTENT_W * 0.44f).toInt())
            drawStatic(canvas, kl, MARGIN + CONTENT_W * 0.48f - 12f, y + 13f)
            drawStatic(canvas, vl, MARGIN + 14f, y + 11f)
            y += keyH + 14f
        }

        fun drawEntrySection(sectionTitle: String, entries: List<PdfEntry>, showPricesHeader: Boolean = true) {
            if (entries.isEmpty()) return
            ensureSpace(46f)
            val sh = staticRtlLayout(sectionTitle, sectionPaint, CONTENT_W.toInt())
            drawStatic(canvas, sh, MARGIN, y)
            y += sh.height + 6f

            // Table header bar
            val thH = 22f
            val thRect = RectF(MARGIN, y, PAGE_W - MARGIN, y + thH)
            fillPaint.color = bandArgb
            canvas.drawRoundRect(thRect, 6f, 6f, fillPaint)
            val cDate = 76f
            val cAmt = if (showPricesHeader) 86f else 0f
            val cDesc = CONTENT_W - cDate - cAmt - 24f

            drawStatic(canvas, staticRtlLayout("التاريخ", labelPaint, cDate.toInt()), PAGE_W - MARGIN - cDate - 8f, y + 5f)
            drawStatic(canvas, staticRtlLayout("التفاصيل", labelPaint, cDesc.toInt()), MARGIN + cAmt + 12f, y + 5f)
            if (showPricesHeader) {
                drawStatic(canvas, staticRtlLayout("المبلغ", labelPaint, cAmt.toInt()), MARGIN + 8f, y + 5f)
            }
            y += thH + 4f

            entries.forEachIndexed { idx, e ->
                val titleL = staticRtlLayout(e.title, bodyPaint, cDesc.toInt())
                val detailL = if (e.detail.isNotBlank()) staticRtlLayout(e.detail, bodySubPaint, cDesc.toInt()) else null
                val rowH = (titleL.height + (detailL?.height?.plus(3) ?: 0) + 12f).coerceAtLeast(28f)
                ensureSpace(rowH + 2f)

                val rowRect = RectF(MARGIN, y, PAGE_W - MARGIN, y + rowH)
                fillPaint.color = if (idx % 2 == 0) cardArgb else tintArgb
                canvas.drawRoundRect(rowRect, 4f, 4f, fillPaint)
                strokePaint.color = lineArgb
                canvas.drawLine(MARGIN, y + rowH, PAGE_W - MARGIN, y + rowH, strokePaint)

                drawStatic(canvas, staticRtlLayout(ltr(e.date), bodySubPaint, cDate.toInt()), PAGE_W - MARGIN - cDate - 8f, y + 7f)
                drawStatic(canvas, titleL, MARGIN + cAmt + 12f, y + 5f)
                if (detailL != null) {
                    drawStatic(canvas, detailL, MARGIN + cAmt + 12f, y + 7f + titleL.height)
                }
                if (showPricesHeader && e.amount.isNotBlank()) {
                    val ap = makePaint(baseTypeface, 9.8f, toneColor(e.tone, pdfPalette), bold = true)
                    drawStatic(canvas, staticRtlLayout(e.amount, ap, cAmt.toInt()), MARGIN + 8f, y + 7f)
                }
                y += rowH + 2f
            }
            y += 12f
        }

        val safeName = report.fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "")
            .ifBlank { "report.pdf" }
        val outFile = File(cleanShareDir(context), safeName)
        try {
            drawEntrySection("تفاصيل السجلات (${report.entries.size})", report.entries, showPricesHeader = true)
            drawEntrySection(
                "العناصر (${report.jobEntries.size})",
                report.jobEntries,
                showPricesHeader = report.jobEntries.any { it.amount.isNotBlank() }
            )

            finishCurrentPage(showFooter = true)
            FileOutputStream(outFile).use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return outFile
    }

    fun writeCsvFile(context: Context, csvContent: String, fileName: String): File {
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\').replace("..", "").ifBlank { "export.csv" }
        val outFile = File(cleanShareDir(context), safeName)
        outFile.writeText(csvContent, Charsets.UTF_8)
        return outFile
    }

    fun shareFile(context: Context, file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun shareText(context: Context, text: String, chooserTitle: String = "مشاركة") {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, chooserTitle))
    }

    fun copyText(context: Context, text: String, label: String = "earning") {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun shareToWhatsAppDirect(context: Context, rawPhone: String, message: String): Result<Unit> {
        val url = ShareFormatter.buildWhatsAppUrl(rawPhone, message)
            ?: return Result.failure(IllegalArgumentException("رقم واتساب صاحب العمل غير صالح"))
        val uri = android.net.Uri.parse(url)
        val candidates = listOf("com.whatsapp", "com.whatsapp.w4b", null)
        for (pkg in candidates) {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (pkg != null) setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return Result.success(Unit)
        }
        return Result.failure(IllegalStateException("تعذر فتح واتساب أو المتصفح على هذا الهاتف"))
    }
}
