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
import android.graphics.Color
import android.view.View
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
    private lateinit var decode: Button
    private var decodeOnly = false

    /** Says whether the phone must stay on Wi-Fi: large, at the top. */
    private lateinit var wifi: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        text = TextView(this).apply { setTextIsSelectable(true); textSize = 12f; setPadding(24, 24, 24, 24) }
        scroll = ScrollView(this).apply { addView(text) }
        wifi = TextView(this).apply { textSize = 20f; setPadding(24, 24, 24, 24) }
        start = Button(this).apply {
            this.text = "Start the scan test (about 1 hour)"
            setOnClickListener {
                decodeOnly = false
                begin()
            }
        }
        decode = Button(this).apply {
            this.text = "Start the decode test, part 2 (about 6 min, 50 MB)"
            setOnClickListener {
                decodeOnly = true
                begin()
            }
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
                addView(wifi)
                addView(decode)
                addView(start)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            },
        )
    }

    override fun onStart() {
        super.onStart()
        // A run that Android stopped goes on after its last finished step.
        if (!LabService.running && LabState(this).unfinished) LabService.start(this)
        text.text = synchronized(LabService.log) { LabService.log.lines().filter(::shown).joinToString("\n") }.ifEmpty {
            "The scan test: where a scan's time and battery go, step by step, on 10 episodes.\n" +
                "First every download: the models (160 MB) and 10 episodes, 2 copies each (about 1.5 GB, stay on Wi-Fi). " +
                "Then the scans, with no network. A large note at the top says when Wi-Fi can go.\n" +
                "For true battery numbers, take the phone OFF the charger, with 50% or more.\n" +
                "The test goes on with the screen off. If Android stops it, it goes on after the last finished step.\n" +
                "The report is written to Download/Speech lab as the run goes: share that file when the run ends.\n"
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
        decode.isEnabled = !LabService.running
        wifi.visibility = if (LabService.running) View.VISIBLE else View.GONE
        if (LabService.downloadsDone) {
            wifi.text = "ALL DOWNLOADS ARE DONE.\nIt is safe to turn off Wi-Fi and leave home."
            wifi.setBackgroundColor(Color.rgb(0x1B, 0x5E, 0x20))
        } else {
            wifi.text = "Downloads are running.\nStay on Wi-Fi until this says that all downloads are done."
            wifi.setBackgroundColor(Color.rgb(0x8E, 0x24, 0x24))
        }
        wifi.setTextColor(Color.WHITE)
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
        LabService.start(this, decodeOnly)
        start.isEnabled = false
        decode.isEnabled = false
    }
}

private val RAW = Regex("^(T |Marks |Reference |Found )")
