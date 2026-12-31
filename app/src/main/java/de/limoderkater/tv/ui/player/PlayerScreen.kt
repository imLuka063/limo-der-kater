package de.limoderkater.tv.ui.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.limoderkater.tv.MainActivity
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Zeit
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.settings.AspectMode
import de.limoderkater.tv.data.settings.ExternalPlayer
import de.limoderkater.tv.player.FrameRateMatcher
import de.limoderkater.tv.player.PlaybackController
import de.limoderkater.tv.player.PlaybackState
import de.limoderkater.tv.player.PlaybackStatus
import de.limoderkater.tv.player.SleepTimer
import de.limoderkater.tv.player.VideoSurface
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Fortschritt
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.Marke
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.PinDialog
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.components.rememberJetzt
import de.limoderkater.tv.ui.components.ziffer
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.delay
import java.util.Locale

private enum class Einblendung { KEINE, LEISTE, SENDER }
private enum class Menue { TON, UNTERTITEL, FORMAT, TIMER, MEHR, VERSATZ, EXTERN, TEMPO }

fun AspectMode.label() = when (this) {
    AspectMode.ORIGINAL -> R.string.format_original
    AspectMode.FIT -> R.string.format_fit
    AspectMode.BREITBILD -> R.string.format_breitbild
    AspectMode.ZOOM -> R.string.format_zoom
    AspectMode.STRETCH -> R.string.format_stretch
}

