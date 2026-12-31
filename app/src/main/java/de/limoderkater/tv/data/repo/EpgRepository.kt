package de.limoderkater.tv.data.repo

import androidx.room.withTransaction
import de.limoderkater.tv.core.searchKey
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpgEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.Viewer
import de.limoderkater.tv.data.db.CatalogQueries
import de.limoderkater.tv.data.epg.XmltvParser
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.data.source.Downloads
import de.limoderkater.tv.data.source.StalkerClient
import de.limoderkater.tv.data.source.agentHeader
import de.limoderkater.tv.data.source.openMaybeGzip
import de.limoderkater.tv.domain.NowNext
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.SourceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class EpgHit(val channel: ChannelEntity, val program: Program)

@Singleton
class EpgRepository @Inject constructor(
    private val db: LimoDatabase,
    private val sources: SourceRepository,
    private val downloads: Downloads,
    private val stalker: StalkerClient,
    private val settings: SettingsStore,
) {
    private val dao = db.epg()

    /** Zählt hoch, sobald neue Daten vorliegen; Oberflächen laden dann neu. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val offsets = ConcurrentHashMap<Long, Long>()
    private suspend fun offset(sourceId: Long): Long =
        offsets[sourceId] ?: ((sources.byId(sourceId)?.epgOffsetMinutes ?: 0) * 60_000L).also { offsets[sourceId] = it }

    fun offsetsChanged() { offsets.clear(); _version.update { it + 1 } }

    suspend fun nowNext(channel: ChannelEntity, now: Long = System.currentTimeMillis()): NowNext {
        if (channel.epgId.isEmpty()) return NowNext(null, null)
        val shift = offset(channel.sourceId)
        val list = dao.nowNext(channel.sourceId, channel.epgId, now - shift).map { it.shifted(shift) }
        val running = list.firstOrNull { it.isRunning(now) }
        return NowNext(running, list.firstOrNull { it.start > now })
    }

    suspend fun programs(channel: ChannelEntity, from: Long, to: Long): List<Program> {
        if (channel.epgId.isEmpty()) return emptyList()
        val shift = offset(channel.sourceId)
        return dao.range(channel.sourceId, channel.epgId, from - shift, to - shift).map { it.shifted(shift) }
    }

    suspend fun search(text: String, viewer: Viewer, limit: Int = 40): List<EpgHit> {
        val now = System.currentTimeMillis()
        return dao.search(text.replace("%", "").replace("_", ""), now - 12 * 3_600_000L, limit * 2).mapNotNull { hit ->
            val program = hit.shifted(offset(hit.sourceId)).takeIf { it.end > now } ?: return@mapNotNull null
            val channel = db.catalog().channelByEpg(hit.sourceId, hit.channelId) ?: return@mapNotNull null
            // Ausgeblendetes und für Kinder Gesperrtes darf auch über die Suche nicht auftauchen.
            db.catalog().channels(CatalogQueries.visibleChannel(channel.key, viewer)).firstOrNull()?.let { EpgHit(it, program) }
        }.take(limit)
    }

    private fun EpgEntity.shifted(by: Long) = Program(id, start + by, end + by, title, description, category)

    suspend fun syncDue(force: Boolean = false) {
        val hours = settings.current().epgRefreshHours
        val now = System.currentTimeMillis()
        sources.all().filter { it.enabled && (force || (hours > 0 && now - it.lastEpgSync >= hours * 3_600_000L)) }.forEach { sync(it.id) }
    }

    suspend fun sync(sourceId: Long): Result<Unit> = sources.guarded {
        val source = sources.byId(sourceId) ?: return@guarded
        val now = System.currentTimeMillis()
        val pastDays = 7
        val from = now - pastDays * DAY
        val to = now + 8 * DAY
        if (source.type == SourceType.STALKER && source.epgUrl.isBlank()) {
            val rows = ArrayList<EpgEntity>()
            stalker.readEpg(source) { if (it.end > from && it.start < to) rows += it }
            db.withTransaction { dao.deleteSource(sourceId); rows.chunked(BATCH).forEach { dao.insert(it) } }
        } else {
            val url = sources.client(source.type).epgUrl(source)
            if (url.isBlank()) return@guarded
            downloads.toFile(url, headers = source.agentHeader()) { file -> importXmltv(source, file.openMaybeGzip(), from, to) }
        }
        db.sources().setEpgSynced(sourceId, System.currentTimeMillis())
        offsets.remove(sourceId)
        _version.update { it + 1 }
    }

    suspend fun importXmltv(source: SourceEntity, stream: java.io.InputStream, from: Long, to: Long) = db.withTransaction {
        val catalog = db.catalog()
        dao.deleteSource(source.id)
        // Kennungen vergleichen wir ohne Groß-/Kleinschreibung, gespeichert wird die Schreibweise des Senders.
        val wanted = catalog.epgIds(source.id).groupBy { it.lowercase() }.toMutableMap()
        val unmatched = HashMap<String, MutableList<ChannelEntity>>()
        val xmlIds = HashMap<String, String>()
        val batch = ArrayList<EpgEntity>(BATCH)
        var prepared = false

        suspend fun prepare() {
            // Sender ohne passende tvg-id über den Anzeigenamen zuordnen.
            prepared = true
            if (xmlIds.isEmpty()) return
            val query = androidx.sqlite.db.SimpleSQLiteQuery("SELECT * FROM channels WHERE sourceId = ?", arrayOf<Any>(source.id))
            val known = xmlIds.values.mapTo(HashSet()) { it.lowercase() }
            catalog.channels(query).forEach { if (it.epgId.lowercase() !in known) unmatched.getOrPut(nameKey(it.name)) { ArrayList() } += it }
            val changed = ArrayList<ChannelEntity>()
            xmlIds.forEach { (name, id) -> unmatched[name]?.forEach { changed += it.copy(epgId = id) } }
            if (changed.isNotEmpty()) {
                changed.chunked(BATCH).forEach { catalog.updateChannels(it) }
                changed.forEach { c -> wanted.merge(c.epgId.lowercase(), listOf(c.epgId)) { a, b -> (a + b).distinct() } }
            }
        }

        stream.use { input ->
            XmltvParser.parse(
                input,
                onChannel = { id, names -> names.forEach { xmlIds.putIfAbsent(nameKey(it), id) } },
                accept = { id, start, end -> end > from && start < to && (!prepared || id.lowercase() in wanted) },
                onProgram = { p ->
                    if (!prepared) prepare()
                    wanted[p.channelId.lowercase()]?.forEach { id ->
                        batch += EpgEntity(0, source.id, id, p.start, p.end, p.title, p.description, p.category)
                    }
                    if (batch.size >= BATCH) { dao.insert(batch); batch.clear() }
                },
            )
        }
        if (batch.isNotEmpty()) dao.insert(batch)
    }

    fun observeCount() = dao.observeCount().map { it }

    companion object {
        private const val BATCH = 500
        private const val DAY = 86_400_000L
        private val quality = Regex("\\b(uhd|fhd|hd|sd|4k|8k|hevc|h265|raw|1080p?|720p?|backup)\\b")
        private val prefix = Regex("^(de|ger|at|ch|us|uk)\\s*[:|\\-]\\s*")
        private val other = Regex("[^a-z0-9+]+")

        /** „DE: Das Erste FHD" und „Das Erste" ergeben denselben Schlüssel. */
        fun nameKey(name: String): String = name.searchKey().replace(prefix, "").replace(quality, " ").replace(other, "")
    }
}
