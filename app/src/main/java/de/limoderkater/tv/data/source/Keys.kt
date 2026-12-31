package de.limoderkater.tv.data.source

import de.limoderkater.tv.domain.ContentKind
import java.security.MessageDigest

/** Stabile Schlüssel: überstehen Aktualisierungen und die Wiederherstellung aus einem Backup. */
object Keys {
    fun channel(sourceId: Long, remoteId: String) = "C$sourceId:$remoteId"
    fun vod(sourceId: Long, kind: ContentKind, remoteId: String) =
        (if (kind == ContentKind.SERIES) "S" else "M") + "$sourceId:$remoteId"
    fun episode(sourceId: Long, remoteId: String) = "E$sourceId:$remoteId"
    fun category(sourceId: Long, kind: ContentKind, remoteId: String) = "K$sourceId:${kind.name}:$remoteId"

    /** Kurzer Hash für Einträge ohne eigene Kennung (M3U). */
    fun hash(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}
