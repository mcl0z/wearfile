package com.wearfile.mcl.picker

import com.wearfile.mcl.filemgr.DirectoryCache
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.SortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerLogicTest {

    private fun entry(name: String, dir: Boolean = false) = FileEntry(
        name = name,
        path = "/sdcard/$name",
        isDirectory = dir,
        size = if (dir) 0L else 1024L,
        lastModified = 1_700_000_000_000L,
        readable = true,
        writable = true
    )

    @Test
    fun parsesImageIntentVariantsIntoGalleryMode() {
        val fromWildcard = PickerSpec.parse("image/*", null, null, allowMultiple = false)
        assertEquals(PickerCategory.IMAGE, fromWildcard.category)
        assertTrue(fromWildcard.preferGalleryView)
        assertTrue(fromWildcard.hasTypeFilter)

        val fromCursorDir = PickerSpec.parse("vnd.android.cursor.dir/image", null, null, allowMultiple = true)
        assertEquals(PickerCategory.IMAGE, fromCursorDir.category)
        assertTrue(fromCursorDir.preferGalleryView)
        assertTrue(fromCursorDir.allowMultiple)

        val fromMediaUri = PickerSpec.parse(
            type = null,
            dataUriString = "content://media/external/images/media",
            extraMimeTypes = null,
            allowMultiple = false
        )
        assertEquals(PickerCategory.IMAGE, fromMediaUri.category)
        assertTrue(fromMediaUri.preferGalleryView)
    }

    @Test
    fun wildcardAndNullTypeAllowAllFiles() {
        val any1 = PickerSpec.parse("*/*", null, null, allowMultiple = false)
        val any2 = PickerSpec.parse(null, null, null, allowMultiple = false)
        assertFalse(any1.hasTypeFilter)
        assertFalse(any2.hasTypeFilter)
        assertTrue(any1.matches(entry("notes.txt")))
        assertTrue(any1.matches(entry("photo.png")))
        assertTrue(any1.matches(entry("archive.zip")))
        assertTrue(any2.matches(entry("app.apk")))
    }

    @Test
    fun extraMimeTypesOverrideAndAlwaysKeepDirectories() {
        val spec = PickerSpec.parse(
            type = "*/*",
            dataUriString = null,
            extraMimeTypes = arrayOf("image/png", "image/jpeg"),
            allowMultiple = true
        )
        assertEquals(PickerCategory.IMAGE, spec.category)
        assertTrue(spec.matches(entry("DCIM", dir = true)))
        assertTrue(spec.matches(entry("avatar.png")))
        assertTrue(spec.matches(entry("cover.JPG")))
        assertFalse(spec.matches(entry("anim.gif")))
        assertFalse(spec.matches(entry("book.epub")))
    }

    @Test
    fun specificDocumentAndMediaMimeMatching() {
        val pdfAndApk = PickerSpec.parse(
            type = "*/*",
            dataUriString = null,
            extraMimeTypes = arrayOf("application/pdf", "application/vnd.android.package-archive"),
            allowMultiple = false
        )
        assertEquals(PickerCategory.ANY, pdfAndApk.category)
        assertTrue(pdfAndApk.matches(entry("manual.pdf")))
        assertTrue(pdfAndApk.matches(entry("wearfile.apk")))
        assertFalse(pdfAndApk.matches(entry("photo.jpg")))

        val audioSpec = PickerSpec.parse("audio/*", null, null, allowMultiple = false)
        assertEquals(PickerCategory.AUDIO, audioSpec.category)
        assertTrue(audioSpec.matches(entry("song.mp3")))
        assertTrue(audioSpec.matches(entry("track.flac")))
        assertFalse(audioSpec.matches(entry("clip.mp4")))

        val videoSpec = PickerSpec.parse("video/*", null, null, allowMultiple = false)
        assertEquals(PickerCategory.VIDEO, videoSpec.category)
        assertTrue(videoSpec.matches(entry("clip.mp4")))
        assertTrue(videoSpec.matches(entry("movie.mkv")))
        assertFalse(videoSpec.matches(entry("song.mp3")))
    }

    @Test
    fun directoryCacheResortsInMemoryAndInvalidatesCleanly() {
        DirectoryCache.invalidateAll()
        val small = entry("a_small.txt").copy(size = 100L)
        val large = entry("b_large.txt").copy(size = 5000L)
        DirectoryCache.put(
            path = "/sdcard/test",
            entries = listOf(small, large),
            sortMode = SortMode.NAME,
            showHidden = false,
            dirLastModified = 12345L
        )

        val sameSort = DirectoryCache.peek("/sdcard/test", SortMode.NAME, showHidden = false)
        assertEquals(listOf("a_small.txt", "b_large.txt"), sameSort?.entries?.map { it.name })

        val bySize = DirectoryCache.peek("/sdcard/test", SortMode.SIZE, showHidden = false)
        assertEquals(listOf("b_large.txt", "a_small.txt"), bySize?.entries?.map { it.name })

        assertNull(DirectoryCache.peek("/sdcard/test", SortMode.NAME, showHidden = true))

        DirectoryCache.invalidate("/sdcard/test")
        assertNull(DirectoryCache.peek("/sdcard/test", SortMode.NAME, showHidden = false))
    }
}
