package de.limoderkater.tv.ui.epg

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Today
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.domain.CatchupType
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Hinweis
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.Senderlogo
import de.limoderkater.tv.ui.components.rememberJetzt
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val HALF_HOUR = 1_800_000L
private const val HOUR = 3_600_000L
/** Sichtbarer Zeitraum. */
private const val SPAN = 5 * HALF_HOUR
private const val PAST = 7 * 24 * HOUR
private const val FUTURE = 7 * 24 * HOUR

@HiltViewModel
class GuideViewModel @Inject constructor(private val catalog: CatalogRepository, private val epg: EpgRepository, private val sources: SourceRepository) : ViewModel() {
    val categories: StateFlow<List<CategoryEntity>?> = catalog.categories(ContentKind.LIVE).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val filter = MutableStateFlow<CatalogFilter?>(null)
    val version = epg.version
    val channels: StateFlow<List<ChannelEntity>?> = combine(filter, categories) { f, list -> f ?: list?.firstOrNull { !it.locked }?.let { CatalogFilter.Category(it.key, it.isCustom) } }
        // Ein Raster mit mehr Zeilen bedient niemand; das Limit hält den Speicher klein.
        .flatMapLatest { f -> flow { emit(null); if (f != null) emit(catalog.channelList(f, limit = 1500)) else if (categories.value != null) emit(emptyList()) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun programs(channel: ChannelEntity, from: Long, to: Long) = epg.programs(channel, from, to)
    val refreshing = MutableStateFlow(false)
    fun refresh() = viewModelScope.launch { refreshing.value = true; sources.all().filter { it.enabled }.forEach { epg.sync(it.id) }; refreshing.value = false }
}

/**
 * Programmraster mit eigenem Cursor statt hunderter Fokusziele: Links und Rechts springen zur
 * Nachbarsendung, Hoch und Runter halten die Uhrzeit. Bleibt auch bei langen Listen flüssig.
 */
@Composable
fun GuideScreen(app: AppViewModel, onPlay: () -> Unit, vm: GuideViewModel = hiltViewModel()) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val chosen by vm.filter.collectAsStateWithLifecycle()
    val version by vm.version.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val now = rememberJetzt()
    var row by rememberSaveable { mutableIntStateOf(0) }
    var cursor by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    var window by rememberSaveable { mutableLongStateOf(System.currentTimeMillis() / HALF_HOUR * HALF_HOUR) }
    var gridFocused by remember { mutableStateOf(false) }
    var categoryMenu by remember { mutableStateOf(false) }
    var dayMenu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<Pair<ChannelEntity, Program>?>(null) }
    val grid = remember { FocusRequester() }
    val list = rememberLazyListState()
    val cache = remember(channels, version) { HashMap<String, List<Program>>() }
    val current = channels?.getOrNull(row)
    var selected by remember { mutableStateOf<Program?>(null) }

    fun jump(time: Long) {
        cursor = time.coerceIn(now - PAST, now + FUTURE)
        if (cursor < window || cursor >= window + SPAN - HALF_HOUR / 2) window = (cursor - HALF_HOUR) / HALF_HOUR * HALF_HOUR
    }

    fun jumpToNow() { val time = System.currentTimeMillis(); jump(time); window = time / HALF_HOUR * HALF_HOUR }
    // Wer weit geblättert hat, kommt mit „Zurück" erst wieder zum laufenden Programm.
    BackHandler(gridFocused && now !in window..window + SPAN) { jumpToNow() }

    LaunchedEffect(row) {
        val visible = list.layoutInfo.visibleItemsInfo
        val fully = visible.size - 2
        if (row < list.firstVisibleItemIndex) list.animateScrollToItem(row)
        else if (fully > 0 && row > list.firstVisibleItemIndex + fully - 1) list.animateScrollToItem((row - fully + 1).coerceAtLeast(0))
    }
    LaunchedEffect(channels) { row = row.coerceIn(0, (channels?.lastIndex ?: 0).coerceAtLeast(0)) }
    // Der Cursor steht immer auf einer konkreten Sendung, auch wenn die Daten erst nachladen.
    LaunchedEffect(current?.key, cursor, version) {
        selected = current?.let { channel -> vm.programs(channel, cursor - 1, cursor + 1).firstOrNull { it.isRunning(cursor) } }
    }

