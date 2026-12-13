package com.biskyt.mypodplayer.lab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * One button starts the lab's run in [LabService], which goes on with the screen off. The log shows while this screen
 * is open. At the end, the report is in the Download folder and the run stops.
 */
class MainActivity : Activity() {
    private lateinit var text: TextView
    private lateinit var scroll: ScrollView
    private lateinit var start: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply { setTextIsSelectable(true); textSize = 12f; setPadding(24, 24, 24, 24) }
        scroll = ScrollView(this).apply { addView(text) }
        start = Button(this).apply {
            this.text = "Start the tests (about 1 hour 30 min)"
            setOnClickListener { begin() }
        }
        // Android 15 and later draw the app under the system bars: keep the button clear of them.
        setContentView(
            LinearLayout(this).apply {
                ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    insets
                }
                orientation = LinearLayout.VERTICAL
                addView(start)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            },
        )
    }

    override fun onStart() {
        super.onStart()
        text.text = synchronized(LabService.log) { LabService.log.lines().filter(::shown).joinToString("\n") }.ifEmpty {
            "The tests: the second-download test (10 episodes, 7 copies each), then advert test 2 (10 episodes).\n" +
                "They go on with the screen off or with another app open. A notification shows while they run.\n" +
                "Stay on Wi-Fi: they download about 5 GB. The report is written to Download/Speech lab as the run goes.\n"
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
        start.isEnabled = !LabService.running
        LabService.report?.let { append(if (LabService.running) "The report is written to $it as the run goes." else "\nSaved: $it") }
    }

    /**
     * Asks for the notification permission first (Android 13 and later), and for unrestricted battery use, so that
     * Samsung does not stop a long run.
     */
    @SuppressLint("BatteryLife")
    private fun begin() {
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needed) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) else go()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = go()

    private fun go() {
        text.text = ""
        LabService.start(this)
        start.isEnabled = false
    }
}

private val RAW = Regex("^(B |T |Marks |Loud |Reference )")