@Composable
fun PlayerScreen(app: AppViewModel, activity: MainActivity, onBack: () -> Unit, onGuide: () -> Unit, vm: PlayerViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val state by vm.player.state.collectAsStateWithLifecycle()
    val pip by activity.inPip.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val sleepEnd by vm.sleepTimer.endsAt.collectAsStateWithLifecycle()
    var overlay by remember { mutableStateOf(Einblendung.LEISTE) }
    var menu by remember { mutableStateOf<Menue?>(null) }
    var stats by remember { mutableStateOf(false) }
    // Jede Taste verlängert die Einblendung.
    var activityCount by remember { mutableIntStateOf(0) }
    val root = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    var seekStep by remember { mutableIntStateOf(0) }
    var pendingSeek by remember { mutableLongStateOf(-1) }

    DisposableEffect(Unit) {
        activity.fullscreen = true
        onDispose { activity.fullscreen = false; FrameRateMatcher.reset(activity); vm.close() }
    }
    LaunchedEffect(ui.finished) { if (ui.finished) onBack() }
    LaunchedEffect(Unit) { if (app.playRequest.target == null) onBack() }
    LaunchedEffect(state.fps, settings.frameRateMatching) { if (settings.frameRateMatching && state.fps > 0) FrameRateMatcher.apply(activity, state.fps) }
    LaunchedEffect(ui.channel?.key, ui.episode?.key) { overlay = Einblendung.LEISTE; activityCount++ }
    LaunchedEffect(overlay, activityCount, menu, state.status) {
        if (overlay == Einblendung.LEISTE && menu == null && state.status != PlaybackStatus.PAUSE) { delay(5_000); overlay = Einblendung.KEINE }
    }
    // Nach dem Ausblenden nimmt die Bildfläche wieder alle Tasten entgegen.
    LaunchedEffect(overlay, menu) { if (overlay != Einblendung.SENDER && menu == null) { delay(30); runCatching { root.requestFocus() } } }
    // Mehrere schnelle Sprünge zusammenfassen, sonst puffert jeder einzelne neu.
    LaunchedEffect(pendingSeek) { if (pendingSeek >= 0) { delay(450); vm.player.seekTo(pendingSeek); pendingSeek = -1; seekStep = 0 } }

    fun seek(direction: Int) {
        if (!state.seekable) return
        seekStep++
        val step = when { seekStep > 16 -> 120_000L; seekStep > 6 -> 30_000L; else -> 10_000L }
        val from = if (pendingSeek >= 0) pendingSeek else state.positionMs
        pendingSeek = (from + direction * step).coerceIn(0, state.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        overlay = Einblendung.LEISTE
    }

    BackHandler {
        when {
            overlay != Einblendung.KEINE && state.status != PlaybackStatus.FEHLER -> overlay = Einblendung.KEINE
            else -> onBack()
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
            val native = event.nativeKeyEvent
            val down = native.action == KeyEvent.ACTION_DOWN
            activityCount++
            val code = native.keyCode
            if (overlay == Einblendung.SENDER && code !in GLOBAL) return@onPreviewKeyEvent false
            val digit = ziffer(code)
            if (digit != null && ui.isLive) { if (down && native.repeatCount == 0) vm.digit(digit); return@onPreviewKeyEvent true }
            val inControls = overlay == Einblendung.LEISTE
            when (code) {
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) vm.zap(1); ui.isLive }
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) vm.zap(-1); ui.isLive }
                KeyEvent.KEYCODE_LAST_CHANNEL, KeyEvent.KEYCODE_PROG_BLUE -> { if (down) vm.lastChannel(); true }
                KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_MEDIA_RECORD -> { if (down && ui.isLive) vm.toggleRecording(app::show); true }
                KeyEvent.KEYCODE_PROG_GREEN, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK -> { if (!down) menu = Menue.TON; true }
                KeyEvent.KEYCODE_PROG_YELLOW -> { if (!down) app.show(activity.getString(vm.cycleAspect().label())); true }
                KeyEvent.KEYCODE_CAPTIONS -> { if (!down) menu = Menue.UNTERTITEL; true }
                KeyEvent.KEYCODE_MENU -> { if (!down) menu = Menue.MEHR; true }
                KeyEvent.KEYCODE_INFO -> { if (!down) { if (inControls) stats = !stats; overlay = Einblendung.LEISTE }; true }
                KeyEvent.KEYCODE_GUIDE -> { if (!down) onGuide(); true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { if (down) { vm.player.togglePause(); overlay = Einblendung.LEISTE }; true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) vm.player.resume(); true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) vm.player.pause(); true }
                KeyEvent.KEYCODE_MEDIA_STOP -> { if (!down) onBack(); true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) seek(1); true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) seek(-1); true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down) if (ui.isLive) vm.zap(1) else vm.playNext(); true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (down) if (ui.isLive) vm.zap(-1) else vm.player.seekTo(0); true }
                else -> false
            }
        },
    ) {
        // Eigene Fokusebene für die reine Bildansicht.
        Box(
            Modifier.fillMaxSize().focusRequester(root).onPreviewKeyEvent { event ->
                val native = event.nativeKeyEvent
                val down = native.action == KeyEvent.ACTION_DOWN
                when (native.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> { if (down) if (ui.isLive) vm.zap(1) else { overlay = Einblendung.LEISTE; runCatching { controls.requestFocus() } }; true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        // Mit sichtbarer Leiste führt „Runter" zu den Knöpfen, sonst schaltet es weiter.
                        if (down) if (overlay == Einblendung.LEISTE && native.repeatCount == 0 && !ui.isLive) runCatching { controls.requestFocus() }
                        else if (ui.isLive) vm.zap(-1) else overlay = Einblendung.LEISTE
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) if (ui.isLive) overlay = Einblendung.SENDER else seek(-1); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) if (ui.isLive) { overlay = Einblendung.LEISTE; runCatching { controls.requestFocus() } } else seek(1); true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (native.action == KeyEvent.ACTION_UP) when {
                            vm.commitNumber() -> Unit
                            state.status == PlaybackStatus.FEHLER -> vm.player.reload()
                            ui.isLive -> if (overlay == Einblendung.LEISTE) runCatching { controls.requestFocus() } else overlay = Einblendung.LEISTE
                            else -> { vm.player.togglePause(); overlay = Einblendung.LEISTE }
                        }
                        true
                    }
                    else -> false
                }
            }.focusable().clickable(remember { MutableInteractionSource() }, null) { overlay = if (overlay == Einblendung.KEINE) Einblendung.LEISTE else Einblendung.KEINE },
        ) { VideoSurface(vm.player, ui.aspect, Modifier.fillMaxSize()) }

        if (!pip) {
            Mitte(ui, state)
            AnimatedVisibility(overlay == Einblendung.LEISTE, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(140)), exit = fadeOut(tween(200))) {
                Leiste(vm, ui, state, if (pendingSeek >= 0) pendingSeek else state.positionMs, controls, app::show) { menu = it }
            }
            if (stats && overlay != Einblendung.SENDER) Messwerte(state, settings.bufferMs)
            if (ui.numberInput.isNotEmpty()) Text(
                ui.numberInput, Modifier.align(Alignment.TopEnd).padding(Mass.RandSeite, Mass.RandOben).clip(RoundedCornerShape(10.dp)).background(Farben.Schleier).padding(horizontal = 20.dp, vertical = 8.dp),
                style = Typo.Riesig,
            )
            Ueberspringen(vm, ui, state, settings.skipIntroButton, overlay == Einblendung.LEISTE)
            if (overlay == Einblendung.SENDER) Senderliste(vm, ui.channel) { overlay = Einblendung.LEISTE; if (it != null) vm.switchTo(it) }
            if (sleepEnd > 0 && overlay == Einblendung.LEISTE) Row(Modifier.align(Alignment.TopEnd).padding(Mass.RandSeite, Mass.RandOben), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Bedtime, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.timer_bis, Zeit.uhrzeit(sleepEnd)), style = Typo.Klein)
            }
        }
    }
    FokusStart(root)

    ui.locked?.let { channel ->
        val wrong = stringResource(R.string.pin_falsch)
        PinDialog(stringResource(R.string.pin_fuer, channel.displayName), { if (vm.checkPin(it)) { vm.unlock(); null } else wrong }, onBack)
    }
    Menues(vm, ui, state, menu, stats, { menu = it }, { stats = !stats }, activity, app)
}

