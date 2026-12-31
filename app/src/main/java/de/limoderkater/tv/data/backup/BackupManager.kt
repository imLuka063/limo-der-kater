package de.limoderkater.tv.data.backup

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Krypto
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.FavoriteEntity
import de.limoderkater.tv.data.db.GroupMemberEntity
import de.limoderkater.tv.data.db.HistoryEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.ProfileCategoryEntity
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.data.db.SkipMarkerEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.settings.AppSettings
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class CategoryBackup(
    val key: String, val sourceId: Long, val kind: ContentKind, val remoteId: String, val name: String, val customName: String?,
    val hidden: Boolean, val locked: Boolean, val position: Int, val isCustom: Boolean, val pinned: Boolean,
)

@Serializable
data class ChannelBackup(
    val key: String, val sourceId: Long, val remoteId: String, val categoryKey: String, val name: String,
    val customName: String?, val hidden: Boolean, val locked: Boolean, val position: Int, val pinned: Boolean,
)

@Serializable
data class BackupData(
    val version: Int = 1,
    val createdAt: Long,
    val settings: AppSettings,
    val sources: List<SourceEntity>,
    val playlists: Map<Long, String> = emptyMap(),
    val profiles: List<ProfileEntity>,
    val whitelists: List<ProfileCategoryEntity>,
    val favorites: List<FavoriteEntity>,
    val history: List<HistoryEntity>,
    val categories: List<CategoryBackup>,
    val channels: List<ChannelBackup>,
    val members: List<GroupMemberEntity>,
    val skipMarkers: List<SkipMarkerEntity>,
)

@Serializable
data class BackupFile(val app: String = APP, val format: Int = 1, val salt: String, val iv: String, val data: String) {
    companion object { const val APP = "LimoDerKater" }
}

