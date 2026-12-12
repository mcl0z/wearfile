package com.wearfile.mcl.filemgr

import org.junit.Assert.*
import org.junit.Test

class ThumbnailSizingTest {
    @Test fun largeSquareKeepsThumbnailResolution() {
        val sample = ThumbnailSizing.sample(4096, 4096)
        assertEquals(32, sample)
        assertTrue(4096 / sample >= 96)
    }
    @Test fun panoramaAndTallImagesAreBounded() {
        for ((width, height) in listOf(32000 to 96, 96 to 32000, 12000 to 8000)) {
            val sample = ThumbnailSizing.sample(width, height)
            assertTrue(maxOf(width, height) / sample < 768)
            assertTrue(sample > 0 && sample and (sample - 1) == 0)
        }
    }
    @Test fun videoFramesNeverUpscaleOrDecodeFull4k() {
        assertEquals(384 to 216, ThumbnailSizing.video(3840, 2160))
        assertEquals(32 to 24, ThumbnailSizing.video(32, 24))
        assertEquals(216 to 384, ThumbnailSizing.video(2160, 3840))
        assertEquals(1 to 1, ThumbnailSizing.video(0, 0))
    }
    @Test fun tinyImagesDoNotUpsample() { assertEquals(1, ThumbnailSizing.sample(32, 24)) }
}
