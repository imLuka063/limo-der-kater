package de.limoderkater.tv.data.source

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.searchKey
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.SourceDao
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.domain.CatchupType
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.SourceType
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.domain.UserException
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class M3uClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: Downloads,
    private val writer: CatalogWriter,
    private val sources: SourceDao,
) : SourceClient {

    override suspend fun check(source: SourceEntity): AccountInfo {
        withPlaylist(source) { file ->
            val valid = file.openMaybeGzip().bufferedReader().useLines { lines ->
                lines.take(200).any { it.contains("#EXTM3U", true) || it.startsWith("#EXTINF", true) }
            }
            if (!valid) throw UserException(context.getString(R.string.fehler_keine_playlist))
        }
        return AccountInfo()
    }

    override suspend fun sync(source: SourceEntity) = withPlaylist(source) { file ->
        var epgUrl = ""
        var count = 0
        writer.replace(source.id, context.getString(R.string.ohne_kategorie)) {
            var defaults: Map<String, String> = emptyMap()
            val seen = HashMap<String, Int>()
            val series = HashSet<String>()

            fun unique(base: String): String {
                val n = seen.merge(base, 1, Int::plus)!!
                return if (n == 1) base else "$base-$n"
            }

            file.openMaybeGzip().bufferedReader().use { reader ->
                M3uParser.parse(reader, onHeader = { header ->
                    if (epgUrl.isEmpty()) epgUrl = header.epgUrl
                    defaults = header.attributes
                }) { entry ->
                    count++
                    val agent = entry.userAgent
                    when (entry.kind) {
                        ContentKind.LIVE -> {
                            val id = unique(Keys.hash(entry.attr("tvg-id") + "|" + entry.name))
                            val catchup = (entry.attr("catchup", "catchup-type").ifEmpty { defaults["catchup"].orEmpty() }).lowercase()
                            val template = entry.attr("catchup-source").ifEmpty { defaults["catchup-source"].orEmpty() }
                            val days = (entry.attr("catchup-days", "tvg-rec", "timeshift").ifEmpty { defaults["catchup-days"].orEmpty() }).toIntOrNull() ?: 0
                            val type = when (catchup) {
                                "default" -> CatchupType.DEFAULT
                                "append" -> CatchupType.APPEND
                                "shift", "timeshift" -> CatchupType.SHIFT
                                "flussonic", "flussonic-hls", "flussonic-ts", "fs" -> CatchupType.FLUSSONIC
                                "xc" -> CatchupType.XTREAM
                                else -> if (days > 0) CatchupType.SHIFT else CatchupType.NONE
                            }
                            channel(
                                ChannelEntity(
                                    key = Keys.channel(sourceId, id), sourceId = sourceId, remoteId = id,
                                    categoryKey = category(ContentKind.LIVE, entry.group, entry.group),
                                    name = entry.name, searchName = entry.name.searchKey(),
                                    logo = entry.attr("tvg-logo", "logo"),
                                    number = entry.attr("tvg-chno", "channel-number").toDoubleOrNull()?.toInt() ?: count,
                                    streamUrl = entry.url, epgId = entry.attr("tvg-id"),
                                    catchupType = type.name,
                                    catchupDays = if (type == CatchupType.NONE) 0 else days.coerceAtLeast(1),
                                    catchupSource = template, userAgent = agent, referrer = entry.referrer,
                                ),
                            )
                        }
                        ContentKind.EPISODE -> {
                            val seriesId = Keys.hash(entry.seriesTitle.searchKey())
                            val seriesKey = Keys.vod(sourceId, ContentKind.SERIES, seriesId)
                            if (series.add(seriesKey)) {
                                vod(
                                    VodEntity(
                                        key = seriesKey, sourceId = sourceId, kind = ContentKind.SERIES, remoteId = seriesId,
                                        categoryKey = category(ContentKind.SERIES, entry.group, entry.group),
                                        title = entry.seriesTitle, searchName = entry.seriesTitle.searchKey(),
                                        poster = entry.attr("tvg-logo"), detailsLoaded = true,
                                    ),
                                )
                            }
                            val id = unique("$seriesId-${entry.season}-${entry.episode}")
                            episode(
                                EpisodeEntity(
                                    key = Keys.episode(sourceId, id), seriesKey = seriesKey, sourceId = sourceId, remoteId = id,
                                    season = entry.season, number = entry.episode, title = entry.name,
                                    image = entry.attr("tvg-logo"), durationSecs = entry.durationSecs, streamUrl = entry.url,
                                ),
                            )
                        }
                        else -> {
                            val id = unique(Keys.hash(entry.name))
                            vod(
                                VodEntity(
                                    key = Keys.vod(sourceId, ContentKind.MOVIE, id), sourceId = sourceId, kind = ContentKind.MOVIE, remoteId = id,
                                    categoryKey = category(ContentKind.MOVIE, entry.group, entry.group),
                                    title = entry.name, searchName = entry.name.searchKey(), poster = entry.attr("tvg-logo"),
                                    year = YEAR.find(entry.name)?.value.orEmpty(), durationSecs = entry.durationSecs,
                                    streamUrl = entry.url, detailsLoaded = true,
                                ),
                            )
                        }
                    }
                }
            }
            // Eine Fehlerseite darf keine vorhandene Senderliste überschreiben.
            if (count == 0) throw UserException(context.getString(R.string.fehler_playlist_leer))
        }
        if (epgUrl.isNotEmpty()) sources.setEpgUrlIfEmpty(source.id, epgUrl)
    }

    private suspend fun <T> withPlaylist(source: SourceEntity, use: suspend (File) -> T): T =
        if (source.type == SourceType.M3U_FILE) {
            val file = File(source.url)
            if (!file.canRead()) throw UserException(context.getString(R.string.fehler_datei_fehlt))
            use(file)
        } else {
            downloads.toFile(source.url, headers = source.agentHeader(), use = use)
        }

    override suspend fun live(source: SourceEntity, channel: ChannelEntity) = request(source, channel, channel.streamUrl)

    private fun request(source: SourceEntity, channel: ChannelEntity, url: String, live: Boolean = true) = StreamRequest(
        url = url, title = channel.displayName, isLive = live,
        userAgent = channel.userAgent.ifBlank { source.userAgent }.ifBlank { null },
        headers = if (channel.referrer.isBlank()) emptyMap() else mapOf("Referer" to channel.referrer),
    )

    override suspend fun movie(source: SourceEntity, movie: VodEntity) =
        StreamRequest(movie.streamUrl, movie.title, userAgent = source.userAgent.ifBlank { null })

    override suspend fun episode(source: SourceEntity, series: VodEntity?, episode: EpisodeEntity) =
        StreamRequest(episode.streamUrl, series?.title ?: episode.title, episode.title, source.userAgent.ifBlank { null })

    override suspend fun catchup(source: SourceEntity, channel: ChannelEntity, program: Program): StreamRequest? {
        val type = CatchupType.valueOf(channel.catchupType)
        val url = CatchupUrls.build(type, channel.streamUrl, channel.catchupSource, program.start / 1000, program.end / 1000) ?: return null
        return request(source, channel, url, live = false).copy(title = program.title, subtitle = channel.displayName)
    }

    private companion object { val YEAR = Regex("(?<=\\()(?:19|20)\\d{2}(?=\\))") }
}

fun SourceEntity.agentHeader(): Map<String, String> = if (userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to userAgent)