    Column(Modifier.fillMaxSize().padding(top = Mass.RandOben, end = Mass.RandSeite)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.nav_guide), Modifier.padding(start = 4.dp).weight(1f), style = Typo.Titel)
            val key = (chosen as? CatalogFilter.Category)?.key ?: categories?.firstOrNull { !it.locked }?.key
            LimoKnopf(
                when (chosen) { CatalogFilter.Favorites -> stringResource(R.string.nav_favoriten); else -> categories?.firstOrNull { it.key == key }?.displayName ?: stringResource(R.string.kategorie) },
                { categoryMenu = true }, icon = Icons.Rounded.ExpandMore,
            )
            LimoKnopf(Zeit.datum(cursor), { dayMenu = true }, icon = Icons.Rounded.Today)
            LimoKnopf(stringResource(R.string.jetzt), { jumpToNow(); grid.requestFocus() })
        }
        Kopfzeile(current, selected, now)
        when {
            channels == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Ladekreis() }
            channels!!.isEmpty() -> Hinweis(stringResource(R.string.keine_sender_titel), stringResource(R.string.keine_sender_text))
            else -> BoxWithConstraints(
                Modifier.fillMaxSize().focusRequester(grid).onFocusChanged { gridFocused = it.isFocused }
                    .onKeyEvent { event ->
                        val code = event.nativeKeyEvent.keyCode
                        val handled = code in GRID_KEYS || (code == android.view.KeyEvent.KEYCODE_DPAD_UP && row > 0)
                        if (!handled) return@onKeyEvent false
                        val center = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
                        if (center) {
                            if (event.type == KeyEventType.KeyUp) current?.let { c -> selected?.let { details = c to it } ?: app.openChannel(c, chosen ?: CatalogFilter.Category(c.categoryKey), onPlay) }
                            return@onKeyEvent true
                        }
                        // Vergangenes lohnt sich nur bei Sendern mit Replay. Davor gibt „Links" den Fokus an die Seitenleiste ab.
                        val oldest = if (current == null || current.catchupType == CatchupType.NONE.name) now else now - (current.catchupDays.coerceAtLeast(1) * 86_400_000L).coerceAtMost(PAST)
                        if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && (selected?.start ?: (cursor - HALF_HOUR)) <= oldest) return@onKeyEvent false
                        if (event.type == KeyEventType.KeyDown) when (code) {
                            android.view.KeyEvent.KEYCODE_DPAD_UP -> row--
                            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> row = (row + 1).coerceAtMost(channels!!.lastIndex)
                            android.view.KeyEvent.KEYCODE_PAGE_UP, android.view.KeyEvent.KEYCODE_CHANNEL_UP -> row = (row - 6).coerceAtLeast(0)
                            android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent.KEYCODE_CHANNEL_DOWN -> row = (row + 6).coerceAtMost(channels!!.lastIndex)
                            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> jump(selected?.end ?: (cursor + HALF_HOUR))
                            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> jump((selected?.start ?: (cursor - HALF_HOUR + 1)) - 1)
                        }
                        true
                    }.focusable(),
            ) {
                val nameWidth = 168.dp
                val perMs = (maxWidth - nameWidth) / SPAN.toFloat()
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.padding(start = nameWidth).height(24.dp)) {
                        repeat(5) { Text(Zeit.uhrzeit(window + it * HALF_HOUR), Modifier.width(perMs * HALF_HOUR.toFloat()), style = Typo.KleinFett, color = Farben.TextLeise) }
                    }
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxSize()) {
                            itemsIndexed(channels!!, key = { _, c -> c.key }) { index, channel ->
                                val programs by produceState(cache["${channel.key}@$window"], channel.key, window, version) {
                                    value = cache.getOrPut("${channel.key}@$window") { vm.programs(channel, window, window + SPAN) }
                                }
                                Rasterzeile(
                                    channel, programs, index == row && gridFocused, index == row, cursor, window, now, nameWidth, perMs,
                                    onChannel = { row = index; app.openChannel(channel, chosen ?: CatalogFilter.Category(channel.categoryKey), onPlay) },
                                    onProgram = { row = index; cursor = maxOf(it.start, window); details = channel to it },
                                )
                            }
                        }
                        if (now in window..window + SPAN) {
                            Box(Modifier.offset(x = nameWidth + perMs * (now - window).toFloat()).width(2.dp).fillMaxHeight().background(Farben.Live))
                        }
                    }
                }
            }
        }
    }
    FokusStart(grid, channels.isNullOrEmpty(), enabled = !channels.isNullOrEmpty())

    if (categoryMenu) MenuDialog(
        stringResource(R.string.kategorie),
        buildList {
            add(MenuPunkt(stringResource(R.string.nav_favoriten), selected = chosen == CatalogFilter.Favorites) { vm.filter.value = CatalogFilter.Favorites; row = 0 })
            categories.orEmpty().forEach { c ->
                val target = CatalogFilter.Category(c.key, c.isCustom)
                add(MenuPunkt(c.displayName, selected = chosen == target) { app.requirePin(c.locked && app.state.value.settings.hasPin) { vm.filter.value = target; row = 0 } })
            }
        },
        { categoryMenu = false },
    )
    if (dayMenu) MenuDialog(
        stringResource(R.string.tag_waehlen),
        (-3..6).map { offset ->
            val time = now + offset * 24 * HOUR
            MenuPunkt(
                when (offset) { -1 -> stringResource(R.string.gestern); 0 -> stringResource(R.string.heute); 1 -> stringResource(R.string.morgen); else -> Zeit.datum(time) },
                selected = Zeit.tag(time) == Zeit.tag(cursor),
            ) { jump(cursor + (Zeit.tag(time).toEpochDay() - Zeit.tag(cursor).toEpochDay()) * 24 * HOUR) }
        } + MenuPunkt(stringResource(if (refreshing) R.string.status_aktualisiert else R.string.epg_aktualisieren)) { vm.refresh() },
        { dayMenu = false },
    )
    details?.let { (channel, program) -> SendungDialog(app, channel, program, chosen ?: CatalogFilter.Category(channel.categoryKey), onPlay) { details = null } }
}

