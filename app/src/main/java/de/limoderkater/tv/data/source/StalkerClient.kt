package de.limoderkater.tv.data.source

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.core.searchKey
import de.limoderkater.tv.data.db.CatalogDao
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpgEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.network.PortalApi
import de.limoderkater.tv.data.network.arr
import de.limoderkater.tv.data.network.int
import de.limoderkater.tv.data.network.obj
import de.limoderkater.tv.data.network.str
import de.limoderkater.tv.data.network.text
import de.limoderkater.tv.domain.CatchupType
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.io.IOException
import java.io.Reader
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Stalker-/Ministra-Portale (MAG) mit Anmeldung über die eigene MAC-Adresse. */
@Singleton
class StalkerClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: PortalApi,
    private val downloads: Downloads,
    private val writer: CatalogWriter,
    private val dao: CatalogDao,
) : SourceClient {

    private data class Portal(val endpoint: String, val token: String)

    private val portals = ConcurrentHashMap<String, Portal>()
    private val login = Mutex()

    private fun sessionKey(source: SourceEntity) = "${source.url}|${source.mac}"

    private fun headers(source: SourceEntity, portal: Portal? = null): Map<String, String> = buildMap {
        put("User-Agent", source.userAgent.ifBlank { MAG_AGENT })
        put("X-User-Agent", "Model: MAG250; Link: WiFi")
        put("Cookie", "mac=${source.mac.uppercase().replace(":", "%3A")}; stb_lang=de; timezone=${TimeZone.getDefault().id}")
        if (portal != null) {
            put("Referer", portal.endpoint.substringBeforeLast('/') + "/c/")
            put("Authorization", "Bearer ${portal.token}")
        }
    }

    private fun endpoints(url: String): List<String> {
        val base = url.trim().let { if ("://" in it) it else "http://$it" }.substringBefore('?').trimEnd('/')
        if (base.endsWith(".php")) return listOf(base)
        val root = base.removeSuffix("/index.html").removeSuffix("/c")
        return listOf("$root/portal.php", "$root/server/load.php", "$root/stalker_portal/server/load.php").distinct()
    }

    private suspend fun portal(source: SourceEntity, renew: Boolean = false): Portal = login.withLock {
        val key = sessionKey(source)
        if (renew) portals.remove(key)
        portals[key]?.let { return@withLock it }
        if (!MAC.matches(source.mac.trim())) throw UserException(context.getString(R.string.fehler_mac))
        var last: Exception? = null
        for (endpoint in endpoints(source.url)) {
            if (endpoint.toHttpUrlOrNull() == null) throw UserException(context.getString(R.string.fehler_adresse))
            try {
                val js = api.json(endpoint, params("stb", "handshake", "token" to ""), headers(source)).obj()?.get("js").obj()
                val token = js.str("token")
                if (token.isEmpty()) continue
                val portal = Portal(endpoint, token)
                // Ohne Profilabruf bleiben manche Portale bei „nicht angemeldet".
                api.json(endpoint, params("stb", "get_profile", "hd" to "1", "stb_type" to "MAG250", "num_banks" to "2"), headers(source, portal))
                portals[key] = portal
                return@withLock portal
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                last = e
            } catch (e: IOException) {
                last = e
            } catch (e: SerializationException) {
                last = e
            }
        }
        throw UserException(context.getString(R.string.fehler_portal), last)
    }

    private fun params(type: String, action: String, vararg extra: Pair<String, String>) =
        mapOf("type" to type, "action" to action, "JsHttpRequest" to "1-xml") + extra

    private suspend fun call(source: SourceEntity, type: String, action: String, vararg extra: Pair<String, String>): JsonElement? {
        repeat(2) { attempt ->
            val portal = portal(source, renew = attempt > 0)
            try {
                val js = api.json(portal.endpoint, params(type, action, *extra), headers(source, portal)).obj()?.get("js")
                if (js != null) return js
            } catch (e: SerializationException) {
                // „Authorization failed." kommt als reiner Text: einmal neu anmelden.
                if (attempt > 0) throw UserException(context.getString(R.string.fehler_portal_anmeldung), e)
            } catch (e: HttpException) {
                if (attempt > 0) throw e
            }
        }
        return null
    }

    override suspend fun check(source: SourceEntity): AccountInfo {
        portal(source, renew = true)
        if (call(source, "itv", "get_genres").arr().isNullOrEmpty()) throw UserException(context.getString(R.string.fehler_portal_leer))
        return AccountInfo()
    }

    override suspend fun sync(source: SourceEntity) {
        val genres = rows(call(source, "itv", "get_genres"))
        val channels = rows(call(source, "itv", "get_all_channels"))
        if (channels.isEmpty()) throw UserException(context.getString(R.string.fehler_portal_leer))
        val movies = optional { rows(call(source, "vod", "get_categories")) }
        val series = optional { rows(call(source, "series", "get_categories")) }
        writer.replace(source.id, context.getString(R.string.ohne_kategorie)) {
            genres.filter { it.str("id") != "*" }.forEach { category(ContentKind.LIVE, it.str("id"), it.str("title")) }
            movies.filter { it.str("id") != "*" }.forEach { category(ContentKind.MOVIE, it.str("id"), it.str("title")) }
            series.filter { it.str("id") != "*" }.forEach { category(ContentKind.SERIES, it.str("id"), it.str("title")) }
            channels.forEach { row ->
                val id = row.str("id")
                val name = row.str("name")
                if (id.isEmpty() || name.isEmpty()) return@forEach
                val archive = row.str("enable_tv_archive", "tv_archive") == "1"
                channel(
                    ChannelEntity(
                        key = Keys.channel(sourceId, id), sourceId = sourceId, remoteId = id,
                        categoryKey = category(ContentKind.LIVE, row.str("tv_genre_id")), name = name, searchName = name.searchKey(),
                        logo = row.str("logo").let { if (it.startsWith("http")) it else "" }, number = row.int("number"),
                        streamUrl = row.str("cmd"), epgId = id,
                        catchupType = if (archive) CatchupType.STALKER.name else CatchupType.NONE.name,
                        catchupDays = if (archive) (row.int("tv_archive_duration") / 24).coerceAtLeast(1) else 0,
                    ),
                )
            }
        }
    }

    private suspend fun optional(block: suspend () -> List<JsonObject>): List<JsonObject> = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LogBuch.info("Stalker", "Portal ohne diesen Bereich: ${e.message}")
        emptyList()
    }

    private fun rows(js: JsonElement?): List<JsonObject> =
        ((js as? JsonArray) ?: js.obj()?.get("data").arr()).orEmpty().mapNotNull { it.obj() }

    /** Filme und Serien liefert das Portal nur seitenweise; sie werden beim Öffnen der Kategorie geladen. */
    override suspend fun loadCategory(source: SourceEntity, categoryKey: String) {
        val category = dao.category(categoryKey) ?: return
        val type = if (category.kind == ContentKind.SERIES) "series" else "vod"
        var page = 1
        var position = 0
        while (page <= MAX_PAGES) {
            val js = call(source, type, "get_ordered_list", "category" to category.remoteId, "genre" to "*", "sortby" to "added", "p" to "$page").obj()
            val rows = js?.get("data").arr().orEmpty().mapNotNull { it.obj() }
            if (rows.isEmpty()) break
            dao.insertVod(
                rows.mapNotNull { row ->
                    val id = row.str("id").ifEmpty { return@mapNotNull null }
                    val title = row.str("name", "o_name")
                    val poster = row.str("screenshot_uri")
                    VodEntity(
                        key = Keys.vod(source.id, category.kind, id.replace(':', '_')), sourceId = source.id, kind = category.kind, remoteId = id,
                        categoryKey = categoryKey, title = title, searchName = title.searchKey(),
                        poster = if (poster.startsWith("/")) origin(source) + poster else poster,
                        plot = row.str("description"), cast = row.str("actors"), director = row.str("director"),
                        genre = row.str("genres_str"), year = row.str("year").take(4),
                        rating = row.str("rating_imdb", "rating_kinopoisk").toFloatOrNull() ?: 0f,
                        durationSecs = row.int("time") * 60, streamUrl = row.str("cmd"), position = ++position,
                        detailsLoaded = category.kind == ContentKind.MOVIE,
                    )
                },
            )
            val total = js.int("total_items")
            val perPage = js.int("max_page_items").coerceAtLeast(1)
            if (page * perPage >= total) break
            page++
        }
    }

    private fun origin(source: SourceEntity): String =
        endpoints(source.url).first().toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }.orEmpty()

    override suspend fun loadDetails(source: SourceEntity, item: VodEntity) {
        if (item.kind != ContentKind.SERIES) return
        val seasons = rows(call(source, "series", "get_ordered_list", "movie_id" to item.remoteId, "season_id" to "0", "episode_id" to "0", "p" to "1"))
        val episodes = seasons.flatMapIndexed { index, season ->
            val number = Regex("\\d+").find(season.str("name"))?.value?.toIntOrNull() ?: (index + 1)
            season["series"].arr().orEmpty().map { it.text().toIntOrNull() ?: 0 }.filter { it > 0 }.map { episode ->
                val id = "${season.str("id").replace(':', '_')}-$episode"
                EpisodeEntity(
                    key = Keys.episode(source.id, id), seriesKey = item.key, sourceId = source.id, remoteId = id, season = number, number = episode,
                    title = context.getString(R.string.episode_nummer, episode), streamUrl = season.str("cmd"),
                )
            }
        }
        dao.deleteEpisodesOf(item.key)
        dao.insertEpisodes(episodes)
        dao.insertVod(listOf(item.copy(detailsLoaded = episodes.isNotEmpty())))
    }

    private suspend fun link(source: SourceEntity, type: String, cmd: String, vararg extra: Pair<String, String>): String {
        val js = call(source, type, "create_link", "cmd" to cmd, "forced_storage" to "0", "disable_ad" to "0", *extra).obj()
        val resolved = js.str("cmd").ifEmpty { cmd }.trim().substringAfterLast(' ')
        if (!resolved.contains("://")) throw UserException(context.getString(R.string.fehler_stream_adresse))
        return resolved
    }

    override suspend fun live(source: SourceEntity, channel: ChannelEntity) =
        StreamRequest(link(source, "itv", channel.streamUrl), channel.displayName, userAgent = source.userAgent.ifBlank { MAG_AGENT }, isLive = true)

    override suspend fun movie(source: SourceEntity, movie: VodEntity) =
        StreamRequest(link(source, "vod", movie.streamUrl), movie.title, userAgent = source.userAgent.ifBlank { MAG_AGENT })

    override suspend fun episode(source: SourceEntity, series: VodEntity?, episode: EpisodeEntity) = StreamRequest(
        link(source, "vod", episode.streamUrl, "series" to "${episode.number}"),
        series?.title ?: episode.title, episode.title, source.userAgent.ifBlank { MAG_AGENT },
    )

    override suspend fun catchup(source: SourceEntity, channel: ChannelEntity, program: Program): StreamRequest? {
        if (!channel.hasCatchup) return null
        // Die Portal-ID der Sendung kennt nur der Server; Zuordnung über die Startzeit (ohne Nutzer-Versatz).
        val start = program.start / 1000 - source.epgOffsetMinutes * 60L
        val day = java.time.Instant.ofEpochSecond(start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val entry = rows(call(source, "epg", "get_simple_data_table", "ch_id" to channel.remoteId, "date" to "$day", "p" to "0"))
            .firstOrNull { it.str("start_timestamp").toLongOrNull() == start } ?: return null
        val url = link(source, "tv_archive", "auto /media/${entry.str("id")}.mpg")
        return StreamRequest(url, program.title, channel.displayName, source.userAgent.ifBlank { MAG_AGENT })
    }

    /** EPG des Portals; wird statt XMLTV genutzt, wenn keine eigene EPG-Adresse eingetragen ist. */
    suspend fun readEpg(source: SourceEntity, onProgram: suspend (EpgEntity) -> Unit) {
        val portal = portal(source)
        downloads.toFile(portal.endpoint, params("itv", "get_epg_info", "period" to "72"), headers(source, portal)) { file ->
            file.bufferedReader().use { parseEpg(it, source.id, onProgram) }
        }
    }

    private companion object {
        const val MAX_PAGES = 400
        const val MAG_AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        val MAC = Regex("(?i)^([0-9a-f]{2}:){5}[0-9a-f]{2}$")

        /** Struktur: {"js":{"data":{"<Sender>":[{start_timestamp, stop_timestamp, name, descr}]}}} */
        suspend fun parseEpg(reader: Reader, sourceId: Long, onProgram: suspend (EpgEntity) -> Unit) {
            val json = JsonReader(reader).apply { isLenient = true }
            if (!json.enter("js") || !json.enter("data") || json.peek() != JsonToken.BEGIN_OBJECT) return
            json.beginObject()
            while (json.hasNext()) {
                val channel = json.nextName()
                if (json.peek() != JsonToken.BEGIN_ARRAY) { json.skipValue(); continue }
                json.beginArray()
                while (json.hasNext()) {
                    val row = de.limoderkater.tv.data.network.readFlat(json)
                    val start = row["start_timestamp"]?.toLongOrNull() ?: continue
                    val end = row["stop_timestamp"]?.toLongOrNull() ?: continue
                    onProgram(EpgEntity(0, sourceId, channel, start * 1000, end * 1000, row["name"].orEmpty(), row["descr"].orEmpty(), row["category"].orEmpty()))
                }
                json.endArray()
            }
        }

        private fun JsonReader.enter(name: String): Boolean {
            if (peek() != JsonToken.BEGIN_OBJECT) return false
            beginObject()
            while (hasNext()) if (nextName() == name) return true else skipValue()
            return false
        }
    }
}
