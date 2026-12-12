package com.wearfile.mcl.filemgr

internal object ThumbnailSizing {
    fun sample(width: Int, height: Int, target: Int = 96): Int {
        var sample = 1
        val shortest = minOf(width, height).coerceAtLeast(1)
        val longest = maxOf(width, height).coerceAtLeast(1)
        while (shortest / (sample.toLong() * 2) >= target || longest / (sample.toLong() * 2) >= target * 4L) sample *= 2
        return sample
    }
    fun video(width: Int, height: Int, target: Int = 96): Pair<Int, Int> {
        val w = width.coerceAtLeast(1); val h = height.coerceAtLeast(1)
        val scale = minOf(1.0, target * 4.0 / maxOf(w, h))
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }
}
