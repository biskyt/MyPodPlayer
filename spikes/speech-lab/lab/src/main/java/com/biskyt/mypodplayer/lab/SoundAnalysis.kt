package com.biskyt.mypodplayer.lab

import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Advert finding from the sound alone, with no words: adverts are often joined in at short silences, and mixed louder,
 * flatter (less change in loudness) and brighter than the show. It splits the audio at silences, then marks parts of
 * 10 to 120 s that differ from the episode's usual sound.
 */
object SoundAnalysis {
    private const val FRAME = 1_600 // 100 ms at 16 kHz
    private const val SILENCE_BELOW_MEDIAN_DB = 22.0
    private const val MIN_GAP_FRAMES = 2 // 200 ms
    private const val MIN_PART_MS = 10_000L
    private const val MAX_PART_MS = 120_000L
    private const val LOUDER_DB = 2.5
    private const val FLATTER = 0.65
    private const val BRIGHTER = 1.35

    private class Part(val from: Int, val to: Int, val loud: Double, val spread: Double, val zcr: Double)

    fun find(pcm: FloatArray, rate: Int = 16_000): List<Segment> {
        val frames = pcm.size / FRAME
        val db = DoubleArray(frames)
        val zcr = DoubleArray(frames)
        for (f in 0 until frames) {
            var sum = 0.0
            var crossings = 0
            for (i in f * FRAME until (f + 1) * FRAME) {
                sum += pcm[i] * pcm[i]
                if (i > f * FRAME && (pcm[i] >= 0) != (pcm[i - 1] >= 0)) crossings++
            }
            db[f] = 10 * log10(sum / FRAME + 1e-10)
            zcr[f] = crossings.toDouble() / FRAME
        }
        val medianDb = db.sorted()[frames / 2]
        val silent = BooleanArray(frames) { db[it] < medianDb - SILENCE_BELOW_MEDIAN_DB }
        // The parts between silences of at least 200 ms.
        val parts = mutableListOf<Part>()
        var start = 0
        var f = 0
        while (f < frames) {
            if (silent[f]) {
                var end = f
                while (end < frames && silent[end]) end++
                if (end - f >= MIN_GAP_FRAMES && f > start) parts += part(start, f, db, zcr, silent)
                if (end - f >= MIN_GAP_FRAMES) start = end
                f = end
            } else {
                f++
            }
        }
        if (start < frames) parts += part(start, frames, db, zcr, silent)
        val usualLoud = parts.map { it.loud }.sorted().getOrElse(parts.size / 2) { 0.0 }
        val usualSpread = parts.map { it.spread }.sorted().getOrElse(parts.size / 2) { 1.0 }
        val usualZcr = parts.map { it.zcr }.sorted().getOrElse(parts.size / 2) { 0.0 }
        val ms = { frame: Int -> frame * FRAME * 1000L / rate }
        return parts.filter { p ->
            val length = ms(p.to) - ms(p.from)
            val different = p.loud - usualLoud > LOUDER_DB || p.spread < usualSpread * FLATTER || p.zcr > usualZcr * BRIGHTER
            length in MIN_PART_MS..MAX_PART_MS && different
        }.map { Segment(ms(it.from), ms(it.to), SegmentKind.AD, SegmentSource.COMPARE, 0.5f) }
    }

    private fun part(from: Int, to: Int, db: DoubleArray, zcr: DoubleArray, silent: BooleanArray): Part {
        val loud = (from until to).filterNot { silent[it] }.map { db[it] }
        val mean = loud.average().takeIf { !it.isNaN() } ?: -100.0
        val spread = sqrt(loud.sumOf { (it - mean) * (it - mean) } / loud.size.coerceAtLeast(1))
        return Part(from, to, mean, spread, (from until to).map { zcr[it] }.average())
    }

    /** Seconds of [found] that are also in [truth], over the length of each: how precise, how complete. */
    fun score(found: List<Segment>, truth: List<Segment>): String {
        val overlap = found.sumOf { a -> truth.sumOf { b -> maxOf(0, minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)) } }
        val foundMs = found.sumOf { it.lengthMs }
        val truthMs = truth.sumOf { it.lengthMs }
        fun pct(a: Long, b: Long) = if (b == 0L) "n/a" else "${100 * a / b}%"
        return "found ${foundMs / 1000} s, of which in the reference adverts ${pct(overlap, foundMs)}; " +
            "reference adverts covered ${pct(overlap, truthMs)}"
    }
}