private val GLOBAL = setOf(KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_BLUE, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP)

@Composable
private fun BoxScope.Mitte(ui: PlayerUi, state: PlaybackState) {
    when (state.status) {
        PlaybackStatus.LAEDT -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Ladekreis(size = 48.dp)
            if (state.reconnecting) Text(stringResource(R.string.verbindet_neu), Modifier.padding(top = 14.dp), style = Typo.Text)
        }
        PlaybackStatus.FEHLER -> Column(Modifier.align(Alignment.Center).widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(if (ui.isLive) R.string.sender_nicht_verfuegbar else R.string.titel_nicht_verfuegbar), style = Typo.Titel, textAlign = TextAlign.Center)
            Text(state.error.orEmpty(), Modifier.padding(top = 8.dp), style = Typo.Text, color = Farben.TextLeise, textAlign = TextAlign.Center)
            Text(stringResource(if (ui.isLive) R.string.fehler_hinweis_live else R.string.fehler_hinweis_vod), Modifier.padding(top = 16.dp), style = Typo.Klein, color = Farben.TextSchwach, textAlign = TextAlign.Center)
        }
        PlaybackStatus.PAUSE -> Icon(Icons.Rounded.Pause, stringResource(R.string.pause), Modifier.align(Alignment.Center).size(72.dp))
        else -> Unit
    }
}

