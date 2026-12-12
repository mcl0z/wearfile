package com.wearfile.mcl.filemgr.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class IndexScannerTest {
    @get:Rule val temp = TemporaryFolder()
    private fun touch(parent: File, name: String) = File(parent, name).apply { writeText("test") }

    @Test fun preservesNamesPathsHiddenAndDirectoryFlags() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        val folder = File(root, "书籍").apply { mkdir() }
        val hidden = File(root, ".hidden").apply { mkdir() }
        touch(root, "README.TXT"); touch(folder, "小说.epub"); touch(hidden, "secret.txt")
        val snap = IndexScanner().scan(root)
        assertEquals(5, snap.count)
        val indexed = (0 until snap.count).associateBy { snap.name(it) }
        assertTrue(snap.isDir(indexed.getValue("书籍")))
        assertTrue(snap.isHidden(indexed.getValue("secret.txt")))
        assertFalse(snap.isHidden(indexed.getValue("小说.epub")))
        assertEquals(File(folder, "小说.epub").absolutePath, snap.path(indexed.getValue("小说.epub")))
        assertFalse(snap.truncated)
        assertTrue((0 until snap.count).all { File(snap.path(it)).exists() })
    }

    @Test fun capStopsIndexAndDescendantQueueGrowth() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        repeat(40) { n -> File(root, "d$n").mkdir() }
        val snap = withTimeout(3000) { IndexScanner(maxEntries = 5, workers = 1).scan(root) }
        assertEquals(5, snap.count)
        assertTrue(snap.truncated)
        assertTrue("Only accepted entries can allocate directory ids", snap.dirPaths.size <= 6)
    }

    @Test fun exactCapWithoutOmittedEntriesIsNotTruncated() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        repeat(5) { touch(root, "f$it") }
        val snap = IndexScanner(maxEntries = 5).scan(root)
        assertEquals(5, snap.count)
        assertFalse(snap.truncated)
    }

    @Test fun symlinkDirectoriesAreListedButNeverFollowed() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        val directory = File(root, "real").apply { mkdir() }
        touch(directory, "single.txt")
        Files.createSymbolicLink(File(directory, "cycle").toPath(), root.toPath())
        val outside = temp.newFolder()
        touch(outside, "outside.txt")
        Files.createSymbolicLink(File(root, "alias").toPath(), outside.toPath())
        val snap = withTimeout(3000) { IndexScanner().scan(root) }
        val names = (0 until snap.count).map { snap.name(it) }
        assertEquals(1, names.count { it == "single.txt" })
        assertFalse("Symlink must not escape the root", "outside.txt" in names)
        assertEquals(4, snap.count)
    }

    @Test fun depthBoundIsReported() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        val directory = File(root, "nested").apply { mkdir() }
        touch(directory, "not-indexed.txt")
        val snap = IndexScanner(maxDepth = 0).scan(root)
        assertEquals(1, snap.count)
        assertTrue(snap.truncated)
    }

    @Test fun cancellationReleasesDirectoryStreamsAndWorkers() {
        val root = temp.newFolder()
        repeat(200) { touch(root, "f$it") }
        var partials = 0
        val job = Job()
        try {
            runBlocking(job + Dispatchers.IO) {
                IndexScanner(publishMillis = 1, snapshotGrowth = 1).scan(root,
                    onProgress = { job.cancel() }, onPartial = { partials++ })
                job.cancel()
            }
        } catch (_: CancellationException) { }
        val after = partials
        runBlocking { kotlinx.coroutines.delay(25) }
        assertEquals("No orphan ticker after cancellation", after, partials)
        runBlocking(Dispatchers.IO) {
            assertEquals(200, withTimeout(3000) { IndexScanner().scan(root) }.count)
        }
    }

    @Test fun cancelledCallerDoesNotPublishPartialData() {
        val root = temp.newFolder()
        val job = Job().apply { cancel() }
        var published = 0
        try { runBlocking(job) { IndexScanner().scan(root, onPartial = { published++ }) }; fail() }
        catch (_: CancellationException) { }
        assertEquals(0, published)
    }

    @Test fun switchingRootNeverPublishesOldRootResults() = runBlocking(Dispatchers.IO) {
        val first = temp.newFolder()
        val second = temp.newFolder()
        repeat(300) { touch(first, "old$it.txt") }
        touch(second, "new.txt")
        SearchIndex.ensure(first)
        SearchIndex.ensure(second)
        val snap = withTimeout(5000) {
            SearchIndex.snapshot.first { it.dirPaths[0] == second.absolutePath && it.count == 1 }
        }
        assertEquals("new.txt", snap.name(0))
        assertEquals(second.absolutePath, snap.parentPath(0))
    }

    @Test fun invalidationAfterCompletedScanRebuildsFreshResults() = runBlocking(Dispatchers.IO) {
        val root = temp.newFolder()
        touch(root, "before.txt")
        SearchIndex.ensure(root)
        withTimeout(5000) { SearchIndex.snapshot.first { it.dirPaths[0] == root.absolutePath && it.count == 1 } }
        touch(root, "after.txt")
        SearchIndex.invalidate(); SearchIndex.ensure(root)
        val snap = withTimeout(5000) {
            SearchIndex.snapshot.first { it.dirPaths[0] == root.absolutePath && it.count == 2 }
        }
        assertEquals(setOf("before.txt", "after.txt"), (0 until snap.count).map { snap.name(it) }.toSet())
    }

    @Test fun snapshotAtFilesystemRootDoesNotDoubleSlash() {
        val snap = IndexSnapshot("a".toCharArray(), intArrayOf(0,1), intArrayOf(0), byteArrayOf(0), 1, arrayOf("/"), false)
        assertEquals("/a", snap.path(0))
    }
}
