package de.limoderkater.tv.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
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
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.HistoryEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.db.VodSort
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.NowNext
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.PlayTarget
import de.limoderkater.tv.ui.Ziele
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Fortschritt
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Plakat
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.components.rememberJetzt
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeState(
    val loaded: Boolean = false,
    val continueWatching: List<HistoryEntity> = emptyList(),
    val recent: List<ChannelEntity> = emptyList(),
    val favorites: List<ChannelEntity> = emptyList(),
    val movies: List<VodEntity> = emptyList(),
    val series: List<VodEntity> = emptyList(),
) { val empty get() = continueWatching.isEmpty() && recent.isEmpty() && favorites.isEmpty() && movies.isEmpty() && series.isEmpty() }

data class HomeStatus(val sources: List<SourceEntity> = emptyList(), val syncing: Boolean = false, val nextEpg: Long = 0)

@HiltViewModel
class HomeViewModel @Inject constructor(
    catalog: CatalogRepository,
    private val profiles: ProfileRepository,
    private val epg: EpgRepository,
    sources: SourceRepository,
    settings: SettingsStore,
) : ViewModel() {
    private val channels = combine(
        catalog.observeChannels(CatalogFilter.Recent, 12), catalog.observeChannels(CatalogFilter.Favorites, 20),
    ) { recent, favorites -> recent to favorites }
    private val vod = combine(
        catalog.observeVodList(ContentKind.MOVIE, CatalogFilter.All, VodSort.NEUESTE, 20),
        catalog.observeVodList(ContentKind.SERIES, CatalogFilter.All, VodSort.NEUESTE, 20),
    ) { movies, series -> movies to series }

    val state: StateFlow<HomeState> = combine(profiles.continueWatching, channels, vod) { history, (recent, favorites), (movies, series) ->
        HomeState(true, history, recent, favorites, movies, series)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    val status: StateFlow<HomeStatus> = combine(sources.sources, sources.syncing, settings.flow) { list, syncing, s ->
        val active = list.filter { it.enabled }
        val next = if (s.epgRefreshHours == 0) 0L else active.filter { it.lastEpgSync > 0 }.minOfOrNull { it.lastEpgSync + s.epgRefreshHours * 3_600_000L } ?: 0L
        HomeStatus(active, syncing.isNotEmpty(), next)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeStatus())

    suspend fun nowNext(channel: ChannelEntity): NowNext = epg.nowNext(channel)
    fun removeHistory(item: HistoryEntity) = viewModelScope.launch { profiles.removeHistory(item.itemKey) }
    fun removeHistory(channel: ChannelEntity) = viewModelScope.launch { profiles.removeHistory(channel.key) }
}

@Composable
fun HomeScreen(app: AppViewModel, onPlay: () -> Unit, onDetails: (String) -> Unit, onOpen: (String) -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    var menu by remember { mutableStateOf<HistoryEntity?>(null) }

    Column(Modifier.fillMaxSize()) {
        Kopf(status)
        if (state.loaded && state.empty) {
            Hinweis(
                stringResource(if (status.syncing) R.string.home_laedt_titel else R.string.home_leer_titel),
                stringResource(if (status.syncing) R.string.home_laedt_text else R.string.home_leer_text),
            ) { LimoKnopf(stringResource(R.string.nav_live), { onOpen(Ziele.LIVE) }, Modifier.focusRequester(first), primary = true) }
        } else {
            // Sobald eine Reihe Inhalt hat, liegt der Fokus auf deren erstem Eintrag.
            val order = listOf(state.continueWatching.isNotEmpty(), state.recent.isNotEmpty(), state.favorites.isNotEmpty(), state.movies.isNotEmpty(), state.series.isNotEmpty())
            val start = order.indexOf(true)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                if (state.continueWatching.isNotEmpty()) item("weiter") {
                    Reihe(R.string.reihe_weiter, state.continueWatching, { it.itemKey }, first.takeIf { start == 0 }) { item, modifier ->
                        Breitkarte(
                            item, modifier,
                            { app.openVod(if (item.kind == ContentKind.EPISODE) PlayTarget.Episode(item.itemKey) else PlayTarget.Movie(item.itemKey), "", onPlay) },
                            { menu = item },
                        )
                    }
                }
                if (state.recent.isNotEmpty()) item("zuletzt") {
                    Reihe(R.string.reihe_zuletzt, state.recent, { it.key }, first.takeIf { start == 1 }) { item, modifier ->
                        Senderkarte(item, vm, modifier, { app.openChannel(item, CatalogFilter.Recent, onPlay) }, { vm.removeHistory(item) })
                    }
                }
                if (state.favorites.isNotEmpty()) item("favoriten") {
                    Reihe(R.string.reihe_favoriten, state.favorites, { it.key }, first.takeIf { start == 2 }) { item, modifier ->
                        Senderkarte(item, vm, modifier, { app.openChannel(item, CatalogFilter.Favorites, onPlay) }, { app.toggleFavorite(item) })
                    }
                }
                if (state.movies.isNotEmpty()) item("filme") {
                    Reihe(R.string.reihe_filme, state.movies, { it.key }, first.takeIf { start == 3 }) { item, modifier -> Plakatkarte(item, modifier.width(112.dp)) { onDetails(item.key) } }
                }
                if (state.series.isNotEmpty()) item("serien") {
                    Reihe(R.string.reihe_serien, state.series, { it.key }, first.takeIf { start == 4 }) { item, modifier -> Plakatkarte(item, modifier.width(112.dp)) { onDetails(item.key) } }
                }
            }
        }
    }
    FokusStart(first, state.loaded, state.empty, enabled = state.loaded)
    menu?.let { item ->
        MenuDialog(
            item.title,
            buildList {
                add(MenuPunkt(stringResource(R.string.von_vorn)) {
                    app.openVod(if (item.kind == ContentKind.EPISODE) PlayTarget.Episode(item.itemKey, true) else PlayTarget.Movie(item.itemKey, true), "", onPlay)
                })
                add(MenuPunkt(stringResource(R.string.details)) { onDetails(item.parentKey.ifEmpty { item.itemKey }) })
                add(MenuPunkt(stringResource(R.string.aus_reihe_entfernen)) { vm.removeHistory(item) })
            },
            { menu = null },
        )
    }
}