@Composable
private fun Leiste(vm: PlayerViewModel, ui: PlayerUi, state: PlaybackState, position: Long, controls: FocusRequester, onMessage: (String) -> Unit, onMenu: (Menue) -> Unit) {
    val now = rememberJetzt()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val recording by vm.activeRecording.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 0.35f to Farben.Schleier, 1f to Farben.Obsidian))
            .padding(start = Mass.RandSeite, end = Mass.RandSeite, top = 70.dp, bottom = Mass.RandOben),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ui.channel?.let { Senderlogo(it.logo, it.displayName, Modifier.size(84.dp, 56.dp)); Spacer(Modifier.width(18.dp)) }
            Column(Modifier.weight(1f)) {
                val program = ui.replay ?: ui.epg.now
                val title = when {
                    ui.channel != null -> program?.title ?: ui.channel.displayName
                    ui.movie != null -> ui.movie.title
                    else -> ui.recording?.title ?: state.title
                }
                Text(title, style = Typo.Titel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val line = when {
                    ui.channel != null -> listOfNotNull(
                        ui.channel.number.takeIf { it > 0 }?.let { "$it  ${ui.channel.displayName}" } ?: ui.channel.displayName,
                        program?.let { "${Zeit.uhrzeit(it.start)}–${Zeit.uhrzeit(it.end)}" }, if (ui.replay != null) stringResource(R.string.replay) else null,
                    )
                    ui.episode != null -> listOf(stringResource(R.string.staffel_folge, ui.episode.season, ui.episode.number), ui.episode.title)
                    else -> listOfNotNull(ui.movie?.year?.ifEmpty { null }, ui.recording?.channelName)
                }
                Text(line.joinToString(" · "), style = Typo.Text, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Zeit.uhrzeit(now), style = Typo.Abschnitt)
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (recording != null) Marke(stringResource(R.string.rec), Farben.Live, Farben.Obsidian)
                    if (state.hasVideo) Marke(aufloesung(state.height))
                    if (state.fps > 0) Marke(stringResource(R.string.fps, bildrate(state.fps)))
                    if (state.audioCodec.isNotEmpty()) Marke(listOfNotNull(state.audioCodec, PlaybackController.channelName(state.audioChannels)).joinToString(" "))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (ui.isLive) {
            ui.epg.now?.let { Fortschritt(it.progress(now)) }
            ui.epg.next?.let { Text(stringResource(R.string.danach, Zeit.uhrzeit(it.start), it.title), Modifier.padding(top = 8.dp), style = Typo.Klein, color = Farben.TextLeise, maxLines = 1) }
        } else if (state.durationMs > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Zeit.dauer(position), style = Typo.Klein)
                Fortschritt(position.toFloat() / state.durationMs, Modifier.weight(1f).padding(horizontal = 14.dp), height = 6.dp)
                Text("−" + Zeit.dauer(state.durationMs - position), style = Typo.Klein)
            }
        }
        Row(Modifier.padding(top = 12.dp).focusRequester(controls).focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.isLive) {
                Rundknopf(if (ui.channel?.key in favorites) Icons.Rounded.Star else Icons.Rounded.StarBorder, R.string.favorit) { vm.toggleFavorite() }
                Rundknopf(Icons.Rounded.FiberManualRecord, if (recording == null) R.string.jetzt_aufnehmen else R.string.aufnahme_stoppen, if (recording != null) Farben.Live else Farben.Text) { vm.toggleRecording(onMessage) }
            } else {
                Rundknopf(Icons.Rounded.Replay10, R.string.zurueckspulen) { vm.player.seekTo(state.positionMs - 10_000) }
                Rundknopf(if (state.status == PlaybackStatus.PAUSE) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, R.string.pause) { vm.player.togglePause() }
                Rundknopf(Icons.Rounded.Forward10, R.string.vorspulen) { vm.player.seekTo(state.positionMs + 10_000) }
                if (ui.nextEpisode != null) Rundknopf(Icons.Rounded.SkipNext, R.string.naechste_folge) { vm.playNext() }
            }
            Rundknopf(Icons.Rounded.Audiotrack, R.string.tonspur) { onMenu(Menue.TON) }
            Rundknopf(Icons.Rounded.Subtitles, R.string.untertitel) { onMenu(Menue.UNTERTITEL) }
            Rundknopf(Icons.Rounded.AspectRatio, R.string.bildformat) { onMenu(Menue.FORMAT) }
            Rundknopf(Icons.Rounded.Bedtime, R.string.sleep_timer) { onMenu(Menue.TIMER) }
            Rundknopf(Icons.Rounded.MoreHoriz, R.string.mehr) { onMenu(Menue.MEHR) }
        }
    }
}

@Composable
private fun Rundknopf(icon: ImageVector, label: Int, tint: Color = Farben.Text, onClick: () -> Unit) {
    Fokusflaeche(onClick, Modifier.size(52.dp, 44.dp), color = Farben.FlaecheHoch) { Icon(icon, stringResource(label), Modifier.align(Alignment.Center).size(24.dp), tint = tint) }
}

fun aufloesung(height: Int): String = when { height >= 2000 -> "4K"; height >= 1000 -> "1080p"; height >= 700 -> "720p"; height > 0 -> "${height}p"; else -> "" }
fun bildrate(fps: Float): String = if (fps % 1f < 0.01f) "${fps.toInt()}" else String.format(Locale.GERMAN, "%.2f", fps)

