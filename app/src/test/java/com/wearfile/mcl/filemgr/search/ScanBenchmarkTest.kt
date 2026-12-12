package com.wearfile.mcl.filemgr.search

import com.wearfile.mcl.filemgr.DirectoryListing
import com.wearfile.mcl.filemgr.FileEntry
import com.wearfile.mcl.filemgr.SortMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random
import kotlin.system.measureNanoTime

class ScanBenchmarkTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun compare191ToOptimizedOnSameTree() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        repeat(50) { d ->
            val dir = File(root, "dir$d").apply { mkdir() }
            repeat(50) { File(dir, "file_${d}_$it.txt").createNewFile() }
        }
        val old = mutableListOf<Long>()
        val fresh = mutableListOf<Long>()
        repeat(4) {
            old += measureNanoTime {
                LegacySearchIndex.invalidate(); LegacySearchIndex.ensure(root)
                withTimeout(20_000) { LegacySearchIndex.awaitIdle() }
                assertEquals(2550, LegacySearchIndex.status.value.count)
            }
            lateinit var snap: IndexSnapshot
            fresh += measureNanoTime { snap = IndexScanner().scan(root) }
            assertEquals(2550, snap.count)
            val oldSnap = LegacySearchIndex.snapshot.value
            assertEquals((0 until oldSnap.count).map { oldSnap.path(it) }.toSet(),
                (0 until snap.count).map { snap.path(it) }.toSet())
        }
        val oldMs = old.drop(1).sorted()[1] / 1_000_000.0
        val newMs = fresh.drop(1).sorted()[1] / 1_000_000.0
        println("SCAN_BENCH 2550 entries: legacy median=${oldMs}ms optimized median=${newMs}ms ratio=${oldMs/newMs}")
        try {
            LegacySearchIndex.entryLimit = 100
            val oldCapped = measureNanoTime {
                LegacySearchIndex.invalidate(); LegacySearchIndex.ensure(root)
                withTimeout(20_000) { LegacySearchIndex.awaitIdle() }
            }
            lateinit var capped: IndexSnapshot
            val newCapped = measureNanoTime { capped = IndexScanner(maxEntries = 100).scan(root) }
            assertEquals(100, capped.count); assertTrue(capped.truncated)
            println("CAP_BENCH 100-entry cap on 2550-entry tree: legacy=${oldCapped/1_000_000.0}ms optimized=${newCapped/1_000_000.0}ms")
        } finally { LegacySearchIndex.entryLimit = 600_000 }
    }
    @Test fun compareMetadataAndNameSorting() {
        val root = temp.newFolder()
        repeat(2000) { File(root, "file_${2000-it}.txt").createNewFile() }
        fun legacy() = root.listFiles()!!.map { f -> FileEntry(f.name, f.absolutePath, f.isDirectory,
            if (f.isDirectory) 0 else f.length(), f.lastModified(), f.canRead(), f.canWrite()) }
        val previous = mutableListOf<Long>(); val optimized = mutableListOf<Long>()
        repeat(5) {
            previous += measureNanoTime { assertEquals(2000, legacy().size) }
            optimized += measureNanoTime { assertEquals(2000, DirectoryListing.read(root, true).size) }
        }
        println("LIST_BENCH 2000 entries: legacy median=${previous.drop(1).sorted()[1]/1_000_000.0}ms optimized median=${optimized.drop(1).sorted()[1]/1_000_000.0}ms")
        val random = Random(43)
        val entries = (0 until 30_000).map { FileEntry("File_${random.nextInt()}.txt", "/$it", false, 0, 0, true, true) }
        val oldSort = mutableListOf<Long>(); val newSort = mutableListOf<Long>()
        repeat(6) {
            oldSort += measureNanoTime { entries.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() }) }
            newSort += measureNanoTime { DirectoryListing.sort(entries, SortMode.NAME) }
        }
        println("SORT_BENCH 30000 entries: legacy median=${oldSort.drop(1).sorted()[2]/1_000_000.0}ms optimized median=${newSort.drop(1).sorted()[2]/1_000_000.0}ms")
    }
}
