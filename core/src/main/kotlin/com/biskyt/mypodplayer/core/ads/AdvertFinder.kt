package com.biskyt.mypodplayer.core.ads

/**
 * Finds adverts, sponsor messages and the show's own promotions in a transcript, phrase by phrase (the owner,
 * 2026-12-13). Each phrase is judged with the text round it ([AdvertText.WINDOW_S] seconds), as one word means too
 * little. A run of phrases that the [classifier] marks becomes one part, from the first phrase's start to the last
 * one's end, so a skip starts and ends at the pauses between sentences.
 *
 * [embed] gives the text model's unit vector of a text: the app runs MiniLM; tests give their own.
 */
class AdvertFinder(private val classifier: AdvertClassifier, private val embed: (String) -> FloatArray) {
    /** The episode: its show's name, its title and description, and the music map ([MusicMap]) when there is one. */
    class Episode(val show: String, val title: String, val description: String, val music: MusicMap?)

    fun find(cues: List<Cue>, episode: Episode, progress: (Float) -> Unit = {}): List<Segment> {
        if (cues.isEmpty()) return emptyList()
        val description = AdvertText.Description(episode.description, episode.title)
        // With no description, its three features are 0, as in training.
        val about = description.takeIf { it.text.isNotBlank() }?.let { it to embed(it.text) }
        // The same window text (a short phrase) gets its vector once.
        val vectors = HashMap<String, FloatArray>()
        // Each phrase's window: the phrases that start within HALF_MS of its middle. The cues are in time order, so
        // the window's first and last phrase only move forward.
        var first = 0
        var end = 0
        val marked = cues.mapIndexed { i, cue ->
            progress(i.toFloat() / cues.size)
            val mid = (cue.startMs + cue.endMs) / 2
            while (first < cues.size && cues[first].startMs < mid - HALF_MS) first++
            while (end < cues.size && cues[end].startMs < mid + HALF_MS) end++
            // The phrase itself is always in its window, also a phrase longer than the window (a feed's long cue).
            val text = cues.subList(minOf(first, i), maxOf(end, i + 1)).joinToString(" ") { it.text.trim() }
            val music = episode.music?.seconds(mid - HALF_MS, mid + HALF_MS) ?: 0
            classifier.probability(AdvertText.features(text, vectors.getOrPut(text) { embed(text) }, music, about))
        }
        return runs(cues, marked).map { (a, b) ->
            val run = cues.subList(a, b + 1)
            val kind = if (isSelfPromotion(
                    run.joinToString(" ") {
                        it.text
                    },
                    episode.show,
                    description
                )
            ) {
                SegmentKind.PROMO
            } else {
                SegmentKind.SPONSOR
            }
            Segment(run.first().startMs, run.last().endMs, kind, SegmentSource.TRANSCRIPT, marked.subList(a, b + 1).average().toFloat())
        }
    }

    /** The runs of marked phrases (first and last index), with gaps of up to [GAP_MS] closed, of at least [MIN_MS]. */
    private fun runs(cues: List<Cue>, scores: List<Float>): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var start = -1
        var last = -1
        for (i in cues.indices) {
            if (scores[i] < classifier.threshold) continue
            if (start >= 0 && cues[i].startMs - cues[last].endMs <= GAP_MS) {
                last = i
            } else {
                if (start >= 0) out += start to last
                start = i
                last = i
            }
        }
        if (start >= 0) out += start to last
        return out.filter { (a, b) -> cues[b].endMs - cues[a].startMs >= MIN_MS }
    }

    companion object {
        private const val HALF_MS = AdvertText.WINDOW_S * 1000L / 2

        /** A gap of this much between marked phrases stays inside one part. */
        const val GAP_MS = 5_000L

        /** A shorter run is a passing mention, not an advert. */
        const val MIN_MS = 8_000L

        /** The share of a part's words that are the description's own promotions, from which the part promotes the show. */
        private const val PROMO_SHARE = 0.04f

        /**
         * A marked part is the show's own promotion when it names the show and promotes something: with a phrase such
         * as "our tour" or "patreon", or with the description's own promotions. On test 2, this marked 9 of the 14
         * self promotions, and 2 of the 92 other adverts.
         */
        fun isSelfPromotion(text: String, show: String, description: AdvertText.Description): Boolean {
            val words = AdvertText.words(text)
            if ((words intersect AdvertText.words(show)).isEmpty()) return false
            val share = (words intersect description.promoWords).size / maxOf(words.size, 1).toFloat()
            return AdvertText.isSelfPromotionPhrase(text) || share >= PROMO_SHARE
        }
    }
}
