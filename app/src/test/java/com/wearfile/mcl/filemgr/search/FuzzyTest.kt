package com.wearfile.mcl.filemgr.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.system.measureNanoTime

class FuzzyTest {

    private val scratch = Fuzzy.Scratch()

    private fun score(query: String, name: String): Float {
        val n = Fuzzy.parse(query).single()
        val h = name.toCharArray()
        return if (Fuzzy.matches(n, h, 0, h.size)) Fuzzy.score(n, h, 0, h.size, scratch)
        else Float.NEGATIVE_INFINITY
    }

    @Test fun subsequenceRequired() {
        assertFalse(score("xyz", "abc.txt") > Float.NEGATIVE_INFINITY)
        assertFalse(score("ba", "ab") > Float.NEGATIVE_INFINITY)
        assertTrue(score("ac", "abc") > Float.NEGATIVE_INFINITY)
    }

    @Test fun wordBoundaryBeatsScattered() {
        assertTrue(score("fb", "foo_bar.txt") > score("fb", "fabulous.txt"))
    }

    @Test fun consecutiveBeatsSpread() {
        assertTrue(score("img", "img_001.png") > score("img", "i_m_g.png"))
    }

    @Test fun exactMatchIsBest() {
        assertTrue(score("readme", "readme") > score("readme", "readme.md"))
    }

    @Test fun camelCaseBonus() {
        assertTrue(score("fb", "FooBar.kt") > score("fb", "foobar.kt"))
    }

    @Test fun smartCase() {
        val lower = Fuzzy.parse("abc").single()
        val upper = Fuzzy.parse("Abc").single()
        assertFalse(lower.caseSensitive)
        assertTrue(upper.caseSensitive)
        val h = "abc.txt".toCharArray()
        assertTrue(Fuzzy.matches(lower, h, 0, h.size))
        assertFalse(Fuzzy.matches(upper, h, 0, h.size))
    }

    @Test fun positionsHighlightTheRightChars() {
        val n = Fuzzy.parse("fb").single()
        val h = "foo_bar".toCharArray()
        val pos = Fuzzy.positions(n, h, 0, h.size)
        assertNotNull(pos)
        assertEquals(listOf(0, 4), pos!!.toList())
    }

    @Test fun positionsPreferConsecutive() {
        val n = Fuzzy.parse("abc").single()
        val h = "a_abc".toCharArray()
        assertEquals(listOf(2, 3, 4), Fuzzy.positions(n, h, 0, h.size)!!.toList())
    }

    @Test fun multiTermIsAnd() {
        val snap = snapshotOf("/r", listOf("holiday_photo.jpg", "holiday.txt", "photo.png"))
        val hits = IndexSearcher.search(snap, "holi photo", "/r", true, 10)!!
        assertEquals(1, hits.size)
        assertEquals("holiday_photo.jpg", snap.name(hits[0].index))
    }

    @Test fun scopeAndHiddenFilters() {
        val b = TestBuilder("/r")
        val a = b.dir("/r/a")
        val c = b.dir("/r/c")
        b.file(a, "note.txt"); b.file(c, "note.txt"); b.file(a, ".note.hidden", hidden = true)
        val snap = b.build()
        assertEquals(3, IndexSearcher.search(snap, "note", "/r", true, 10)!!.size)
        assertEquals(2, IndexSearcher.search(snap, "note", "/r", false, 10)!!.size)
        assertEquals(1, IndexSearcher.search(snap, "note", "/r/a", false, 10)!!.size)
        assertEquals(2, IndexSearcher.search(snap, "note", "/r/a", true, 10)!!.size)
        val b2 = TestBuilder("/r"); val ab = b2.dir("/r/ab"); b2.file(ab, "note.txt")
        assertEquals(0, IndexSearcher.search(b2.build(), "note", "/r/a", true, 10)!!.size)
    }

    @Test fun topKKeepsBest() {
        val names = (1..500).map { "file_$it.txt" } + "target.txt"
        val snap = snapshotOf("/r", names)
        val hits = IndexSearcher.search(snap, "target", "/r", true, 5)!!
        assertEquals("target.txt", snap.name(hits[0].index))
        assertTrue(hits.size <= 5)
    }

    @Test fun cancellationStopsSearch() {
        val snap = snapshotOf("/r", (1..20000).map { "f$it" })
        assertEquals(null, IndexSearcher.search(snap, "f", "/r", true, 10) { true })
    }

    @Test fun benchmark300k() {
        val rnd = Random(42)
        val words = listOf("IMG", "photo", "holiday", "report", "final", "notes", "backup", "video", "music", "doc")
        val exts = listOf("jpg", "png", "txt", "mp4", "pdf", "kt", "json")
        val b = TestBuilder("/r")
        val dirs = (0 until 3000).map { b.dir("/r/d$it") }
        repeat(300_000) {
            val name = words[rnd.nextInt(words.size)] + "_" + rnd.nextInt(100000) + "_" +
                words[rnd.nextInt(words.size)] + "." + exts[rnd.nextInt(exts.size)]
            b.file(dirs[rnd.nextInt(dirs.size)], name)
        }
        val snap = b.build()
        repeat(3) { IndexSearcher.search(snap, "holrep", "/r", false, 60) }
        val queries = listOf("holrep", "img jpg", "vidnotes", "x", "zzzqq", "backup final pdf")
        for (q in queries) {
            var hits = 0
            val ns = measureNanoTime { hits = IndexSearcher.search(snap, q, "/r", false, 60)!!.size }
            println("BENCH ${snap.count} entries, query='$q' -> $hits hits in ${ns / 1_000_000} ms")
            assertTrue("query '$q' too slow: ${ns / 1_000_000} ms", ns / 1_000_000 < 1500)
        }
    }

    private fun snapshotOf(root: String, names: List<String>): IndexSnapshot {
        val b = TestBuilder(root)
        names.forEach { b.file(0, it) }
        return b.build()
    }

    private class TestBuilder(root: String) {
        private val dirPaths = arrayListOf(root)
        private val names = ArrayList<String>()
        private val parents = ArrayList<Int>()
        private val flags = ArrayList<Int>()
        fun dir(path: String): Int { dirPaths += path; return dirPaths.size - 1 }
        fun file(parent: Int, name: String, hidden: Boolean = false) {
            names += name; parents += parent; flags += if (hidden) IndexSnapshot.FLAG_HIDDEN else 0
        }
        fun build(): IndexSnapshot {
            val sb = StringBuilder()
            val starts = IntArray(names.size + 1)
            names.forEachIndexed { i, n -> starts[i] = sb.length; sb.append(n) }
            starts[names.size] = sb.length
            return IndexSnapshot(
                sb.toString().toCharArray(), starts, parents.toIntArray(),
                ByteArray(flags.size) { flags[it].toByte() }, names.size, dirPaths.toTypedArray(), false
            )
        }
    }
}
