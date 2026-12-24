package com.biskyt.mypodplayer.core.ads

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvertFinderTest {
    private fun resource(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    /** The tokenizer gives the ids that the Python code gave when it trained the classifier. */
    @Test
    fun theTokenizerMatchesPython() {
        val words = WordPiece(resource("minilm-vocab.txt").split('\n'))
        for (sample in Json.parseToJsonElement(resource("tokenizer_check.json")).jsonArray) {
            val o = sample.jsonObject
            val want = o.getValue("ids").jsonArray.map { it.jsonPrimitive.long }.toLongArray()
            assertArrayEquals(o.getValue("text").jsonPrimitive.content, want, words.encode(o.getValue("text").jsonPrimitive.content, 256))
        }
    }

    /** The classifier, with the app's weights, gives Python's probability for the same features. */
    @Test
    fun theClassifierMatchesPython() {
        val w = Json.parseToJsonElement(resource("advert_classifier.json")).jsonObject
        val classifier = AdvertClassifier(
            w.getValue("weights").jsonArray.map { it.jsonPrimitive.float }.toFloatArray(),
            w.getValue("bias").jsonPrimitive.float,
            w.getValue("threshold").jsonPrimitive.float,
        )
        for (check in Json.parseToJsonElement(resource("classifier_check.json")).jsonArray) {
            val features = check.jsonObject.getValue("features").jsonArray.map { it.jsonPrimitive.float }.toFloatArray()
            assertEquals(check.jsonObject.getValue("p").jsonPrimitive.float, classifier.probability(features), 1e-4f)
        }
    }

    /** A test classifier: it marks a window as an advert by its phrases only (feature 384). */
    private val phrasesOnly = AdvertClassifier(FloatArray(389).also { it[384] = 20f }, -1f, 0.8f)
    private val finder = AdvertFinder(phrasesOnly) { FloatArray(384) }

    private fun cue(s: Int, e: Int, text: String) = Cue(s * 1000L, e * 1000L, text)

    @Test
    fun aRunOfAdvertPhrasesIsOnePartWithThePhrasesOwnEdges() {
        val show = List(20) { cue(it * 4, it * 4 + 4, "We talked about the history of bread.") }
        val ad = listOf(
            cue(80, 86, "This episode is brought to you by Acme."),
            cue(86, 92, "Visit acme.com/fish for a free trial, use code FISH."),
            cue(92, 98, "Terms apply. Sign up now, limited time offer."),
        )
        val after = List(30) { cue(98 + it * 4, 102 + it * 4, "Back to the bread and the ovens of Rome.") }
        val found = finder.find(show + ad + after, AdvertFinder.Episode("Bread Talk", "Ep 1", "", null))
        assertEquals(1, found.size)
        val part = found.single()
        assertEquals(SegmentKind.SPONSOR, part.kind)
        // The edges are phrases' own times, within the window round the advert.
        assertTrue(part.toString(), part.startMs in 60_000L..80_000L && part.endMs in 98_000L..120_000L)
    }

    /** A feed's cue can be longer than the window round its middle: it is judged on its own words. */
    @Test
    fun aLongPhraseIsInItsOwnWindow() {
        val long = cue(10, 55, "This episode is brought to you by Acme. Visit acme.com/fish, use code FISH, free trial, terms apply.")
        val found = finder.find(
            listOf(cue(0, 10, "Hello."), long, cue(55, 60, "Back to the show.")),
            AdvertFinder.Episode("Bread Talk", "Ep 1", "", null)
        )
        // Without its own words, the long phrase scored on "Back to the show." only, and the part ended at 10 s.
        assertEquals(55_000L, found.single().endMs)
    }

    @Test
    fun aShowsOwnPromotionIsSelfPromotion() {
        val description = AdvertText.Description(
            "Get 20% off on Club Fish with the code FISHMAS. Tickets for our tour are out now.",
            "Ep 1"
        )
        assertTrue(
            AdvertFinder.isSelfPromotion(
                "Join Club Fish, our fish club on patreon, with 20% off with the code FISHMAS",
                "No Such Thing As A Fish",
                description
            )
        )
        // Another company's advert does not name the show.
        assertEquals(
            false,
            AdvertFinder.isSelfPromotion("Shopify is the place to start your business, free trial", "No Such Thing As A Fish", description)
        )
    }

    @Test
    fun theLightScanTranscribesTheEdgesTheMusicAndTheComparesFinds() {
        // Music from 30 min for 20 s.
        val ranges = LightScan.ranges(
            HOUR,
            hourWithMusic(21),
            listOf(Segment(2_700_000, 2_760_000, SegmentKind.AD, SegmentSource.COMPARE))
        )
        assertEquals(0L, ranges.first().first)
        assertEquals(HOUR, ranges.last().last)
        assertTrue(ranges.toString(), ranges.any { HALF_HOUR in it })
        assertTrue(ranges.toString(), ranges.any { 2_730_000L in it })
        // Not the quiet middle of the show.
        assertTrue(ranges.toString(), ranges.none { 1_200_000L in it })
        assertTrue(ranges.sumOf { it.last - it.first } < HOUR / 2)
    }

    /** An hour of speech with [marks] marks of music (0.975 s each) from 30 minutes. */
    private fun hourWithMusic(marks: Int): MusicMap {
        val all = CharArray((HOUR / MusicMap.STEP_MS).toInt()) { 's' }
        for (i in 0 until marks) all[(HALF_HOUR / MusicMap.STEP_MS).toInt() + 2 + i] = 'm'
        return MusicMap(String(all))
    }

    @Test
    fun fourSecondsOfMusicMakeAMusicArea() {
        fun readsTheMiddle(marks: Int) = LightScan.ranges(HOUR, hourWithMusic(marks), emptyList()).any { HALF_HOUR in it }
        assertTrue(readsTheMiddle(4))
        assertFalse(readsTheMiddle(3))
    }

    @Test
    fun theModelRunsOnEverySecondWindowOfTheMusicMap() {
        val model = "smsmm.s".iterator()
        var runs = 0
        val marks = MusicMap.Builder()
        repeat(7) {
            marks.add {
                runs++
                model.next()
            }
        }
        // Each window that the model does not run on keeps the mark before it.
        assertEquals("ssmmssm", marks.build().marks)
        assertEquals(4, runs)
        assertEquals(7, marks.size)
    }

    @Test
    fun theMusicMapCountsSeconds() {
        val map = MusicMap("ssmmMs..")
        assertEquals(3, map.seconds(0, 8 * MusicMap.STEP_MS))
        assertEquals(1, map.seconds(4 * MusicMap.STEP_MS, 6 * MusicMap.STEP_MS))
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val HALF_HOUR = HOUR / 2
    }
}
