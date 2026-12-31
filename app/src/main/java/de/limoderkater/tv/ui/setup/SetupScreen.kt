package de.limoderkater.tv.ui.setup

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.lan.LanServer
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.ui.components.EingabeDialog
import de.limoderkater.tv.ui.components.FokusStart
import de.limoderkater.tv.ui.components.Ladekreis
import de.limoderkater.tv.ui.components.LimoKnopf
import de.limoderkater.tv.ui.components.Listeneintrag
import de.limoderkater.tv.ui.components.MenuDialog
import de.limoderkater.tv.ui.components.MenuPunkt
import de.limoderkater.tv.ui.theme.Farben
import de.limoderkater.tv.ui.theme.Mass
import de.limoderkater.tv.ui.theme.Typo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SetupUi(val busy: Boolean = false, val error: String? = null, val saved: SourceEntity? = null)

@HiltViewModel
class SetupViewModel @Inject constructor(
    @ApplicationContext private val context: android.content.Context,
    val sources: SourceRepository,
    val lan: LanServer,
    private val backup: BackupManager,
    private val settings: SettingsStore,
) : ViewModel() {
    private val _ui = MutableStateFlow(SetupUi())
    val ui: StateFlow<SetupUi> = _ui
    fun clear() { _ui.value = SetupUi() }

    fun save(source: SourceEntity) = viewModelScope.launch {
        _ui.value = SetupUi(busy = true)
        val named = source.copy(name = source.name.ifBlank { context.getString(R.string.quelle_standardname) })
        sources.save(named).onSuccess { id ->
            sources.syncInBackground(id)
            _ui.value = SetupUi(saved = named.copy(id = id))
        }.onFailure { _ui.value = SetupUi(error = it.message) }
    }

    fun importFile(uri: android.net.Uri) = viewModelScope.launch {
        _ui.value = SetupUi(busy = true)
        val result = sources.guarded {
            withContext(Dispatchers.IO) {
                val file = File(File(context.filesDir, "playlists").apply { mkdirs() }, "datei-${System.currentTimeMillis()}.m3u")
                context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use(input::copyTo) }
                file
            }
        }
        result.onSuccess { save(SourceEntity(name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.').orEmpty().take(40), type = SourceType.M3U_FILE, url = it.path, refreshHours = 0)) }
            .onFailure { _ui.value = SetupUi(error = it.message) }
    }

    fun backups() = backup.files()
    fun restore(file: File, password: String, onDone: () -> Unit) = viewModelScope.launch {
        _ui.value = SetupUi(busy = true)
        sources.guarded { backup.restore(withContext(Dispatchers.IO) { file.readBytes() }, password) }.onSuccess {
            sources.all().forEach { sources.syncInBackground(it.id) }
            _ui.value = SetupUi(); onDone()
        }.onFailure { _ui.value = SetupUi(error = it.message) }
    }

    fun finish(onDone: () -> Unit) = viewModelScope.launch { settings.update { it.copy(onboardingDone = true) }; onDone() }
    suspend fun hasSources() = sources.sources.first().isNotEmpty()
}

/** Setup-Assistent: beim ersten Start und zum Hinzufügen weiterer Quellen. */
@Composable
fun SetupScreen(firstStart: Boolean, onDone: () -> Unit, vm: SetupViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf<SourceType?>(null) }
    var phone by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf<List<File>?>(null) }
    var backup by remember { mutableStateOf<File?>(null) }
    var pickerError by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFile) }
    BackHandler(!firstStart || form != null || phone) { if (form != null) form = null else if (phone) phone = false else onDone() }

    Row(Modifier.fillMaxSize().padding(horizontal = Mass.RandSeite, vertical = Mass.RandOben)) {
        Column(Modifier.weight(0.42f).fillMaxHeight().padding(end = 40.dp), verticalArrangement = Arrangement.Center) {
            Image(painterResource(R.drawable.ic_kater), null, Modifier.size(104.dp))
            Text(stringResource(if (firstStart) R.string.app_name else R.string.quelle_hinzufuegen), Modifier.padding(top = 18.dp), style = Typo.Riesig)
            Text(stringResource(if (firstStart) R.string.setup_text else R.string.setup_text_weitere), Modifier.padding(top = 12.dp), style = Typo.Text, color = Farben.TextLeise)
            Text(stringResource(R.string.setup_rechtlich), Modifier.padding(top = 18.dp), style = Typo.Klein, color = Farben.TextSchwach)
        }
        Box(Modifier.weight(0.58f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
            val saved = ui.saved
            when {
                saved != null -> Fertig(saved, vm, { vm.clear(); form = null }) { vm.finish(onDone) }
                ui.busy -> Column { Ladekreis(); Text(stringResource(R.string.zugang_wird_geprueft), Modifier.padding(top = 16.dp), style = Typo.Abschnitt) }
                phone -> Smartphone(vm, onDone = { vm.finish(onDone) }) { phone = false }
                form != null -> Formular(form!!, ui.error, vm::save) { vm.clear(); form = null }
                else -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    (ui.error ?: if (pickerError) stringResource(R.string.fehler_dateiauswahl) else null)?.let { Text(it, Modifier.padding(start = 14.dp, bottom = 8.dp), style = Typo.Text, color = Farben.Live) }
                    Auswahl(R.string.weg_smartphone, R.string.weg_smartphone_text, Icons.Rounded.QrCode2, Modifier.focusRequester(focus)) { phone = true }
                    Auswahl(R.string.weg_xtream, R.string.weg_xtream_text, Icons.Rounded.Dns) { form = SourceType.XTREAM }
                    Auswahl(R.string.weg_m3u, R.string.weg_m3u_text, Icons.Rounded.Link) { form = SourceType.M3U_URL }
                    Auswahl(R.string.weg_datei, R.string.weg_datei_text, Icons.Rounded.FolderOpen) { pickerError = runCatching { picker.launch(arrayOf("*/*")) }.isFailure }
                    Auswahl(R.string.weg_stalker, R.string.weg_stalker_text, Icons.Rounded.Router) { form = SourceType.STALKER }
                    Auswahl(R.string.weg_backup, R.string.weg_backup_text, Icons.Rounded.SettingsBackupRestore) { backups = vm.backups() }
                    if (firstStart) LimoKnopf(stringResource(R.string.spaeter), { vm.finish(onDone) }, Modifier.padding(start = 14.dp, top = 8.dp))
                    FokusStart(focus)
                }
            }
        }
    }
    backups?.let { files ->
        MenuDialog(
            stringResource(R.string.weg_backup),
            if (files.isEmpty()) listOf(MenuPunkt(stringResource(R.string.keine_backups), subtitle = stringResource(R.string.keine_backups_text)) {})
            else files.map { MenuPunkt(it.name.removeSuffix(BackupManager.EXTENSION)) { backup = it } },
            { backups = null },
        )
    }
    backup?.let { file -> EingabeDialog(stringResource(R.string.backup_passwort), "", { vm.restore(file, it, onDone) }, { backup = null }, password = true) }
}

