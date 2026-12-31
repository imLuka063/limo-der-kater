package de.limoderkater.tv.data.source

import de.limoderkater.tv.domain.CatchupType
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Setzt Replay-Adressen aus den verbreiteten Catch-up-Schreibweisen zusammen. Zeiten in Sekunden (UTC). */
object CatchupUrls {
    private val placeholder = Regex("\\$?\\{([^}]+)\\}")
    private val xtreamTime = DateTimeFormatter.ofPattern("yyyy-MM-dd:HH-mm")

    fun build(type: CatchupType, url: String, template: String, start: Long, end: Long, now: Long = System.currentTimeMillis() / 1000): String? = when (type) {
        CatchupType.DEFAULT -> template.takeIf { it.isNotBlank() }?.let { fill(it, start, end, now) }
        CatchupType.APPEND -> template.takeIf { it.isNotBlank() }?.let { url + fill(it, start, end, now) }
        CatchupType.SHIFT -> url + (if ('?' in url) "&" else "?") + "utc=$start&lutc=$now"
        CatchupType.FLUSSONIC -> flussonic(url, start, end - start)
        CatchupType.XTREAM -> fromXtreamLiveUrl(url, start, end)
        CatchupType.NONE, CatchupType.STALKER -> null
    }

    fun xtream(base: String, user: String, password: String, streamId: String, start: Long, end: Long, zone: String, extension: String): String {
        val zoneId = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneOffset.UTC)
        val time = xtreamTime.format(Instant.ofEpochSecond(start).atZone(zoneId))
        val minutes = ((end - start + 59) / 60).coerceAtLeast(1)
        return "$base/timeshift/$user/$password/$minutes/$time/$streamId.$extension"
    }

    private fun fromXtreamLiveUrl(url: String, start: Long, end: Long): String? {
        val match = Regex("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\\d+)(?:\\.(\\w+))?.*$").find(url) ?: return null
        val (base, user, password, id, extension) = match.destructured
        return xtream(base, user, password, id, start, end, "UTC", extension.ifEmpty { "ts" })
    }

    private fun flussonic(url: String, start: Long, duration: Long): String? {
        val query = url.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
        val path = url.substringBefore('?')
        val folder = path.substringBeforeLast('/')
        val file = path.substringAfterLast('/')
        return when {
            file.endsWith(".m3u8") -> "$folder/${file.removeSuffix(".m3u8").let { if (it == "index" || it == "video" || it == "mono") it else "index" }}-$start-$duration.m3u8$query"
            file == "mpegts" || file.endsWith(".ts") -> "$folder/archive-$start-$duration.ts$query"
            else -> "$path/archive-$start-$duration.ts$query"
        }
    }

    fun fill(template: String, start: Long, end: Long, now: Long): String {
        val local = Instant.ofEpochSecond(start).atZone(ZoneId.systemDefault())
        return placeholder.replace(template) { match ->
            val token = match.groupValues[1]
            val name = token.substringBefore(':')
            val format = token.substringAfter(':', "")
            fun time(seconds: Long) = if (format.isEmpty()) seconds.toString() else pattern(seconds, format)
            when (name) {
                "utc", "start", "timestamp" -> time(start)
                "utcend", "end" -> time(end)
                "lutc", "now" -> time(now)
                "duration" -> ((end - start) / (format.toLongOrNull()?.coerceAtLeast(1) ?: 1)).toString()
                "offset" -> ((now - start) / (format.toLongOrNull()?.coerceAtLeast(1) ?: 1)).toString()
                "Y" -> "%04d".format(local.year)
                "m" -> "%02d".format(local.monthValue)
                "d" -> "%02d".format(local.dayOfMonth)
                "H" -> "%02d".format(local.hour)
                "M" -> "%02d".format(local.minute)
                "S" -> "%02d".format(local.second)
                else -> match.value
            }
        }
    }

    /** Format wie „YmdHMS" oder „Y-m-d:H-M". */
    private fun pattern(seconds: Long, format: String): String {
        val time = Instant.ofEpochSecond(seconds).atZone(ZoneOffset.UTC)
        return format.map { c ->
            when (c) {
                'Y' -> "%04d".format(time.year)
                'm' -> "%02d".format(time.monthValue)
                'd' -> "%02d".format(time.dayOfMonth)
                'H' -> "%02d".format(time.hour)
                'M' -> "%02d".format(time.minute)
                'S' -> "%02d".format(time.second)
                else -> c.toString()
            }
        }.joinToString("")
    }
}