@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: LimoDatabase,
    private val settings: SettingsStore,
    private val json: Json,
) {
    /** Sichtbar für USB-Kopien und Dateimanager: Android/data/…/files/Backups */
    private val folder: File get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "Backups").apply { mkdirs() }

    fun files(): List<File> = context.getExternalFilesDirs(null).filterNotNull().map { File(it, "Backups") }
        .flatMap { it.listFiles().orEmpty().toList() }.filter { it.name.endsWith(EXTENSION) }.sortedByDescending { it.lastModified() }

    suspend fun export(password: String): ByteArray = withContext(Dispatchers.Default) {
        if (password.length < 4) throw UserException(context.getString(R.string.fehler_backup_passwort_kurz))
        val catalog = db.catalog()
        val user = db.user()
        val sources = db.sources().all()
        val data = BackupData(
            createdAt = System.currentTimeMillis(), settings = settings.current(), sources = sources,
            playlists = sources.filter { it.type == SourceType.M3U_FILE }.map { it.id to File(it.url) }
                .filter { (_, file) -> file.canRead() && file.length() < MAX_PLAYLIST }.associate { (id, file) -> id to file.readText() },
            profiles = user.profiles(), whitelists = user.allWhitelists(), favorites = user.allFavorites(), history = user.allHistory(),
            categories = catalog.customizedCategories().map {
                CategoryBackup(it.key, it.sourceId, it.kind, it.remoteId, it.name, it.customName, it.hidden, it.locked, it.position, it.isCustom, it.pinnedPosition)
            },
            channels = catalog.allCustomizedChannels().map {
                ChannelBackup(it.key, it.sourceId, it.remoteId, it.categoryKey, it.name, it.customName, it.hidden, it.locked, it.position, it.pinnedPosition)
            },
            members = catalog.allMembers(), skipMarkers = user.allSkipMarkers(),
        )
        val (salt, iv, cipher) = Krypto.verschluesseln(json.encodeToString(BackupData.serializer(), data).encodeToByteArray(), password)
        json.encodeToString(BackupFile.serializer(), BackupFile(salt = salt, iv = iv, data = cipher)).encodeToByteArray()
    }

    suspend fun exportToFile(password: String): File = withContext(Dispatchers.IO) {
        val name = "Limo-Backup-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm")) + EXTENSION
        File(folder, name).apply { writeBytes(export(password)) }
    }

    suspend fun autoBackup() {
        val s = settings.current()
        if (!s.autoBackup || s.backupPassword.length < 4) return
        val newest = files().firstOrNull()?.lastModified() ?: 0
        if (System.currentTimeMillis() - newest < 7 * 86_400_000L) return
        runCatching { exportToFile(s.backupPassword) }.onFailure { LogBuch.fehler("Backup", "Automatisches Backup fehlgeschlagen", it) }
        folder.listFiles().orEmpty().filter { it.name.endsWith(EXTENSION) }.sortedByDescending { it.lastModified() }.drop(5).forEach { it.delete() }
    }

    /** Ersetzt den kompletten Nutzerstand. Senderlisten werden danach frisch von den Quellen geladen. */
    suspend fun restore(content: ByteArray, password: String) = withContext(Dispatchers.IO) {
        val data = try {
            val file = json.decodeFromString(BackupFile.serializer(), content.decodeToString())
            if (file.app != BackupFile.APP) throw UserException(context.getString(R.string.fehler_backup_datei))
            val plain = Krypto.entschluesseln(file.salt, file.iv, file.data, password) ?: throw UserException(context.getString(R.string.fehler_backup_passwort))
            json.decodeFromString(BackupData.serializer(), plain.decodeToString())
        } catch (e: SerializationException) {
            throw UserException(context.getString(R.string.fehler_backup_datei), e)
        }
        val playlistFolder = File(context.filesDir, "playlists").apply { mkdirs() }
        val sources = data.sources.map { source ->
            val text = data.playlists[source.id]
            val file = if (source.type == SourceType.M3U_FILE && text != null) File(playlistFolder, "backup-${source.id}.m3u").apply { writeText(text) } else null
            source.copy(url = file?.path ?: source.url, lastSync = 0, lastEpgSync = 0, lastError = null)
        }
        db.withTransaction {
            db.clearCatalog()
            sources.forEach { db.sources().insert(it) }
            val user = db.user()
            user.profiles().forEach { user.deleteProfile(it.id); user.clearFavorites(it.id); user.clearHistory(it.id); user.clearWhitelist(it.id) }
            data.profiles.forEach { user.upsertProfile(it) }
            user.addWhitelist(data.whitelists)
            user.upsertFavorites(data.favorites)
            user.upsertHistory(data.history)
            user.upsertSkipMarkers(data.skipMarkers)
            db.catalog().upsertCategories(data.categories.map {
                CategoryEntity(it.key, it.sourceId, it.kind, it.remoteId, it.name, it.customName, it.hidden, it.locked, it.position, it.isCustom, it.pinned)
            })
            // Platzhalter tragen die Anpassungen, bis die Quelle neu eingelesen ist.
            db.catalog().insertChannels(data.channels.map {
                ChannelEntity(
                    key = it.key, sourceId = it.sourceId, remoteId = it.remoteId, categoryKey = it.categoryKey, name = it.name, searchName = "",
                    position = it.position, customName = it.customName, hidden = it.hidden, locked = it.locked, pinnedPosition = it.pinned,
                )
            })
            db.catalog().upsertMembers(data.members)
        }
        settings.update { data.settings.copy(onboardingDone = true) }
        Unit
    }

    private suspend fun LimoDatabase.clearCatalog() {
        val catalog = catalog()
        sources().all().forEach { source ->
            catalog.deleteChannels(source.id); catalog.deleteVod(source.id); catalog.deleteEpisodes(source.id)
            listOf(ContentKind.LIVE, ContentKind.MOVIE, ContentKind.SERIES).forEach { catalog.deleteCategories(source.id, it) }
            epg().deleteSource(source.id)
        }
        catalog.customizedCategories().filter { it.isCustom }.forEach { catalog.clearMembers(it.key); catalog.deleteCategory(it.key) }
        sources().clear()
    }

    companion object {
        const val EXTENSION = ".limo.json"
        private const val MAX_PLAYLIST = 8L * 1024 * 1024
    }
}