@Composable
private fun Auswahl(title: Int, text: Int, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Listeneintrag(stringResource(title), onClick, modifier, stringResource(text), icon)

/** Eingabemaske für eine Quelle; dient auch zum Bearbeiten. */
@Composable
fun Formular(type: SourceType, error: String?, onSave: (SourceEntity) -> Unit, existing: SourceEntity? = null, onBack: () -> Unit) {
    var source by remember { mutableStateOf(existing ?: SourceEntity(name = "", type = type, url = "")) }
    var edit by remember { mutableStateOf<Feld?>(null) }
    val focus = remember { FocusRequester() }
    val fields = when (type) {
        SourceType.XTREAM -> listOf(Feld.NAME, Feld.SERVER, Feld.BENUTZER, Feld.PASSWORT, Feld.EPG)
        SourceType.M3U_URL -> listOf(Feld.NAME, Feld.PLAYLIST, Feld.EPG, Feld.AGENT)
        SourceType.M3U_FILE -> listOf(Feld.NAME, Feld.EPG, Feld.AGENT)
        SourceType.STALKER -> listOf(Feld.NAME, Feld.PORTAL, Feld.MAC, Feld.EPG)
    }
    val complete = source.url.isNotBlank() && (type != SourceType.XTREAM || (source.username.isNotBlank() && source.password.isNotBlank())) && (type != SourceType.STALKER || source.mac.isNotBlank())
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (error != null) item { Text(error, Modifier.padding(start = 14.dp, bottom = 10.dp), style = Typo.Text, color = Farben.Live) }
        fields.forEachIndexed { index, field ->
            item(field) {
                val value = field.get(source)
                Listeneintrag(
                    stringResource(field.label), { edit = field }, if (index == 0) Modifier.focusRequester(focus) else Modifier,
                    subtitle = when { value.isEmpty() -> stringResource(field.hint); field == Feld.PASSWORT -> "•".repeat(value.length.coerceAtMost(12)); else -> value },
                )
            }
        }
        item {
            Row(Modifier.padding(start = 14.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LimoKnopf(stringResource(R.string.pruefen_speichern), { onSave(source) }, primary = true, enabled = complete)
                LimoKnopf(stringResource(R.string.zurueck), onBack)
            }
        }
    }
    FokusStart(focus)
    edit?.let { field ->
        EingabeDialog(stringResource(field.label), field.get(source), { source = field.set(source, it) }, { edit = null }, stringResource(field.hint), keyboard = if (field.url) KeyboardType.Uri else KeyboardType.Text)
    }
}

enum class Feld(val label: Int, val hint: Int, val url: Boolean = false) {
    NAME(R.string.feld_name, R.string.feld_name_hinweis), SERVER(R.string.feld_server, R.string.feld_server_hinweis, true),
    PLAYLIST(R.string.feld_playlist, R.string.feld_playlist_hinweis, true), PORTAL(R.string.feld_portal, R.string.feld_portal_hinweis, true),
    BENUTZER(R.string.feld_benutzer, R.string.feld_benutzer_hinweis), PASSWORT(R.string.feld_passwort, R.string.feld_passwort_hinweis),
    MAC(R.string.feld_mac, R.string.feld_mac_hinweis), EPG(R.string.feld_epg, R.string.feld_epg_hinweis, true), AGENT(R.string.feld_agent, R.string.feld_agent_hinweis);

    fun get(s: SourceEntity) = when (this) { NAME -> s.name; SERVER, PLAYLIST, PORTAL -> s.url; BENUTZER -> s.username; PASSWORT -> s.password; MAC -> s.mac; EPG -> s.epgUrl; AGENT -> s.userAgent }
    fun set(s: SourceEntity, value: String): SourceEntity = when (this) {
        NAME -> s.copy(name = value)
        SERVER, PLAYLIST, PORTAL -> s.copy(url = if (value.isEmpty() || "://" in value) value else "http://$value")
        BENUTZER -> s.copy(username = value); PASSWORT -> s.copy(password = value)
        // 001A79AABBCC wird automatisch in 00:1A:79:AA:BB:CC umgewandelt.
        MAC -> s.copy(mac = value.filter { it.isLetterOrDigit() }.uppercase().chunked(2).joinToString(":"))
        EPG -> s.copy(epgUrl = if (value.isEmpty() || "://" in value) value else "http://$value")
        AGENT -> s.copy(userAgent = value)
    }
}

@Composable
private fun Fertig(source: SourceEntity, vm: SetupViewModel, onMore: () -> Unit, onDone: () -> Unit) {
    val syncing by vm.sources.syncing.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val all by vm.sources.sources.collectAsStateWithLifecycle(emptyList())
    val running = source.id in syncing
    val error = all.firstOrNull { it.id == source.id }?.lastError
    Column {
        Text(stringResource(R.string.quelle_verbunden, source.name), style = Typo.Titel)
        Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (running) { Ladekreis(size = 22.dp); Spacer(Modifier.width(12.dp)) }
            Text(error ?: stringResource(if (running) R.string.sender_werden_geladen else R.string.sender_geladen), style = Typo.Text, color = if (error != null) Farben.Live else Farben.TextLeise)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LimoKnopf(stringResource(R.string.los_gehts), onDone, Modifier.focusRequester(focus), primary = true)
            LimoKnopf(stringResource(R.string.weitere_quelle), onMore)
        }
    }
    FokusStart(focus)
}

