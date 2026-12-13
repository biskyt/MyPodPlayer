package com.biskyt.mypodplayer.lab

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Two buttons start a test in [LabService], which goes on with the screen off. The log shows while this screen is open,
 * and Share sends the report file when the test ends.
 */
class MainActivity : Activity() {
    private lateinit var text: TextView
    private lateinit var scroll: ScrollView
    private lateinit var buttons: List<Button>
    private lateinit var share: Button
    private var pending: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply { setTextIsSelectable(true); textSize = 12f; setPadding(24, 24, 24, 24) }
        scroll = ScrollView(this).apply { addView(text) }
        val run = Button(this).apply { this.text = "Run all tests" }
        val adverts = Button(this).apply { this.text = "Advert test 2: 10 new episodes, Whisper-Tiny (about 1 hour)" }
        val copies = Button(this).apply { this.text = "Second-download test: 10 episodes, 6 copies each (about 20 min)" }
        share = Button(this).apply { this.text = "Share the report" }
        buttons = listOf(run, adverts, copies)
        run.setOnClickListener { begin(LabService.ALL) }
        adverts.setOnClickListener { begin(LabService.ADVERTS) }
        copies.setOnClickListener { begin(LabService.DOWNLOADS) }
        share.setOnClickListener {
            val file = LabService.report ?: return@setOnClickListener
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Share the report"))
        }
        // Android 15 and later draw the app under the system bars: keep the buttons clear of them.
        setContentView(
            LinearLayout(this).apply {
                ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
                orientation = LinearLayout.VERTICAL
                buttons.forEach(::addView)
                addView(share)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            },
        )
    }

    override fun onStart() {
        super.onStart()
        text.text = synchronized(LabService.log) { LabService.log.lines().filter(::shown).joinToString("\n") }.ifEmpty {
            "The tests go on with the screen off or with another app open. A notification shows while one runs.\n" +
                "Stay on Wi-Fi. The advert test downloads about 2.5 GB.\n"
        }
        LabService.listener = { line -> runOnUiThread { if (line.isEmpty()) refresh() else append(line) } }
        refresh()
    }

    override fun onStop() {
        LabService.listener = null
        super.onStop()
    }

    /** The raw data lines go only to the report: thousands of them would slow the screen. */
    private fun shown(line: String) = !RAW.containsMatchIn(line)

    private fun append(line: String) {
        if (!shown(line)) return
        text.append(line + "\n")
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun refresh() {
        buttons.forEach { it.isEnabled = !LabService.running }
        share.isEnabled = !LabService.running && LabService.report != null
    }

    /** Asks for the notification permission, and for the microphone (Android's recogniser needs it, also for a file). */
    private fun begin(action: String) {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            if (action == LabService.ALL) add(Manifest.permission.RECORD_AUDIO)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (wanted.isEmpty()) {
            go(action)
        } else {
            pending = action
            requestPermissions(wanted.toTypedArray(), 1)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        pending?.let(::go)
        pending = null
    }

    private fun go(action: String) {
        text.text = ""
        LabService.start(this, action)
        buttons.forEach { it.isEnabled = false }
        share.isEnabled = false
    }
}

private val RAW = Regex("^(B |T |Marks |Loud |Reference )")