private val GRID_KEYS = setOf(
    android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_PAGE_UP,
    android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent.KEYCODE_CHANNEL_UP, android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
)

@Composable
private fun Kopfzeile(channel: ChannelEntity?, program: Program?, now: Long) {
    Column(Modifier.fillMaxWidth().height(82.dp).padding(start = 4.dp, top = 8.dp)) {
        if (channel != null) {
            Text(program?.title ?: stringResource(R.string.keine_epg_daten), style = Typo.Abschnitt, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(channel.displayName, program?.let { "${Zeit.uhrzeit(it.start)}–${Zeit.uhrzeit(it.end)}" }, program?.category?.ifEmpty { null },
                    program?.takeIf { it.isRunning(now) }?.let { stringResource(R.string.noch_minuten, ((it.end - now) / 60_000).coerceAtLeast(1)) }).joinToString(" · "),
                style = Typo.Klein, color = Farben.TextLeise, maxLines = 1,
            )
            Text(program?.description.orEmpty().replace('\n', ' '), style = Typo.Klein, color = Farben.TextSchwach, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Rasterzeile(
    channel: ChannelEntity, programs: List<Program>?, active: Boolean, marked: Boolean, cursor: Long, window: Long, now: Long,
    nameWidth: Dp, perMs: Dp, onChannel: () -> Unit, onProgram: (Program) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(46.dp)) {
        Row(Modifier.width(nameWidth - 6.dp).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(if (marked) Farben.FlaecheHoch else Color.Transparent).clickable(onClick = onChannel).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Senderlogo(channel.logo, channel.displayName, Modifier.size(42.dp, 30.dp))
            Spacer(Modifier.width(8.dp))
            Text(channel.displayName, style = Typo.Klein, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.fillMaxSize()) {
            if (programs != null && programs.isEmpty()) Zelle(stringResource(R.string.keine_epg_daten), active, true, Modifier.fillMaxSize()) {}
            programs?.forEach { program ->
                val from = maxOf(program.start, window)
                val to = minOf(program.end, window + SPAN)
                if (to - from > 60_000) {
                    Zelle(
                        program.title, active && cursor >= program.start && cursor < program.end, program.end <= now,
                        Modifier.offset(x = perMs * (from - window).toFloat()).width(perMs * (to - from).toFloat() - 3.dp).fillMaxHeight(), program.isRunning(now),
                    ) { onProgram(program) }
                }
            }
        }
    }
}

@Composable
private fun Zelle(text: String, focused: Boolean, past: Boolean, modifier: Modifier, running: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier.clip(shape).background(if (focused) Farben.FlaecheFokus else if (running) Farben.FlaecheHoch else Farben.Flaeche)
            .then(if (focused) Modifier.border(3.dp, Farben.Limo, shape) else Modifier).clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Text(text, style = Typo.Klein, color = if (past) Farben.TextSchwach else Farben.Text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** Detailansicht einer Sendung mit allen passenden Aktionen. */
@Composable
fun SendungDialog(app: AppViewModel, channel: ChannelEntity, program: Program, filter: CatalogFilter, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val now = rememberJetzt()
    val first = remember { FocusRequester() }
    val replay = channel.hasCatchup && program.start < now && program.start > now - channel.catchupDays * 24 * HOUR
    LimoDialog(onDismiss, 560.dp) {
        Text(program.title, style = Typo.Titel, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(channel.displayName, Zeit.datum(program.start), "${Zeit.uhrzeit(program.start)}–${Zeit.uhrzeit(program.end)}", program.category).filter { it.isNotEmpty() }.joinToString(" · "),
            Modifier.padding(top = 4.dp), style = Typo.Klein, color = Farben.TextLeise,
        )
        Text(program.description.ifEmpty { stringResource(R.string.keine_beschreibung) }, Modifier.padding(vertical = 16.dp), style = Typo.Text, color = Farben.TextLeise, maxLines = 8, overflow = TextOverflow.Ellipsis)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val live = program.isRunning(now)
            val actions = buildList<Pair<String, () -> Unit>> {
                if (live) add(stringResource(R.string.live_ansehen) to { app.openChannel(channel, filter, onPlay) })
                if (replay) add(stringResource(if (live) R.string.von_anfang else R.string.replay_ansehen) to { app.openReplay(channel, program, onPlay) })
                if (program.start > now) add(stringResource(R.string.erinnern) to { app.remind(channel, program) })
                if (program.end > now) add(stringResource(R.string.aufnehmen) to { app.record(channel, program) })
                if (!live) add(stringResource(R.string.sender_einschalten) to { app.openChannel(channel, filter, onPlay) })
            }
            actions.chunked(2).forEachIndexed { line, pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEachIndexed { index, (title, action) ->
                        LimoKnopf(title, { onDismiss(); action() }, if (line == 0 && index == 0) Modifier.focusRequester(first) else Modifier, primary = line == 0 && index == 0)
                    }
                }
            }
        }
    }
    FokusStart(first)
}
