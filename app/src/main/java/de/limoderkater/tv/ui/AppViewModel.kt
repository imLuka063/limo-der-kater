package de.limoderkater.tv.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.ScheduleRepository
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.data.update.UpdateInfo
import de.limoderkater.tv.data.update.UpdateManager
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.player.SleepTimer
import de.limoderkater.tv.work.RecordingService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Was der Player als Nächstes zeigen soll. */
sealed interface PlayTarget {
    data class Live(val channelKey: String, val filter: CatalogFilter = CatalogFilter.All) : PlayTarget
    data class Replay(val channelKey: String, val program: Program) : PlayTarget
    data class Movie(val key: String, val fromStart: Boolean = false) : PlayTarget
    data class Episode(val key: String, val fromStart: Boolean = false) : PlayTarget
    data class Recording(val id: Long) : PlayTarget
}

/** Übergabe zwischen Auswahl und Player, ohne lange Schlüssel durch Routen zu schleusen. */
@Singleton
class PlayRequest @Inject constructor() { @Volatile var target: PlayTarget? = null }

data class AppUiState(val ready: Boolean = false, val settings: AppSettings = AppSettings(), val profile: ProfileEntity? = null, val profiles: List<ProfileEntity> = emptyList())

@HiltViewModel
class AppViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val settings: SettingsStore,
    val profiles: ProfileRepository,
    private val catalog: CatalogRepository,
    private val schedule: ScheduleRepository,
    private val sources: SourceRepository,
    private val epg: EpgRepository,
    private val updates: UpdateManager,
    val playRequest: PlayRequest,
    val sleepTimer: SleepTimer,
) : ViewModel() {

    val state: StateFlow<AppUiState> = combine(settings.flow, profiles.active, profiles.profiles) { s, profile, all -> AppUiState(true, s, profile, all) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun show(text: String) { _message.value = text }
    fun clearMessage() { _message.value = null }

    private val _update = MutableStateFlow<UpdateInfo?>(null)
    val update: StateFlow<UpdateInfo?> = _update
    fun dismissUpdate() { _update.value = null }

    init {
        viewModelScope.launch {
            profiles.ensureDefault()
            schedule.restore(RecordingService.running)
            if (settings.current().updateCheck && updates.repo().isNotEmpty()) updates.check().getOrNull()?.let { _update.value = it }
        }
        viewModelScope.launch { sources.syncDue(); epg.syncDue() }
    }

    /** Aktionen, die eine PIN verlangen, laufen hier durch. */
    private val _pinRequest = MutableStateFlow<(() -> Unit)?>(null)
    val pinRequest: StateFlow<(() -> Unit)?> = _pinRequest
    fun cancelPin() { _pinRequest.value = null }

    suspend fun submitPin(pin: String): String? {
        if (!profiles.checkPin(pin)) return context.getString(R.string.pin_falsch)
        val action = _pinRequest.value
        _pinRequest.value = null
        action?.invoke()
        return null
    }

    fun requirePin(needed: Boolean, action: () -> Unit) { if (needed && !profiles.isUnlocked) _pinRequest.value = action else action() }

    fun openChannel(channel: ChannelEntity, filter: CatalogFilter, open: () -> Unit) = play(PlayTarget.Live(channel.key, filter), channel, open)
    fun openReplay(channel: ChannelEntity, program: Program, open: () -> Unit) = play(PlayTarget.Replay(channel.key, program), channel, open)

    private fun play(target: PlayTarget, channel: ChannelEntity, open: () -> Unit) {
        viewModelScope.launch { requirePin(profiles.needsPin(channel)) { playRequest.target = target; open() } }
    }

    fun openVod(target: PlayTarget, categoryKey: String, open: () -> Unit) {
        viewModelScope.launch { requirePin(profiles.needsPin(categoryKey)) { playRequest.target = target; open() } }
    }

    fun openVodDetails(item: de.limoderkater.tv.data.db.VodEntity, open: () -> Unit) {
        viewModelScope.launch { requirePin(profiles.needsPin(item.categoryKey), open) }
    }

    fun openLiveByKey(key: String, open: () -> Unit) {
        viewModelScope.launch { catalog.visibleChannel(key)?.let { openChannel(it, CatalogFilter.All, open) } ?: show(context.getString(R.string.fehler_sender_fehlt)) }
    }

    /** Im Kinderprofil und bei gesperrten Einstellungen schützt die PIN. */
    fun openSettings(open: () -> Unit) {
        val s = state.value
        requirePin(s.settings.hasPin && (s.settings.lockSettings || s.profile?.isKids == true), open)
    }

    fun switchProfile(target: ProfileEntity, done: () -> Unit) {
        val s = state.value
        requirePin(s.settings.hasPin && s.profile?.isKids == true && !target.isKids) { viewModelScope.launch { profiles.activate(target.id); done() } }
    }

    fun remind(channel: ChannelEntity, program: Program) = viewModelScope.launch {
        show(context.getString(if (schedule.toggleReminder(channel, program)) R.string.erinnerung_gesetzt else R.string.erinnerung_entfernt, program.title))
    }

    fun record(channel: ChannelEntity, program: Program?) = viewModelScope.launch {
        if (program == null || program.isRunning(System.currentTimeMillis())) {
            val item = schedule.recordNow(channel, program)
            show(context.getString(R.string.aufnahme_gestartet, item.title))
        } else {
            schedule.planRecording(channel, program)
            show(context.getString(R.string.aufnahme_geplant, program.title))
        }
    }

    fun toggleFavorite(channel: ChannelEntity) = viewModelScope.launch {
        val added = profiles.toggleFavorite(channel.key, de.limoderkater.tv.domain.ContentKind.LIVE)
        show(context.getString(if (added) R.string.favorit_neu else R.string.favorit_weg, channel.displayName))
    }
}
