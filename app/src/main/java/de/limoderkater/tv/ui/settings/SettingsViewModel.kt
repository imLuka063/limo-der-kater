package de.limoderkater.tv.ui.settings

import android.content.Context
import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import coil3.SingletonImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.core.alsGroesse
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.network.SpeedTest
import de.limoderkater.tv.data.recording.RecordingStorage
import de.limoderkater.tv.data.repo.CatalogRepository
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.ProfileRepository
import de.limoderkater.tv.data.repo.SourceRepository
import de.limoderkater.tv.data.repo.StreamResolver
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.RecordingTarget
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.data.update.UpdateManager
import de.limoderkater.tv.domain.ContentKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: SettingsStore,
    private val sourceRepo: SourceRepository,
    private val epg: EpgRepository,
    private val catalog: CatalogRepository,
    private val profileRepo: ProfileRepository,
    private val backup: BackupManager,
    private val storage: RecordingStorage,
    private val speed: SpeedTest,
    private val resolver: StreamResolver,
    private val updates: UpdateManager,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = store.state
    val sources = sourceRepo.sources.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val syncing = sourceRepo.syncing
    val profiles = profileRepo.profiles.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val epgCount = epg.observeCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Ergebniszeile laufender Aktionen, je Schlüssel. */
    val results = MutableStateFlow<Map<String, String>>(emptyMap())
    private fun report(key: String, text: String) { results.value = results.value + (key to text) }

    fun set(transform: (AppSettings) -> AppSettings) = viewModelScope.launch { store.update(transform) }

    // --- Quellen ---
    fun sync(source: SourceEntity) = sourceRepo.syncInBackground(source.id)
    fun syncAll() = viewModelScope.launch { sourceRepo.all().filter { it.enabled }.forEach { sourceRepo.syncInBackground(it.id) } }
    fun toggle(source: SourceEntity) = viewModelScope.launch { sourceRepo.setEnabled(source, !source.enabled) }
    fun move(source: SourceEntity, delta: Int) = viewModelScope.launch { sourceRepo.move(source, delta) }
    fun delete(source: SourceEntity) = viewModelScope.launch { sourceRepo.delete(source) }
    fun save(source: SourceEntity, onResult: (String?) -> Unit) = viewModelScope.launch {
        val result = sourceRepo.save(source)
        if (result.isSuccess) { epg.offsetsChanged(); sourceRepo.syncInBackground(source.id) }
        onResult(result.exceptionOrNull()?.message)
    }
    fun setOffset(source: SourceEntity, minutes: Int) = viewModelScope.launch { sourceRepo.setEpgOffset(source, minutes); epg.offsetsChanged() }
    fun setRefresh(source: SourceEntity, hours: Int) = viewModelScope.launch { sourceRepo.setRefresh(source, hours) }
    fun syncEpg() = viewModelScope.launch {
        report("epg", context.getString(R.string.status_aktualisiert))
        val errors = sourceRepo.all().filter { it.enabled }.mapNotNull { epg.sync(it.id).exceptionOrNull()?.message }
        report("epg", errors.firstOrNull() ?: context.getString(R.string.epg_aktuell))
    }

    // --- Kategorien und Sender ---
    fun categories(kind: ContentKind): Flow<List<CategoryEntity>> = catalog.allCategories(kind)
    private val pages = HashMap<String, Flow<PagingData<ChannelEntity>>>()
    fun channels(category: CategoryEntity) = pages.getOrPut(category.key) { catalog.managedChannels(category.key, category.isCustom).cachedIn(viewModelScope) }
    fun update(category: CategoryEntity) = viewModelScope.launch { catalog.updateCategory(category) }
    fun update(channel: ChannelEntity) = viewModelScope.launch { catalog.updateChannel(channel) }
    fun hideAll(list: List<CategoryEntity>, hidden: Boolean) = viewModelScope.launch { catalog.setAllHidden(list, hidden) }
    fun move(list: List<CategoryEntity>, category: CategoryEntity, delta: Int) = viewModelScope.launch { catalog.moveCategory(list, category, delta) }
    fun move(category: CategoryEntity, channel: ChannelEntity, delta: Int) = viewModelScope.launch { catalog.moveChannel(category.key, category.isCustom, channel.key, delta) }
    fun createGroup(name: String) = viewModelScope.launch { if (name.isNotBlank()) catalog.createGroup(name) }
    fun deleteGroup(category: CategoryEntity) = viewModelScope.launch { catalog.deleteGroup(category.key) }
    suspend fun groupsOf(channel: ChannelEntity) = catalog.groupsOf(channel.key)
    fun setGroup(group: CategoryEntity, channel: ChannelEntity, member: Boolean) = viewModelScope.launch { catalog.setGroupMember(group.key, channel.key, member) }

    // --- Profile und Schutz ---
    fun save(profile: ProfileEntity) = viewModelScope.launch { profileRepo.save(profile) }
    fun delete(profile: ProfileEntity, onFailed: () -> Unit) = viewModelScope.launch { if (!profileRepo.delete(profile.id)) onFailed() }
    fun whitelist(profile: ProfileEntity) = profileRepo.whitelist(profile.id)
    fun allow(profile: ProfileEntity, keys: List<String>, allowed: Boolean) = viewModelScope.launch { profileRepo.setWhitelisted(profile.id, keys, allowed) }
    fun setPin(pin: String?) = viewModelScope.launch { profileRepo.setPin(pin) }
    fun clearHistory() = viewModelScope.launch { profileRepo.clearHistory(); report("verlauf", context.getString(R.string.verlauf_geleert)) }

    // --- Backup ---
    fun backups(): List<File> = backup.files()
    fun export(password: String) = viewModelScope.launch {
        sourceRepo.guarded { backup.exportToFile(password) }
            .onSuccess { report("backup", context.getString(R.string.backup_gespeichert, it.path)) }.onFailure { report("backup", it.message.orEmpty()) }
    }
    fun restore(file: File, password: String) = viewModelScope.launch {
        sourceRepo.guarded { backup.restore(withContext(Dispatchers.IO) { file.readBytes() }, password) }
            .onSuccess { report("backup", context.getString(R.string.lan_backup_fertig)); sourceRepo.all().forEach { sourceRepo.syncInBackground(it.id) } }
            .onFailure { report("backup", it.message.orEmpty()) }
    }

    // --- Aufnahme-Speicher ---
    fun checkStorage() = viewModelScope.launch {
        val target = settings.value.recordingTarget
        report("speicher", context.getString(R.string.wird_geprueft))
        val info = storage.info(target)
        report("speicher", if (info.available) context.getString(R.string.speicher_ok, info.free.alsGroesse(), info.total.alsGroesse())
        else context.getString(if (target == RecordingTarget.SMB) R.string.fehler_smb else R.string.fehler_kein_usb))
    }

    // --- Diagnose ---
    private var test: Job? = null
    private fun mbit(value: Double) = context.getString(R.string.mbit, String.format(Locale.GERMAN, "%.1f", value))
    fun speedTest() {
        test?.cancel()
        test = viewModelScope.launch {
            report("speed", context.getString(R.string.wird_gemessen))
            sourceRepo.guarded { speed.internet { report("speed", mbit(it)) } }
                .onSuccess { r ->
                    val verdict = when { r.mbit >= 25 -> R.string.speed_4k; r.mbit >= 8 -> R.string.speed_hd; r.mbit >= 3 -> R.string.speed_sd; else -> R.string.speed_zu_wenig }
                    report("speed", mbit(r.mbit) + " · " + context.getString(verdict))
                }.onFailure { report("speed", it.message.orEmpty()) }
        }
    }
    fun streamCheck() {
        test?.cancel()
        test = viewModelScope.launch {
            val key = settings.value.lastChannelKey
            val channel = catalog.channel(key) ?: run { report("stream", context.getString(R.string.stream_check_kein_sender)); return@launch }
            report("stream", context.getString(R.string.wird_gemessen))
            sourceRepo.guarded { speed.stream(resolver.live(channel).getOrThrow()) { } }
                .onSuccess { report("stream", context.getString(R.string.stream_check_ok, channel.displayName, it.firstByteMs, mbit(it.mbit))) }
                .onFailure { report("stream", "${channel.displayName}: ${it.message}") }
        }
    }
    fun cacheSize() = viewModelScope.launch(Dispatchers.IO) { report("cache", context.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }.alsGroesse()) }
    fun clearCache() = viewModelScope.launch(Dispatchers.IO) {
        SingletonImageLoader.get(context).run { memoryCache?.clear(); diskCache?.clear() }
        context.cacheDir.listFiles().orEmpty().filter { it.name != "bilder" }.forEach { it.deleteRecursively() }
        cacheSize()
    }
    fun exportLog() = viewModelScope.launch(Dispatchers.IO) {
        val folder = context.getExternalFilesDir(null)?.takeIf { Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED } ?: context.filesDir
        val file = File(folder, "limo-protokoll.txt")
        runCatching { file.writeText(LogBuch.export()) }
            .onSuccess { report("log", context.getString(R.string.log_gespeichert, file.path)) }.onFailure { report("log", context.getString(R.string.fehler_unerwartet)) }
    }
    fun clearLog() { LogBuch.leeren(); report("log", context.getString(R.string.log_geleert)) }

    // --- Update ---
    fun checkUpdate() = viewModelScope.launch {
        report("update", context.getString(R.string.wird_geprueft))
        updates.check().onFailure { report("update", it.message.orEmpty()) }.onSuccess { info ->
            if (info == null) { report("update", context.getString(R.string.update_aktuell)); return@launch }
            updates.download(info) { report("update", context.getString(R.string.update_laedt, info.version, (it * 100).toInt())) }
                .onSuccess { file -> report("update", context.getString(if (updates.install(file)) R.string.update_installation else R.string.update_freigabe)) }
                .onFailure { report("update", it.message.orEmpty()) }
        }
    }
}
