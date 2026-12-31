package de.limoderkater.tv.ui.multi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.StreamResolver
import de.limoderkater.tv.data.settings.AspectMode
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.player.PlaybackController
import de.limoderkater.tv.player.PlaybackStatus
import de.limoderkater.tv.player.PlayerHub
import de.limoderkater.tv.player.VideoSurface
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class MultiLayout(val label: Int, val slots: Int) {
    RASTER(R.string.layout_raster, 4), EINS_ZWEI(R.string.layout_1_2, 3), EINS_DREI(R.string.layout_1_3, 4)
}

data class MultiUi(val layout: MultiLayout = MultiLayout.RASTER, val channels: List<ChannelEntity?> = List(4) { null }, val audio: Int = 0)

@HiltViewModel
class MultiViewModel @Inject constructor(
    hub: PlayerHub, private val resolver: StreamResolver, private val catalog: CatalogRepository, private val profiles: ProfileRepository,
) : ViewModel() {
    val players: List<PlaybackController> = List(4) { hub.create() }
    private val _ui = MutableStateFlow(MultiUi())
    val ui: StateFlow<MultiUi> = _ui
    val categories: StateFlow<List<CategoryEntity>> = catalog.categories(ContentKind.LIVE).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun channels(filter: CatalogFilter): List<ChannelEntity> = catalog.channelList(filter, limit = 1000)
    suspend fun needsPin(channel: ChannelEntity) = profiles.needsPin(channel)

    fun set(slot: Int, channel: ChannelEntity?) {
        _ui.update { it.copy(channels = it.channels.toMutableList().also { list -> list[slot] = channel }) }
        if (channel == null) players[slot].release() else players[slot].play { resolver.live(channel) }
        applyAudio()
    }

    /** Der Ton folgt dem Fokus; alle anderen Fenster bleiben stumm. */
    fun focus(slot: Int) { if (_ui.value.channels[slot] != null) { _ui.update { it.copy(audio = slot) }; applyAudio() } }
    private fun applyAudio() = players.forEachIndexed { index, player -> player.setMuted(index != _ui.value.audio) }

    fun layout(value: MultiLayout) {
        _ui.update { it.copy(layout = value) }
        for (slot in value.slots until 4) if (_ui.value.channels[slot] != null) set(slot, null)
        if (_ui.value.audio >= value.slots) focus(0)
    }

    /** Tauscht ein Fenster mit dem großen Bild, ohne die Player neu zu verbinden. */
    fun swap(slot: Int) {
        val a = _ui.value.channels[0]
        val b = _ui.value.channels[slot]
        set(0, b); set(slot, a); focus(0)
    }

    fun stop() = players.forEach { it.release() }
    fun restart() = _ui.value.channels.forEachIndexed { index, channel -> if (channel != null && players[index].state.value.status == PlaybackStatus.LEER) set(index, channel) }
    override fun onCleared() = players.forEach { it.destroy() }
}

@Composable
fun MultiScreen(app: AppViewModel, onBack: () -> Unit, vm: MultiViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var picker by remember { mutableStateOf<Int?>(null) }
    var menu by remember { mutableStateOf<Int?>(null) }
    var layoutMenu by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LifecycleStartEffect(Unit) { vm.restart(); onStopOrDispose { vm.stop() } }
    BackHandler(onBack = onBack)

    @Composable
    fun fenster(slot: Int, modifier: Modifier) = Fenster(
        vm.players[slot], ui.channels[slot], ui.audio == slot && ui.channels[slot] != null, if (slot == 0) modifier.focusRequester(first) else modifier,
        onFocus = { vm.focus(slot) }, onClick = { if (ui.channels[slot] == null) picker = slot else menu = slot }, onMenu = { layoutMenu = true },
    )

    // Hier gilt der Schutzrand bewusst nur knapp: Die Bilder dürfen bis an den Rand reichen.
    Box(Modifier.fillMaxSize().background(Color.Black).padding(6.dp)) {
        when (ui.layout) {
            MultiLayout.RASTER -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 2).forEach { start -> Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) { fenster(start, Modifier.weight(1f).fillMaxHeight()); fenster(start + 1, Modifier.weight(1f).fillMaxHeight()) } }
            }
            else -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                fenster(0, Modifier.weight(if (ui.layout == MultiLayout.EINS_ZWEI) 2f else 3f).fillMaxHeight())
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { (1 until ui.layout.slots).forEach { fenster(it, Modifier.weight(1f).fillMaxWidth()) } }
            }
        }
    }
    FokusStart(first, ui.layout)

    picker?.let { slot -> Senderwahl(vm, app, { picker = null }) { channel -> picker = null; vm.set(slot, channel); vm.focus(slot) } }
    menu?.let { slot ->
        MenuDialog(
            ui.channels[slot]?.displayName.orEmpty(),
            buildList {
                add(MenuPunkt(stringResource(R.string.sender_wechseln)) { picker = slot })
                if (slot != 0) add(MenuPunkt(stringResource(R.string.nach_gross)) { vm.swap(slot) })
                add(MenuPunkt(stringResource(R.string.anordnung)) { layoutMenu = true })
                add(MenuPunkt(stringResource(R.string.fenster_schliessen)) { vm.set(slot, null) })
            },
            { menu = null },
        )
    }
    if (layoutMenu) MenuDialog(stringResource(R.string.anordnung), MultiLayout.entries.map { MenuPunkt(stringResource(it.label), selected = it == ui.layout) { vm.layout(it) } }, { layoutMenu = false })
}

