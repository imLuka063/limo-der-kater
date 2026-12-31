package de.limoderkater.tv.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.session.MediaSession
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.network.HttpClients
import de.limoderkater.tv.data.recording.SmbShare
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.DecoderMode
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.StreamRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

enum class PlaybackStatus { LEER, LAEDT, SPIELT, PAUSE, ENDE, FEHLER }

data class TrackInfo(val id: String, val label: String, val selected: Boolean)

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.LEER,
    val error: String? = null,
    val reconnecting: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val isLive: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val pixelRatio: Float = 1f,
    val fps: Float = 0f,
    val bitrate: Long = 0,
    val videoCodec: String = "",
    val videoDecoder: String = "",
    val audioCodec: String = "",
    val audioChannels: Int = 0,
    val audioSampleRate: Int = 0,
    val droppedFrames: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val seekable: Boolean = false,
    val audioTracks: List<TrackInfo> = emptyList(),
    val textTracks: List<TrackInfo> = emptyList(),
) {
    val hasVideo: Boolean get() = width > 0 && height > 0
}

/**
 * Kapselt einen ExoPlayer mitsamt Wiederverbindung, Format-Ausweichlogik und Messwerten.
 * Alle Aufrufe erfolgen auf dem Hauptthread.
 */
@OptIn(UnstableApi::class)
class PlaybackController(
    private val context: Context,
    private val http: HttpClients,
    private val smb: SmbShare,
    private val settings: SettingsStore,
    private val primary: Boolean,
) {
    private data class EngineKey(val buffer: Int, val decoder: DecoderMode)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state
    private val _cues = MutableStateFlow<List<Cue>>(emptyList())
    val cues: StateFlow<List<Cue>> = _cues
    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<ExoPlayer?> = _player

    /** Wird bei jedem Neuaufbau erneut aufgerufen: Portale vergeben nur kurzlebige Adressen. */
    private var resolver: (suspend () -> Result<StreamRequest>)? = null
    private var request: StreamRequest? = null
    private var engineKey: EngineKey? = null
    private var session: MediaSession? = null
    private var loadJob: Job? = null
    private var retryJob: Job? = null
    private var ticker: Job? = null
    private var counter = ByteCounter()
    private var retries = 0
    private var useFallback = false
    private var forceHls = false
    private var startPosition = 0L
    private var muted = false
    private var speed = 1f

    @Volatile private var audioDelay = settings.state.value.audioDelayMs
    fun setAudioDelay(ms: Int) { audioDelay = ms }

    fun play(startAt: Long = 0, resolve: suspend () -> Result<StreamRequest>) {
        resolver = resolve
        retries = 0
        useFallback = false
        forceHls = false
        startPosition = startAt
        audioDelay = settings.state.value.audioDelayMs
        _state.value = PlaybackState(status = PlaybackStatus.LAEDT)
        load()
    }

    private fun load() {
        loadJob?.cancel()
        retryJob?.cancel()
        loadJob = scope.launch {
            val result = resolver?.invoke() ?: return@launch
            result.onSuccess { start(it) }.onFailure { error ->
                _player.value?.stop()
                // Auch die Adresssuche kann kurz scheitern, z. B. direkt nach dem Aufwachen der Box.
                if (retries < 2 && error.cause is java.io.IOException) retry()
                else _state.update { it.copy(status = PlaybackStatus.FEHLER, error = error.message, reconnecting = false) }
            }
        }
    }

    private fun start(stream: StreamRequest) {
        request = stream
        counter = ByteCounter()
        val player = engine()
        val url = if (useFallback) stream.fallbackUrl ?: stream.url else stream.url
        val item = MediaItem.Builder().setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(stream.title).setArtist(stream.subtitle.ifEmpty { null }).build())
            .setMimeType(if (forceHls) MimeTypes.APPLICATION_M3U8 else guessMime(url))
            .build()
        val extractors = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            // IPTV-Sender beginnen oft mitten in einer Bildgruppe.
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
        val source = DefaultMediaSourceFactory(LimoDataSourceFactory(context, http, smb, stream, counter), extractors).createMediaSource(item)
        _state.update { it.copy(title = stream.title, subtitle = stream.subtitle, isLive = stream.isLive, error = null) }
        if (startPosition > 0) player.setMediaSource(source, startPosition) else player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true
        player.setPlaybackSpeed(speed)
        startTicker()
    }

    private fun engine(): ExoPlayer {
        val s = settings.state.value
        val key = EngineKey(s.bufferMs, s.decoderMode)
        _player.value?.let { if (key == engineKey) return it else releasePlayer() }
        engineKey = key
        val player = build(s)
        player.volume = if (muted) 0f else 1f
        _player.value = player
        if (primary) session = MediaSession.Builder(context, player).setId("limo").build()
        return player
    }

    private fun build(s: AppSettings): ExoPlayer {
        val target = s.bufferMs
        val memory = context.getSystemService(ActivityManager::class.java)
        // Höchstens ein Viertel des App-Speichers für den Puffer, bei Multi-Screen je Fenster deutlich weniger.
        val bytes = (memory.largeMemoryClass * 1024L * 1024L / if (primary) 4 else 14).coerceIn(12L shl 20, 128L shl 20).toInt()
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(target, target + target / 2, minOf(2_000, target / 2), minOf(4_000, target))
            .setTargetBufferBytes(bytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val player = ExoPlayer.Builder(context, LimoRenderersFactory(context, s.decoderMode) { audioDelay })
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), primary)
            .setHandleAudioBecomingNoisy(primary)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(s.audioLanguage.ifBlank { null })
            .setPreferredTextLanguage(s.subtitleLanguage.ifBlank { null })
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, s.subtitleLanguage.isBlank())
            .build()
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        player.setVideoFrameMetadataListener { presentationTimeUs, _, _, _ -> frames.add(presentationTimeUs) }
        return player
    }

    private val frames = FrameRateMeter { fps -> scope.launch { _state.update { it.copy(fps = fps) } } }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) { retries = 0; startPosition = 0; _state.update { it.copy(reconnecting = false, error = null) } }
            // Live-Streams enden nicht: Der Server hat die Verbindung geschlossen.
            if (playbackState == Player.STATE_ENDED && request?.isLive == true) { retry(); return }
            refreshStatus()
        }
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = refreshStatus()
        override fun onVideoSizeChanged(videoSize: VideoSize) =
            _state.update { it.copy(width = videoSize.width, height = videoSize.height, pixelRatio = videoSize.pixelWidthHeightRatio.takeIf { r -> r > 0 } ?: 1f) }
        override fun onTracksChanged(tracks: Tracks) =
            _state.update { it.copy(audioTracks = tracks.infos(C.TRACK_TYPE_AUDIO), textTracks = tracks.infos(C.TRACK_TYPE_TEXT)) }
        override fun onCues(cueGroup: CueGroup) { _cues.value = cueGroup.cues }
        override fun onPlayerError(error: PlaybackException) = handle(error)
    }

    private val analytics = object : AnalyticsListener {
        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
            frames.reset()
            _state.update { it.copy(videoCodec = codecName(format.sampleMimeType), fps = if (format.frameRate > 0) format.frameRate else 0f) }
        }
        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) =
            _state.update { it.copy(audioCodec = codecName(format.sampleMimeType), audioChannels = format.channelCount.coerceAtLeast(0), audioSampleRate = format.sampleRate.coerceAtLeast(0)) }
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
            _state.update { it.copy(videoDecoder = decoderName) }
        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) =
            _state.update { it.copy(droppedFrames = it.droppedFrames + droppedFrames) }
    }

    private fun refreshStatus() {
        val player = _player.value ?: return
        _state.update {
            it.copy(
                status = when (player.playbackState) {
                    Player.STATE_BUFFERING -> PlaybackStatus.LAEDT
                    Player.STATE_READY -> if (player.playWhenReady) PlaybackStatus.SPIELT else PlaybackStatus.PAUSE
                    Player.STATE_ENDED -> PlaybackStatus.ENDE
                    else -> if (it.status == PlaybackStatus.FEHLER || it.reconnecting) it.status else PlaybackStatus.LEER
                },
            )
        }
        positions()
    }

    private fun handle(error: PlaybackException) {
        val current = request ?: return
        LogBuch.fehler("Player", "${error.errorCodeName} bei ${current.url}", error)
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            _player.value?.run { seekToDefaultPosition(); prepare() }
            return
        }
        if (!current.isLive) startPosition = _player.value?.currentPosition ?: 0
        val formatProblem = error.errorCode in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        // Reihenfolge: gleiche Adresse als HLS lesen, dann Ausweichadresse, dann normal neu verbinden.
        if (formatProblem && !forceHls && !useFallback && guessMime(current.url) == null) { forceHls = true; load(); return }
        if (current.fallbackUrl != null && !useFallback && (formatProblem || retries >= 1 || error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)) {
            forceHls = false; useFallback = true; load(); return
        }
        val temporary = error.errorCode in 2000..2999 && error.errorCode != PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED
        val limit = if (current.isLive) 6 else 3
        if ((temporary || current.isLive) && retries < limit) retry()
        else _state.update { it.copy(status = PlaybackStatus.FEHLER, error = message(error), reconnecting = false) }
    }

    private fun retry() {
        retryJob?.cancel()
        val wait = (500L shl retries.coerceAtMost(5)).coerceAtMost(10_000)
        retries++
        _state.update { it.copy(status = PlaybackStatus.LAEDT, reconnecting = true) }
        if (retries > 8) { _state.update { it.copy(status = PlaybackStatus.FEHLER, error = context.getString(R.string.fehler_stream_beendet), reconnecting = false) }; return }
        retryJob = scope.launch { delay(wait); load() }
    }

    private fun message(error: PlaybackException): String = context.getString(
        when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> R.string.fehler_verbindung
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.fehler_zeit
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> R.string.fehler_stream_abgelehnt
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> R.string.fehler_nicht_gefunden
            in 3000..3999 -> R.string.fehler_stream_format
            in 4000..4999 -> R.string.fehler_decoder
            in 5000..5999 -> R.string.fehler_ton
            else -> R.string.fehler_wiedergabe
        },
    )

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            var lastBytes = counter.total
            var lastTime = System.nanoTime()
            var tick = 0
            while (true) {
                delay(500)
                positions()
                if (++tick % 6 == 0) {
                    val now = System.nanoTime()
                    val bytes = counter.total
                    val rate = ((bytes - lastBytes).coerceAtLeast(0) * 8 * 1_000_000_000.0 / (now - lastTime)).toLong()
                    lastBytes = bytes; lastTime = now
                    _state.update { it.copy(bitrate = if (it.bitrate == 0L) rate else (it.bitrate + rate) / 2) }
                }
            }
        }
    }

    private fun positions() {
        val player = _player.value ?: return
        _state.update {
            it.copy(
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0,
                bufferedMs = player.totalBufferedDuration,
                seekable = player.isCurrentMediaItemSeekable,
            )
        }
    }

    fun togglePause() { _player.value?.run { if (playWhenReady) pause() else resume() } }
    fun pause() { _player.value?.pause() }
    fun resume() {
        val player = _player.value ?: return
        // Nach dem Anhalten im Hintergrund neu verbinden: live an die aktuelle Stelle, sonst an die gemerkte.
        if (player.playbackState == Player.STATE_IDLE) reload() else player.play()
    }

    /** App im Hintergrund: Verbindung trennen, Position behalten. */
    fun suspendPlayback() {
        loadJob?.cancel(); retryJob?.cancel()
        _player.value?.run { if (request?.isLive != true) startPosition = currentPosition; stop() }
    }
    fun reload() { retries = 0; if (request?.isLive != true) _player.value?.currentPosition?.takeIf { it > 0 }?.let { startPosition = it }; _state.update { it.copy(status = PlaybackStatus.LAEDT, error = null) }; load() }

    fun seekTo(ms: Long) {
        _player.value?.run {
            val end = duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
            seekTo(ms.coerceIn(0, end))
        }
        positions()
    }

    fun setMuted(value: Boolean) { muted = value; _player.value?.volume = if (value) 0f else 1f }
    fun setSpeed(value: Float) { speed = value; _player.value?.setPlaybackSpeed(value) }

    fun selectAudio(id: String) = select(C.TRACK_TYPE_AUDIO, id)

    /** null schaltet Untertitel aus. */
    fun selectText(id: String?) {
        val player = _player.value ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, id == null).build()
        if (id != null) select(C.TRACK_TYPE_TEXT, id) else _cues.value = emptyList()
    }

    private fun select(type: Int, id: String) {
        val player = _player.value ?: return
        val (group, track) = id.split(':').map { it.toInt() }
        val target = player.currentTracks.groups.getOrNull(group)?.takeIf { it.type == type } ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(target.mediaTrackGroup, track)).build()
    }

    private fun Tracks.infos(type: Int): List<TrackInfo> = groups.flatMapIndexed { index, group ->
        if (group.type != type) emptyList() else (0 until group.length).filter { group.isTrackSupported(it) }.map { track ->
            val format = group.getTrackFormat(track)
            val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.GERMAN) }
            val details = if (type == C.TRACK_TYPE_AUDIO) listOfNotNull(codecName(format.sampleMimeType).ifEmpty { null }, channelName(format.channelCount)) else emptyList()
            val name = listOfNotNull(language, format.label?.takeIf { it != language }).joinToString(" – ").ifEmpty { context.getString(R.string.spur_nummer, track + 1 + index) }
            TrackInfo("$index:$track", (listOf(name) + details).joinToString(" · "), group.isTrackSelected(track))
        }
    }

    fun stop() {
        resolver = null
        request = null
        loadJob?.cancel(); retryJob?.cancel(); ticker?.cancel()
        _player.value?.run { stop(); clearMediaItems() }
        _cues.value = emptyList()
        _state.value = PlaybackState()
    }

    private fun releasePlayer() {
        session?.release(); session = null
        _player.value?.run { removeListener(listener); release() }
        _player.value = null
    }

    /** Gibt Decoder und Speicher frei; ein späteres play() baut den Player neu auf. */
    fun release() { stop(); releasePlayer() }
    fun destroy() { release(); scope.cancel() }

    companion object {
        fun codecName(mime: String?): String = when (mime) {
            null -> ""
            MimeTypes.VIDEO_H264 -> "H.264"
            MimeTypes.VIDEO_H265 -> "H.265"
            MimeTypes.VIDEO_AV1 -> "AV1"
            MimeTypes.VIDEO_VP9 -> "VP9"
            MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_AC3 -> "Dolby Digital"
            MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital+"
            MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L2 -> "MPEG-Audio"
            else -> mime.substringAfter('/').uppercase()
        }
        fun channelName(count: Int): String? = when (count) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> if (count > 0) "$count" else null }
    }
}

