package de.limoderkater.tv.data.source

import androidx.room.withTransaction
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.domain.ContentKind
import javax.inject.Inject

/**
 * Ersetzt den Katalog einer Quelle in einer einzigen Transaktion. Bricht das Einlesen ab,
 * bleibt der alte Stand erhalten. Umbenannte, ausgeblendete, gesperrte und verschobene
 * Einträge behalten ihre Anpassungen.
 */
class CatalogWriter @Inject constructor(private val db: LimoDatabase) {

    suspend fun replace(sourceId: Long, uncategorized: String, block: suspend Session.() -> Unit) = db.withTransaction {
        val dao = db.catalog()
        val session = Session(
            sourceId, uncategorized,
            dao.categoriesOf(sourceId).filter { it.customName != null || it.hidden || it.locked || it.pinnedPosition }.associateBy { it.key },
            dao.customizedChannels(sourceId).associateBy { it.key },
        )
        dao.deleteChannels(sourceId)
        dao.deleteVod(sourceId)
        dao.deleteEpisodes(sourceId)
        listOf(ContentKind.LIVE, ContentKind.MOVIE, ContentKind.SERIES).forEach { dao.deleteCategories(sourceId, it) }
        session.block()
        session.flush()
    }

    inner class Session internal constructor(
        val sourceId: Long,
        private val uncategorized: String,
        private val oldCategories: Map<String, CategoryEntity>,
        private val oldChannels: Map<String, ChannelEntity>,
    ) {
        private val dao = db.catalog()
        private val channels = ArrayList<ChannelEntity>(BATCH)
        private val vod = ArrayList<VodEntity>(BATCH)
        private val episodes = ArrayList<EpisodeEntity>(BATCH)
        private val known = HashSet<String>()
        private val categoryCount = HashMap<ContentKind, Int>()
        private var channelPosition = 0
        private var vodPosition = 0

        /** Legt die Kategorie bei Bedarf an und liefert ihren Schlüssel. */
        suspend fun category(kind: ContentKind, remoteId: String, name: String = ""): String {
            val id = remoteId.ifBlank { "0" }
            val key = Keys.category(sourceId, kind, id)
            if (known.add(key)) {
                val position = categoryCount.merge(kind, 1, Int::plus)!!
                val fresh = CategoryEntity(key, sourceId, kind, id, name.ifBlank { uncategorized }, position = position)
                val old = oldCategories[key]
                dao.upsertCategories(
                    listOf(
                        if (old == null) fresh else fresh.copy(
                            customName = old.customName, hidden = old.hidden, locked = old.locked,
                            pinnedPosition = old.pinnedPosition,
                            position = if (old.pinnedPosition) old.position else position,
                        ),
                    ),
                )
            }
            return key
        }

        suspend fun channel(item: ChannelEntity) {
            val position = ++channelPosition
            val old = oldChannels[item.key]
            channels += if (old == null) item.copy(position = position) else item.copy(
                customName = old.customName, hidden = old.hidden, locked = old.locked, pinnedPosition = old.pinnedPosition,
                position = if (old.pinnedPosition) old.position else position,
            )
            if (channels.size >= BATCH) { dao.insertChannels(channels); channels.clear() }
        }

        suspend fun vod(item: VodEntity) {
            vod += item.copy(position = ++vodPosition)
            if (vod.size >= BATCH) { dao.insertVod(vod); vod.clear() }
        }

        suspend fun episode(item: EpisodeEntity) {
            episodes += item
            if (episodes.size >= BATCH) { dao.insertEpisodes(episodes); episodes.clear() }
        }

        internal suspend fun flush() {
            if (channels.isNotEmpty()) dao.insertChannels(channels)
            if (vod.isNotEmpty()) dao.insertVod(vod)
            if (episodes.isNotEmpty()) dao.insertEpisodes(episodes)
        }
    }

    private companion object { const val BATCH = 500 }
}
