package de.limoderkater.tv.domain

import kotlinx.serialization.Serializable

/** Art einer Quelle. */
@Serializable
enum class SourceType { XTREAM, M3U_URL, M3U_FILE, STALKER }

/** Inhaltsart; wird als Text in der Datenbank gespeichert. */
@Serializable
enum class ContentKind { LIVE, MOVIE, SERIES, EPISODE }

/** Wie ein Sender vergangene Sendungen bereitstellt. */
enum class CatchupType { NONE, XTREAM, DEFAULT, APPEND, SHIFT, FLUSSONIC, STALKER }

enum class RecordingStatus { GEPLANT, LAEUFT, FERTIG, FEHLER, ABGEBROCHEN }

/** Laufende bzw. geplante Sendung, Zeiten bereits um den Versatz der Quelle korrigiert. */
data class Program(
    val id: Long,
    val start: Long,
    val end: Long,
    val title: String,
    val description: String = "",
    val category: String = "",
) {
    fun isRunning(now: Long) = now in start until end
    fun progress(now: Long): Float =
        if (end <= start) 0f else ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}

data class NowNext(val now: Program?, val next: Program?)

/** Fertig aufgelöste Wiedergabequelle inklusive HTTP-Kopfzeilen. */
data class StreamRequest(
    val url: String,
    val title: String,
    val subtitle: String = "",
    val userAgent: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val isLive: Boolean = false,
    /** Alternative Adresse, falls die erste nicht abspielbar ist (z. B. HLS statt TS). */
    val fallbackUrl: String? = null,
)

/** Fehler mit einem bereits verständlichen deutschen Text für den Nutzer. */
class UserException(message: String, cause: Throwable? = null) : Exception(message, cause)
