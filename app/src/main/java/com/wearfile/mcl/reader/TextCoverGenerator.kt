package com.wearfile.mcl.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import java.io.File

object TextCoverGenerator {

    fun generateCover(
        title: String,
        author: String,
        targetFile: File,
        width: Int = 240,
        height: Int = 320
    ): Boolean {
        return try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            val canvas = Canvas(bitmap)

            val bgPaint = Paint().apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(
                        Color.rgb(0x28, 0x22, 0x1A),
                        Color.rgb(0x18, 0x16, 0x14),
                        Color.rgb(0x10, 0x0F, 0x0E)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = Color.argb(45, 0xE2, 0xB8, 0x6A)
            }
            canvas.drawRect(10f, 10f, (width - 10).toFloat(), (height - 10).toFloat(), borderPaint)

            val cleanTitle = title.trim().replace("《", "").replace("》", "")
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(0xF5, 0xF5, 0xF7)
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            val titleTextSize = when {
                cleanTitle.length <= 4 -> 28f
                cleanTitle.length <= 8 -> 22f
                cleanTitle.length <= 14 -> 18f
                else -> 15f
            }
            titlePaint.textSize = titleTextSize

            val maxCharsPerLine = when {
                titleTextSize >= 26f -> 4
                titleTextSize >= 20f -> 6
                titleTextSize >= 17f -> 8
                else -> 9
            }
            val lines = mutableListOf<String>()
            var start = 0
            while (start < cleanTitle.length && lines.size < 4) {
                val end = minOf(start + maxCharsPerLine, cleanTitle.length)
                lines.add(cleanTitle.substring(start, end))
                start = end
            }
            if (start < cleanTitle.length && lines.isNotEmpty()) {
                val lastIdx = lines.size - 1
                val cur = lines[lastIdx]
                lines[lastIdx] = if (cur.length > 1) cur.substring(0, cur.length - 1) + "…" else cur
            }

            val lineSpacing = titleTextSize * 1.35f
            val totalTitleHeight = lines.size * lineSpacing
            var currentY = (height * 0.42f) - (totalTitleHeight / 2f) + titleTextSize * 0.8f

            for (line in lines) {
                canvas.drawText(line, width / 2f, currentY, titlePaint)
                currentY += lineSpacing
            }

            val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(80, 0xE2, 0xB8, 0x6A)
                strokeWidth = 1.5f
            }
            val divWidth = 36f
            val divY = currentY + 4f
            canvas.drawLine((width - divWidth) / 2f, divY, (width + divWidth) / 2f, divY, dividerPaint)

            val cleanAuthor = author.trim().ifBlank { "氢读" }
            val authorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 0xE2, 0xB8, 0x6A)
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(cleanAuthor, width / 2f, divY + 22f, authorPaint)

            targetFile.parentFile?.mkdirs()
            targetFile.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            }
            bitmap.recycle()
            true
        } catch (e: Exception) {
            false
        }
    }
}
