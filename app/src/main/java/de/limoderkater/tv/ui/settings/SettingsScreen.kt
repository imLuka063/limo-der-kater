package de.limoderkater.tv.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CalendarViewWeek
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FiberSmartRecord
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import de.limoderkater.tv.BuildConfig
import de.limoderkater.tv.MainActivity
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Zeit
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.settings.BufferMode
import de.limoderkater.tv.data.settings.DecoderMode
import de.limoderkater.tv.data.settings.DohMode
import de.limoderkater.tv.data.settings.ExternalPlayer
import de.limoderkater.tv.data.settings.LiveFormat
import de.limoderkater.tv.data.settings.ProxyMode
import de.limoderkater.tv.data.settings.RecordingTarget
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.ui.AppViewModel
import de.limoderkater.tv.ui.components.BestaetigungDialog
import de.limoderkater.tv.ui.components.EingabeDialog
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.LimoDialog
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.components.PinDialog
import de.limoderkater.tv.ui.components.Schalter
import de.limoderkater.tv.ui.player.label
import de.limoderkater.tv.ui.recordings.label
import de.limoderkater.tv.ui.setup.Formular
import de.limoderkater.tv.ui.setup.SetupViewModel
import de.limoderkater.tv.ui.setup.Smartphone
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import java.io.File

private enum class Bereich(val title: Int, val icon: ImageVector) {
    QUELLEN(R.string.bereich_quellen, Icons.Rounded.Dns), SENDER(R.string.bereich_sender, Icons.Rounded.Tune), WIEDERGABE(R.string.bereich_wiedergabe, Icons.Rounded.PlayCircle),
    GUIDE(R.string.nav_guide, Icons.Rounded.CalendarViewWeek), AUFNAHME(R.string.bereich_aufnahme, Icons.Rounded.FiberSmartRecord), PROFILE(R.string.bereich_profile, Icons.Rounded.Group),
    SCHUTZ(R.string.bereich_schutz, Icons.Rounded.Lock), NETZWERK(R.string.bereich_netzwerk, Icons.Rounded.Lan), BACKUP(R.string.bereich_backup, Icons.Rounded.Backup),
    SYSTEM(R.string.bereich_system, Icons.Rounded.MonitorHeart),
}

/** Ein offener Dialog; Inhalt wird als Funktion hinterlegt, damit jede Zeile nur ihre Werte beschreibt. */
private typealias Fenster = @Composable (() -> Unit) -> Unit

