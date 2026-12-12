package com.biskyt.mypodplayer.lab

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File

/** One button runs every test; the log shows as it goes; Share sends the report file. */
class MainActivity : Activity() {
    private var report: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val text = TextView(this).apply { setTextIsSelectable(true); textSize = 12f; setPadding(24, 24, 24, 24) }
        val scroll = ScrollView(this).apply { addView(text) }
        val run = Button(this).apply { this.text = "Run all tests" }
        val share = Button(this).apply { this.text = "Share the report"; isEnabled = false }
        run.setOnClickListener {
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
        share.setOnClickListener {
            val file = report ?: return@setOnClickListener
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Share the report"))
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(run)
                addView(share)
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            },
        )
    }
}
