package de.limoderkater.tv.data.repo

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import de.limoderkater.tv.data.db.CatalogFilter
import de.limoderkater.tv.data.db.CatalogQueries
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.GroupMemberEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.data.db.VodSort
import de.limoderkater.tv.data.db.Viewer
import de.limoderkater.tv.domain.ContentKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CatalogRepository @Inject constructor(
    private val db: LimoDatabase,
    private val profiles: ProfileRepository,
    private val sources: SourceRepository,
) {
    private val dao = db.catalog()
    private val paging = PagingConfig(pageSize = 60, prefetchDistance = 40, initialLoadSize = 120, maxSize = 480, enablePlaceholders = true)

    fun categories(kind: ContentKind): Flow<List<CategoryEntity>> =
        profiles.viewer.flatMapLatest { dao.observeCategories(CatalogQueries.categories(kind, it)) }

    /** Für Kategorien-Manager und Kinder-Freigabe: alles, unabhängig vom aktiven Profil. */
    fun allCategories(kind: ContentKind): Flow<List<CategoryEntity>> =
        dao.observeCategories(CatalogQueries.categories(kind, Viewer(0, false), includeHidden = true))

    fun channels(filter: CatalogFilter): Flow<PagingData<ChannelEntity>> = profiles.viewer.flatMapLatest { viewer ->
        Pager(paging) { dao.pagedChannels(CatalogQueries.channels(filter, viewer)) }.flow
    }

    fun managedChannels(categoryKey: String, custom: Boolean): Flow<PagingData<ChannelEntity>> =
        Pager(paging) { dao.pagedChannels(CatalogQueries.channels(CatalogFilter.Category(categoryKey, custom), Viewer(0, false), includeHidden = true)) }.flow

    fun observeChannels(filter: CatalogFilter, limit: Int): Flow<List<ChannelEntity>> =
        profiles.viewer.flatMapLatest { dao.observeChannels(CatalogQueries.channels(filter, it, limit = limit)) }

    suspend fun channelList(filter: CatalogFilter, limit: Int? = null): List<ChannelEntity> =
        dao.channels(CatalogQueries.channels(filter, profiles.viewer(), limit = limit))

    /** Nur Schlüssel: Grundlage für schnelles Umschalten, auch bei 20.000 Sendern sparsam. */
    suspend fun channelKeys(filter: CatalogFilter): List<String> =
        dao.strings(CatalogQueries.channels(filter, profiles.viewer(), select = "ch.key"))

    suspend fun channel(key: String): ChannelEntity? = dao.channel(key)
    suspend fun visibleChannel(key: String): ChannelEntity? =
        dao.channels(CatalogQueries.visibleChannel(key, profiles.viewer())).firstOrNull()
    suspend fun channelByNumber(number: Int): ChannelEntity? =
        dao.channels(CatalogQueries.channelByNumber(number, profiles.viewer())).firstOrNull()

    fun vod(kind: ContentKind, filter: CatalogFilter, sort: VodSort): Flow<PagingData<VodEntity>> = profiles.viewer.flatMapLatest { viewer ->
        Pager(paging) { dao.pagedVod(CatalogQueries.vod(kind, filter, viewer, sort)) }.flow
    }

    fun observeVodList(kind: ContentKind, filter: CatalogFilter, sort: VodSort, limit: Int): Flow<List<VodEntity>> =
        profiles.viewer.flatMapLatest { dao.observeVodList(CatalogQueries.vod(kind, filter, it, sort, limit)) }

    fun observeVod(key: String) = dao.observeVod(key)
    suspend fun vodItem(key: String) = dao.vod(key)
    fun observeEpisodes(seriesKey: String) = dao.observeEpisodes(seriesKey)
    suspend fun episodes(seriesKey: String) = dao.episodes(seriesKey)
    suspend fun episode(key: String) = dao.episode(key)
    suspend fun category(key: String) = dao.category(key)

    suspend fun loadDetails(key: String): Result<Unit> = sources.guarded {
        val item = dao.vod(key) ?: return@guarded
        val source = sources.byId(item.sourceId) ?: return@guarded
        if (!item.detailsLoaded || item.kind == ContentKind.SERIES) sources.client(source.type).loadDetails(source, item)
    }

    private val loadedCategories = ConcurrentHashMap.newKeySet<String>()

    suspend fun ensureCategory(key: String): Result<Unit> = sources.guarded {
        if (!loadedCategories.add(key)) return@guarded
        try {
            val category = dao.category(key) ?: return@guarded
            sources.byId(category.sourceId)?.let { sources.client(it.type).loadCategory(it, key) }
        } catch (e: Exception) {
            loadedCategories.remove(key)
            throw e
        }
    }

    suspend fun searchChannels(text: String, limit: Int = 40) = dao.channels(CatalogQueries.searchChannels(text, profiles.viewer(), limit))
    suspend fun searchVod(kind: ContentKind, text: String, limit: Int = 40) = dao.vodList(CatalogQueries.searchVod(kind, text, profiles.viewer(), limit))

    // --- Manager ---
    suspend fun updateCategory(category: CategoryEntity) = dao.upsertCategories(listOf(category))
    suspend fun updateChannel(channel: ChannelEntity) = dao.updateChannels(listOf(channel))

    suspend fun setAllHidden(categories: List<CategoryEntity>, hidden: Boolean) =
        dao.upsertCategories(categories.map { it.copy(hidden = hidden) })

    /** Vertauscht zwei benachbarte Kategorien derselben Liste und merkt sich die Reihenfolge dauerhaft. */
    suspend fun moveCategory(list: List<CategoryEntity>, category: CategoryEntity, delta: Int) {
        val siblings = list.filter { it.sourceId == category.sourceId }.toMutableList()
        val from = siblings.indexOfFirst { it.key == category.key }
        val to = (from + delta).coerceIn(0, siblings.lastIndex)
        if (from < 0 || from == to) return
        siblings.add(to, siblings.removeAt(from))
        dao.upsertCategories(siblings.mapIndexed { index, item -> item.copy(position = index + 1, pinnedPosition = true) })
    }

    suspend fun moveChannel(categoryKey: String, custom: Boolean, key: String, delta: Int) = db.withTransaction {
        val query = CatalogQueries.channels(CatalogFilter.Category(categoryKey, custom), Viewer(0, false), includeHidden = true)
        val list = dao.channels(query).toMutableList()
        val from = list.indexOfFirst { it.key == key }
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (from < 0 || from == to) return@withTransaction
        if (custom) {
            list.add(to, list.removeAt(from))
            dao.upsertMembers(list.mapIndexed { index, item -> GroupMemberEntity(categoryKey, item.key, index) })
        } else {
            // Positionen in der Kategorie bleiben dieselben Werte, nur neu verteilt.
            val slots = list.map { it.position }.sorted()
            list.add(to, list.removeAt(from))
            dao.updateChannels(list.mapIndexed { index, item -> item.copy(position = slots[index], pinnedPosition = true) }
                .filterIndexed { index, _ -> index in minOf(from, to)..maxOf(from, to) })
        }
    }

    suspend fun createGroup(name: String): CategoryEntity {
        val id = UUID.randomUUID().toString()
        val group = CategoryEntity("G:$id", 0, ContentKind.LIVE, id, name, isCustom = true)
        dao.upsertCategories(listOf(group))
        return group
    }

    suspend fun deleteGroup(key: String) = db.withTransaction { dao.clearMembers(key); dao.deleteCategory(key) }
    suspend fun groupsOf(channelKey: String): List<String> = dao.groupsOf(channelKey)

    suspend fun setGroupMember(groupKey: String, channelKey: String, member: Boolean) {
        if (member) dao.upsertMembers(listOf(GroupMemberEntity(groupKey, channelKey, Int.MAX_VALUE / 2)))
        else dao.removeMember(groupKey, channelKey)
    }
}
