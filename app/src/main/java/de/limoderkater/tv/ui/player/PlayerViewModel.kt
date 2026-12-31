package de.limoderkater.tv.ui.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.HistoryEntity
import de.limoderkater.tv.data.db.RecordingEntity
import de.limoderkater.tv.data.db.SkipMarkerEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.ScheduleRepository
import de.limoderkater.tv.data.repo.StreamResolver
import de.limoderkater.tv.data.settings.AspectMode
import de.limoderkater.tv.data.settings.ExternalPlayer
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.NowNext
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.player.ExternalPlayers
import de.limoderkater.tv.player.PlaybackStatus
import de.limoderkater.tv.player.PlayerHub
import de.limoderkater.tv.player.SleepTimer
import de.limoderkater.tv.ui.PlayRequest
import de.limoderkater.tv.ui.PlayTarget
import de.limoderkater.tv.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class PlayerUi(
    val target: PlayTarget? = null,
    val channel: ChannelEntity? = null,
    val epg: NowNext = NowNext(null, null),
    val movie: VodEntity? = null,
    val episode: EpisodeEntity? = null,
    val nextEpisode: EpisodeEntity? = null,
    val recording: RecordingEntity? = null,
    val replay: Program? = null,
    val skip: SkipMarkerEntity? = null,
    /** Gesperrter Sender beim Umschalten: Bild bleibt schwarz, bis die PIN stimmt. */
    val locked: ChannelEntity? = null,
    val finished: Boolean = false,
    val numberInput: String = "",
    val aspect: AspectMode = AspectMode.FIT,
    val audioDelayMs: Int = 0,
) { val isLive: Boolean get() = target is PlayTarget.Live }

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val request: PlayRequest,
    private val catalog: CatalogRepository,
    private val epg: EpgRepository,
    private val profiles: ProfileRepository,
    private val resolver: StreamResolver,
    private val schedule: ScheduleRepository,
    private val settings: SettingsStore,
    val sleepTimer: SleepTimer,
    @AppScope private val appScope: CoroutineScope,
    hub: PlayerHub,
) : ViewModel() {
    val player = hub.main
    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui
    val favorites = profiles.favoriteKeys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val activeRecording: StateFlow<RecordingEntity?> = combine(schedule.recordings, _ui) { list, ui ->
        list.firstOrNull { it.channelKey == ui.channel?.key && it.status == de.limoderkater.tv.domain.RecordingStatus.LAEUFT }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Reihenfolge für Hoch/Runter und die eingeblendete Senderliste. */
    val zapKeys = MutableStateFlow<List<String>>(emptyList())
    private var zapJob: Job? = null
    private var numberJob: Job? = null
    private var tracker: Job? = null

    init {
        val target = request.target
        if (target != null) open(target)
        viewModelScope.launch {
            val s = settings.current()
            _ui.update { it.copy(aspect = s.aspectMode, audioDelayMs = s.audioDelayMs) }
        }
        viewModelScope.launch {
            while (true) { delay(30_000); refreshEpg() }
        }
        viewModelScope.launch {
            player.state.collect { state ->
                if (state.status == PlaybackStatus.ENDE && !_ui.value.isLive && !_ui.value.finished) onEnded()
            }
        }
    }

    private suspend fun refreshEpg() { _ui.value.channel?.takeIf { _ui.value.isLive }?.let { c -> val info = epg.nowNext(c); _ui.update { it.copy(epg = info) } } }

    fun open(target: PlayTarget) {
        saveProgress()
        request.target = target
        tracker?.cancel()
        _ui.update { PlayerUi(target = target, aspect = it.aspect, audioDelayMs = it.audioDelayMs) }
        viewModelScope.launch {
            when (target) {
                is PlayTarget.Live -> {
                    val channel = catalog.channel(target.channelKey) ?: return@launch
                    showChannel(channel)
                    // Läuft der Sender schon in der Vorschau, geht es ohne neuen Verbindungsaufbau weiter.
                    val previewing = player.state.value.let { it.isLive && it.title == channel.displayName && it.status == PlaybackStatus.SPIELT }
                    startLive(channel, reuse = previewing)
                    zapKeys.value = catalog.channelKeys(target.filter)
                }
                is PlayTarget.Replay -> {
                    val channel = catalog.channel(target.channelKey) ?: return@launch
                    _ui.update { it.copy(channel = channel, replay = target.program) }
                    play { resolver.catchup(channel, target.program) }
                }
                is PlayTarget.Movie -> {
                    val movie = catalog.vodItem(target.key) ?: return@launch
                    _ui.update { it.copy(movie = movie) }
                    play(resume(movie.key, target.fromStart)) { resolver.movie(movie) }
                    track()
                }
                is PlayTarget.Episode -> {
                    val episode = catalog.episode(target.key) ?: return@launch
                    val list = catalog.episodes(episode.seriesKey)
                    val series = catalog.vodItem(episode.seriesKey)
                    val skip = profiles.skipMarker(episode.seriesKey)
                    _ui.update { it.copy(movie = series, episode = episode, nextEpisode = list.getOrNull(list.indexOfFirst { e -> e.key == episode.key } + 1), skip = skip) }
                    play(resume(episode.key, target.fromStart)) { resolver.episode(episode) }
                    track()
                }
                is PlayTarget.Recording -> {
                    val item = schedule.recording(target.id) ?: return@launch
                    _ui.update { it.copy(recording = item) }
                    val url = if (item.path.startsWith("smb://")) android.net.Uri.encode(item.path, ":/") else android.net.Uri.fromFile(File(item.path)).toString()
                    play { Result.success(StreamRequest(url, item.title, item.channelName)) }
                }
            }
        }
    }

    private suspend fun play(startAt: Long = 0, resolve: suspend () -> Result<StreamRequest>) {
        val external = settings.current().externalPlayer
        if (external != ExternalPlayer.INTERN && openExternal(external, startAt, resolve)) { _ui.update { it.copy(finished = true) }; return }
        player.play(startAt, resolve)
    }

    private suspend fun openExternal(target: ExternalPlayer, startAt: Long, resolve: suspend () -> Result<StreamRequest>): Boolean {
        player.stop()
        return resolve().getOrNull()?.let { ExternalPlayers.open(context, target, it, startAt) } ?: false
    }

    /** Einmalige Übergabe aus dem Player-Menü. */
    fun handOver(target: ExternalPlayer, onFailed: () -> Unit) = viewModelScope.launch {
        val ui = _ui.value
        val position = player.state.value.positionMs
        val resolve: suspend () -> Result<StreamRequest> = {
            when {
                ui.replay != null -> resolver.catchup(ui.channel!!, ui.replay)
                ui.channel != null -> resolver.live(ui.channel)
                ui.episode != null -> resolver.episode(ui.episode)
                ui.movie != null -> resolver.movie(ui.movie)
                else -> Result.failure(IllegalStateException())
            }
        }
        if (openExternal(target, if (ui.isLive) 0 else position, resolve)) _ui.update { it.copy(finished = true) } else { onFailed(); player.reload() }
    }

    private suspend fun resume(key: String, fromStart: Boolean): Long =
        if (fromStart) 0 else profiles.history(key)?.takeIf { !it.completed }?.positionMs ?: 0

    // --- Live ---
    private suspend fun showChannel(channel: ChannelEntity) {
        _ui.update { it.copy(target = (it.target as? PlayTarget.Live)?.copy(channelKey = channel.key) ?: it.target, channel = channel, epg = epg.nowNext(channel), locked = null) }
    }

    private suspend fun startLive(channel: ChannelEntity, reuse: Boolean = false) {
        if (profiles.needsPin(channel)) { player.stop(); _ui.update { it.copy(locked = channel) }; return }
        if (!reuse || settings.current().externalPlayer != ExternalPlayer.INTERN) play { resolver.live(channel) }
        settings.update { if (it.lastChannelKey == channel.key) it else it.copy(previousChannelKey = it.lastChannelKey, lastChannelKey = channel.key) }
        profiles.saveHistory(HistoryEntity(0, channel.key, ContentKind.LIVE, title = channel.displayName, image = channel.logo))
    }

    fun unlock() = viewModelScope.launch { _ui.value.locked?.let { channel -> _ui.update { it.copy(locked = null) }; startLive(channel) } }
    suspend fun checkPin(pin: String): Boolean = profiles.checkPin(pin)

    fun zap(delta: Int) {
        val keys = zapKeys.value
        if (!_ui.value.isLive || keys.isEmpty()) return
        val index = keys.indexOf(_ui.value.channel?.key)
        switchTo(keys[(index + delta).mod(keys.size)])
    }

    /** Anzeige sofort, Stream erst nach kurzer Pause: schnelles Durchschalten bleibt flüssig. */
    fun switchTo(key: String) {
        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            val channel = catalog.channel(key) ?: return@launch
            showChannel(channel)
            delay(280)
            startLive(channel)
        }
    }

    fun lastChannel() = viewModelScope.launch {
        val key = settings.current().previousChannelKey
        if (_ui.value.isLive && key.isNotEmpty()) catalog.visibleChannel(key)?.let { switchTo(it.key) }
    }

    fun digit(value: Int) {
        if (!_ui.value.isLive) return
        val input = (_ui.value.numberInput + value).takeLast(5)
        _ui.update { it.copy(numberInput = input) }
        numberJob?.cancel()
        numberJob = viewModelScope.launch { delay(1_600); commitNumber() }
    }

    fun commitNumber(): Boolean {
        val number = _ui.value.numberInput.toIntOrNull() ?: return false
        numberJob?.cancel()
        _ui.update { it.copy(numberInput = "") }
        viewModelScope.launch { catalog.channelByNumber(number)?.let { switchTo(it.key) } }
        return true
    }

    suspend fun channel(key: String): ChannelEntity? = catalog.channel(key)
    suspend fun nowNext(channel: ChannelEntity): NowNext = epg.nowNext(channel)
    fun toggleFavorite() = viewModelScope.launch { _ui.value.channel?.let { profiles.toggleFavorite(it.key, ContentKind.LIVE) } }

    fun toggleRecording(onMessage: (String) -> Unit) = viewModelScope.launch {
        val channel = _ui.value.channel ?: return@launch
        val running = schedule.activeRecording(channel.key)
        if (running != null) { schedule.stop(running.id); onMessage(context.getString(R.string.aufnahme_beendet)) }
        else { val item = schedule.recordNow(channel, _ui.value.epg.now); onMessage(context.getString(R.string.aufnahme_gestartet, item.title)) }
    }

    /** „Von Anfang": laufende Sendung per Replay neu starten. */
    fun restartProgram() { val ui = _ui.value; val program = ui.epg.now; if (ui.channel?.hasCatchup == true && program != null) open(PlayTarget.Replay(ui.channel.key, program)) }

    // --- Filme und Serien ---
    private fun track() {
        tracker = viewModelScope.launch { while (true) { delay(5_000); saveProgress() } }
    }

    private fun saveProgress(ended: Boolean = false) {
        val ui = _ui.value
        val state = player.state.value
        val movie = ui.movie ?: return
        if (state.durationMs <= 0 || state.positionMs < 5_000) return
        // Der Abspann zählt nicht mehr als „weiter schauen".
        val done = ended || state.positionMs > state.durationMs * 0.94
        val episode = ui.episode
        val entry = if (episode != null) HistoryEntity(
            0, episode.key, ContentKind.EPISODE, movie.key, movie.title, context.getString(R.string.staffel_folge, episode.season, episode.number),
            episode.image.ifEmpty { movie.backdrop.ifEmpty { movie.poster } }, state.positionMs, state.durationMs, completed = done,
        ) else HistoryEntity(0, movie.key, ContentKind.MOVIE, "", movie.title, movie.year, movie.backdrop.ifEmpty { movie.poster }, state.positionMs, state.durationMs, completed = done)
        // Bewusst außerhalb des ViewModel-Scopes: Der letzte Stand muss auch beim Schließen ankommen.
        persist(entry)
    }

    private fun persist(entry: HistoryEntity) { appScope.launch { profiles.saveHistory(entry) } }

    private fun onEnded() {
        saveProgress(ended = true)
        val next = _ui.value.nextEpisode
        if (next != null && settings.state.value.autoplayNext) open(PlayTarget.Episode(next.key, fromStart = true)) else _ui.update { it.copy(finished = true) }
    }

    fun playNext() { saveProgress(ended = true); _ui.value.nextEpisode?.let { open(PlayTarget.Episode(it.key)) } }

    /** Marken gelten für die ganze Serie und werden mit der Fernbedienung an der laufenden Folge gesetzt. */
    fun markIntro(start: Boolean) = viewModelScope.launch {
        val series = _ui.value.episode?.seriesKey ?: return@launch
        val position = player.state.value.positionMs
        val old = _ui.value.skip ?: SkipMarkerEntity(series, 0, 0)
        val marker = if (start) old.copy(introStartMs = position, introEndMs = if (old.introEndMs > position) old.introEndMs else 0) else old.copy(introEndMs = position)
        profiles.saveSkipMarker(marker)
        _ui.update { it.copy(skip = marker) }
    }

    // --- Bild und Ton ---
    fun setAspect(mode: AspectMode) { _ui.update { it.copy(aspect = mode) }; viewModelScope.launch { settings.update { it.copy(aspectMode = mode) } } }
    fun cycleAspect(): AspectMode = AspectMode.entries.let { it[(_ui.value.aspect.ordinal + 1) % it.size] }.also(::setAspect)

    fun changeAudioDelay(delta: Int) {
        val value = (_ui.value.audioDelayMs + delta).coerceIn(-1_000, 1_000)
        _ui.update { it.copy(audioDelayMs = value) }
        player.setAudioDelay(value)
        viewModelScope.launch { settings.update { it.copy(audioDelayMs = value) } }
    }

    fun close() { saveProgress(); player.stop() }
    override fun onCleared() { close() }
}
