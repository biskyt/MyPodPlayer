package com.biskyt.mypodplayer.lab

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File

/** One button runs every test; the log shows as it goes; Share sends the report file. */
class MainActivity : Activity() {
    private var report: File? = null
    private var start: () -> Unit = {}

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) = start()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val text = TextView(this).apply { setTextIsSelectable(true); textSize = 12f; setPadding(24, 24, 24, 24) }
        val scroll = ScrollView(this).apply { addView(text) }
        val run = Button(this).apply { this.text = "Run all tests" }
        val adverts = Button(this).apply { this.text = "Advert test: 13 whole episodes on 6 hosts (over an hour)" }
        val share = Button(this).apply { this.text = "Share the report"; isEnabled = false }
        adverts.setOnClickListener {
            run.isEnabled = false
            adverts.isEnabled = false
            text.text = "Keep this screen open, on Wi-Fi. It downloads each episode twice (about 2.5 GB in all) and deletes each after its test.\n"
            Thread {
                val file = Lab(this) { line -> runOnUiThread { text.append(line + "\n"); scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) } } }.runAdverts()
                runOnUiThread {
                    report = file
                    share.isEnabled = true
                    run.isEnabled = true
                    adverts.isEnabled = true
                }
            }.start()
        }
        start = {
            run.isEnabled = false
            text.text = "Unplug the phone for the battery figures. Keep this screen open: the tests take several minutes.\n"
            Thread {
                val file = Lab(this) { line -> runOnUiThread { text.append(line + "\n"); scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) } } }.run()
                runOnUiThread {
                    report = file
                    share.isEnabled = true
                    run.isEnabled = true
                }
            }.start()
        }
        run.setOnClickListener {
            // Android's recogniser asks for the microphone permission, also when it reads a file.
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                start()
            } else {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
        }
        share.setOnClickListener {
            val file = report ?: return@setOnClickListener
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
                addView(run)
                addView(adverts)
                addView(share)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            },
        )
    }
}