/** Einrichtung vom Smartphone im selben Netzwerk. */
@Composable
fun Smartphone(vm: SetupViewModel, onDone: () -> Unit, onBack: () -> Unit) {
    val state by vm.lan.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    DisposableEffect(Unit) { vm.lan.start(); onDispose { vm.lan.stop() } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val address = state.address
        if (address != null) {
            val code = remember(address) { BitmapPainter(qr(address).asImageBitmap(), filterQuality = FilterQuality.None) }
            Image(code, stringResource(R.string.qr_code), Modifier.size(216.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(6.dp))
        }
        Column(Modifier.padding(start = 26.dp)) {
            Text(stringResource(R.string.weg_smartphone), style = Typo.Titel)
            Text(state.message ?: stringResource(R.string.smartphone_text), Modifier.padding(top = 8.dp), style = Typo.Text, color = if (state.completed > 0) Farben.Gut else Farben.TextLeise)
            if (address != null) Text(address, Modifier.padding(top = 10.dp), style = Typo.KleinFett)
            Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.completed > 0) LimoKnopf(stringResource(R.string.fertig), onDone, Modifier.focusRequester(focus), primary = true)
                LimoKnopf(stringResource(R.string.zurueck), onBack, if (state.completed == 0) Modifier.focusRequester(focus) else Modifier)
            }
        }
    }
    FokusStart(focus, state.completed)
}

fun qr(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(matrix.width * matrix.height) { if (matrix[it % matrix.width, it / matrix.width]) 0xFF0E1012.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}
