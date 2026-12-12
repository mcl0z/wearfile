package com.wearfile.mcl.filemgr

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class DirectoryListingTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun metadataAndHiddenRulesArePreserved() {
        val root = temp.newFolder()
        File(root, "dir").mkdir()
        File(root, "中文.txt").writeText("hello")
        File(root, ".secret").writeText("hidden")
        val entries = DirectoryListing.read(root, false)
        assertEquals(setOf("dir", "中文.txt"), entries.map { it.name }.toSet())
        val text = entries.single { !it.isDirectory }
        assertEquals(5L, text.size)
        assertEquals(File(root, "中文.txt").lastModified(), text.lastModified)
        assertTrue(text.readable)
        assertEquals(3, DirectoryListing.read(root, true).size)
    }
    @Test fun sortIsIdenticalToPreviousComparatorIncludingTies() {
        val random = Random(42)
        val entries = (0 until 4000).map {
            FileEntry(listOf("Same", "same", "中文", "abc", "Zed")[random.nextInt(5)], "/f$it",
                random.nextBoolean(), random.nextLong(10), random.nextLong(10), true, true)
        }
        SortMode.entries.forEach { mode ->
            val comparator = when (mode) {
                SortMode.NAME -> compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() }
                SortMode.SIZE -> compareByDescending<FileEntry> { it.isDirectory }.thenByDescending { it.size }.thenBy { it.name.lowercase() }
                SortMode.DATE -> compareByDescending<FileEntry> { it.isDirectory }.thenByDescending { it.lastModified }
            }
            assertEquals(mode.name, entries.sortedWith(comparator), DirectoryListing.sort(entries, mode))
        }
    }
    @Test fun directoryScanCooperatesWithCancellation() {
        val root = temp.newFolder()
        repeat(100) { File(root, "file$it").writeText("") }
        var checks = 0
        try {
            DirectoryListing.read(root, true) { if (++checks == 5) throw CancellationException() }
            fail()
        } catch (_: CancellationException) { }
        assertEquals(5, checks)
    }
    @Test fun sortingCooperatesWithCancellation() {
        val entries = (0 until 5000).map { FileEntry("file$it", "/$it", false, 0, 0, true, true) }
        var checks = 0
        try { DirectoryListing.sort(entries, SortMode.NAME) { if (++checks >= 20) throw CancellationException() }; fail() }
        catch (_: CancellationException) { }
        assertEquals(20, checks)
    }
    @Test fun cancelledLargeSortDoesNotMutateInput() {
        val entries = (0 until 1000).reversed().map { FileEntry("file$it", "/$it", false, 0, 0, true, true) }
        val before = entries.toList()
        var checks = 0
        try { DirectoryListing.sort(entries, SortMode.NAME) { if (++checks > entries.size) throw CancellationException() } }
        catch (_: CancellationException) { }
        assertEquals(before, entries)
    }
}
