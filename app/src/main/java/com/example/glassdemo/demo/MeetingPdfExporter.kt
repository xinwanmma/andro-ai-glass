package com.example.glassdemo.demo

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Self-contained meeting PDF with summary, timestamped transcript and material photos. */
object MeetingPdfExporter {
    fun export(context: Context, uri: Uri, summary: String, entries: List<MeetingEntry>) {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(25, 52, 55) }
        val pageWidth = 595
        val pageHeight = 842
        val margin = 42f
        val contentWidth = pageWidth - margin * 2
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = margin

        fun newPage() {
            page?.let(document::finishPage)
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            y = margin
        }
        fun ensureSpace(height: Float) {
            if (page == null || y + height > pageHeight - margin) newPage()
        }
        fun line(value: String, size: Float = 12f, bold: Boolean = false,
                 color: Int = Color.rgb(25, 52, 55)) {
            paint.textSize = size
            paint.isFakeBoldText = bold
            paint.color = color
            val paragraphs = value.split('\n')
            paragraphs.forEach { paragraph ->
                if (paragraph.isBlank()) { ensureSpace(size + 8); y += size + 8; return@forEach }
                var remaining = paragraph
                while (remaining.isNotEmpty()) {
                    val count = paint.breakText(remaining, true, contentWidth, null).coerceAtLeast(1)
                    val chunk = remaining.take(count)
                    ensureSpace(size + 8)
                    page!!.canvas.drawText(chunk, margin, y + size, paint)
                    y += size + 8
                    remaining = remaining.drop(count)
                }
            }
        }
        try {
            newPage()
            line("AI眼镜会议纪要", 22f, true, Color.rgb(20, 125, 121))
            line("导出时间：${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date())}", 10f,
                color = Color.rgb(100, 120, 120))
            y += 12
            line("会议摘要", 16f, true)
            line(MarkdownRenderer.plainText(summary).ifBlank { "暂无摘要" })
            y += 12
            line("会议详细记录", 16f, true)
            if (entries.isEmpty()) line("暂无记录")
            entries.forEach { entry ->
                ensureSpace(36f)
                line("[${entry.time}]", 10f, true, Color.rgb(20, 125, 121))
                if (entry.photoPath == null) line(entry.text)
                else {
                    line("会议材料照片", 12f, true)
                    val bitmap = BitmapFactory.decodeFile(entry.photoPath)
                    if (bitmap != null) {
                        val width = contentWidth.coerceAtMost(420f)
                        val height = (width * bitmap.height / bitmap.width.toFloat()).coerceAtMost(250f)
                        ensureSpace(height + 12)
                        page!!.canvas.drawBitmap(bitmap, null,
                            RectF(margin, y, margin + width, y + height), paint)
                        y += height + 12
                        bitmap.recycle()
                    } else line("照片文件不可读取：${entry.photoPath.substringAfterLast('/')}")
                }
                y += 7
            }
            page?.let(document::finishPage)
            context.contentResolver.openOutputStream(uri)?.use(document::writeTo)
                ?: error("无法写入选定的文档位置")
        } finally { document.close() }
    }
}
