package com.biskyt.mypodplayer.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Android Auto gets small pictures from the phone, not web addresses (the owner, 2026-12-29). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtProviderTest {
    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private val db get() = app.container.db

    private fun picture(size: Int): String {
        val file = File.createTempFile("cover", ".png")
        file.outputStream().use { Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(file).toString()
    }

    /** The picture at [uri]. Robolectric's pipe is a file with no wait for its writer: the first reads can find it empty. */
    private fun read(uri: Uri): Bitmap {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }?.let { return it }
            check(System.currentTimeMillis() < end) { "No picture at $uri" }
            Thread.sleep(20)
        }
    }

    @Test
    fun theCarGetsASmallCopyOfThePicture() = runBlocking {
        val url = picture(2_000)
        val id = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", imageUrl = url))
        val uri = CarLibrary(app.container).item("${CarLibrary.SHOW}$id")!!.mediaMetadata.artworkUri!!
        assertEquals("content", uri.scheme)
        val copy = read(uri)
        assertTrue(copy.width in 1..1_000)
        // The clear picture has a white background: a JPEG would make it black.
        assertEquals(Color.WHITE, copy.getPixel(5, 5))
        // The copy stays on the phone: the picture itself is not read again.
        assertTrue(File(Uri.parse(url).path!!).delete())
        // Nor does a new picture in the feed take the old one from the car.
        db.shows().update(db.shows().get(id)!!.copy(imageUrl = picture(64)))
        assertTrue(read(uri).width in 1..1_000)
    }

    /** An episode with no picture of its own has its podcast's. */
    @Test
    fun anEpisodeUsesItsPodcastsPicture() = runBlocking {
        val id = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", imageUrl = picture(64)))
        val show = db.shows().get(id)!!
        val episode = EpisodeEntity(id = 7, showId = id, guid = "e", title = "e", audioUrl = "https://a.example/e.mp3", publishedAt = 1)
        assertEquals(ArtProvider.uriOf(app, show), ArtProvider.uriOf(app, episode, show))
    }

    /** Another app cannot find the user's podcasts by a try of each number. */
    @Test
    fun aWrongCodeGivesNothing() = runBlocking {
        val id = db.shows().insert(ShowEntity(feedUrl = "https://a.example/rss", title = "A", imageUrl = picture(64)))
        val right = ArtProvider.uriOf(app, db.shows().get(id)!!)!!
        val wrong = right.buildUpon().path("show/$id/${"0".repeat(32)}").build()
        assertThrows(FileNotFoundException::class.java) { app.contentResolver.openInputStream(wrong) }
        Unit
    }
}
