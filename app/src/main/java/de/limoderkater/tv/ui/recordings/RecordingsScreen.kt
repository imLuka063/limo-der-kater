package de.limoderkater.tv.ui.recordings

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Zeit
import de.limoderkater.tv.core.alsGroesse
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.RecordingEntity
import de.limoderkater.tv.data.db.ReminderEntity
import de.limoderkater.tv.data.recording.RecordingStorage
import de.limoderkater.tv.data.recording.StorageInfo
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ScheduleRepository
import de.limoderkater.tv.data.settings.RecordingTarget
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.RecordingStatus
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.PlayTarget
import de.limoderkater.tv.ui.components.BestaetigungDialog
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Fortschritt
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RecordingsViewModel @Inject constructor(private val schedule: ScheduleRepository, private val storage: RecordingStorage, private val settings: SettingsStore,
    catalog: CatalogRepository, private val epg: EpgRepository) : ViewModel() {
    val replay = catalog.observeChannels(CatalogFilter.Catchup, 200).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    /** Vergangene Sendungen eines Senders, die neueste zuerst. */
    suspend fun past(channel: ChannelEntity): List<Program> {
        val now = System.currentTimeMillis()
        return epg.programs(channel, now - channel.catchupDays.coerceAtLeast(1) * 86_400_000L, now).filter { it.start < now }.sortedByDescending { it.start }
    }
    val recordings = schedule.recordings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val reminders = schedule.reminders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val space = MutableStateFlow<StorageInfo?>(null)
    fun refreshSpace() = viewModelScope.launch { space.value = storage.info(settings.current().recordingTarget) }
    fun stop(id: Long) = schedule.stop(id)
    fun delete(item: RecordingEntity, onFailed: () -> Unit) = viewModelScope.launch { if (!schedule.deleteRecording(item)) onFailed(); refreshSpace() }
    fun deleteReminder(id: Long) = viewModelScope.launch { schedule.deleteReminder(id) }
}

fun RecordingTarget.label() = when (this) { RecordingTarget.INTERN -> R.string.ziel_intern; RecordingTarget.USB -> R.string.ziel_usb; RecordingTarget.SMB -> R.string.ziel_smb }

