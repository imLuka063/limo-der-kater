package de.limoderkater.tv.player

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import de.limoderkater.tv.data.settings.ExternalPlayer
import de.limoderkater.tv.domain.StreamRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/** Passt die Bildwiederholrate des Fernsehers an die Bildrate des Streams an (AFR). */
object FrameRateMatcher {
    /** Wählt aus den Raten gleicher Auflösung die mit dem kleinsten Rest beim ganzzahligen Vielfachen. */
    fun best(rates: List<Float>, fps: Float): Float? = rates
        .map { rate -> rate to run { val n = Math.round(rate / fps).coerceAtLeast(1); abs(rate / n - fps) } }
        .filter { it.second < 0.05f }
        .minWithOrNull(compareBy({ (it.second * 100).toInt() }, { it.first }))?.first

    fun apply(activity: Activity, fps: Float) {
        if (fps <= 0) return
        @Suppress("DEPRECATION") val display = activity.windowManager.defaultDisplay
        val current = display.mode
        val modes = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
        val target = best(modes.map { it.refreshRate }, fps) ?: return
        val mode = modes.first { it.refreshRate == target }
        if (mode.modeId != current.modeId) set(activity, mode.modeId)
    }

    fun reset(activity: Activity) = set(activity, 0)

    private fun set(activity: Activity, id: Int) {
        val attributes = activity.window.attributes
        if (attributes.preferredDisplayModeId != id) { attributes.preferredDisplayModeId = id; activity.window.attributes = attributes }
    }
}

/** Übergabe an VLC, MX Player oder eine beliebige andere Player-App. */
object ExternalPlayers {
    fun open(context: Context, player: ExternalPlayer, request: StreamRequest, positionMs: Long = 0): Boolean {
        val packages = when (player) {
            ExternalPlayer.VLC -> listOf("org.videolan.vlc")
            ExternalPlayer.MX_PLAYER -> listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad")
            else -> listOf(null)
        }
        return packages.any { name ->
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(request.url), "video/*").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("title", request.title).putExtra("position", positionMs.toInt())
            if (name == "org.videolan.vlc") intent.putExtra("position", positionMs)
            name?.let(intent::setPackage)
            val headers = request.headers + listOfNotNull(request.userAgent?.let { "User-Agent" to it })
            if (headers.isNotEmpty()) {
                intent.putExtra("headers", headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
                intent.putExtra(android.provider.Browser.EXTRA_HEADERS, Bundle().apply { headers.forEach { (k, v) -> putString(k, v) } })
            }
            try { context.startActivity(intent); true } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }
        }
    }
}

/** App-weiter Sleep-Timer; läuft beim Umschalten und Verlassen des Players weiter. */
@Singleton
class SleepTimer @Inject constructor(private val hub: PlayerHub, @de.limoderkater.tv.di.AppScope private val scope: CoroutineScope) {
    private val _endsAt = MutableStateFlow(0L)
    val endsAt: StateFlow<Long> = _endsAt
    private val _fired = MutableStateFlow(0)
    /** Ändert sich, sobald der Timer abgelaufen ist. */
    val fired: StateFlow<Int> = _fired
    private var job: Job? = null

    fun set(minutes: Int) {
        job?.cancel()
        _endsAt.value = if (minutes <= 0) 0 else System.currentTimeMillis() + minutes * 60_000L
        if (minutes > 0) job = scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            delay(minutes * 60_000L)
            hub.main.pause()
            _endsAt.value = 0
            _fired.value++
        }
    }
    companion object { val OPTIONS = listOf(0, 15, 30, 60, 90, 120) }
}