@Composable
fun SettingsScreen(app: AppViewModel, onAddSource: () -> Unit, activity: MainActivity, vm: SettingsViewModel = hiltViewModel()) {
    var section by rememberSaveable { mutableStateOf(Bereich.QUELLEN) }
    var dialog by remember { mutableStateOf<Fenster?>(null) }
    val focus = remember { FocusRequester() }
    Row(Modifier.fillMaxSize().padding(top = Mass.RandOben)) {
        LazyColumn(Modifier.width(236.dp).fillMaxHeight().focusRestorer(focus).focusGroup(), contentPadding = PaddingValues(start = 3.dp, top = 3.dp, end = 14.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(Bereich.entries) { item ->
                Listeneintrag(stringResource(item.title), { section = item }, if (item == section) Modifier.focusRequester(focus) else Modifier, icon = item.icon, selected = item == section)
            }
        }
        when (section) {
            Bereich.SENDER -> ManagerScreen(vm, Modifier.weight(1f).padding(end = Mass.RandSeite))
            else -> Inhalt(section, vm, app, activity, onAddSource, Modifier.weight(1f).padding(end = Mass.RandSeite)) { dialog = it }
        }
    }
    FokusStart(focus)
    dialog?.invoke { dialog = null }
}

@Composable
private fun Inhalt(section: Bereich, vm: SettingsViewModel, app: AppViewModel, activity: MainActivity, onAddSource: () -> Unit, modifier: Modifier, open: (Fenster) -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val epgCount by vm.epgCount.collectAsStateWithLifecycle()
    val res = androidx.compose.ui.platform.LocalResources.current
    fun t(id: Int, vararg args: Any) = res.getString(id, *args)
    LaunchedEffect(section) { if (section == Bereich.SYSTEM) vm.cacheSize() }

    fun LazyListScope.zeile(title: Int, value: String?, onClick: () -> Unit) = item(title) { Listeneintrag(stringResource(title), onClick, subtitle = value) }
    fun LazyListScope.schalter(title: Int, text: Int?, on: Boolean, set: (Boolean) -> Unit) =
        item(title) { Listeneintrag(stringResource(title), { set(!on) }, subtitle = text?.let { stringResource(it) }) { Schalter(on) } }
    fun <T> LazyListScope.auswahl(title: Int, value: T, options: List<Pair<T, String>>, set: (T) -> Unit) =
        zeile(title, options.firstOrNull { it.first == value }?.second ?: value.toString()) {
            open { close -> MenuDialog(stringResource(title), options.map { (option, label) -> MenuPunkt(label, selected = option == value) { set(option) } }, close) }
        }
    fun LazyListScope.text(title: Int, value: String, hint: Int? = null, password: Boolean = false, number: Boolean = false, set: (String) -> Unit) =
        zeile(title, when { value.isEmpty() -> t(hint ?: R.string.nicht_gesetzt); password -> "••••••"; else -> value }) {
            open { close -> EingabeDialog(stringResource(title), if (password) "" else value, set, close, hint?.let { stringResource(it) }.orEmpty(), password, if (number) KeyboardType.Number else KeyboardType.Text) }
        }
    fun LazyListScope.titel(text: Int) = item("t$text") { Text(stringResource(text), Modifier.padding(start = 14.dp, top = 14.dp, bottom = 4.dp), style = Typo.KleinFett, color = Farben.TextSchwach) }
    fun hours(h: Int) = if (h == 0) t(R.string.nur_manuell) else t(R.string.alle_stunden, h)

    LazyColumn(modifier, contentPadding = PaddingValues(start = 3.dp, top = 3.dp, end = 3.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when (section) {
            Bereich.QUELLEN -> {
                items(sources, key = { it.id }) { source ->
                    Listeneintrag(source.name, { open { close -> QuelleDialog(source, vm, open, close) } }, subtitle = quelleText(source, source.id in syncing)) { Schalter(source.enabled) }
                }
                zeile(R.string.quelle_hinzufuegen, t(R.string.quelle_hinzufuegen_text), onAddSource)
                if (sources.isNotEmpty()) zeile(R.string.alle_aktualisieren, null) { vm.syncAll() }
            }
            Bereich.WIEDERGABE -> {
                titel(R.string.titel_player)
                auswahl(R.string.puffer, s.bufferMode, listOf(BufferMode.KLEIN to t(R.string.puffer_klein), BufferMode.MITTEL to t(R.string.puffer_mittel), BufferMode.GROSS to t(R.string.puffer_gross), BufferMode.INDIVIDUELL to t(R.string.puffer_individuell, s.bufferCustomSeconds))) { v -> vm.set { it.copy(bufferMode = v) } }
                if (s.bufferMode == BufferMode.INDIVIDUELL) text(R.string.puffer_sekunden, "${s.bufferCustomSeconds}", R.string.puffer_sekunden_hinweis, number = true) { v -> v.toIntOrNull()?.let { n -> vm.set { it.copy(bufferCustomSeconds = n.coerceIn(2, 120)) } } }
                auswahl(R.string.decoder, s.decoderMode, listOf(DecoderMode.AUTOMATISCH to t(R.string.decoder_auto), DecoderMode.HARDWARE to t(R.string.decoder_hw), DecoderMode.SOFTWARE to t(R.string.decoder_sw))) { v -> vm.set { it.copy(decoderMode = v) } }
                auswahl(R.string.bildformat, s.aspectMode, de.limoderkater.tv.data.settings.AspectMode.entries.map { it to t(it.label()) }) { v -> vm.set { it.copy(aspectMode = v) } }
                schalter(R.string.afr, R.string.afr_text, s.frameRateMatching) { v -> vm.set { it.copy(frameRateMatching = v) } }
                schalter(R.string.bild_in_bild, R.string.pip_text, s.pictureInPicture) { v -> vm.set { it.copy(pictureInPicture = v) } }
                auswahl(R.string.live_format, s.liveFormat, listOf(LiveFormat.TS to t(R.string.live_ts), LiveFormat.HLS to t(R.string.live_hls))) { v -> vm.set { it.copy(liveFormat = v) } }
                auswahl(R.string.externer_player, s.externalPlayer, listOf(ExternalPlayer.INTERN to t(R.string.player_intern), ExternalPlayer.VLC to t(R.string.player_vlc), ExternalPlayer.MX_PLAYER to t(R.string.player_mx), ExternalPlayer.SYSTEM to t(R.string.player_system))) { v -> vm.set { it.copy(externalPlayer = v) } }
                schalter(R.string.live_vorschau, R.string.live_vorschau_text, s.livePreview) { v -> vm.set { it.copy(livePreview = v) } }
                titel(R.string.titel_sprache)
                val languages = listOf("de" to t(R.string.deutsch), "en" to t(R.string.englisch), "fr" to t(R.string.franzoesisch), "tr" to t(R.string.tuerkisch), "es" to t(R.string.spanisch), "it" to t(R.string.italienisch))
                auswahl(R.string.audio_sprache, s.audioLanguage, listOf("" to t(R.string.wie_sender)) + languages) { v -> vm.set { it.copy(audioLanguage = v) } }
                auswahl(R.string.untertitel, s.subtitleLanguage, listOf("" to t(R.string.aus)) + languages) { v -> vm.set { it.copy(subtitleLanguage = v) } }
                auswahl(R.string.tonversatz, s.audioDelayMs, (-500..500 step 50).map { it to t(R.string.millisekunden, it) }) { v -> vm.set { it.copy(audioDelayMs = v) } }
                titel(R.string.titel_serien)
                schalter(R.string.autoplay, R.string.autoplay_text, s.autoplayNext) { v -> vm.set { it.copy(autoplayNext = v) } }
                schalter(R.string.intro_knopf, R.string.intro_text, s.skipIntroButton) { v -> vm.set { it.copy(skipIntroButton = v) } }
            }
            Bereich.GUIDE -> {
                auswahl(R.string.epg_intervall, s.epgRefreshHours, listOf(0, 3, 6, 12, 24, 48).map { it to hours(it) }) { v -> vm.set { it.copy(epgRefreshHours = v) } }
                zeile(R.string.epg_aktualisieren, results["epg"] ?: t(R.string.epg_anzahl, epgCount)) { vm.syncEpg() }
                auswahl(R.string.erinnerung_vorlauf, s.reminderLeadMinutes, listOf(0, 1, 2, 5, 10, 15).map { it to t(R.string.minuten, it) }) { v -> vm.set { it.copy(reminderLeadMinutes = v) } }
                item("overlay") { OverlayZeile(activity, app) }
                item("hinweis") { Text(stringResource(R.string.epg_hinweis), Modifier.padding(14.dp), style = Typo.Klein, color = Farben.TextSchwach) }
            }
            Bereich.AUFNAHME -> {
                auswahl(R.string.speicherziel, s.recordingTarget, RecordingTarget.entries.map { it to t(it.label()) }) { v -> vm.set { it.copy(recordingTarget = v) } }
                if (s.recordingTarget == RecordingTarget.SMB) {
                    text(R.string.smb_server, s.smbHost, R.string.smb_server_hinweis) { v -> vm.set { it.copy(smbHost = v.removePrefix("smb://").trim('/', '\\')) } }
                    text(R.string.smb_freigabe, s.smbShare, R.string.smb_freigabe_hinweis) { v -> vm.set { it.copy(smbShare = v.trim('/', '\\')) } }
                    text(R.string.smb_ordner, s.smbPath, R.string.smb_ordner_hinweis) { v -> vm.set { it.copy(smbPath = v) } }
                    text(R.string.feld_benutzer, s.smbUser, R.string.smb_gast) { v -> vm.set { it.copy(smbUser = v) } }
                    text(R.string.feld_passwort, s.smbPassword, password = true) { v -> vm.set { it.copy(smbPassword = v) } }
                }
                zeile(R.string.speicher_pruefen, results["speicher"]) { vm.checkStorage() }
                auswahl(R.string.vorlauf, s.recordingLeadMinutes, listOf(0, 1, 2, 5, 10).map { it to t(R.string.minuten, it) }) { v -> vm.set { it.copy(recordingLeadMinutes = v) } }
                auswahl(R.string.nachlauf, s.recordingTrailMinutes, listOf(0, 2, 5, 10, 15, 30).map { it to t(R.string.minuten, it) }) { v -> vm.set { it.copy(recordingTrailMinutes = v) } }
                item("hinweis") { Text(stringResource(R.string.aufnahme_hinweis), Modifier.padding(14.dp), style = Typo.Klein, color = Farben.TextSchwach) }
            }
            Bereich.PROFILE -> {
                items(profiles, key = { it.id }) { profile ->
                    Listeneintrag(profile.name, { open { close -> ProfilDialog(profile, vm, app, open, close) } }, subtitle = stringResource(if (profile.isKids) R.string.kinderprofil else R.string.profil)) { de.limoderkater.tv.ui.ProfilBild(profile, 30) }
                }
                zeile(R.string.profil_neu, null) { open { close -> EingabeDialog(stringResource(R.string.profil_neu), "", { if (it.isNotBlank()) vm.save(ProfileEntity(name = it, color = profiles.size)) }, close) } }
                zeile(R.string.kinderprofil_neu, t(R.string.kinderprofil_text)) { open { close -> EingabeDialog(stringResource(R.string.kinderprofil_neu), "", { if (it.isNotBlank()) vm.save(ProfileEntity(name = it, color = profiles.size, isKids = true)) }, close) } }
                zeile(R.string.verlauf_leeren, results["verlauf"]) { open { close -> BestaetigungDialog(stringResource(R.string.verlauf_leeren), stringResource(R.string.verlauf_leeren_text), stringResource(R.string.loeschen), { vm.clearHistory() }, close) } }
            }
            Bereich.SCHUTZ -> {
                zeile(if (s.hasPin) R.string.pin_aendern else R.string.pin_festlegen, t(R.string.pin_text)) { open { close -> NeuePin(vm, close) } }
                if (s.hasPin) {
                    schalter(R.string.einstellungen_sperren, R.string.einstellungen_sperren_text, s.lockSettings) { v -> vm.set { it.copy(lockSettings = v) } }
                    zeile(R.string.pin_entfernen, null) { open { close -> BestaetigungDialog(stringResource(R.string.pin_entfernen), stringResource(R.string.pin_entfernen_text), stringResource(R.string.entfernen), { vm.setPin(null) }, close) } }
                }
                item("hinweis") { Text(stringResource(R.string.schutz_hinweis), Modifier.padding(14.dp), style = Typo.Klein, color = Farben.TextSchwach) }
            }
            Bereich.NETZWERK -> {
                auswahl(R.string.zeitlimit, s.timeoutSeconds, listOf(5, 10, 20, 30, 60, 120).map { it to t(R.string.sekunden, it) }) { v -> vm.set { it.copy(timeoutSeconds = v) } }
                text(R.string.feld_agent, s.userAgent, R.string.agent_standard) { v -> vm.set { it.copy(userAgent = v) } }
                auswahl(R.string.doh, s.dohMode, listOf(DohMode.AUS to t(R.string.doh_aus), DohMode.CLOUDFLARE to "Cloudflare", DohMode.GOOGLE to "Google", DohMode.QUAD9 to "Quad9", DohMode.EIGENER to t(R.string.doh_eigener))) { v -> vm.set { it.copy(dohMode = v) } }
                if (s.dohMode == DohMode.EIGENER) text(R.string.doh_adresse, s.dohUrl, R.string.doh_adresse_hinweis) { v -> vm.set { it.copy(dohUrl = v) } }
                auswahl(R.string.proxy, s.proxyMode, listOf(ProxyMode.AUS to t(R.string.aus), ProxyMode.HTTP to "HTTP", ProxyMode.SOCKS to "SOCKS5")) { v -> vm.set { it.copy(proxyMode = v) } }
                if (s.proxyMode != ProxyMode.AUS) {
                    text(R.string.feld_server, s.proxyHost) { v -> vm.set { it.copy(proxyHost = v) } }
                    text(R.string.proxy_port, if (s.proxyPort > 0) "${s.proxyPort}" else "", number = true) { v -> vm.set { it.copy(proxyPort = v.toIntOrNull()?.coerceIn(0, 65535) ?: 0) } }
                    text(R.string.feld_benutzer, s.proxyUser, R.string.optional) { v -> vm.set { it.copy(proxyUser = v) } }
                    text(R.string.feld_passwort, s.proxyPassword, R.string.optional, password = true) { v -> vm.set { it.copy(proxyPassword = v) } }
                }
            }
            Bereich.BACKUP -> {
                zeile(R.string.backup_erstellen, results["backup"] ?: t(R.string.backup_erstellen_text)) {
                    open { close -> EingabeDialog(stringResource(R.string.backup_passwort), "", { vm.export(it) }, close, stringResource(R.string.backup_passwort_hinweis), password = true) }
                }
                zeile(R.string.weg_backup, t(R.string.backup_ersetzt)) { open { close -> BackupListe(vm, open, close) } }
                schalter(R.string.auto_backup, R.string.auto_backup_text, s.autoBackup) { v ->
                    if (v && s.backupPassword.length < 4) open { close -> EingabeDialog(stringResource(R.string.backup_passwort), "", { pw -> if (pw.length >= 4) vm.set { it.copy(autoBackup = true, backupPassword = pw) } }, close, stringResource(R.string.backup_passwort_hinweis), password = true) }
                    else vm.set { it.copy(autoBackup = v) }
                }
                zeile(R.string.backup_handy, t(R.string.backup_handy_text)) { open { close -> HandyDialog(close) } }
            }
            Bereich.SYSTEM -> {
                titel(R.string.titel_diagnose)
                zeile(R.string.speedtest, results["speed"] ?: t(R.string.speedtest_text)) { vm.speedTest() }
                zeile(R.string.stream_check, results["stream"] ?: t(R.string.stream_check_text)) { vm.streamCheck() }
                zeile(R.string.cache_leeren, results["cache"]) { vm.clearCache() }
                zeile(R.string.log_exportieren, results["log"] ?: t(R.string.log_text)) { vm.exportLog() }
                zeile(R.string.log_leeren, null) { vm.clearLog() }
                titel(R.string.titel_start)
                schalter(R.string.autostart, R.string.autostart_text, s.autostart) { v -> vm.set { it.copy(autostart = v) }; if (v && !Settings.canDrawOverlays(activity)) overlay(activity, app) }
                schalter(R.string.letzter_sender_start, null, s.resumeLastChannel) { v -> vm.set { it.copy(resumeLastChannel = v) } }
                titel(R.string.titel_update)
                zeile(R.string.update_suchen, results["update"] ?: t(R.string.version, BuildConfig.VERSION_NAME)) { vm.checkUpdate() }
                schalter(R.string.update_beim_start, null, s.updateCheck) { v -> vm.set { it.copy(updateCheck = v) } }
                text(R.string.update_repo, s.updateRepo.ifEmpty { BuildConfig.GITHUB_REPO }, R.string.update_repo_hinweis) { v -> vm.set { it.copy(updateRepo = v) } }
            }
            Bereich.SENDER -> Unit
        }
    }
}

private fun overlay(activity: MainActivity, app: AppViewModel) {
    val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}"))
    if (runCatching { activity.startActivity(intent) }.isFailure) app.show(activity.getString(R.string.fehler_overlay))
}

@Composable
private fun OverlayZeile(activity: MainActivity, app: AppViewModel) {
    val granted = Settings.canDrawOverlays(activity)
    Listeneintrag(stringResource(R.string.overlay), { overlay(activity, app) }, subtitle = stringResource(R.string.overlay_text)) { Schalter(granted) }
}

@Composable
private fun quelleText(source: SourceEntity, busy: Boolean): String {
    val type = stringResource(when (source.type) { SourceType.XTREAM -> R.string.weg_xtream; SourceType.M3U_URL -> R.string.weg_m3u; SourceType.M3U_FILE -> R.string.weg_datei; SourceType.STALKER -> R.string.weg_stalker })
    return when {
        busy -> "$type · ${stringResource(R.string.status_aktualisiert)}"
        source.lastError != null -> "$type · ${source.lastError}"
        source.lastSync == 0L -> type
        else -> listOfNotNull(type, stringResource(R.string.zuletzt_aktualisiert, Zeit.datumUhrzeit(source.lastSync)), if (source.expiresAt > 0) stringResource(R.string.laeuft_ab, Zeit.datumJahr(source.expiresAt)) else null).joinToString(" · ")
    }
}

@Composable
private fun QuelleDialog(source: SourceEntity, vm: SettingsViewModel, open: (Fenster) -> Unit, close: () -> Unit) {
    MenuDialog(
        source.name,
        listOf(
            MenuPunkt(stringResource(if (source.enabled) R.string.deaktivieren else R.string.aktivieren)) { vm.toggle(source) },
            MenuPunkt(stringResource(R.string.jetzt_aktualisieren)) { vm.sync(source) },
            MenuPunkt(stringResource(R.string.bearbeiten)) { open { done -> QuelleBearbeiten(source, vm, done) } },
            MenuPunkt(stringResource(R.string.aktualisierung), subtitle = if (source.refreshHours == 0) stringResource(R.string.nur_manuell) else stringResource(R.string.alle_stunden, source.refreshHours)) {
                open { done -> MenuDialog(stringResource(R.string.aktualisierung), listOf(0, 6, 12, 24, 72, 168).map { h -> MenuPunkt(if (h == 0) stringResource(R.string.nur_manuell) else stringResource(R.string.alle_stunden, h), selected = h == source.refreshHours) { vm.setRefresh(source, h) } }, done) }
            },
            MenuPunkt(stringResource(R.string.epg_versatz), subtitle = stringResource(R.string.minuten, source.epgOffsetMinutes)) {
                open { done -> MenuDialog(stringResource(R.string.epg_versatz), (-720..720 step 30).map { m -> MenuPunkt(String.format(java.util.Locale.GERMAN, "%+d:%02d h", m / 60, kotlin.math.abs(m % 60)).let { if (m in -59..-1) "-0:%02d h".format(-m) else it }, selected = m == source.epgOffsetMinutes) { vm.setOffset(source, m) } }, done) }
            },
            MenuPunkt(stringResource(R.string.nach_oben)) { vm.move(source, -1) },
            MenuPunkt(stringResource(R.string.nach_unten)) { vm.move(source, 1) },
            MenuPunkt(stringResource(R.string.loeschen)) { open { done -> BestaetigungDialog(stringResource(R.string.quelle_loeschen), stringResource(R.string.quelle_loeschen_text, source.name), stringResource(R.string.loeschen), { vm.delete(source) }, done) } },
        ),
        close,
    )
}

@Composable
private fun QuelleBearbeiten(source: SourceEntity, vm: SettingsViewModel, close: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    LimoDialog(close, 580.dp) { Formular(source.type, error, { edited -> vm.save(edited) { problem -> if (problem == null) close() else error = problem } }, source, close) }
}

@Composable
private fun ProfilDialog(profile: ProfileEntity, vm: SettingsViewModel, app: AppViewModel, open: (Fenster) -> Unit, close: () -> Unit) {
    val failed = stringResource(R.string.fehler_letztes_profil)
    MenuDialog(
        profile.name,
        buildList {
            add(MenuPunkt(stringResource(R.string.umbenennen)) { open { done -> EingabeDialog(stringResource(R.string.umbenennen), profile.name, { if (it.isNotBlank()) vm.save(profile.copy(name = it)) }, done) } })
            add(MenuPunkt(stringResource(R.string.farbe_wechseln)) { vm.save(profile.copy(color = (profile.color + 1) % Farben.Profile.size)) })
            if (profile.isKids) add(MenuPunkt(stringResource(R.string.kategorien_freigeben), subtitle = stringResource(R.string.kategorien_freigeben_text)) { open { done -> FreigabeDialog(profile, vm, done) } })
            add(MenuPunkt(stringResource(R.string.loeschen)) { open { done -> BestaetigungDialog(stringResource(R.string.profil_loeschen), stringResource(R.string.profil_loeschen_text, profile.name), stringResource(R.string.loeschen), { vm.delete(profile) { app.show(failed) } }, done) } })
        },
        close,
    )
}

@Composable
private fun NeuePin(vm: SettingsViewModel, close: () -> Unit) {
    var first by remember { mutableStateOf<String?>(null) }
    val mismatch = stringResource(R.string.pin_ungleich)
    PinDialog(stringResource(if (first == null) R.string.pin_neu else R.string.pin_wiederholen), { pin ->
        when (first) {
            null -> { first = pin; null }
            pin -> { vm.setPin(pin); close(); null }
            else -> { first = null; mismatch }
        }
    }, close)
}

@Composable
private fun BackupListe(vm: SettingsViewModel, open: (Fenster) -> Unit, close: () -> Unit) {
    val files: List<File> = remember { vm.backups() }
    MenuDialog(
        stringResource(R.string.weg_backup),
        if (files.isEmpty()) listOf(MenuPunkt(stringResource(R.string.keine_backups), subtitle = stringResource(R.string.keine_backups_text)) {})
        else files.map { file ->
            MenuPunkt(file.name.removeSuffix(BackupManager.EXTENSION)) { open { done -> EingabeDialog(stringResource(R.string.backup_passwort), "", { vm.restore(file, it) }, done, stringResource(R.string.backup_ersetzt), password = true) } }
        },
        close,
    )
}

@Composable
private fun HandyDialog(close: () -> Unit) {
    val setup: SetupViewModel = hiltViewModel()
    LimoDialog(close, 720.dp) { Column(Modifier.padding(8.dp)) { Smartphone(setup, close, close) } }
}