@Composable
fun RecordingsScreen(app: AppViewModel, onPlay: () -> Unit, vm: RecordingsViewModel = hiltViewModel()) {
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val reminders by vm.reminders.collectAsStateWithLifecycle()
    val space by vm.space.collectAsStateWithLifecycle()
    val replay by vm.replay.collectAsStateWithLifecycle()
    var replayOf by remember { mutableStateOf<ChannelEntity?>(null) }
    var menu by remember { mutableStateOf<RecordingEntity?>(null) }
    var delete by remember { mutableStateOf<RecordingEntity?>(null) }
    var reminder by remember { mutableStateOf<ReminderEntity?>(null) }
    val first = remember { FocusRequester() }
    val failed = stringResource(R.string.fehler_loeschen)
    LaunchedEffect(recordings?.size) { vm.refreshSpace() }
    val list = recordings ?: return
    val active = list.filter { it.status == RecordingStatus.LAEUFT }
    val planned = list.filter { it.status == RecordingStatus.GEPLANT }.sortedBy { it.start }
    val done = list.filter { it.status !in setOf(RecordingStatus.LAEUFT, RecordingStatus.GEPLANT) }
    val firstKey = (active + planned + done).firstOrNull()?.id

    fun open(item: RecordingEntity) {
        if (item.bytes > 0 && item.status != RecordingStatus.GEPLANT) { app.playRequest.target = PlayTarget.Recording(item.id); onPlay() } else menu = item
    }

    Column(Modifier.fillMaxSize().padding(top = Mass.RandOben, end = Mass.RandSeite, start = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.titel_aufnahmen), Modifier.weight(1f), style = Typo.Titel)
            space?.let { info ->
                Column(Modifier.width(260.dp)) {
                    if (info.available) {
                        Text(stringResource(R.string.speicher_frei, stringResource(info.target.label()), info.free.alsGroesse(), info.total.alsGroesse()), style = Typo.Klein, color = Farben.TextLeise)
                        Fortschritt(1f - info.free.toFloat() / info.total.coerceAtLeast(1), Modifier.padding(top = 6.dp), color = if (info.free < 2L shl 30) Farben.Live else Farben.TextLeise)
                    } else Text(stringResource(R.string.speicher_fehlt, stringResource(info.target.label())), style = Typo.Klein, color = Farben.Live)
                }
            }
        }
        if (replay.isNotEmpty()) {
            Text(stringResource(R.string.catchup_hinweis), Modifier.padding(top = 8.dp, bottom = 10.dp), style = Typo.Klein, color = Farben.TextLeise)
            LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(start = 3.dp, top = 3.dp, end = 3.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(replay, key = { it.key }) { channel ->
                    Fokusflaeche({ replayOf = channel }, Modifier.size(150.dp, 58.dp).then(if (firstKey == null && channel.key == replay[0].key) Modifier.focusRequester(first) else Modifier), color = Farben.Flaeche) {
                        Row(Modifier.fillMaxSize().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Senderlogo(channel.logo, channel.displayName, Modifier.size(46.dp, 36.dp))
                            Text(channel.displayName, Modifier.padding(start = 8.dp), style = Typo.KleinFett, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (list.isEmpty() && reminders.isEmpty()) Hinweis(stringResource(R.string.keine_aufnahmen_titel), stringResource(R.string.keine_aufnahmen_text))
        else LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 50.dp, start = 3.dp, end = 3.dp)) {
            listOf(R.string.laeuft_gerade to active, R.string.geplant to planned, R.string.fertig to done).forEach { (title, items) ->
                if (items.isNotEmpty()) {
                    item(title) { Text(stringResource(title), Modifier.padding(top = 10.dp, bottom = 4.dp), style = Typo.Abschnitt) }
                    items(items, key = { it.id }) { Aufnahme(it, if (it.id == firstKey) Modifier.focusRequester(first) else Modifier, { open(it) }) { menu = it } }
                }
            }
            if (reminders.isNotEmpty()) {
                item("erinnerungen") { Text(stringResource(R.string.erinnerungen), Modifier.padding(top = 16.dp, bottom = 4.dp), style = Typo.Abschnitt) }
                items(reminders, key = { "e${it.id}" }) { item ->
                    Listeneintrag(item.title, { reminder = item }, subtitle = "${item.channelName} · ${Zeit.datumUhrzeit(item.start)}", icon = Icons.Rounded.NotificationsActive)
                }
            }
        }
    }
    FokusStart(first, firstKey, replay.isEmpty(), enabled = firstKey != null || replay.isNotEmpty())
    replayOf?.let { channel -> ReplayDialog(channel, vm, { app.openReplay(channel, it, onPlay) }) { replayOf = null } }

    menu?.let { item ->
        MenuDialog(
            item.title,
            buildList {
                if (item.bytes > 0) add(MenuPunkt(stringResource(R.string.abspielen)) { app.playRequest.target = PlayTarget.Recording(item.id); onPlay() })
                if (item.status == RecordingStatus.LAEUFT) add(MenuPunkt(stringResource(R.string.aufnahme_stoppen)) { vm.stop(item.id) })
                else add(MenuPunkt(stringResource(if (item.status == RecordingStatus.GEPLANT) R.string.planung_loeschen else R.string.loeschen)) { delete = item })
            },
            { menu = null },
        )
    }
    delete?.let { item ->
        BestaetigungDialog(stringResource(R.string.loeschen_frage), stringResource(R.string.loeschen_text, item.title), stringResource(R.string.loeschen), { vm.delete(item) { app.show(failed) } }) { delete = null }
    }
    reminder?.let { item -> BestaetigungDialog(item.title, stringResource(R.string.erinnerung_loeschen), stringResource(R.string.loeschen), { vm.deleteReminder(item.id) }) { reminder = null } }
}

@Composable
private fun Aufnahme(item: RecordingEntity, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    val icon = when (item.status) {
        RecordingStatus.LAEUFT -> Icons.Rounded.FiberManualRecord
        RecordingStatus.GEPLANT -> Icons.Rounded.Schedule
        RecordingStatus.FERTIG -> Icons.Rounded.PlayArrow
        else -> Icons.Rounded.ErrorOutline
    }
    val time = "${Zeit.datumUhrzeit(item.start)}–${Zeit.uhrzeit(item.end)}"
    Listeneintrag(
        item.title, onClick, modifier, listOfNotNull(item.channelName, time, item.error).joinToString(" · "), icon, onLongClick = onMenu,
    ) { if (item.bytes > 0) Text(item.bytes.alsGroesse(), style = Typo.Klein, color = Farben.TextLeise) }
}

@Composable
private fun ReplayDialog(channel: ChannelEntity, vm: RecordingsViewModel, onPlay: (Program) -> Unit, onDismiss: () -> Unit) {
    val programs by produceState<List<Program>?>(null, channel.key) { value = vm.past(channel) }
    val list = programs ?: return
    MenuDialog(
        channel.displayName,
        if (list.isEmpty()) listOf(MenuPunkt(stringResource(R.string.keine_epg_daten)) {})
        else list.map { program -> MenuPunkt(program.title, subtitle = "${Zeit.datum(program.start)}, ${Zeit.uhrzeit(program.start)}") { onPlay(program) } },
        onDismiss,
    )
}
