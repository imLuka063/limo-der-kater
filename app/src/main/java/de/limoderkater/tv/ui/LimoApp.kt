package de.limoderkater.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarViewWeek
import androidx.compose.material.icons.rounded.FiberSmartRecord
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import de.limoderkater.tv.MainActivity
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.ui.components.BestaetigungDialog
import de.limoderkater.tv.ui.components.Fokusflaeche
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.PinDialog
import de.limoderkater.tv.ui.epg.GuideScreen
import de.limoderkater.tv.ui.favorites.FavoritesScreen
import de.limoderkater.tv.ui.home.HomeScreen
import de.limoderkater.tv.ui.live.LiveScreen
import de.limoderkater.tv.ui.multi.MultiScreen
import de.limoderkater.tv.ui.player.PlayerScreen
import de.limoderkater.tv.ui.profile.ProfileDialog
import de.limoderkater.tv.ui.recordings.RecordingsScreen
import de.limoderkater.tv.ui.search.SearchScreen
import de.limoderkater.tv.ui.settings.SettingsScreen
import de.limoderkater.tv.ui.setup.SetupScreen
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.LimoTheme
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import de.limoderkater.tv.ui.vod.DetailsScreen
import de.limoderkater.tv.ui.vod.VodScreen
import de.limoderkater.tv.work.ReminderBus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

object Ziele {
    const val HOME = "home"
    const val LIVE = "live"
    const val GUIDE = "guide"
    const val FILME = "filme"
    const val SERIEN = "serien"
    const val FAVORITEN = "favoriten"
    const val AUFNAHMEN = "aufnahmen"
    const val SUCHE = "suche"
    const val MULTI = "multi"
    const val EINSTELLUNGEN = "einstellungen"
    const val DETAILS = "details/{key}"
    const val PLAYER = "player"
    const val QUELLE = "quelle"
    fun details(key: String) = "details/" + android.net.Uri.encode(key)
}

private data class Menueziel(val route: String, val title: Int, val icon: ImageVector)

private val menue = listOf(
    Menueziel(Ziele.HOME, R.string.nav_home, Icons.Rounded.Home),
    Menueziel(Ziele.LIVE, R.string.nav_live, Icons.Rounded.LiveTv),
    Menueziel(Ziele.GUIDE, R.string.nav_guide, Icons.Rounded.CalendarViewWeek),
    Menueziel(Ziele.FILME, R.string.nav_filme, Icons.Rounded.Movie),
    Menueziel(Ziele.SERIEN, R.string.nav_serien, Icons.Rounded.VideoLibrary),
    Menueziel(Ziele.FAVORITEN, R.string.nav_favoriten, Icons.Rounded.Star),
    Menueziel(Ziele.AUFNAHMEN, R.string.nav_aufnahmen, Icons.Rounded.FiberSmartRecord),
    Menueziel(Ziele.SUCHE, R.string.nav_suche, Icons.Rounded.Search),
    Menueziel(Ziele.MULTI, R.string.nav_multi, Icons.Rounded.GridView),
    Menueziel(Ziele.EINSTELLUNGEN, R.string.nav_einstellungen, Icons.Rounded.Settings),
)

@Composable
fun LimoApp(app: AppViewModel, activity: MainActivity) = LimoTheme {
    val state by app.state.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(Farben.Obsidian)) {
        when {
            !state.ready -> Ladekreis(Modifier.align(Alignment.Center))
            !state.settings.onboardingDone -> SetupScreen(firstStart = true, onDone = {})
            else -> Hauptbereich(app, state, activity)
        }
        Meldung(app)
    }
    val pin by app.pinRequest.collectAsStateWithLifecycle()
    if (pin != null) PinDialog(stringResource(R.string.pin_eingeben), app::submitPin, app::cancelPin)
}

