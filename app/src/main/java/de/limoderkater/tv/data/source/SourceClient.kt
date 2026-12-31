package de.limoderkater.tv.data.source

import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.StreamRequest

data class AccountInfo(val expiresAt: Long = 0, val maxConnections: Int = 0, val timezone: String = "")

/** Einheitlicher Zugriff auf eine Quellenart. */
interface SourceClient {
    /** Prüft die Zugangsdaten; wirft bei Problemen eine UserException. */
    suspend fun check(source: SourceEntity): AccountInfo

    /** Lädt Kategorien, Sender, Filme und Serien vollständig neu. */
    suspend fun sync(source: SourceEntity)

    /** Adresse der EPG-Daten im XMLTV-Format, leer wenn keine bekannt ist. */
    suspend fun epgUrl(source: SourceEntity): String = source.epgUrl

    suspend fun live(source: SourceEntity, channel: ChannelEntity): StreamRequest
    suspend fun movie(source: SourceEntity, movie: VodEntity): StreamRequest
    suspend fun episode(source: SourceEntity, series: VodEntity?, episode: EpisodeEntity): StreamRequest

    /** Wiedergabe einer vergangenen Sendung; null, wenn der Sender das nicht anbietet. */
    suspend fun catchup(source: SourceEntity, channel: ChannelEntity, program: Program): StreamRequest?

    /** Ergänzt Beschreibung, Besetzung und Episoden. */
    suspend fun loadDetails(source: SourceEntity, item: VodEntity) = Unit

    /** Für Portale, die Film-Kategorien erst beim Öffnen liefern. */
    suspend fun loadCategory(source: SourceEntity, categoryKey: String) = Unit
}
