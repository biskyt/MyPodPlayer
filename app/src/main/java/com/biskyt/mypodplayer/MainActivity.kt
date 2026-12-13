package com.biskyt.mypodplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import com.biskyt.mypodplayer.player.PlayerConnection
import com.biskyt.mypodplayer.ui.AppRoot
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var connection: PlayerConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as PodApp).container
        connection = PlayerConnection(this)
        setContent { AppRoot(container, connection) }
        askForNotifications()
        // A repair for data from before the one list: each download is in the queue. Only when the app opens, not
        // each time WorkManager starts the app's process for a download or a scan.
        if (savedInstanceState == null) {
            container.scope.launch {
                container.queueAllDownloads()
                container.removeOldModels()
                container.removeLeftovers()
            }
        }
    }

    /**
     * Android 13 and later show the notifications of downloads, scans and the player only with this permission. It is
     * asked for once: a "no" is kept, and Android does not ask again.
     */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("asked", MODE_PRIVATE)
        if (prefs.getBoolean("notifications", false)) return
        prefs.edit { putBoolean("notifications", true) }
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onStart() {
        super.onStart()
        connection.connect()
    }

    override fun onStop() {
        connection.release()
        super.onStop()
    }
}