/** Technische Messwerte zum laufenden Stream. */
@Composable
private fun BoxScope.Messwerte(state: PlaybackState, targetMs: Int) {
    Column(Modifier.align(Alignment.TopStart).padding(Mass.RandSeite, Mass.RandOben).clip(RoundedCornerShape(10.dp)).background(Farben.Schleier).padding(16.dp).width(300.dp)) {
        val none = stringResource(R.string.unbekannt)
        @Composable fun zeile(label: Int, value: String) = de.limoderkater.tv.ui.components.Zeile(stringResource(label), value.ifEmpty { none }, Typo.Klein)
        zeile(R.string.wert_aufloesung, if (state.hasVideo) "${state.width} × ${state.height}" else "")
        zeile(R.string.wert_bildrate, if (state.fps > 0) stringResource(R.string.fps, bildrate(state.fps)) else "")
        zeile(R.string.wert_bitrate, if (state.bitrate > 0) stringResource(R.string.mbit, String.format(Locale.GERMAN, "%.1f", state.bitrate / 1_000_000.0)) else "")
        zeile(R.string.wert_video, state.videoCodec)
        zeile(R.string.wert_decoder, state.videoDecoder.removePrefix("OMX.").removePrefix("c2.").take(26))
        zeile(R.string.wert_audio, listOfNotNull(state.audioCodec.ifEmpty { null }, PlaybackController.channelName(state.audioChannels), state.audioSampleRate.takeIf { it > 0 }?.let { String.format(Locale.GERMAN, "%.1f kHz", it / 1000.0) }).joinToString(" "))
        zeile(R.string.wert_puffer, String.format(Locale.GERMAN, "%.1f s / %d s", state.bufferedMs / 1000.0, targetMs / 1000))
        zeile(R.string.wert_verworfen, "${state.droppedFrames}")
        Spacer(Modifier.height(8.dp))
        Fortschritt(state.bufferedMs.toFloat() / targetMs, color = if (state.bufferedMs < 1500) Farben.Live else Farben.Gut)
    }
}

@Composable
private fun BoxScope.Ueberspringen(vm: PlayerViewModel, ui: PlayerUi, state: PlaybackState, enabled: Boolean, raised: Boolean) {
    val skip = ui.skip
    val intro = enabled && skip != null && skip.introEndMs > skip.introStartMs && state.positionMs in skip.introStartMs until skip.introEndMs - 1_000
    val credits = ui.nextEpisode != null && state.durationMs > 0 && state.durationMs - state.positionMs < 25_000 && state.status == PlaybackStatus.SPIELT
    if (!intro && !credits) return
    val focus = remember { FocusRequester() }
    LimoKnopf(
        stringResource(if (intro) R.string.intro_ueberspringen else R.string.naechste_folge), { if (intro) vm.player.seekTo(skip!!.introEndMs) else vm.playNext() },
        Modifier.align(Alignment.BottomEnd).padding(end = Mass.RandSeite, bottom = if (raised) 200.dp else Mass.RandOben + 20.dp).focusRequester(focus), Icons.Rounded.SkipNext, primary = true,
    )
    FokusStart(focus, intro)
}

