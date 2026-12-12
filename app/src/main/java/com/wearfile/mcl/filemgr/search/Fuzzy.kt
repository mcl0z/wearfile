package com.wearfile.mcl.filemgr.search

import kotlin.math.max
import kotlin.math.min

class Needle(val chars: CharArray, val caseSensitive: Boolean)

object Fuzzy {
    const val MAX_LEN = 128

    private const val NEG_INF = Float.NEGATIVE_INFINITY
    private const val GAP_LEADING = -0.005f
    private const val GAP_TRAILING = -0.005f
    private const val GAP_INNER = -0.01f
    private const val MATCH_CONSECUTIVE = 1.0f
    private const val MATCH_SLASH = 0.9f
    private const val MATCH_WORD = 0.8f
    private const val MATCH_CAPITAL = 0.7f
    private const val MATCH_DOT = 0.6f

    class Scratch {
        val bonus = FloatArray(MAX_LEN)
        var d0 = FloatArray(MAX_LEN)
        var d1 = FloatArray(MAX_LEN)
        var m0 = FloatArray(MAX_LEN)
        var m1 = FloatArray(MAX_LEN)
    }

    fun lowerChar(c: Char): Char =
        if (c.code < 128) (if (c in 'A'..'Z') (c.code + 32).toChar() else c) else Character.toLowerCase(c)

    fun parse(query: String): List<Needle> =
        query.trim().split(' ', '\t').filter { it.isNotEmpty() }.map { term ->
            val cs = term.any { it.isUpperCase() }
            val arr = CharArray(min(term.length, MAX_LEN)) { i ->
                if (cs) term[i] else lowerChar(term[i])
            }
            Needle(arr, cs)
        }

    fun matches(n: Needle, hay: CharArray, off: Int, len: Int): Boolean {
        val m = n.chars.size
        if (m == 0) return true
        val end = off + min(len, MAX_LEN)
        if (end - off < m) return false
        var i = 0
        var j = off
        val cs = n.caseSensitive
        while (j < end) {
            val c = if (cs) hay[j] else lowerChar(hay[j])
            if (c == n.chars[i]) {
                i++
                if (i == m) return true
            }
            j++
        }
        return false
    }

    private fun bonusAt(prev: Char, cur: Char): Float = when {
        prev == '/' -> MATCH_SLASH
        prev == '-' || prev == '_' || prev == ' ' -> MATCH_WORD
        prev == '.' -> MATCH_DOT
        prev.isLowerCase() && cur.isUpperCase() -> MATCH_CAPITAL
        else -> 0f
    }

    private fun fillBonus(hay: CharArray, off: Int, n: Int, out: FloatArray) {
        var prev = '/'
        for (j in 0 until n) {
            val c = hay[off + j]
            out[j] = bonusAt(prev, c)
            prev = c
        }
    }

    fun score(n: Needle, hay: CharArray, off: Int, len: Int, s: Scratch): Float {
        val m = n.chars.size
        val nn = min(len, MAX_LEN)
        if (m == 0) return 0f
        if (m > nn) return NEG_INF
        val cs = n.caseSensitive
        val needle = n.chars

        if (m == nn) {
            var same = true
            for (k in 0 until m) {
                val c = if (cs) hay[off + k] else lowerChar(hay[off + k])
                if (c != needle[k]) { same = false; break }
            }
            if (same) return 1000f
        }

        fillBonus(hay, off, nn, s.bonus)
        var dPrev = s.d0; var dCur = s.d1
        var mPrev = s.m0; var mCur = s.m1

        for (i in 0 until m) {
            var prevScore = NEG_INF
            val gap = if (i == m - 1) GAP_TRAILING else GAP_INNER
            val nc = needle[i]
            for (j in 0 until nn) {
                val hc = if (cs) hay[off + j] else lowerChar(hay[off + j])
                if (nc == hc) {
                    var sc = NEG_INF
                    if (i == 0) {
                        sc = j * GAP_LEADING + s.bonus[j]
                    } else if (j > 0) {
                        sc = max(mPrev[j - 1] + s.bonus[j], dPrev[j - 1] + MATCH_CONSECUTIVE)
                    }
                    dCur[j] = sc
                    prevScore = max(sc, prevScore + gap)
                } else {
                    dCur[j] = NEG_INF
                    prevScore += gap
                }
                mCur[j] = prevScore
            }
            val td = dPrev; dPrev = dCur; dCur = td
            val tm = mPrev; mPrev = mCur; mCur = tm
        }
        return mPrev[nn - 1]
    }

    fun positions(n: Needle, hay: CharArray, off: Int, len: Int): IntArray? {
        val m = n.chars.size
        val nn = min(len, MAX_LEN)
        if (m == 0) return IntArray(0)
        if (m > nn) return null
        val cs = n.caseSensitive
        val bonus = FloatArray(nn)
        fillBonus(hay, off, nn, bonus)
        val d = Array(m) { FloatArray(nn) }
        val mm = Array(m) { FloatArray(nn) }
        for (i in 0 until m) {
            var prevScore = NEG_INF
            val gap = if (i == m - 1) GAP_TRAILING else GAP_INNER
            for (j in 0 until nn) {
                val hc = if (cs) hay[off + j] else lowerChar(hay[off + j])
                if (n.chars[i] == hc) {
                    var sc = NEG_INF
                    if (i == 0) sc = j * GAP_LEADING + bonus[j]
                    else if (j > 0) sc = max(mm[i - 1][j - 1] + bonus[j], d[i - 1][j - 1] + MATCH_CONSECUTIVE)
                    d[i][j] = sc
                    prevScore = max(sc, prevScore + gap)
                } else {
                    d[i][j] = NEG_INF
                    prevScore += gap
                }
                mm[i][j] = prevScore
            }
        }
        if (mm[m - 1][nn - 1] == NEG_INF) return null
        val out = IntArray(m)
        var matchRequired = false
        var j = nn - 1
        for (i in m - 1 downTo 0) {
            while (j >= 0) {
                if (d[i][j] != NEG_INF && (matchRequired || d[i][j] == mm[i][j])) {
                    matchRequired = i > 0 && j > 0 && mm[i][j] == d[i - 1][j - 1] + MATCH_CONSECUTIVE
                    out[i] = j
                    j--
                    break
                }
                j--
            }
        }
        return out
    }
}