@Composable
private fun Fenster(player: PlaybackController, channel: ChannelEntity?, audio: Boolean, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit, onMenu: () -> Unit) {
    val state by player.state.collectAsStateWithLifecycle()
    Fokusflaeche(onClick, modifier.onFocusChanged { if (it.hasFocus) onFocus() }, onMenu, RoundedCornerShape(6.dp), Farben.Flaeche, Farben.Flaeche) {
        if (channel == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Add, null, Modifier.size(34.dp), tint = Farben.TextLeise)
                Text(stringResource(R.string.sender_waehlen), Modifier.padding(top = 6.dp), style = Typo.Eintrag, color = Farben.TextLeise)
            }
        } else {
            // Kleiner Innenrand, damit der Fokusrahmen nicht unter der Videofläche verschwindet.
            VideoSurface(player, AspectMode.FIT, Modifier.fillMaxSize().padding(3.dp), subtitles = false)
            when (state.status) {
                PlaybackStatus.LAEDT -> Ladekreis(Modifier.align(Alignment.Center))
                PlaybackStatus.FEHLER -> Text(state.error.orEmpty(), Modifier.align(Alignment.Center).padding(20.dp), style = Typo.Klein, textAlign = TextAlign.Center)
                else -> Unit
            }
            Row(Modifier.align(Alignment.BottomStart).padding(12.dp).background(Farben.Schleier, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (audio) Icon(Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.ton_aktiv), Modifier.padding(end = 6.dp).size(16.dp), tint = Farben.Limo)
                Text(channel.displayName, style = Typo.Klein, maxLines = 1)
            }
        }
    }
}

@Composable
fun Senderwahl(vm: MultiViewModel, app: AppViewModel, onDismiss: () -> Unit, onSelect: (ChannelEntity) -> Unit) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf<CatalogFilter>(CatalogFilter.Favorites) }
    var channels by remember { mutableStateOf<List<ChannelEntity>>(emptyList()) }
    val focus = remember { FocusRequester() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(filter) { channels = vm.channels(filter) }
    LimoDialog(onDismiss, 680.dp) {
        Text(stringResource(R.string.sender_waehlen), Modifier.padding(bottom = 12.dp), style = Typo.Titel)
        Row(Modifier.heightIn(max = 380.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LazyColumn(Modifier.weight(0.8f), contentPadding = PaddingValues(3.dp)) {
                item { Listeneintrag(stringResource(R.string.nav_favoriten), { filter = CatalogFilter.Favorites }, Modifier.focusRequester(focus), selected = filter == CatalogFilter.Favorites) }
                item { Listeneintrag(stringResource(R.string.zuletzt), { filter = CatalogFilter.Recent }, selected = filter == CatalogFilter.Recent) }
                items(categories, key = { it.key }) { c ->
                    val target = CatalogFilter.Category(c.key, c.isCustom)
                    Listeneintrag(c.displayName, { app.requirePin(c.locked && app.state.value.settings.hasPin) { filter = target } }, selected = filter == target)
                }
            }
            LazyColumn(Modifier.weight(1.2f), contentPadding = PaddingValues(3.dp)) {
                if (channels.isEmpty()) item { Text(stringResource(R.string.keine_sender_titel), Modifier.padding(14.dp), style = Typo.Text, color = Farben.TextLeise) }
                items(channels, key = { it.key }) { channel ->
                    Fokusflaeche({ scope.launch { app.requirePin(vm.needsPin(channel)) { onSelect(channel) } } }, Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Senderlogo(channel.logo, channel.displayName, Modifier.size(48.dp, 34.dp))
                            Text(channel.displayName, Modifier.padding(start = 12.dp), style = Typo.Eintrag, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
    FokusStart(focus)
}
