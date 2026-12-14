package com.biskyt.mypodplayer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import com.biskyt.mypodplayer.PodApp
import com.biskyt.mypodplayer.R
import com.biskyt.mypodplayer.core.ads.Segment
import com.biskyt.mypodplayer.core.ads.SegmentKind
import com.biskyt.mypodplayer.core.ads.SegmentSource
import com.biskyt.mypodplayer.data.AnalysisState
import com.biskyt.mypodplayer.data.DownloadState
import com.biskyt.mypodplayer.data.EpisodeEntity
import com.biskyt.mypodplayer.data.ShowEntity
import com.biskyt.mypodplayer.player.LastPlayed
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.player.PlayerState
import com.biskyt.mypodplayer.testutil.DAY
import com.biskyt.mypodplayer.testutil.createUiComposeRule
import com.biskyt.mypodplayer.ui.theme.Ground
import com.biskyt.mypodplayer.ui.theme.PodTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * The Google Play listing's graphics and screenshots, drawn by the app itself, so that they always match it. They are
 * made only when asked for: `./gradlew :app:recordRoborazziDebug --tests '*StoreAssetsTest*' -PstoreAssets`. The files
 * go to store/ at the repository root (see store/README.md).
 *
 * Every podcast, episode and cover is made up here: no real show, host or artwork appears.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoreAssetsTest {
    @get:Rule
    val compose = createUiComposeRule()

    private val app = ApplicationProvider.getApplicationContext<PodApp>()
    private lateinit var connection: PlayerConnection
    private var playingId = 0L
    private var episodeId = 0L

    @OptIn(DelicateCoilApi::class)
    @Before
    fun setUp() {
        assumeTrue("Run with -PstoreAssets", System.getProperty("storeAssets") == "true")
        // Robolectric's native graphics decode images only on the main thread.
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(app).decoderCoroutineContext(Dispatchers.Main.immediate).build())
    }

    @After
    fun tearDown() = SingletonImageLoader.reset()

    // Phone: 1440 × 2560 (9:16).
    @Test
    @Config(qualifiers = "w360dp-h640dp-xxxhdpi")
    fun phone() = shots("phone", phone = true)

    // 7-inch tablet, upright: 1080 × 1920 (9:16), with two panes.
    @Test
    @Config(qualifiers = "w720dp-h1280dp-hdpi")
    fun tablet7() = shots("tablet-7")

    // 10-inch tablet, sideways: 2560 × 1440 (16:9), with the tabs at the side.
    @Test
    @Config(qualifiers = "w1280dp-h720dp-xhdpi")
    fun tablet10() = shots("tablet-10")

    // The Galaxy Z Fold's open screen, upright: 1588 × 1720. Not a Play size (Play takes 16:9 or 9:16 only).
    @Test
    @Config(qualifiers = "w794dp-h860dp-xhdpi")
    fun foldable() = shots("foldable")

    @Test
    @Config(qualifiers = "w1100dp-h1100dp-mdpi")
    fun icon() = graphic("icon-512", 256.dp, 256.dp) { Icon() }

    @Test
    @Config(qualifiers = "w1100dp-h1100dp-mdpi")
    fun featureGraphic() = graphic("feature-graphic-1024x500", 512.dp, 250.dp) { Feature() }

    /** The made-up podcasts, Up next in a fair order, and one episode part-way through. */
    @Suppress("LongMethod") // A list of demo episodes: one per line reads more easily than split up.
    private fun data() = runBlocking {
        val db = app.container.db
        val now = System.currentTimeMillis()
        val shows = SHOWS.associate { s ->
            s.title to db.shows().insert(
                ShowEntity(
                    feedUrl = "https://feeds.example/${s.file}",
                    title = s.title,
                    author = s.author,
                    description = s.about,
                    imageUrl = cover(s),
                    priority = s.priority,
                ),
            )
        }
        var guid = 0
        fun episode(
            show: String,
            title: String,
            daysAgo: Int,
            minutes: Int,
            download: DownloadState = DownloadState.DONE,
            analysis: AnalysisState = AnalysisState.DONE,
            segments: List<Segment> = emptyList(),
            played: Boolean = false,
            note: String? = null,
            progress: Float = 0f,
            description: String = "",
        ) = EpisodeEntity(
            showId = shows.getValue(show), guid = "${guid++}", title = title, description = description,
            audioUrl = "https://audio.example/$guid.mp3", publishedAt = now - daysAgo * DAY, durationMs = minutes * 60_000L,
            sizeBytes = minutes * 1_000_000L,
            downloadedBytes = if (download ==
                DownloadState.DONE
            ) {
                minutes * 1_000_000L
            } else {
                minutes * 400_000L
            },
            download = download, analysis = if (download == DownloadState.DONE) analysis else AnalysisState.NONE,
            analysisNote = note, analysisProgress = progress, segments = segments, played = played,
        )
        val queued = listOf(
            episode(
                TIDEPOOL,
                "The octopus who opened the jar",
                1,
                48,
                segments = listOf(
                    seg(0.0, 0.75, SegmentKind.INTRO, SegmentSource.REPEATED),
                    seg(6.2, 7.7, SegmentKind.AD, SegmentSource.COMPARE),
                    seg(24.0, 25.5, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT),
                    seg(40.0, 40.7, SegmentKind.PROMO, SegmentSource.TRANSCRIPT),
                    seg(47.2, 48.0, SegmentKind.OUTRO, SegmentSource.REPEATED),
                ),
                description = "How clever is an octopus? We meet the animal that solved a puzzle box in two minutes.",
            ),
            episode(TRAINS, "Overnight to the north coast", 2, 62, analysis = AnalysisState.RUNNING, note = "Transcript", progress = 0.6f),
            episode(
                PHYSICS,
                "Why toast lands butter side down",
                3,
                41,
                segments = listOf(
                    seg(0.0, 0.5, SegmentKind.INTRO, SegmentSource.REPEATED),
                    seg(12.0, 13.5, SegmentKind.AD, SegmentSource.COMPARE),
                    seg(13.5, 14.2, SegmentKind.AD, SegmentSource.COMPARE),
                    seg(29.5, 30.6, SegmentKind.SPONSOR, SegmentSource.TRANSCRIPT),
                ),
                description = "A table, a slice of toast and a high-speed camera. Ruth and Dev test the oldest rule in the " +
                    "kitchen, then ask a physicist where the butter really goes.",
            ),
            episode(ATLAS, "Islands that moved", 1, 37, download = DownloadState.RUNNING),
            episode(TIDEPOOL, "A reef at night", 8, 52),
            episode(HALF_TIME, "Ninety minutes, three stories", 2, 58),
            episode(ARCHIVE, "Letters found in a piano", 4, 33),
            episode(NIGHT_SHIFT, "The last bus driver", 5, 27),
            episode(GARDEN, "Seeds to save this winter", 6, 24),
        )
        val ids = db.episodes().insertAll(queued)
        // More of one show, for its page: two played, one not.
        db.episodes().insertAll(
            listOf(
                episode(PHYSICS, "How fast does a fridge forget?", 15, 45, played = true, download = DownloadState.NONE),
                episode(PHYSICS, "The physics of a perfect pancake flip", 22, 50, played = true, download = DownloadState.NONE),
                episode(PHYSICS, "Can you hear a teaspoon think?", 29, 39, download = DownloadState.NONE),
            ),
        )
        app.container.queue.replaceAll(ids)
        playingId = ids[0]
        episodeId = ids[2]
    }

    /** The player as if [playingId] plays now, 21 minutes in: no player service runs in this test. */
    private fun play() {
        LastPlayed.set(app, playingId)
        connection = PlayerConnection(app)
        @Suppress("UNCHECKED_CAST")
        val state = PlayerConnection::class.java.getDeclaredField("state").apply { isAccessible = true }
            .get(connection) as MutableStateFlow<PlayerState>
        state.value = PlayerState(episodeId = playingId, playing = true, positionMs = 21 * 60_000L, durationMs = 48 * 60_000L)
    }

    private fun seg(fromMin: Double, toMin: Double, kind: SegmentKind, source: SegmentSource) =
        Segment((fromMin * 60_000).toLong(), (toMin * 60_000).toLong(), kind, source)

    /** Runs the main thread until [done]. */
    private fun idleUntil(timeoutMs: Long = 10_000, done: () -> Boolean) = compose.waitUntil(timeoutMs) {
        ShadowLooper.idleMainLooper()
        done()
    }

    private fun waitFor(text: String) = idleUntil { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    /** Gives the covers and the blurred background time to load and draw. */
    private fun settle() {
        repeat(20) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        compose.waitForIdle()
    }

    private fun shoot(dir: String, name: String) {
        settle()
        val path = "$OUT/screenshots/$dir/$name.png"
        captureScreenRoboImage(path)
        flatten(path)
    }

    private fun clickText(text: String, notTab: Boolean = false) {
        var matcher = hasText(text)
        if (notTab) matcher = matcher and !SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        waitFor(text)
        compose.onAllNodes(matcher)[0].performClick()
    }

    /** Each screen in the order that the listing shows them. */
    private fun shots(dir: String, phone: Boolean = false) {
        data()
        play()
        compose.setContent { AppRoot(app.container, connection) }
        waitFor("Why toast lands butter side down")
        shoot(dir, "1-up-next")
        var n = 2
        if (phone) {
            // The mini player: the lowest of the playing episode's titles.
            val titles = compose.onAllNodes(hasText("The octopus who opened the jar"))
            val mini = titles.fetchSemanticsNodes().withIndex().maxBy { it.value.boundsInRoot.top }.index
            titles[mini].performClick()
            waitFor("Playing from Up next")
            shoot(dir, "${n++}-now-playing")
            compose.onAllNodes(hasContentDescription("Close the player"))[0].performClick()
            settle()
        }
        clickText("Why toast lands butter side down")
        waitFor("Play next")
        shoot(dir, "${n++}-episode")
        compose.onAllNodes(hasContentDescription("Back"))[0].performClick()
        clickText("Podcasts")
        waitFor(HALF_TIME)
        if (phone) shoot(dir, "${n++}-podcasts")
        clickText(PHYSICS)
        waitFor("All played")
        shoot(dir, "${n++}-podcast")
        compose.onAllNodes(hasText("Settings") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))[0].performClick()
        waitFor("Advert scans")
        shoot(dir, "${n++}-settings")
        clickText("Podcasts")
        clickText(PHYSICS)
        clickText("Settings", notTab = true)
        waitFor("Podcast Settings")
        // The sheet from its top: its priority and advert choices.
        compose.onAllNodes(hasText("Podcast Settings"))[0].performScrollTo()
        shoot(dir, "${n++}-podcast-settings")
    }

    /** [width] × [height] in dp, each exactly 2 px: half the pixel size that the store asks for. */
    private fun graphic(name: String, width: Dp, height: Dp, content: @Composable () -> Unit) {
        compose.setContent {
            PodTheme {
                CompositionLocalProvider(LocalDensity provides Density(2f, 1f)) {
                    Box(Modifier.requiredSize(width, height).testTag(name)) { content() }
                }
            }
        }
        settle()
        val path = "$OUT/graphics/$name.png"
        compose.onNodeWithTag(name).captureRoboImage(path)
        // Play's icon can be transparent. The feature graphic must not be (24-bit).
        if (name != "icon-512") flatten(path)
    }

    /** The launcher icon, full-bleed: Play rounds the corners itself. The icon's safe middle 72 of 108 fills it. */
    @Composable
    private fun Icon() {
        Box(Modifier.fillMaxSize().background(colorResource(R.color.icon_background)).clipToBounds()) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                null,
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = 108f / 72
                    scaleY = 108f / 72
                },
            )
        }
    }

    /** The icon, the name and two lines at the left; three of the made-up covers, tilted, at the right. */
    @Composable
    private fun Feature() {
        Row(
            Modifier.fillMaxSize().background(Ground).padding(start = 32.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))) { Icon() }
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    fontSize = 30.sp,
                    color = Color.White
                )
                Text("Automatic playlist management by priority", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Automatic ad detection and skipping, using local AI",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(Modifier.width(166.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                // The middle cover last, so that it is on top.
                val covers = remember { listOf(SHOWS[0], SHOWS[1], SHOWS[2]).map { coverBitmap(it).asImageBitmap() } }
                listOf(Triple(covers[0], -48, -8f), Triple(covers[1], 48, 8f), Triple(covers[2], 0, 0f)).forEach { (cover, x, turn) ->
                    val size = if (x == 0) 104.dp else 82.dp
                    Image(
                        cover,
                        null,
                        Modifier.offset(x = x.dp).size(size).rotate(turn).clip(RoundedCornerShape(14.dp)),
                    )
                }
            }
        }
    }

    /** A made-up show's cover, saved as a file for the app to load as it loads a feed's. */
    private fun cover(s: DemoShow): String {
        val file = File(app.filesDir, "demo-art/${s.file}.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { coverBitmap(s).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return "file://${file.absolutePath}"
    }

    /** Two colours, a large circle and the title: original art, made here. */
    private fun coverBitmap(s: DemoShow): Bitmap {
        val size = 600f
        val bitmap = Bitmap.createBitmap(size.toInt(), size.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, size, size, s.from, s.to, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, size, size, paint)
        paint.shader = null
        paint.color = s.mark
        paint.alpha = 210
        canvas.drawCircle(size * 0.72f, size * 0.32f, size * 0.22f, paint)
        paint.alpha = 90
        canvas.drawCircle(size * 0.2f, size * 0.85f, size * 0.32f, paint)
        paint.alpha = 255
        paint.color = android.graphics.Color.WHITE
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textSize = 64f
        var y = size * 0.58f
        s.title.uppercase().split(" ").fold(mutableListOf<String>()) { lines, word ->
            if (lines.isNotEmpty() && paint.measureText(lines.last() + " " + word) < size * 0.84f) {
                lines[lines.lastIndex] = lines.last() + " " + word
            } else {
                lines += word
            }
            lines
        }.forEach { line ->
            canvas.drawText(line, size * 0.08f, y, paint)
            y += 70f
        }
        return bitmap
    }

    /** Rewrites a PNG without its alpha channel. */
    private fun flatten(path: String) {
        val file = File(path)
        if (!file.exists()) return
        val bitmap = BitmapFactory.decodeFile(path).copy(Bitmap.Config.ARGB_8888, true)
        bitmap.setHasAlpha(false)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private class DemoShow(
        val title: String,
        val author: String,
        val about: String,
        val priority: Int,
        val from: Int,
        val to: Int,
        val mark: Int,
    ) {
        val file = title.lowercase().replace(Regex("[^a-z]+"), "-")
    }

    private companion object {
        const val OUT = "../store"
        const val TIDEPOOL = "The Tidepool Hour"
        const val TRAINS = "Slow Trains Home"
        const val PHYSICS = "Kitchen Table Physics"
        const val ATLAS = "Pocket Atlas"
        const val HALF_TIME = "Half-Time Talk"
        const val ARCHIVE = "The Quiet Archive"
        const val NIGHT_SHIFT = "Night Shift Stories"
        const val GARDEN = "Small Garden Radio"

        private fun rgb(hex: Long) = hex.toInt()

        val SHOWS = listOf(
            DemoShow(
                TIDEPOOL,
                "Mara Quinn",
                "Strange and wonderful life at the edge of the sea.",
                2,
                rgb(0xFF0B4F6C),
                rgb(0xFF01BAEF),
                rgb(0xFFFFD166)
            ),
            DemoShow(TRAINS, "Owen Hart", "Long train journeys, told slowly.", 3, rgb(0xFF3D2C8D), rgb(0xFF916BBF), rgb(0xFFF9C74F)),
            DemoShow(
                PHYSICS,
                "Ruth Adeyemi and Dev Patel",
                "Big science with things from your kitchen.",
                1,
                rgb(0xFFE76F51),
                rgb(0xFFF4A261),
                rgb(0xFF264653)
            ),
            DemoShow(
                ATLAS,
                "Lena Ortiz",
                "Small stories about the shape of the world.",
                3,
                rgb(0xFF2A9D8F),
                rgb(0xFF8AB17D),
                rgb(0xFFE9C46A)
            ),
            DemoShow(
                HALF_TIME,
                "Sam Clarke",
                "Football talk for the half-time break.",
                4,
                rgb(0xFF1D3557),
                rgb(0xFF457B9D),
                rgb(0xFFE63946)
            ),
            DemoShow(
                ARCHIVE,
                "Ivy Moreau",
                "Objects from the past and the people who kept them.",
                3,
                rgb(0xFF5F0F40),
                rgb(0xFF9A031E),
                rgb(0xFFFB8B24)
            ),
            DemoShow(
                NIGHT_SHIFT,
                "Theo Banks",
                "Stories from people who work while you sleep.",
                5,
                rgb(0xFF10002B),
                rgb(0xFF3C096C),
                rgb(0xFF9D4EDD)
            ),
            DemoShow(GARDEN, "Priya Shah", "Ten minutes a week for a small garden.", 4, rgb(0xFF386641), rgb(0xFF6A994E), rgb(0xFFF2E8CF)),
        )
    }
}
