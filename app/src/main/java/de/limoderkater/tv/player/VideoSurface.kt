package de.limoderkater.tv.player

import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import de.limoderkater.tv.data.settings.AspectMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Zielgröße des Bildes in Pixeln für das gewählte Format. */
fun videoRect(mode: AspectMode, videoWidth: Int, videoHeight: Int, pixelRatio: Float, boxWidth: Int, boxHeight: Int): Pair<Int, Int> {
    if (videoWidth <= 0 || videoHeight <= 0 || boxWidth <= 0 || boxHeight <= 0) return boxWidth to boxHeight
    val width = videoWidth * pixelRatio
    val height = videoHeight.toFloat()
    val fit = min(boxWidth / width, boxHeight / height)
    return when (mode) {
        AspectMode.STRETCH -> boxWidth to boxHeight
        AspectMode.FIT -> (width * fit).roundToInt() to (height * fit).roundToInt()
        AspectMode.ORIGINAL -> min(1f, fit).let { (width * it).roundToInt() to (height * it).roundToInt() }
        AspectMode.ZOOM -> max(boxWidth / width, boxHeight / height).let { (width * it).roundToInt() to (height * it).roundToInt() }
        AspectMode.BREITBILD -> min(boxWidth / 16f, boxHeight / 9f).let { (16 * it).roundToInt() to (9 * it).roundToInt() }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(controller: PlaybackController, aspect: AspectMode, modifier: Modifier = Modifier, subtitles: Boolean = true) {
    val player by controller.player.collectAsStateWithLifecycle()
    val state by controller.state.collectAsStateWithLifecycle()
    val cues by controller.cues.collectAsStateWithLifecycle()
    Box(modifier, contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { SurfaceView(it).apply { keepScreenOn = true } },
            modifier = Modifier.layout { measurable, constraints ->
                val (w, h) = videoRect(aspect, state.width, state.height, state.pixelRatio, constraints.maxWidth, constraints.maxHeight)
                val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place((constraints.maxWidth - w) / 2, (constraints.maxHeight - h) / 2)
                }
            },
            update = { view ->
                val old = view.tag as? androidx.media3.exoplayer.ExoPlayer
                if (old !== player) {
                    old?.clearVideoSurfaceView(view)
                    player?.setVideoSurfaceView(view)
                    view.tag = player
                }
            },
            onRelease = { view -> (view.tag as? androidx.media3.exoplayer.ExoPlayer)?.clearVideoSurfaceView(view) },
        )
        if (subtitles) {
            AndroidView(
                factory = { SubtitleView(it).apply { setUserDefaultStyle(); setUserDefaultTextSize() } },
                modifier = Modifier.fillMaxSize(),
                update = { it.setCues(cues) },
            )
        }
    }
}
