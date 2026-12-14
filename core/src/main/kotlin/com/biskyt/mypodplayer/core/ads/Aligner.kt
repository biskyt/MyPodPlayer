package com.biskyt.mypodplayer.core.ads

/**
 * Finds the runs that two sequences share, such as the frame hashes of two downloads or the audio fingerprints of
 * two episodes. A run starts where the keys are equal, and grows both ways while [close] says that the items still
 * match. It can pass over a few items that do not match ([maxMisses] in a row), as the joins between parts often differ.
 */
class Aligner(
    private val aSize: Int,
    private val bSize: Int,
    private val keyA: Key,
    private val keyB: Key,
    private val close: Match,
    private val minRun: Int,
    private val maxMisses: Int = 0,
) {
    /** These take and give plain numbers, so that the millions of calls box nothing. */
    fun interface Key {
        fun of(index: Int): Long
    }

    fun interface Match {
        fun of(i: Int, j: Int): Boolean
    }

    /** A run: items a until a + length of A match items b until b + length of B. */
    data class Run(val a: Int, val b: Int, val length: Int) {
        val aEnd get() = a + length
    }

    /** The runs, in order along A, that do not overlap in A. */
    fun runs(): List<Run> {
        val index = KeyIndex(bSize, keyB)
        val out = mutableListOf<Run>()
        var lastShift = Int.MIN_VALUE
        var i = 0
        while (i < aSize) {
            val best = bestAt(i, index, lastShift)
            if (best != null && best.length >= minRun) {
                val floor = out.lastOrNull()?.aEnd ?: 0
                val back = extend(best.a, best.b, -1, best.a - floor)
                val run = Run(best.a - back, best.b - back, best.length + back)
                out += run
                lastShift = run.b - run.a
                i = run.aEnd
            } else {
                i++
            }
        }
        return out
    }

    /** The longest run that starts at [i]. The place that keeps the last run's shift is tried first. */
    private fun bestAt(i: Int, index: KeyIndex, lastShift: Int): Run? {
        val from = index.first(keyA.of(i))
        if (from < 0) return null
        val to = index.end(from)
        var best: Run? = null
        if (lastShift != Int.MIN_VALUE) {
            val j = i + lastShift
            if (j in 0 until bSize && keyB.of(j) == keyA.of(i)) {
                best = Run(i, j, extend(i, j, 1, aSize))
                if (best.length >= minRun * LONG_ENOUGH) return best
            }
        }
        for (k in from until to) {
            val j = index.place(k)
            val length = extend(i, j, 1, aSize)
            if (best == null || length > best.length) best = Run(i, j, length)
            if (length >= minRun * LONG_ENOUGH) break
        }
        return best
    }

    /**
     * How far a run from (i, j) goes in [step]'s direction (1 forward, -1 back), by at most [limit] items. Forward, the
     * count includes (i, j) itself. Back, it counts only the items before it.
     */
    private fun extend(i: Int, j: Int, step: Int, limit: Int): Int {
        var k = if (step > 0) 0 else 1
        var misses = 0
        var good = 0
        while (k <= limit && i + step * k in 0 until aSize && j + step * k in 0 until bSize) {
            if (close.of(i + step * k, j + step * k)) {
                misses = 0
                good = if (step > 0) k + 1 else k
            } else if (++misses > maxMisses) {
                break
            }
            k++
        }
        return good
    }

    /** B's places, sorted by key: a binary search finds the places of a key. */
    private class KeyIndex(size: Int, key: Key) {
        private val keys = LongArray(size) { key.of(it) }
        private val order: IntArray = (0 until size).sortedWith(compareBy<Int> { keys[it] }.thenBy { it }).toIntArray()
        private val sorted = LongArray(size) { keys[order[it]] }

        /** The first sorted position of [key], or -1. */
        fun first(key: Long): Int {
            var lo = 0
            var hi = sorted.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (sorted[mid] < key) lo = mid + 1 else hi = mid
            }
            return if (lo < sorted.size && sorted[lo] == key) lo else -1
        }

        /** The end of the places of the key at [from]: keys that are very common (silence) start no run. */
        fun end(from: Int): Int {
            var to = from
            while (to < sorted.size && sorted[to] == sorted[from] && to - from < MAX_PLACES) to++
            return to
        }

        fun place(k: Int) = order[k]
    }

    companion object {
        /** Keys that are in B more often than this (silence) start no run at their later places. */
        private const val MAX_PLACES = 16

        /** A run this many times [minRun] is taken without trying the other places. */
        private const val LONG_ENOUGH = 8

        /** The aligner for two audio fingerprints. */
        fun fingerprints(a: Fingerprint, b: Fingerprint, minRun: Int, maxMisses: Int) = Aligner(
            aSize = a.size,
            bSize = b.size,
            keyA = { a.values[it].toLong() },
            keyB = { b.values[it].toLong() },
            close = { i, j -> Fingerprint.close(a.values[i], b.values[j]) },
            minRun = minRun,
            maxMisses = maxMisses,
        )
    }
}
