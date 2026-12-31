package de.limoderkater.tv.data.source

import de.limoderkater.tv.domain.ContentKind
import java.io.BufferedReader

data class M3uEntry(
    val name: String,
    val url: String,
    val group: String,
    val attributes: Map<String, String>,
    val durationSecs: Int,
    val userAgent: String,
    val referrer: String,
    val kind: ContentKind,
    val seriesTitle: String = "",
    val season: Int = 0,
    val episode: Int = 0,
) {
    fun attr(vararg names: String): String = names.firstNotNullOfOrNull { attributes[it]?.takeIf(String::isNotBlank) }.orEmpty()
}

data class M3uHeader(val attributes: Map<String, String>) {
    val epgUrl: String
        get() = (attributes["x-tvg-url"] ?: attributes["url-tvg"] ?: attributes["tvg-url"]).orEmpty().split(',').first().trim()
}

/** Liest M3U/M3U8-Playlists zeilenweise; auch sehr große Listen brauchen kaum Speicher. */
object M3uParser {
    private val attribute = Regex("([\\w-]+)=(?:\"([^\"]*)\"|([^\\s,\"]+))")
    private val episodePattern = Regex("^(.*?)[\\s._-]*[\\[(]?\\bS(\\d{1,2})[\\s._-]*E(\\d{1,3})\\b[\\])]?(.*)$", RegexOption.IGNORE_CASE)
    private val videoFile = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "flv", "webm", "mpg", "mpeg")

    inline fun parse(reader: BufferedReader, onHeader: (M3uHeader) -> Unit = {}, onEntry: (M3uEntry) -> Unit) {
        val state = State()
        while (true) {
            val line = reader.readLine() ?: break
            state.header(line)?.let(onHeader)
            state.accept(line)?.let(onEntry)
        }
    }

    class State {
        private var name = ""
        private var attributes: Map<String, String> = emptyMap()
        private var duration = -1
        private var group = ""
        private var stickyGroup = ""
        private var agent = ""
        private var referrer = ""
        private var pending = false

        fun header(raw: String): M3uHeader? {
            val line = raw.removePrefix("\uFEFF").trimStart()
            return if (line.startsWith("#EXTM3U", true)) M3uHeader(attributes(line)) else null
        }

        fun accept(raw: String): M3uEntry? {
            val line = raw.trim()
            when {
                line.isEmpty() -> return null
                line.startsWith("#EXTINF:", true) -> {
                    val content = line.substring(8)
                    val comma = titleComma(content)
                    val head = if (comma >= 0) content.substring(0, comma) else content
                    attributes = attributes(head)
                    name = if (comma >= 0) content.substring(comma + 1).trim() else ""
                    if (name.isEmpty()) name = attributes["tvg-name"].orEmpty()
                    duration = head.takeWhile { it == '-' || it.isDigit() }.toIntOrNull() ?: -1
                    group = attributes["group-title"].orEmpty()
                    agent = attributes["user-agent"] ?: attributes["http-user-agent"] ?: ""
                    referrer = attributes["http-referrer"].orEmpty()
                    pending = true
                }
                line.startsWith("#EXTGRP:", true) -> {
                    stickyGroup = line.substring(8).trim()
                    if (group.isEmpty()) group = stickyGroup
                }
                line.startsWith("#EXTVLCOPT:", true) -> {
                    val option = line.substring(11)
                    val value = option.substringAfter('=', "").trim()
                    when (option.substringBefore('=').trim().lowercase()) {
                        "http-user-agent" -> agent = value
                        "http-referrer", "http-referer" -> referrer = value
                    }
                }
                line.startsWith("#") -> return null
                pending -> {
                    pending = false
                    return entry(line)
                }
            }
            return null
        }

        private fun entry(line: String): M3uEntry {
            // Kodi-Schreibweise: http://…|User-Agent=…&Referer=…
            val url = line.substringBefore('|')
            line.substringAfter('|', "").split('&').forEach { part ->
                val value = java.net.URLDecoder.decode(part.substringAfter('=', "").replace("+", "%2B").replace(Regex("%(?![0-9a-fA-F]{2})"), "%25"), "UTF-8")
                when (part.substringBefore('=').lowercase()) {
                    "user-agent" -> agent = value
                    "referer", "referrer" -> referrer = value
                }
            }
            val title = name.ifBlank { url.substringAfterLast('/').substringBefore('?') }
            val path = url.substringBefore('?').lowercase()
            val isFile = path.substringAfterLast('/').substringAfterLast('.', "") in videoFile
            val type = attributes["tvg-type"].orEmpty().lowercase()
            val match = episodePattern.find(title)
            val isSeries = "/series/" in path || type.startsWith("serie") || (isFile && match != null)
            val kind = when {
                isSeries && match != null -> ContentKind.EPISODE
                "/movie/" in path || type.startsWith("movie") || isSeries || isFile -> ContentKind.MOVIE
                else -> ContentKind.LIVE
            }
            return M3uEntry(
                name = title, url = url, group = group.ifEmpty { stickyGroup }, attributes = attributes,
                durationSecs = duration.coerceAtLeast(0), userAgent = agent, referrer = referrer, kind = kind,
                seriesTitle = if (kind == ContentKind.EPISODE) match!!.groupValues[1].trim(' ', '-', '.', '_', ':').ifEmpty { title } else "",
                season = match?.groupValues?.get(2)?.toInt() ?: 0,
                episode = match?.groupValues?.get(3)?.toInt() ?: 0,
            )
        }

        private fun attributes(text: String): Map<String, String> =
            attribute.findAll(text).associate { it.groupValues[1].lowercase() to it.groupValues[2].ifEmpty { it.groupValues[3] }.trim() }

        /** Erstes Komma außerhalb von Anführungszeichen trennt Attribute und Titel. */
        private fun titleComma(text: String): Int {
            var quoted = false
            text.forEachIndexed { i, c ->
                if (c == '"') quoted = !quoted else if (c == ',' && !quoted) return i
            }
            return text.indexOf(',')
        }
    }
}
