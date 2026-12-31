package de.limoderkater.tv.ui.vod

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.HistoryEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.db.VodSort
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.PlayTarget
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Fortschritt
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Plakat
import de.limoderkater.tv.ui.home.Plakatkarte
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class VodViewModel @Inject constructor(private val catalog: CatalogRepository) : ViewModel() {
    private val kind = MutableStateFlow<ContentKind?>(null)
    val filter = MutableStateFlow<CatalogFilter>(CatalogFilter.All)
    val sort = MutableStateFlow(VodSort.STANDARD)
    val loading = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    var lastIndex = 0

    fun init(value: ContentKind) { kind.value = value }
    val categories: StateFlow<List<CategoryEntity>?> = kind.filterNotNull().flatMapLatest { catalog.categories(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val items = combine(kind.filterNotNull(), filter, sort) { k, f, s -> Triple(k, f, s) }
        .flatMapLatest { (k, f, s) -> catalog.vod(k, f, s) }.cachedIn(viewModelScope)

    fun select(next: CatalogFilter) {
        lastIndex = 0
        filter.value = next
        error.value = null
        if (next is CatalogFilter.Category) viewModelScope.launch {
            loading.value = true
            catalog.ensureCategory(next.key).onFailure { error.value = it.message }
            loading.value = false
        }
    }
}

@Composable
fun VodScreen(kind: ContentKind, app: AppViewModel, vm: VodViewModel = hiltViewModel(key = kind.name), onDetails: (String) -> Unit) {
    LaunchedEffect(kind) { vm.init(kind) }
    val categories by vm.categories.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val items = vm.items.collectAsLazyPagingItems()
    val startIndex = remember { vm.lastIndex }
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (startIndex / COLUMNS * COLUMNS - COLUMNS).coerceAtLeast(0))
    val start = remember { FocusRequester() }
    var sortMenu by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxSize().padding(top = Mass.RandOben)) {
        LazyColumn(
            Modifier.width(196.dp).fillMaxHeight().focusRestorer().focusGroup(),
            contentPadding = PaddingValues(end = 10.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { Listeneintrag(stringResource(sort.label()), { sortMenu = true }, icon = Icons.Rounded.SwapVert) }
            item { Listeneintrag(stringResource(R.string.alle), { vm.select(CatalogFilter.All) }, selected = filter == CatalogFilter.All) }
            item { Listeneintrag(stringResource(R.string.nav_favoriten), { vm.select(CatalogFilter.Favorites) }, icon = Icons.Rounded.Star, selected = filter == CatalogFilter.Favorites) }
            itemsIndexed(categories.orEmpty(), key = { _, c -> c.key }) { _, category ->
                val target = CatalogFilter.Category(category.key)
                Listeneintrag(
                    category.displayName, { app.requirePin(category.locked && app.state.value.settings.hasPin) { vm.select(target) } }, selected = filter == target,
                    trailing = if (category.locked) ({ Icon(Icons.Rounded.Lock, stringResource(R.string.gesperrt), Modifier.size(16.dp), tint = Farben.TextSchwach) }) else null,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (items.itemCount == 0) when {
                loading -> Ladekreis(Modifier.align(Alignment.Center))
                items.loadState.refresh is LoadState.NotLoading -> Hinweis(
                    stringResource(R.string.keine_titel), error ?: stringResource(if (filter == CatalogFilter.Favorites) R.string.keine_titel_favoriten else R.string.keine_titel_text),
                )
            }
            LazyVerticalGrid(
                GridCells.Fixed(COLUMNS), Modifier.fillMaxSize().focusRestorer(start).focusGroup(), grid,
                contentPadding = PaddingValues(start = 8.dp, end = Mass.RandSeite, top = 4.dp, bottom = 60.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(items.itemCount, key = items.itemKey { it.key }) { index ->
                    val item = items[index]
                    if (item == null) Box(Modifier.aspectRatio(0.6f).clip(RoundedCornerShape(10.dp)).background(Farben.Flaeche))
                    else Plakatkarte(
                        item,
                        (if (index == startIndex.coerceAtMost(items.itemCount - 1)) Modifier.focusRequester(start) else Modifier).onFocusChanged { if (it.hasFocus) vm.lastIndex = index },
                    ) { app.openVodDetails(item) { onDetails(item.key) } }
                }
            }
        }
    }
    FokusStart(start, items.itemCount > 0, enabled = items.itemCount > 0)
    if (sortMenu) MenuDialog(
        stringResource(R.string.sortierung), VodSort.entries.map { MenuPunkt(stringResource(it.label()), selected = it == sort) { vm.lastIndex = 0; vm.sort.value = it } }, { sortMenu = false },
    )
}

private const val COLUMNS = 5
private fun VodSort.label() = when (this) {
    VodSort.STANDARD -> R.string.sort_standard
    VodSort.NEUESTE -> R.string.sort_neueste
    VodSort.NAME -> R.string.sort_name
    VodSort.BEWERTUNG -> R.string.sort_bewertung
}

@HiltViewModel
class DetailsViewModel @Inject constructor(private val catalog: CatalogRepository, private val profiles: ProfileRepository) : ViewModel() {
    private val key = MutableStateFlow<String?>(null)
    val item: StateFlow<VodEntity?> = key.filterNotNull().flatMapLatest { catalog.observeVod(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val episodes: StateFlow<List<EpisodeEntity>> = key.filterNotNull().flatMapLatest { catalog.observeEpisodes(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val history: StateFlow<List<HistoryEntity>> = key.filterNotNull().flatMapLatest { profiles.historyFor(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val favorite: StateFlow<Boolean> = combine(key.filterNotNull(), profiles.favoriteKeys) { k, keys -> k in keys }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val loading = MutableStateFlow(true)
    val error = MutableStateFlow<String?>(null)

    fun load(value: String) {
        if (key.value == value) return
        key.value = value
        viewModelScope.launch {
            catalog.loadDetails(value).onFailure { error.value = it.message }
            loading.value = false
        }
    }

    fun toggleFavorite() = viewModelScope.launch { item.value?.let { profiles.toggleFavorite(it.key, it.kind) } }

    fun setWatched(itemKey: String, title: String, subtitle: String, parent: String, kind: ContentKind, watched: Boolean) = viewModelScope.launch {
        if (watched) profiles.saveHistory(HistoryEntity(0, itemKey, kind, parent, title, subtitle, item.value?.poster.orEmpty(), completed = true)) else profiles.removeHistory(itemKey)
    }
}

@Composable
fun DetailsScreen(app: AppViewModel, key: String, onPlay: () -> Unit, vm: DetailsViewModel = hiltViewModel()) {
    LaunchedEffect(key) { vm.load(key) }
    val item by vm.item.collectAsStateWithLifecycle()
    val episodes by vm.episodes.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val favorite by vm.favorite.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val play = remember { FocusRequester() }
    val vod = item ?: return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (loading) Ladekreis() }
    val series = vod.kind == ContentKind.SERIES
    val watched = history.associateBy { it.itemKey }
    // Nächste sinnvolle Folge: angefangene, sonst die erste ungesehene nach der zuletzt gesehenen.
    val last = history.filter { it.kind == ContentKind.EPISODE }.maxByOrNull { it.watchedAt }
    val next = episodes.firstOrNull { it.key == last?.itemKey && !last.completed }
        ?: last?.let { l -> episodes.getOrNull(episodes.indexOfFirst { it.key == l.itemKey } + 1) } ?: episodes.firstOrNull()
    val seasons = episodes.map { it.season }.distinct()
    var season by rememberSaveable(key) { mutableIntStateOf(Int.MIN_VALUE) }
    val activeSeason = if (season in seasons) season else next?.season ?: seasons.firstOrNull() ?: 0
    var episodeMenu by remember { mutableStateOf<EpisodeEntity?>(null) }

    Box(Modifier.fillMaxSize()) {
        val image = vod.backdrop.ifEmpty { vod.poster }
        if (image.isNotEmpty()) AsyncImage(
            image, null,
            Modifier.align(Alignment.TopEnd).fillMaxWidth(0.72f).aspectRatio(16f / 9).drawWithContent {
                drawContent()
                drawRect(Brush.horizontalGradient(0f to Farben.Obsidian, 0.75f to Farben.Obsidian.copy(alpha = 0.35f), 1f to Farben.Obsidian.copy(alpha = 0.35f)))
                drawRect(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Farben.Obsidian))
            },
            contentScale = ContentScale.Crop,
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 4.dp, top = Mass.RandOben + 10.dp, bottom = 50.dp)) {
            item {
                Row {
                    Plakat(vod.poster, vod.title, Modifier.width(158.dp).aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(26.dp))
                    Column(Modifier.widthIn(max = 560.dp)) {
                        Text(vod.title, style = Typo.Riesig, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val minutes = vod.durationSecs / 60
                        Text(
                            listOfNotNull(
                                vod.year.ifEmpty { null }, vod.genre.ifEmpty { null }, if (minutes > 0) stringResource(R.string.minuten, minutes) else null,
                                if (vod.rating > 0) stringResource(R.string.bewertung, String.format(Locale.GERMAN, "%.1f", vod.rating)) else null,
                                if (seasons.size > 1) stringResource(R.string.staffeln, seasons.size) else null,
                            ).joinToString(" · "),
                            Modifier.padding(top = 6.dp), style = Typo.Text, color = Farben.TextLeise, maxLines = 2,
                        )
                        Text(
                            vod.plot.ifEmpty { if (loading) "" else error ?: stringResource(R.string.keine_beschreibung) },
                            Modifier.padding(top = 12.dp), style = Typo.Text, maxLines = 5, overflow = TextOverflow.Ellipsis,
                        )
                        if (vod.cast.isNotEmpty()) Text(stringResource(R.string.besetzung, vod.cast), Modifier.padding(top = 8.dp), style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (vod.director.isNotEmpty()) Text(stringResource(R.string.regie, vod.director), Modifier.padding(top = 2.dp), style = Typo.Klein, color = Farben.TextLeise, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(Modifier.padding(top = 18.dp).focusGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (series) {
                                if (next != null) LimoKnopf(
                                    stringResource(if (watched[next.key]?.completed == false) R.string.folge_fortsetzen else R.string.folge_abspielen, next.season, next.number),
                                    { app.openVod(PlayTarget.Episode(next.key), vod.categoryKey, onPlay) }, Modifier.focusRequester(play), Icons.Rounded.PlayArrow, primary = true,
                                ) else if (loading) Ladekreis(size = 30.dp)
                            } else {
                                val entry = watched[vod.key]
                                val resume = entry != null && !entry.completed && entry.positionMs > 0
                                LimoKnopf(
                                    stringResource(if (resume) R.string.fortsetzen else R.string.abspielen), { app.openVod(PlayTarget.Movie(vod.key), vod.categoryKey, onPlay) },
                                    Modifier.focusRequester(play), Icons.Rounded.PlayArrow, primary = true,
                                )
                                if (resume) LimoKnopf(stringResource(R.string.von_vorn), { app.openVod(PlayTarget.Movie(vod.key, true), vod.categoryKey, onPlay) }, icon = Icons.Rounded.Replay)
                            }
                            val noTrailer = stringResource(R.string.fehler_trailer)
                            if (vod.trailer.isNotEmpty()) LimoKnopf(stringResource(R.string.trailer), {
                                val url = if (vod.trailer.startsWith("http")) vod.trailer else "https://www.youtube.com/watch?v=${Uri.encode(vod.trailer)}"
                                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: ActivityNotFoundException) { app.show(noTrailer) }
                            }, icon = Icons.Rounded.Theaters)
                            LimoKnopf(stringResource(if (favorite) R.string.gemerkt else R.string.merken), { vm.toggleFavorite() }, icon = if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder)
                            if (!series) {
                                val done = watched[vod.key]?.completed == true
                                LimoKnopf(stringResource(if (done) R.string.gesehen else R.string.als_gesehen), { vm.setWatched(vod.key, vod.title, "", "", ContentKind.MOVIE, !done) }, icon = Icons.Rounded.CheckCircle)
                            }
                        }
                    }
                }
            }
            if (series && seasons.size > 1) item {
                LazyRow(Modifier.padding(top = 24.dp).focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 3.dp, horizontal = 3.dp)) {
                    items(seasons) { number ->
                        Fokusflaeche({ season = number }, color = if (number == activeSeason) Farben.FlaecheHoch else Color.Transparent) {
                            Text(stringResource(R.string.staffel, number), Modifier.padding(horizontal = 16.dp, vertical = 9.dp), style = Typo.Eintrag, color = if (number == activeSeason) Farben.Limo else Farben.TextLeise)
                        }
                    }
                }
            }
            if (series) items(episodes.filter { it.season == activeSeason }, key = { it.key }) { episode ->
                Folge(episode, watched[episode.key], Modifier.padding(top = 8.dp, end = Mass.RandSeite), { app.openVod(PlayTarget.Episode(episode.key), vod.categoryKey, onPlay) }) { episodeMenu = episode }
            }
            if (series && !loading && episodes.isEmpty()) item { Text(error ?: stringResource(R.string.keine_folgen), Modifier.padding(top = 24.dp), style = Typo.Text, color = Farben.TextLeise) }
        }
    }
    FokusStart(play, next?.key, enabled = !series || next != null)
    episodeMenu?.let { episode ->
        val done = watched[episode.key]?.completed == true
        MenuDialog(
            episode.title,
            listOf(
                MenuPunkt(stringResource(R.string.von_vorn)) { app.openVod(PlayTarget.Episode(episode.key, true), vod.categoryKey, onPlay) },
                MenuPunkt(stringResource(if (done) R.string.als_ungesehen else R.string.als_gesehen)) { vm.setWatched(episode.key, vod.title, episode.title, vod.key, ContentKind.EPISODE, !done) },
            ),
            { episodeMenu = null },
        )
    }
}

@Composable
private fun Folge(episode: EpisodeEntity, history: HistoryEntity?, modifier: Modifier, onClick: () -> Unit, onMenu: () -> Unit) {
    Fokusflaeche(onClick, modifier.fillMaxWidth().height(82.dp), onMenu, color = Farben.Flaeche) {
        Row(Modifier.fillMaxSize().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(16f / 9).clip(RoundedCornerShape(6.dp))) {
                Plakat(episode.image, "${episode.number}", Modifier.fillMaxSize())
                if (history != null && !history.completed && history.durationMs > 0) Fortschritt(history.positionMs.toFloat() / history.durationMs, Modifier.align(Alignment.BottomCenter).padding(5.dp), height = 3.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("${episode.number}. ${episode.title}", style = Typo.Eintrag, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (episode.plot.isNotEmpty()) Text(episode.plot, style = Typo.Klein, color = Farben.TextLeise, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (episode.durationSecs > 0) Text(stringResource(R.string.minuten, episode.durationSecs / 60), Modifier.padding(start = 14.dp), style = Typo.Klein, color = Farben.TextLeise)
            if (history?.completed == true) Icon(Icons.Rounded.CheckCircle, stringResource(R.string.gesehen), Modifier.padding(start = 14.dp).size(20.dp), tint = Farben.Gut)
        }
    }
}
