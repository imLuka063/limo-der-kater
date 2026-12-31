package de.limoderkater.tv.data.source

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.searchKey
import de.limoderkater.tv.data.db.CatalogDao
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.network.PortalApi
import de.limoderkater.tv.data.network.arr
import de.limoderkater.tv.data.network.int
import de.limoderkater.tv.data.network.long
import de.limoderkater.tv.data.network.obj
import de.limoderkater.tv.data.network.str
import de.limoderkater.tv.data.network.streamJsonObjects
import de.limoderkater.tv.data.network.text
import de.limoderkater.tv.data.settings.LiveFormat
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.CatchupType
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.domain.UserException
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class XtreamClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: PortalApi,
    private val downloads: Downloads,
    private val writer: CatalogWriter,
    private val dao: CatalogDao,
    private val settings: SettingsStore,
) : SourceClient {

    private val SourceEntity.base: String get() = normalizeBase(url)
    private val SourceEntity.endpoint: String get() = "$base/player_api.php"
    private fun SourceEntity.query(vararg extra: Pair<String, String>) = mapOf("username" to username, "password" to password) + extra
    private fun String.enc() = URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    override suspend fun check(source: SourceEntity): AccountInfo {
        if (source.base.toHttpUrlOrNull() == null) throw UserException(context.getString(R.string.fehler_adresse))
        val root = api.json(source.endpoint, source.query(), source.agentHeader()).obj()
        val user = root?.get("user_info").obj() ?: throw UserException(context.getString(R.string.fehler_kein_xtream))
        if (user.str("auth") == "0") throw UserException(context.getString(R.string.fehler_anmeldung))
        val status = user.str("status")
        if (status.equals("Expired", true)) throw UserException(context.getString(R.string.fehler_abo_abgelaufen))
        if (status.equals("Banned", true) || status.equals("Disabled", true)) throw UserException(context.getString(R.string.fehler_konto_gesperrt))
        return AccountInfo(
            expiresAt = user.long("exp_date") * 1000,
            maxConnections = user.int("max_connections"),
            timezone = root?.get("server_info").obj().str("timezone"),
        )
    }

    override suspend fun sync(source: SourceEntity) {
        val files = HashMap<String, File>()
        val folder = File(context.cacheDir, "xtream-${source.id}").apply { deleteRecursively(); mkdirs() }
        try {
            // Erst alles laden, dann in einem Rutsch einlesen.
            for (action in ACTIONS) {
                // Viele Anbieter haben kein VOD und antworten dort mit Fehlern. Nur Live-TV ist Pflicht.
                val required = action.startsWith("get_live")
                try {
                    downloads.toFile(source.endpoint, source.query("action" to action), source.agentHeader()) { temp ->
                        files[action] = File(folder, action).also { temp.copyTo(it, overwrite = true) }
                    }
                } catch (e: UserException) {
                    if (required) throw e
                }
            }
            writer.replace(source.id, context.getString(R.string.ohne_kategorie)) {
                suspend fun categories(action: String, kind: ContentKind) = files[action].read { row ->
                    category(kind, row["category_id"].orEmpty(), row["category_name"].orEmpty())
                }
                categories("get_live_categories", ContentKind.LIVE)
                categories("get_vod_categories", ContentKind.MOVIE)
                categories("get_series_categories", ContentKind.SERIES)

                files["get_live_streams"].read { row ->
                    val id = row["stream_id"].orEmpty()
                    val name = row["name"].orEmpty()
                    if (id.isNotEmpty() && name.isNotEmpty()) {
                        val days = row["tv_archive_duration"]?.toDoubleOrNull()?.toInt() ?: 0
                        val archive = row["tv_archive"] == "1" && days > 0
                        channel(
                            ChannelEntity(
                                key = Keys.channel(sourceId, id), sourceId = sourceId, remoteId = id,
                                categoryKey = category(ContentKind.LIVE, row["category_id"].orEmpty()),
                                name = name, searchName = name.searchKey(), logo = row["stream_icon"].orEmpty(),
                                number = row["num"]?.toDoubleOrNull()?.toInt() ?: 0,
                                epgId = row["epg_channel_id"].orEmpty().takeUnless { it == "null" }.orEmpty(),
                                catchupType = if (archive) CatchupType.XTREAM.name else CatchupType.NONE.name,
                                catchupDays = if (archive) days else 0,
                            ),
                        )
                    }
                }
                files["get_vod_streams"].read { row ->
                    val id = row["stream_id"].orEmpty()
                    val title = row["name"].orEmpty()
                    if (id.isNotEmpty() && title.isNotEmpty()) vod(
                        VodEntity(
                            key = Keys.vod(sourceId, ContentKind.MOVIE, id), sourceId = sourceId, kind = ContentKind.MOVIE, remoteId = id,
                            categoryKey = category(ContentKind.MOVIE, row["category_id"].orEmpty()),
                            title = title, searchName = title.searchKey(), poster = row["stream_icon"].orEmpty(),
                            rating = row["rating"]?.toFloatOrNull() ?: 0f, year = row["year"].orEmpty(),
                            container = row["container_extension"].orEmpty(), added = row["added"]?.toLongOrNull() ?: 0,
                        ),
                    )
                }
                files["get_series"].read { row ->
                    val id = row["series_id"].orEmpty()
                    val title = row["name"].orEmpty()
                    if (id.isNotEmpty() && title.isNotEmpty()) vod(
                        VodEntity(
                            key = Keys.vod(sourceId, ContentKind.SERIES, id), sourceId = sourceId, kind = ContentKind.SERIES, remoteId = id,
                            categoryKey = category(ContentKind.SERIES, row["category_id"].orEmpty()),
                            title = title, searchName = title.searchKey(), poster = row["cover"].orEmpty(),
                            backdrop = row["backdrop_path"].orEmpty(), plot = row["plot"].orEmpty(), cast = row["cast"].orEmpty(),
                            director = row["director"].orEmpty(), genre = row["genre"].orEmpty(),
                            year = (row["releaseDate"] ?: row["release_date"]).orEmpty().take(4),
                            rating = row["rating"]?.toFloatOrNull() ?: 0f, trailer = row["youtube_trailer"].orEmpty(),
                            added = row["last_modified"]?.toLongOrNull() ?: 0,
                        ),
                    )
                }
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    private suspend inline fun File?.read(onItem: (Map<String, String>) -> Unit) {
        this?.bufferedReader()?.use { streamJsonObjects(it, onItem) }
    }

    override suspend fun epgUrl(source: SourceEntity): String = source.epgUrl.ifBlank {
        "${source.base}/xmltv.php?username=${source.username.enc()}&password=${source.password.enc()}"
    }

    override suspend fun live(source: SourceEntity, channel: ChannelEntity): StreamRequest {
        val root = "${source.base}/live/${source.username.enc()}/${source.password.enc()}/${channel.remoteId}"
        val hlsFirst = settings.current().liveFormat == LiveFormat.HLS
        return StreamRequest(
            url = if (hlsFirst) "$root.m3u8" else "$root.ts", fallbackUrl = if (hlsFirst) "$root.ts" else "$root.m3u8",
            title = channel.displayName, isLive = true, userAgent = source.userAgent.ifBlank { null },
        )
    }

    override suspend fun movie(source: SourceEntity, movie: VodEntity) = StreamRequest(
        url = "${source.base}/movie/${source.username.enc()}/${source.password.enc()}/${movie.remoteId}.${movie.container.ifBlank { "mp4" }}",
        title = movie.title, userAgent = source.userAgent.ifBlank { null },
    )

    override suspend fun episode(source: SourceEntity, series: VodEntity?, episode: EpisodeEntity) = StreamRequest(
        url = "${source.base}/series/${source.username.enc()}/${source.password.enc()}/${episode.remoteId}.${episode.container.ifBlank { "mp4" }}",
        title = series?.title ?: episode.title, subtitle = episode.title, userAgent = source.userAgent.ifBlank { null },
    )

    override suspend fun catchup(source: SourceEntity, channel: ChannelEntity, program: Program): StreamRequest? {
        if (!channel.hasCatchup) return null
        fun url(extension: String) = CatchupUrls.xtream(
            source.base, source.username.enc(), source.password.enc(), channel.remoteId,
            program.start / 1000, program.end / 1000, source.serverTimezone, extension,
        )
        return StreamRequest(url("ts"), program.title, channel.displayName, source.userAgent.ifBlank { null }, fallbackUrl = url("m3u8"))
    }

    override suspend fun loadDetails(source: SourceEntity, item: VodEntity) {
        if (item.kind == ContentKind.MOVIE) loadMovie(source, item) else loadSeries(source, item)
    }

    private suspend fun loadMovie(source: SourceEntity, item: VodEntity) {
        val root = api.json(source.endpoint, source.query("action" to "get_vod_info", "vod_id" to item.remoteId), source.agentHeader()).obj()
        val info = root?.get("info").obj()
        val data = root?.get("movie_data").obj()
        dao.insertVod(listOf(item.withInfo(info).copy(
            container = data.str("container_extension").ifEmpty { item.container }, detailsLoaded = true,
        )))
    }

    private suspend fun loadSeries(source: SourceEntity, item: VodEntity) {
        val root = api.json(source.endpoint, source.query("action" to "get_series_info", "series_id" to item.remoteId), source.agentHeader()).obj()
        // „episodes" ist je nach Server {"1": [...]} oder [[...], [...]].
        val episodes = root?.get("episodes").let { node -> node.obj()?.values?.toList() ?: node.arr().orEmpty() }
            .flatMap { it.arr().orEmpty() }
            .mapNotNull { it.obj() }
            .mapNotNull { row ->
                val id = row.str("id").ifEmpty { return@mapNotNull null }
                val info = row["info"].obj()
                val number = row.int("episode_num")
                EpisodeEntity(
                    key = Keys.episode(source.id, id), seriesKey = item.key, sourceId = source.id, remoteId = id,
                    season = row.int("season"), number = number,
                    title = row.str("title").ifEmpty { context.getString(R.string.episode_nummer, number) },
                    plot = info.str("plot", "overview"), image = info.str("movie_image", "cover_big"),
                    durationSecs = info.int("duration_secs"), container = row.str("container_extension"),
                )
            }
        dao.deleteEpisodesOf(item.key)
        dao.insertEpisodes(episodes)
        dao.insertVod(listOf(item.withInfo(root?.get("info").obj()).copy(detailsLoaded = episodes.isNotEmpty())))
    }

    private fun VodEntity.withInfo(info: JsonObject?) = copy(
        plot = info.str("plot", "description").ifEmpty { plot },
        cast = info.str("cast", "actors").ifEmpty { cast },
        director = info.str("director").ifEmpty { director },
        genre = info.str("genre").ifEmpty { genre },
        year = info.str("releasedate", "releaseDate", "release_date").take(4).ifEmpty { year },
        rating = info.str("rating").toFloatOrNull()?.takeIf { it > 0 } ?: rating,
        durationSecs = info.int("duration_secs").takeIf { it > 0 } ?: durationSecs,
        backdrop = info?.get("backdrop_path").text().ifEmpty { backdrop },
        poster = info.str("movie_image", "cover").ifEmpty { poster },
        trailer = info.str("youtube_trailer", "trailer").ifEmpty { trailer },
    )

    companion object {
        private val ACTIONS = listOf(
            "get_live_categories", "get_live_streams", "get_vod_categories", "get_vod_streams", "get_series_categories", "get_series",
        )

        /** Akzeptiert auch vollständige get.php- oder player_api.php-Adressen und fehlendes http://. */
        fun normalizeBase(url: String): String {
            val text = url.trim().let { if ("://" in it) it else "http://$it" }.substringBefore('?')
            return text.removeSuffix("/").removeSuffix("/get.php").removeSuffix("/player_api.php").removeSuffix("/xmltv.php").trimEnd('/')
        }
    }
}
