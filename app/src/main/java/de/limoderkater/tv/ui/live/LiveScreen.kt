package de.limoderkater.tv.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Zeit
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.StreamResolver
import de.limoderkater.tv.data.settings.AspectMode
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.NowNext
import de.limoderkater.tv.player.PlaybackStatus
import de.limoderkater.tv.player.PlayerHub
import de.limoderkater.tv.player.VideoSurface
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Fortschritt
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.components.rememberJetzt
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LiveViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val epg: EpgRepository,
    private val profiles: ProfileRepository,
    private val resolver: StreamResolver,
    private val settings: SettingsStore,
    val hub: PlayerHub,
) : ViewModel() {
    val categories: StateFlow<List<CategoryEntity>?> = catalog.categories(ContentKind.LIVE).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val filter = MutableStateFlow<CatalogFilter>(CatalogFilter.All)
    val channels = filter.flatMapLatest { catalog.channels(it) }.cachedIn(viewModelScope)
    val favorites: StateFlow<Set<String>> = profiles.favoriteKeys.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val epgVersion = epg.version

    val focused = MutableStateFlow<ChannelEntity?>(null)
    /** Position für die Rückkehr aus dem Vollbild. */
    var lastIndex = 0
    var previewKey: String? = null
        private set

    suspend fun nowNext(channel: ChannelEntity): NowNext = epg.nowNext(channel)

    fun select(next: CatalogFilter) { if (filter.value != next) { lastIndex = 0; filter.value = next } }

    /** Startet die Vorschau erst, wenn der Fokus kurz stehen bleibt; schnelles Scrollen öffnet keine Streams. */
    suspend fun preview(channel: ChannelEntity) {
        if (!settings.current().livePreview || previewKey == channel.key) return
        delay(700)
        if (profiles.needsPin(channel)) { stopPreview(); return }
        previewKey = channel.key
        hub.main.play { resolver.live(channel) }
    }

    fun stopPreview() { previewKey = null; hub.main.stop() }
    fun hide(channel: ChannelEntity) = viewModelScope.launch { catalog.updateChannel(channel.copy(hidden = true)) }
}