/** Statuszeile: aktive Quellen, nächstes EPG-Update und Uhrzeit. */
@Composable
private fun Kopf(status: HomeStatus) {
    val now = rememberJetzt()
    Row(Modifier.fillMaxWidth().padding(top = Mass.RandOben, end = Mass.RandSeite, bottom = 10.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Zeit.uhrzeit(now), style = Typo.Titel)
        Spacer(Modifier.width(12.dp))
        Text(Zeit.datum(now), style = Typo.Text, color = Farben.TextLeise)
        Spacer(Modifier.weight(1f))
        val problem = status.sources.any { it.lastError != null }
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (status.sources.isEmpty() || problem) Farben.Live else Farben.Gut))
        Spacer(Modifier.width(8.dp))
        Text(
            when {
                status.syncing -> stringResource(R.string.status_aktualisiert)
                status.sources.isEmpty() -> stringResource(R.string.status_keine_quelle)
                status.sources.size == 1 -> status.sources[0].name
                else -> stringResource(R.string.status_quellen, status.sources[0].name, status.sources.size - 1)
            },
            style = Typo.Klein, color = Farben.TextLeise, maxLines = 1,
        )
        if (status.nextEpg > 0) {
            Spacer(Modifier.width(20.dp))
            Text(stringResource(R.string.status_epg, Zeit.uhrzeit(status.nextEpg.coerceAtLeast(now))), style = Typo.Klein, color = Farben.TextLeise)
        }
    }
}

@Composable
fun <T : Any> Reihe(title: Int, items: List<T>, key: (T) -> String, start: FocusRequester? = null, content: @Composable (T, Modifier) -> Unit) {
    val row = remember { FocusRequester() }
    Column {
        Text(stringResource(title), Modifier.padding(start = 4.dp, bottom = 8.dp), style = Typo.Abschnitt)
        LazyRow(
            Modifier.focusRequester(row).focusRestorer().focusGroup(),
            contentPadding = PaddingValues(start = 4.dp, end = Mass.RandSeite), horizontalArrangement = Arrangement.spacedBy(Mass.Abstand),
        ) {
            items(items, key = key) { item -> content(item, if (start != null && item === items.first()) Modifier.focusRequester(start) else Modifier) }
        }
    }
}

@Composable
private fun Breitkarte(item: HistoryEntity, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    Column(Modifier.width(212.dp)) {
        Fokusflaeche(onClick, modifier.fillMaxWidth().aspectRatio(16f / 9), onMenu, color = Farben.Flaeche) {
            Plakat(item.image, item.title, Modifier.fillMaxSize())
            if (item.durationMs > 0) Fortschritt(item.positionMs.toFloat() / item.durationMs, Modifier.align(Alignment.BottomCenter).padding(10.dp))
        }
        Text(item.title, Modifier.padding(top = 7.dp, start = 2.dp), style = Typo.Eintrag, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val rest = ((item.durationMs - item.positionMs) / 60_000).coerceAtLeast(1)
        Text(
            listOf(item.subtitle, if (item.durationMs > 0) stringResource(R.string.noch_minuten, rest) else "").filter { it.isNotEmpty() }.joinToString(" · "),
            Modifier.padding(start = 2.dp), style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Senderkarte(channel: ChannelEntity, vm: HomeViewModel, modifier: Modifier, onClick: () -> Unit, onLong: () -> Unit) {
    val now = rememberJetzt()
    val program by produceState<Program?>(null, channel.key, now) { value = vm.nowNext(channel).now }
    Fokusflaeche(onClick, modifier.width(212.dp).height(82.dp), onLong, color = Farben.Flaeche) {
        Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Senderlogo(channel.logo, channel.displayName, Modifier.size(62.dp, 50.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(channel.displayName, style = Typo.Eintrag, maxLines = 1, overflow = TextOverflow.Ellipsis)
                program?.let {
                    Text(it.title, style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Fortschritt(it.progress(now), height = 3.dp)
                }
            }
        }
    }
}

@Composable
fun Plakatkarte(item: VodEntity, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(modifier) {
        Fokusflaeche(onClick, Modifier.fillMaxWidth().aspectRatio(2f / 3), onLongClick, color = Farben.Flaeche) { Plakat(item.poster, item.title, Modifier.fillMaxSize()) }
        Text(item.title, Modifier.padding(top = 6.dp, start = 2.dp), style = Typo.Klein, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