/** Senderliste über dem laufenden Bild. */
@Composable
private fun BoxScope.Senderliste(vm: PlayerViewModel, current: ChannelEntity?, onSelect: (String?) -> Unit) {
    val keys by vm.zapKeys.collectAsStateWithLifecycle()
    val index = remember(keys) { keys.indexOf(current?.key).coerceAtLeast(0) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (index - 3).coerceAtLeast(0))
    val focus = remember { FocusRequester() }
    val now = rememberJetzt()
    Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(400.dp).background(Brush.horizontalGradient(0f to Farben.Obsidian, 0.75f to Farben.Schleier, 1f to Color.Transparent))) {
        LazyColumn(state = list, contentPadding = PaddingValues(start = Mass.RandSeite, end = 50.dp, top = Mass.RandOben, bottom = Mass.RandOben), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(keys, key = { _, key -> key }) { i, key ->
                val row by produceState<Pair<ChannelEntity, String?>?>(null, key, now) { value = vm.channel(key)?.let { it to vm.nowNext(it).now?.title } }
                Fokusflaeche({ onSelect(key) }, Modifier.fillMaxWidth().height(54.dp).then(if (i == index) Modifier.focusRequester(focus) else Modifier)) {
                    row?.let { (channel, title) ->
                        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Senderlogo(channel.logo, channel.displayName, Modifier.size(50.dp, 36.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(channel.displayName, style = Typo.Eintrag, color = if (key == current?.key) Farben.Limo else Farben.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (title != null) Text(title, style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
    FokusStart(focus, keys.size)
}

@Composable
private fun Menues(vm: PlayerViewModel, ui: PlayerUi, state: PlaybackState, menu: Menue?, stats: Boolean, onMenu: (Menue?) -> Unit, onStats: () -> Unit, activity: MainActivity, app: AppViewModel) {
    val close = { onMenu(null) }
    val failed = stringResource(R.string.fehler_extern)
    when (menu) {
        null -> Unit
        Menue.TON -> MenuDialog(
            stringResource(R.string.tonspur),
            state.audioTracks.map { MenuPunkt(it.label, selected = it.selected) { vm.player.selectAudio(it.id) } } +
                MenuPunkt(stringResource(R.string.tonversatz), subtitle = stringResource(R.string.millisekunden, ui.audioDelayMs)) { onMenu(Menue.VERSATZ) }, close,
        )
        Menue.UNTERTITEL -> MenuDialog(
            stringResource(R.string.untertitel),
            listOf(MenuPunkt(stringResource(R.string.aus), selected = state.textTracks.none { it.selected }) { vm.player.selectText(null) }) +
                state.textTracks.map { MenuPunkt(it.label, selected = it.selected) { vm.player.selectText(it.id) } }, close,
        )
        Menue.FORMAT -> MenuDialog(stringResource(R.string.bildformat), AspectMode.entries.map { MenuPunkt(stringResource(it.label()), selected = it == ui.aspect) { vm.setAspect(it) } }, close)
        Menue.TIMER -> MenuDialog(
            stringResource(R.string.sleep_timer),
            SleepTimer.OPTIONS.map { MenuPunkt(if (it == 0) stringResource(R.string.aus) else stringResource(R.string.minuten, it)) { vm.sleepTimer.set(it) } }, close,
        )
        Menue.TEMPO -> MenuDialog(stringResource(R.string.tempo), listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).map { MenuPunkt(String.format(Locale.GERMAN, "%.2f×", it)) { vm.player.setSpeed(it) } }, close)
        Menue.EXTERN -> MenuDialog(
            stringResource(R.string.extern_oeffnen),
            listOf(ExternalPlayer.VLC to R.string.player_vlc, ExternalPlayer.MX_PLAYER to R.string.player_mx, ExternalPlayer.SYSTEM to R.string.player_system)
                .map { (player, title) -> MenuPunkt(stringResource(title)) { vm.handOver(player) { app.show(failed) } } }, close,
        )
        Menue.VERSATZ -> LimoDialog(close, 380.dp, Alignment.BottomCenter) {
            val focus = remember { FocusRequester() }
            Text(stringResource(R.string.tonversatz), style = Typo.Abschnitt)
            Text(stringResource(R.string.tonversatz_text), Modifier.padding(top = 4.dp, bottom = 14.dp), style = Typo.Klein, color = Farben.TextLeise)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LimoKnopf("−50", { vm.changeAudioDelay(-50) }, Modifier.focusRequester(focus))
                Text(stringResource(R.string.millisekunden, ui.audioDelayMs), Modifier.weight(1f), style = Typo.Abschnitt, textAlign = TextAlign.Center)
                LimoKnopf("+50", { vm.changeAudioDelay(50) })
            }
            FokusStart(focus)
        }
        Menue.MEHR -> MenuDialog(
            stringResource(R.string.mehr),
            buildList {
                if (ui.isLive) {
                    if (ui.channel?.hasCatchup == true && ui.epg.now != null) add(MenuPunkt(stringResource(R.string.von_anfang)) { vm.restartProgram() })
                    add(MenuPunkt(stringResource(R.string.letzter_sender)) { vm.lastChannel() })
                } else add(MenuPunkt(stringResource(R.string.tempo)) { onMenu(Menue.TEMPO) })
                if (ui.episode != null) {
                    add(MenuPunkt(stringResource(R.string.intro_start), subtitle = stringResource(R.string.intro_text)) { vm.markIntro(true) })
                    add(MenuPunkt(stringResource(R.string.intro_ende)) { vm.markIntro(false) })
                }
                add(MenuPunkt(stringResource(if (stats) R.string.messwerte_aus else R.string.messwerte_an), action = onStats))
                add(MenuPunkt(stringResource(R.string.tonversatz)) { onMenu(Menue.VERSATZ) })
                add(MenuPunkt(stringResource(R.string.bild_in_bild)) { if (!activity.enterPip()) app.show(activity.getString(R.string.fehler_pip)) })
                if (ui.recording == null) add(MenuPunkt(stringResource(R.string.extern_oeffnen)) { onMenu(Menue.EXTERN) })
                add(MenuPunkt(stringResource(R.string.neu_laden)) { vm.player.reload() })
            },
            close,
        )
    }
}
