package de.limoderkater.tv

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.ComponentActivity
import dagger.hilt.android.AndroidEntryPoint
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.player.PlaybackStatus
import de.limoderkater.tv.player.PlayerHub
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.LimoApp
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var hub: PlayerHub
    @Inject lateinit var settings: SettingsStore
    @Inject lateinit var profiles: ProfileRepository

    private val app: AppViewModel by viewModels()
    val inPip = MutableStateFlow(false)

    /** Vom Player gesetzt, solange ein Vollbild läuft. */
    var fullscreen = false
    private var pausedByStop = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LimoApp(app, this) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (settings.state.value.pictureInPicture) enterPip()
    }

    fun enterPip(): Boolean {
        val state = hub.main.state.value
        if (!fullscreen || state.status == PlaybackStatus.LEER || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        val ratio = if (state.hasVideo) Rational((state.width * state.pixelRatio).toInt(), state.height) else Rational(16, 9)
        // Android erlaubt nur Seitenverhältnisse zwischen 1:2,39 und 2,39:1.
        val safe = if (ratio.toFloat() in 0.42f..2.38f) ratio else Rational(16, 9)
        return runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(safe).build()) }.getOrDefault(false)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
    }

    override fun onStart() {
        super.onStart()
        if (pausedByStop) { pausedByStop = false; hub.main.resume() }
    }

    override fun onStop() {
        super.onStop()
        profiles.lock()
        // Verbindung und Decoder freigeben; viele Anbieter erlauben nur einen gleichzeitigen Stream.
        if (hub.main.state.value.status in setOf(PlaybackStatus.SPIELT, PlaybackStatus.LAEDT)) {
            pausedByStop = true
            hub.main.suspendPlayback()
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent) }

    override fun onDestroy() {
        if (isFinishing) hub.main.release()
        super.onDestroy()
    }
}