@Composable
fun LiveScreen(app: AppViewModel, onPlay: () -> Unit, vm: LiveViewModel = hiltViewModel()) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val channels = vm.channels.collectAsLazyPagingItems()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val focused by vm.focused.collectAsStateWithLifecycle()
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (vm.lastIndex - 3).coerceAtLeast(0))
    val start = remember { FocusRequester() }
    val startIndex = remember { vm.lastIndex }
    val groups = remember { FocusRequester() }
    val rows = remember { FocusRequester() }
    var menu by remember { mutableStateOf<ChannelEntity?>(null) }
    var toPlayer by remember { mutableStateOf(false) }

    LaunchedEffect(focused?.key) { focused?.let { vm.preview(it) } }
    // Beim Wechsel ins Vollbild läuft derselbe Player weiter, sonst wird die Verbindung getrennt.
    DisposableEffect(Unit) { onDispose { if (!toPlayer) vm.stopPreview() } }

    Row(Modifier.fillMaxSize().padding(top = Mass.RandOben)) {
        LazyColumn(
            Modifier.width(196.dp).fillMaxHeight().focusRequester(groups).focusRestorer().focusGroup(),
            contentPadding = PaddingValues(end = 10.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { Listeneintrag(stringResource(R.string.alle_sender), { vm.select(CatalogFilter.All) }, selected = filter == CatalogFilter.All) }
            item { Listeneintrag(stringResource(R.string.nav_favoriten), { vm.select(CatalogFilter.Favorites) }, icon = Icons.Rounded.Star, selected = filter == CatalogFilter.Favorites) }
            item { Listeneintrag(stringResource(R.string.zuletzt), { vm.select(CatalogFilter.Recent) }, icon = Icons.Rounded.History, selected = filter == CatalogFilter.Recent) }
            itemsIndexed(categories.orEmpty(), key = { _, c -> c.key }) { _, category ->
                val target = CatalogFilter.Category(category.key, category.isCustom)
                Listeneintrag(
                    category.displayName, { scopeOpen(app, vm, category, target) }, selected = filter == target,
                    trailing = if (category.locked) ({ Icon(Icons.Rounded.Lock, stringResource(R.string.gesperrt), Modifier.size(16.dp), tint = Farben.TextSchwach) }) else null,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (channels.itemCount == 0 && channels.loadState.refresh is LoadState.NotLoading) {
                Hinweis(stringResource(R.string.keine_sender_titel), stringResource(if (filter == CatalogFilter.Favorites) R.string.keine_favoriten_text else R.string.keine_sender_text))
            }
            LazyColumn(
                Modifier.fillMaxSize().focusRequester(rows).focusRestorer(start).focusGroup(), list,
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 200.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(channels.itemCount, key = channels.itemKey { it.key }) { index ->
                    val channel = channels[index]
                    if (channel == null) Box(Modifier.fillMaxWidth().height(60.dp)) else Senderzeile(
                        channel, vm, channel.key in favorites,
                        (if (index == startIndex.coerceAtMost(channels.itemCount - 1)) Modifier.focusRequester(start) else Modifier)
                            .onFocusChanged { if (it.isFocused) { vm.focused.value = channel; vm.lastIndex = index } }
                            .focusProperties { left = groups },
                        onClick = { app.openChannel(channel, filter) { toPlayer = true; onPlay() } }, onMenu = { menu = channel },
                    )
                }
            }
        }
        Vorschau(vm, focused, Modifier.width(296.dp).padding(start = 16.dp, end = 0.dp))
        Spacer(Modifier.width(Mass.RandSeite))
    }
    FokusStart(start, channels.itemCount > 0, enabled = channels.itemCount > 0)
    menu?.let { SenderMenue(app, it, it.key in favorites, onHide = { vm.hide(it) }) { menu = null } }
}

private fun scopeOpen(app: AppViewModel, vm: LiveViewModel, category: CategoryEntity, target: CatalogFilter) =
    app.requirePin(category.locked && app.state.value.settings.hasPin) { vm.select(target) }

@Composable
fun SenderMenue(app: AppViewModel, channel: ChannelEntity, favorite: Boolean, onHide: (() -> Unit)? = null, onDismiss: () -> Unit) {
    MenuDialog(
        channel.displayName,
        buildList {
            add(MenuPunkt(stringResource(if (favorite) R.string.favorit_entfernen else R.string.favorit_hinzufuegen)) { app.toggleFavorite(channel) })
            add(MenuPunkt(stringResource(R.string.jetzt_aufnehmen)) { app.record(channel, null) })
            if (onHide != null) add(MenuPunkt(stringResource(R.string.sender_ausblenden), subtitle = stringResource(R.string.sender_ausblenden_text), action = onHide))
        },
        onDismiss,
    )
}

@Composable
private fun Senderzeile(channel: ChannelEntity, vm: LiveViewModel, favorite: Boolean, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    val now = rememberJetzt()
    val version by vm.epgVersion.collectAsStateWithLifecycle()
    val info by produceState(NowNext(null, null), channel.key, now, version) { value = vm.nowNext(channel) }
    Fokusflaeche(onClick, modifier.fillMaxWidth().height(60.dp), onMenu, color = Farben.Flaeche) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (channel.number > 0) "${channel.number}" else "", Modifier.width(36.dp), style = Typo.Klein, color = Farben.TextSchwach, textAlign = TextAlign.End, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Senderlogo(channel.logo, channel.displayName, Modifier.size(52.dp, 38.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(channel.displayName, style = Typo.Eintrag, maxLines = 1, overflow = TextOverflow.Ellipsis)
                info.now?.let { program ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(program.title, Modifier.weight(1f), style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(10.dp))
                        Fortschritt(program.progress(now), Modifier.width(32.dp), height = 3.dp)
                    }
                }
            }
            if (channel.hasCatchup) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Replay, stringResource(R.string.replay_verfuegbar), Modifier.size(16.dp), tint = Farben.TextSchwach) }
            if (favorite) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Star, stringResource(R.string.favorit), Modifier.size(16.dp), tint = Farben.Limo) }
            if (channel.locked) { Spacer(Modifier.width(8.dp)); Icon(Icons.Rounded.Lock, stringResource(R.string.gesperrt), Modifier.size(16.dp), tint = Farben.TextSchwach) }
        }
    }
}

@Composable
private fun Vorschau(vm: LiveViewModel, channel: ChannelEntity?, modifier: Modifier) {
    val now = rememberJetzt()
    val playback by vm.hub.main.state.collectAsStateWithLifecycle()
    val info by produceState(NowNext(null, null), channel?.key, now) { value = channel?.let { vm.nowNext(it) } ?: NowNext(null, null) }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            if (playback.status != PlaybackStatus.LEER) VideoSurface(vm.hub.main, AspectMode.FIT, Modifier.fillMaxSize(), subtitles = false)
            when (playback.status) {
                PlaybackStatus.LAEDT -> Ladekreis()
                PlaybackStatus.FEHLER -> Text(playback.error.orEmpty(), Modifier.padding(16.dp), style = Typo.Klein, color = Farben.TextLeise, textAlign = TextAlign.Center)
                PlaybackStatus.LEER -> channel?.let { Senderlogo(it.logo, it.displayName, Modifier.size(120.dp, 76.dp)) }
                else -> Unit
            }
        }
        if (channel != null) {
            Text(channel.displayName, Modifier.padding(top = 14.dp), style = Typo.Abschnitt, maxLines = 1, overflow = TextOverflow.Ellipsis)
            info.now?.let { program ->
                Text(program.title, Modifier.padding(top = 6.dp), style = Typo.Eintrag, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Zeit.uhrzeit(program.start), style = Typo.Klein, color = Farben.TextLeise)
                    Fortschritt(program.progress(now), Modifier.weight(1f).padding(horizontal = 10.dp))
                    Text(Zeit.uhrzeit(program.end), style = Typo.Klein, color = Farben.TextLeise)
                }
                if (program.description.isNotEmpty()) Text(program.description, style = Typo.Klein, color = Farben.TextLeise, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
            info.next?.let {
                Text(stringResource(R.string.danach, Zeit.uhrzeit(it.start), it.title), Modifier.padding(top = 10.dp), style = Typo.Klein, color = Farben.TextSchwach, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