@Composable
private fun Hauptbereich(app: AppViewModel, state: AppUiState, activity: MainActivity) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Ziele.HOME
    val fullscreen = route == Ziele.PLAYER || route == Ziele.MULTI || route == Ziele.QUELLE
    var profileDialog by remember { mutableStateOf(false) }
    val content = remember { FocusRequester() }
    val rail = remember { FocusRequester() }
    val openPlayer: () -> Unit = { nav.navigate(Ziele.PLAYER) { launchSingleTop = true } }

    fun open(target: String) {
        val go = {
            nav.navigate(target) {
                popUpTo(Ziele.HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        if (target == Ziele.EINSTELLUNGEN) app.openSettings(go) else go()
    }

    LaunchedEffect(Unit) {
        if (state.settings.resumeLastChannel && state.settings.lastChannelKey.isNotEmpty()) app.openLiveByKey(state.settings.lastChannelKey, openPlayer)
    }
    LaunchedEffect(Unit) { app.sleepTimer.fired.drop(1).collect { if (nav.currentDestination?.route == Ziele.PLAYER) nav.popBackStack() } }

    Box(Modifier.fillMaxSize()) {
        NavHost(
            nav, Ziele.HOME,
            Modifier.fillMaxSize().padding(start = if (fullscreen) 0.dp else Mass.LeisteZu).focusRequester(content).focusGroup()
                .focusProperties { onExit = { if (requestedFocusDirection == androidx.compose.ui.focus.FocusDirection.Left && !fullscreen) rail.requestFocus() } },
            enterTransition = { fadeIn(tween(160)) }, exitTransition = { fadeOut(tween(90)) },
        ) {
            composable(Ziele.HOME) { HomeScreen(app, openPlayer, { nav.navigate(Ziele.details(it)) }, { open(it) }) }
            composable(Ziele.LIVE) { LiveScreen(app, openPlayer) }
            composable(Ziele.GUIDE) { GuideScreen(app, openPlayer) }
            composable(Ziele.FILME) { VodScreen(ContentKind.MOVIE, app) { nav.navigate(Ziele.details(it)) } }
            composable(Ziele.SERIEN) { VodScreen(ContentKind.SERIES, app) { nav.navigate(Ziele.details(it)) } }
            composable(Ziele.FAVORITEN) { FavoritesScreen(app, openPlayer) { nav.navigate(Ziele.details(it)) } }
            composable(Ziele.AUFNAHMEN) { RecordingsScreen(app, openPlayer) }
            composable(Ziele.SUCHE) { SearchScreen(app, openPlayer) { nav.navigate(Ziele.details(it)) } }
            composable(Ziele.MULTI) { MultiScreen(app, onBack = { nav.popBackStack() }) }
            composable(Ziele.EINSTELLUNGEN) { SettingsScreen(app, { nav.navigate(Ziele.QUELLE) }, activity) }
            composable(Ziele.QUELLE) { SetupScreen(firstStart = false, onDone = { nav.popBackStack() }) }
            composable(Ziele.DETAILS) { DetailsScreen(app, android.net.Uri.decode(it.arguments?.getString("key").orEmpty()), openPlayer) }
            composable(Ziele.PLAYER) { PlayerScreen(app, activity, onBack = { nav.popBackStack() }, onGuide = { nav.popBackStack(); open(Ziele.GUIDE) }) }
        }
        if (!fullscreen) Leiste(route, state.profile, rail, content, { open(it) }, { profileDialog = true })
    }

    if (profileDialog) ProfileDialog(app, state, onDismiss = { profileDialog = false })
    Erinnerung(app, openPlayer)
    UpdateHinweis(app, nav)
}

@Composable
private fun Leiste(route: String, profile: ProfileEntity?, rail: FocusRequester, content: FocusRequester, onOpen: (String) -> Unit, onProfile: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // Nach einer Auswahl klappt die Leiste ein, auch wenn der neue Bildschirm noch nichts Anwählbares hat.
    var folded by remember { mutableStateOf(false) }
    val open = focused && !folded
    val width by animateDpAsState(if (open) Mass.LeisteAuf else Mass.LeisteZu, tween(180), label = "leiste")
    val selected = remember { FocusRequester() }
    // Zurück aus der geöffneten Leiste führt in den Inhalt statt aus der App.
    BackHandler(open) { runCatching { content.requestFocus() } }
    Box(Modifier.fillMaxHeight().width(width).drawBehind {
        // Aufgeklappt liegt die Leiste über dem Inhalt; der Verlauf trennt ohne harte Kante.
        if (open) drawRect(Brush.horizontalGradient(0f to Farben.Obsidian, 0.8f to Farben.Obsidian, 1f to Color.Transparent, endX = size.width * 1.25f), size = size.copy(width = size.width * 1.25f))
    }) {
        Column(
            Modifier.fillMaxHeight().padding(start = 34.dp, top = Mass.RandOben, bottom = 20.dp, end = 10.dp)
                .onFocusChanged { focused = it.hasFocus; if (!it.hasFocus) folded = false }
                .onPreviewKeyEvent { if (it.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN && it.nativeKeyEvent.keyCode in 19..22) folded = false; false }.focusRequester(rail)
                .focusProperties { onEnter = { selected.requestFocus() } }.focusGroup(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Fokusflaeche(onProfile, Modifier.height(40.dp).width(if (open) 190.dp else 46.dp), shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.padding(start = 6.dp, top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProfilBild(profile, 34)
                    if (open) { Spacer(Modifier.width(12.dp)); Text(profile?.name.orEmpty(), style = Typo.Eintrag, maxLines = 1) }
                }
            }
            Spacer(Modifier.weight(1f))
            menue.forEach { item ->
                val active = route == item.route
                Fokusflaeche(
                    { folded = true; onOpen(item.route) },
                    Modifier.height(37.dp).width(if (open) 190.dp else 46.dp).then(if (active || (item.route == Ziele.HOME && menue.none { it.route == route })) Modifier.focusRequester(selected) else Modifier),
                ) {
                    Row(Modifier.fillMaxHeight().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(item.icon, stringResource(item.title), Modifier.size(22.dp), tint = if (active) Farben.Limo else Farben.TextLeise)
                        if (open) {
                            Spacer(Modifier.width(14.dp))
                            Text(stringResource(item.title), style = Typo.Eintrag, color = if (active) Farben.Text else Farben.TextLeise, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
fun ProfilBild(profile: ProfileEntity?, size: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(size.dp).clip(CircleShape).background(Farben.Profile[(profile?.color ?: 0).mod(Farben.Profile.size)]), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.ic_kater_mono), null, Modifier.size((size * 0.72f).dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Farben.AufLimo))
    }
}

/** Kurze Rückmeldung unten links, innerhalb des sicheren Bereichs. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Meldung(app: AppViewModel) {
    val message by app.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) { if (message != null) { delay(3_500); app.clearMessage() } }
    message?.let {
        Text(
            it, Modifier.align(Alignment.BottomEnd).padding(end = Mass.RandSeite, bottom = Mass.RandOben)
                .clip(RoundedCornerShape(10.dp)).background(Farben.Text).padding(horizontal = 18.dp, vertical = 12.dp),
            style = Typo.Eintrag, color = Farben.Obsidian, maxLines = 2,
        )
    }
}

@Composable
private fun Erinnerung(app: AppViewModel, openPlayer: () -> Unit) {
    val reminder by ReminderBus.current.collectAsStateWithLifecycle()
    reminder?.let { item ->
        BestaetigungDialog(
            item.title, stringResource(R.string.erinnerung_dialog, item.channelName, de.limoderkater.tv.core.Zeit.uhrzeit(item.start)),
            stringResource(R.string.jetzt_ansehen), { app.openLiveByKey(item.channelKey, openPlayer) }, { ReminderBus.current.value = null },
        )
    }
}

@Composable
private fun UpdateHinweis(app: AppViewModel, nav: NavHostController) {
    val update by app.update.collectAsStateWithLifecycle()
    update?.let { info ->
        BestaetigungDialog(
            stringResource(R.string.update_verfuegbar, info.version), info.notes.lines().take(6).joinToString("\n").ifBlank { stringResource(R.string.update_text) },
            stringResource(R.string.update_ansehen), { app.openSettings { nav.navigate(Ziele.EINSTELLUNGEN) } }, app::dismissUpdate,
        )
    }
}