/** Bestimmt die Bildrate aus Bildzeitstempeln, weil MPEG-TS sie meist nicht angibt. */
class FrameRateMeter(private val onRate: (Float) -> Unit) {
    private val times = LongArray(48)
    private var count = 0
    private var last = 0f

    @Synchronized fun reset() { count = 0; last = 0f }

    @Synchronized fun add(timeUs: Long) {
        if (count > 0 && abs(timeUs - times[count - 1]) > 500_000) count = 0
        times[count++] = timeUs
        if (count == times.size) {
            val span = times[count - 1] - times[0]
            count = 0
            if (span > 0) {
                val raw = (times.size - 1) * 1_000_000f / span
                val rate = KNOWN.minBy { abs(it - raw) }.takeIf { abs(it - raw) < 0.6f } ?: raw
                if (rate != last) { last = rate; onRate(rate) }
            }
        }
    }

    companion object { val KNOWN = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f) }
}

/** Ein gemeinsamer Hauptplayer für Vorschau und Vollbild (nahtloser Wechsel, nur eine Verbindung) plus Zusatzplayer. */
@Singleton
class PlayerHub @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: HttpClients,
    private val smb: SmbShare,
    private val settings: SettingsStore,
) {
    val main: PlaybackController by lazy { PlaybackController(context, http, smb, settings, primary = true) }
    fun create(): PlaybackController = PlaybackController(context, http, smb, settings, primary = false)
}
