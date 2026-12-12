package com.wearfile.mcl.music

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class CoverPalette(
    val accent: Color,
    val onAccent: Color,
    val container: Color,
    val onContainer: Color,
    val secondary: Color,
    val background: Color,
    val surface: Color
) {
    companion object {
        private val Fallback = fromSeed(Color(0xFFC1FF80), chromaBoost = 1f)
        val Default: CoverPalette get() = Fallback

        fun from(bitmap: Bitmap?): CoverPalette = bitmap?.let { extractSeed(it) }?.let { fromSeed(it) } ?: Default

        private class Bin { var n = 0; var r = 0L; var g = 0L; var b = 0L }

        private fun extractSeed(src: Bitmap): Color? {
            val bmp = if (max(src.width, src.height) > 48) {
                val f = 48f / max(src.width, src.height)
                Bitmap.createScaledBitmap(src, max(1, (src.width * f).toInt()), max(1, (src.height * f).toInt()), true)
            } else src
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            if (bmp !== src) bmp.recycle()

            val bins = HashMap<Int, Bin>()
            var total = 0
            for (p in px) {
                if ((p ushr 24) < 128) continue
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                val bin = bins.getOrPut(key) { Bin() }
                bin.n++; bin.r += r; bin.g += g; bin.b += b
                total++
            }
            if (total == 0) return null

            class Cand(val argb: Int, val share: Float, val l: Float, val c: Float, val hue: Float)
            val lab = DoubleArray(3)
            val cands = bins.values.map { bin ->
                val argb = (0xFF shl 24) or ((bin.r / bin.n).toInt() shl 16) or ((bin.g / bin.n).toInt() shl 8) or (bin.b / bin.n).toInt()
                ColorUtils.colorToLAB(argb, lab)
                val c = hypot(lab[1], lab[2]).toFloat()
                val hue = Math.toDegrees(atan2(lab[2], lab[1])).toFloat().let { if (it < 0) it + 360f else it }
                Cand(argb, bin.n.toFloat() / total, lab[0].toFloat(), c, hue)
            }

            val usable = cands.filter { it.c >= 12f && it.l in 18f..92f }
            if (usable.isEmpty()) return null

            val hueWeight = FloatArray(12)
            usable.forEach { hueWeight[(it.hue / 30f).toInt().coerceIn(0, 11)] += it.share }

            val scored = usable.map { cd ->
                val sector = (cd.hue / 30f).toInt().coerceIn(0, 11)
                val population = (hueWeight[sector] * 0.6f + cd.share * 0.4f) * 100f
                val chromaBonus = if (cd.c < 48f) 0.1f * (cd.c - 48f) + 1.0f else 0.3f * (cd.c - 48f) / 10f + 1.0f
                val toneBonus = 1f - abs(cd.l - 55f) / 90f
                cd to population * max(chromaBonus, 0.2f) * toneBonus
            }.sortedByDescending { it.second }

            val picked = ArrayList<Cand>()
            for ((cd, _) in scored) {
                if (picked.none { hueDistance(it.hue, cd.hue) < 18f }) picked += cd
                if (picked.size >= 4) break
            }
            return Color(picked.first().argb)
        }

        private fun hueDistance(a: Float, b: Float): Float {
            val d = abs(a - b) % 360f
            return min(d, 360f - d)
        }

        private fun tone(seed: DoubleArray, l: Double, chromaScale: Double, minChroma: Double = 0.0, maxChroma: Double = 70.0): Color {
            val c = (hypot(seed[1], seed[2]) * chromaScale).coerceIn(minChroma, maxChroma)
            val hue = atan2(seed[2], seed[1])
            return Color(ColorUtils.LABToColor(l, c * cos(hue), c * sin(hue)))
        }

        fun fromSeed(seed: Color, chromaBoost: Float = 1f): CoverPalette {
            val lab = DoubleArray(3)
            ColorUtils.colorToLAB(seed.toArgb(), lab)
            val base = hypot(lab[1], lab[2])
            val boost = (if (base < 36) 36.0 / max(base, 1.0) else 1.0) * chromaBoost
            val accent = tone(lab, 82.0, boost, minChroma = 30.0)
            val rot = DoubleArray(3).also {
                val hue = atan2(lab[2], lab[1]) + Math.toRadians(40.0)
                val c = hypot(lab[1], lab[2]) * 0.6
                it[0] = lab[0]; it[1] = c * cos(hue); it[2] = c * sin(hue)
            }
            return CoverPalette(
                accent = accent,
                onAccent = tone(lab, 18.0, 0.5 * boost),
                container = tone(lab, 32.0, 0.8 * boost, minChroma = 14.0),
                onContainer = tone(lab, 92.0, 0.25 * boost),
                secondary = tone(rot, 70.0, 1.0, minChroma = 18.0),
                background = tone(lab, 6.0, 0.45 * boost, maxChroma = 28.0),
                surface = tone(lab, 14.0, 0.35 * boost, maxChroma = 26.0)
            )
        }
    }
}
