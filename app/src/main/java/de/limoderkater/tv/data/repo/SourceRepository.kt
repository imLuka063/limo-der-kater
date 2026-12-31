package de.limoderkater.tv.data.repo

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.source.M3uClient
import de.limoderkater.tv.data.source.SourceClient
import de.limoderkater.tv.data.source.StalkerClient
import de.limoderkater.tv.data.source.XtreamClient
import de.limoderkater.tv.data.source.httpMessage
import de.limoderkater.tv.di.AppScope
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import retrofit2.HttpException
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import javax.net.ssl.SSLException

/** Übersetzt technische Fehler in verständliche deutsche Meldungen. */
fun Context.fehlertext(error: Throwable): String = when (error) {
    is UserException -> error.message.orEmpty()
    is HttpException -> httpMessage(error.code())
    is UnknownHostException -> getString(R.string.fehler_server_unbekannt)
    is SocketTimeoutException -> getString(R.string.fehler_zeit)
    is SSLException -> getString(R.string.fehler_zertifikat)
    is SerializationException, is IllegalStateException -> getString(R.string.fehler_antwort_ungueltig)
    is IOException -> getString(R.string.fehler_verbindung)
    else -> getString(R.string.fehler_unerwartet)
}

@Singleton
class SourceRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
    private val db: LimoDatabase,
    private val xtream: XtreamClient,
    private val m3u: M3uClient,
    private val stalker: StalkerClient,
    private val epg: Provider<EpgRepository>,
) {
    private val dao = db.sources()
    private val syncLock = Mutex()

    val sources: Flow<List<SourceEntity>> = dao.observeAll()

    private val _syncing = MutableStateFlow<Set<Long>>(emptySet())
    val syncing: StateFlow<Set<Long>> = _syncing

    fun client(type: SourceType): SourceClient = when (type) {
        SourceType.XTREAM -> xtream
        SourceType.M3U_URL, SourceType.M3U_FILE -> m3u
        SourceType.STALKER -> stalker
    }

    suspend fun all() = dao.all()
    suspend fun byId(id: Long) = dao.byId(id)

    /** Prüft, speichert und lädt eine Quelle. Neue Quellen werden bei Fehlern nicht angelegt. */
    suspend fun save(source: SourceEntity): Result<Long> = guarded {
        val info = client(source.type).check(source)
        val id = if (source.id == 0L) {
            dao.insert(source.copy(position = (dao.all().maxOfOrNull { it.position } ?: 0) + 1))
        } else {
            dao.update(source); source.id
        }
        if (info.expiresAt > 0 || info.maxConnections > 0 || info.timezone.isNotEmpty()) {
            dao.setAccountInfo(id, info.expiresAt, info.maxConnections, info.timezone)
        }
        id
    }

    /** Läuft im App-Scope weiter, auch wenn der auslösende Bildschirm geschlossen wird. */
    fun syncInBackground(id: Long, withEpg: Boolean = true) { scope.launch { sync(id, withEpg) } }

    suspend fun sync(id: Long, withEpg: Boolean = true): Result<Unit> {
        val source = dao.byId(id) ?: return Result.success(Unit)
        _syncing.update { it + id }
        val result = guarded {
            // Quellen nacheinander: schont den Speicher auf Boxen mit 2 GB.
            syncLock.withLock {
                val client = client(source.type)
                if (source.type == SourceType.XTREAM) {
                    client.check(source).let { dao.setAccountInfo(id, it.expiresAt, it.maxConnections, it.timezone) }
                }
                client.sync(source)
                dao.setSynced(id, System.currentTimeMillis())
            }
        }
        result.exceptionOrNull()?.let { dao.setError(id, it.message) }
        _syncing.update { it - id }
        if (result.isSuccess && withEpg) epg.get().sync(id)
        return result
    }

    suspend fun syncDue(force: Boolean = false) {
        val now = System.currentTimeMillis()
        dao.all().filter { it.enabled && (force || (it.refreshHours > 0 && now - it.lastSync >= it.refreshHours * HOUR)) }
            .forEach { sync(it.id, withEpg = false) }
    }

    suspend fun setEnabled(source: SourceEntity, enabled: Boolean) { dao.byId(source.id)?.let { dao.update(it.copy(enabled = enabled)) } }

    /** Nur einzelne Felder ändern: Der übergebene Stand kann älter sein als die Datenbank. */
    suspend fun setEpgOffset(source: SourceEntity, minutes: Int) { dao.byId(source.id)?.let { dao.update(it.copy(epgOffsetMinutes = minutes)) } }
    suspend fun setRefresh(source: SourceEntity, hours: Int) { dao.byId(source.id)?.let { dao.update(it.copy(refreshHours = hours)) } }

    suspend fun move(source: SourceEntity, delta: Int) = db.withTransaction {
        val list = dao.all().toMutableList()
        val from = list.indexOfFirst { it.id == source.id }
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (from >= 0 && from != to) {
            list.add(to, list.removeAt(from))
            list.forEachIndexed { index, item -> dao.setPosition(item.id, index + 1) }
        }
    }

    suspend fun delete(source: SourceEntity) {
        db.withTransaction {
            val catalog = db.catalog()
            catalog.deleteChannels(source.id)
            catalog.deleteVod(source.id)
            catalog.deleteEpisodes(source.id)
            listOf(ContentKind.LIVE, ContentKind.MOVIE, ContentKind.SERIES).forEach { catalog.deleteCategories(source.id, it) }
            db.epg().deleteSource(source.id)
            dao.delete(source.id)
        }
        // Hochgeladene Playlists liegen im App-Ordner und werden nicht mehr gebraucht.
        if (source.type == SourceType.M3U_FILE) File(source.url).takeIf { it.startsWith(context.filesDir) }?.delete()
    }

    suspend fun <T> guarded(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LogBuch.fehler("Quelle", e.message ?: e.javaClass.simpleName, e)
        Result.failure(UserException(context.fehlertext(e), e))
    }

    private companion object { const val HOUR = 3_600_000L }
}
