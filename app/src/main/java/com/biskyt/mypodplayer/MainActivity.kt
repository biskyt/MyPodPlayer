package com.biskyt.mypodplayer

import android.Manifest
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import com.biskyt.mypodplayer.player.CarLibrary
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
        // Once: a turn of the phone or an open of the Fold makes the screen again with the same intent.
        if (savedInstanceState == null) playSearch(intent)
        // Repairs for older data, only when the app opens, not each time WorkManager starts the app's process: each
        // download is in Up next, and each episode in Up next downloads (1.0.1, the owner: nothing in Up next streams).
        if (savedInstanceState == null) {
            container.scope.launch {
                container.queueAllDownloads()
                container.downloadUpNext()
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        playSearch(intent)
    }

    /** A voice search ("Play Off Menu on MyPodPlayer") plays the episode that it finds (`CarLibrary.search`). */
    private fun playSearch(intent: Intent?) {
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val query = intent.getStringExtra(SearchManager.QUERY).orEmpty()
        val container = (application as PodApp).container
        container.scope.launch {
            val id = CarLibrary(container).search(query) ?: return@launch
            runOnUiThread { connection.play(id) }
        }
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
