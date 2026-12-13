package com.biskyt.mypodplayer.core.ads

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * The text features of the advert classifier (speech lab tests 1 and 2, 2026-12-13): a part of a transcript, its
 * music, and the episode's description. The rules are the same as the Python code that trained the classifier, so a
 * change here needs the classifier trained again.
 */
object AdvertText {
    /** Words and marks that adverts use. Their count, up to [MAX_PHRASES], is one feature. */
    private val PHRASES = Regex(
        "brought to you by|sponsored by|sponsor|promo code|use code|discount|% off|percent off|free trial|dot com|\\.com/|" +
            "terms (and conditions )?apply|sign up|download the app|ad ?choices|wherever you get (your )?podcasts|" +
            "support (for|from) (this|the) (show|podcast)|visit |offer|subscription|listen (now )?on|available (now )?on|" +
            "new episodes|limited time|shop now|order now|t&cs|book now|tickets",
        RegexOption.IGNORE_CASE,
    )

    /** Text that hosts add to every description: it is not about the episode. */
    private val BOILERPLATE = Regex(
        "learn more about your ad choices.*?adchoices|see omnystudio\\.com/listener for privacy information\\.?|" +
            "hosted (by|on) acast\\.? ?see acast\\.com/privacy.*?(\\.|$)",
        RegexOption.IGNORE_CASE,
    )

    /** A description's sentence with one of these is about the show's own promotions. */
    private val PROMO = Regex(
        "(code|tour|tickets?|patreon|club|youtube|merch|book|newsletter|instagram|tiktok|website|live shows?|subscribe)",
        RegexOption.IGNORE_CASE,
    )

    /** A phrase with which a show promotes itself: its tour, its book, its Patreon. */
    private val SELF = Regex(
        "\\b(our (own )?(show|podcast|tour|book|live|merch|patreon|club|newsletter|channel|youtube)|patreon|tour|tickets|" +
            "live shows?|merch|newsletter|my (new )?(book|show|tour|special)|our youtube|subscribe to (us|our|the show))\\b",
        RegexOption.IGNORE_CASE,
    )

    fun isSelfPromotionPhrase(text: String) = SELF.containsMatchIn(text)

    private val WORD = Regex("[a-z][a-z']{3,}")
    private val SENTENCE = Regex("(?<=[.!?])\\s+")
    private val STOP = (
        "the and that this with from have they what your about were there their would which when will just like been " +
            "some them then than into more also only very well know think yeah really going said there's it's that's " +
            "don't i'm you're we're they're"
        ).split(' ').toSet()

    const val MAX_PHRASES = 5

    /** The seconds of a window: its words and its music are read over this time. */
    const val WINDOW_S = 30

    fun phrases(text: String) = PHRASES.findAll(text).count()

    fun words(text: String) = WORD.findAll(text.lowercase()).map { it.value }.filter { it !in STOP }.toSet()

    fun withoutBoilerplate(description: String) = BOILERPLATE.replace(description, " ")

    /** What the classifier needs of an episode's description: its words, and the words of its own promotions. */
    class Description(description: String, title: String) {
        val text = withoutBoilerplate(description)
        val words = words(text) + words(title)
        val promoWords = SENTENCE.split(text).filter { PROMO.containsMatchIn(it) }.flatMap { words(it) }.toSet()
    }

    /**
     * The features of one window of text: [embedding] is the text model's unit vector of [text], [musicSeconds] the
     * seconds of music in it, [about] the episode's description and its unit vector (null: none).
     */
    fun features(text: String, embedding: FloatArray, musicSeconds: Int, about: Pair<Description, FloatArray>?): FloatArray {
        val w = words(text)
        val n = maxOf(w.size, 1).toFloat()
        val similarity = about?.second?.let { d -> embedding.indices.sumOf { (embedding[it] * d[it]).toDouble() }.toFloat() } ?: 0f
        val overlap = about?.let { (w intersect it.first.words).size / n } ?: 0f
        val promo = about?.let { (w intersect it.first.promoWords).size / n } ?: 0f
        return embedding + floatArrayOf(
            minOf(phrases(text), MAX_PHRASES) / MAX_PHRASES.toFloat(),
            musicSeconds / WINDOW_S.toFloat(),
            similarity,
            overlap,
            promo,
        )
    }

    /** A mean-pooled vector made unit length, as sentence-transformers does. */
    fun unit(v: FloatArray): FloatArray {
        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: 1f
        return FloatArray(v.size) { v[it] / norm }
    }
}

/** The advert classifier: a logistic regression over [AdvertText.features]. */
class AdvertClassifier(private val weights: FloatArray, private val bias: Float, val threshold: Float) {
    fun probability(features: FloatArray): Float {
        require(features.size == weights.size) { "The classifier takes ${weights.size} features, not ${features.size}" }
        var z = bias.toDouble()
        for (i in weights.indices) z += weights[i] * features[i]
        return (1 / (1 + exp(-z))).toFloat()
    }
}
