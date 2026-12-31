package de.limoderkater.tv.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.RecordingStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceDao {
    @Query("SELECT * FROM sources ORDER BY position, id")
    fun observeAll(): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources ORDER BY position, id")
    suspend fun all(): List<SourceEntity>

    @Query("SELECT * FROM sources WHERE id = :id")
    suspend fun byId(id: Long): SourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(source: SourceEntity): Long

    @Update
    suspend fun update(source: SourceEntity)

    @Query("UPDATE sources SET lastError = :error WHERE id = :id")
    suspend fun setError(id: Long, error: String?)

    @Query("UPDATE sources SET lastSync = :time, lastError = NULL WHERE id = :id")
    suspend fun setSynced(id: Long, time: Long)

    @Query("UPDATE sources SET lastEpgSync = :time WHERE id = :id")
    suspend fun setEpgSynced(id: Long, time: Long)

    @Query("UPDATE sources SET epgUrl = :url WHERE id = :id AND epgUrl = ''")
    suspend fun setEpgUrlIfEmpty(id: Long, url: String)

    @Query("UPDATE sources SET expiresAt = :expires, maxConnections = :max, serverTimezone = :zone WHERE id = :id")
    suspend fun setAccountInfo(id: Long, expires: Long, max: Int, zone: String)

    @Query("UPDATE sources SET position = :position WHERE id = :id")
    suspend fun setPosition(id: Long, position: Int)

    @Query("DELETE FROM sources WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM sources")
    suspend fun clear()
}


@Dao
interface CatalogDao {
    // --- Kategorien ---
    @RawQuery(observedEntities = [CategoryEntity::class, SourceEntity::class, ProfileCategoryEntity::class])
    fun observeCategories(query: SupportSQLiteQuery): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories WHERE sourceId = :sourceId")
    suspend fun categoriesOf(sourceId: Long): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE hidden = 1 OR locked = 1 OR customName IS NOT NULL OR isCustom = 1 OR pinnedPosition = 1")
    suspend fun customizedCategories(): List<CategoryEntity>

    @Query("SELECT * FROM categories WHERE key = :key")
    suspend fun category(key: String): CategoryEntity?

    @Upsert
    suspend fun upsertCategories(items: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE sourceId = :sourceId AND kind = :kind")
    suspend fun deleteCategories(sourceId: Long, kind: ContentKind)

    @Query("DELETE FROM categories WHERE key = :key")
    suspend fun deleteCategory(key: String)

    // --- Sender ---
    @RawQuery(observedEntities = [ChannelEntity::class, CategoryEntity::class, SourceEntity::class, FavoriteEntity::class, GroupMemberEntity::class, ProfileCategoryEntity::class])
    fun pagedChannels(query: SupportSQLiteQuery): PagingSource<Int, ChannelEntity>

    @RawQuery
    suspend fun channels(query: SupportSQLiteQuery): List<ChannelEntity>

    @RawQuery(observedEntities = [ChannelEntity::class, CategoryEntity::class, SourceEntity::class, FavoriteEntity::class, HistoryEntity::class, ProfileCategoryEntity::class])
    fun observeChannels(query: SupportSQLiteQuery): Flow<List<ChannelEntity>>

    @RawQuery
    suspend fun strings(query: SupportSQLiteQuery): List<String>

    @Query("SELECT * FROM channels WHERE key = :key")
    suspend fun channel(key: String): ChannelEntity?

    @Query("SELECT * FROM channels WHERE sourceId = :sourceId AND (hidden = 1 OR locked = 1 OR customName IS NOT NULL OR pinnedPosition = 1)")
    suspend fun customizedChannels(sourceId: Long): List<ChannelEntity>

    @Query("SELECT * FROM channels WHERE hidden = 1 OR locked = 1 OR customName IS NOT NULL OR pinnedPosition = 1")
    suspend fun allCustomizedChannels(): List<ChannelEntity>

    @Query("SELECT DISTINCT epgId FROM channels WHERE sourceId = :sourceId AND epgId != ''")
    suspend fun epgIds(sourceId: Long): List<String>

    @Query("SELECT * FROM channels WHERE sourceId = :sourceId AND epgId = :epgId AND hidden = 0 LIMIT 1")
    suspend fun channelByEpg(sourceId: Long, epgId: String): ChannelEntity?

    @Query("SELECT COUNT(*) FROM channels WHERE sourceId = :sourceId")
    suspend fun channelCount(sourceId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChannels(items: List<ChannelEntity>)

    @Update
    suspend fun updateChannels(items: List<ChannelEntity>)

    @Query("DELETE FROM channels WHERE sourceId = :sourceId")
    suspend fun deleteChannels(sourceId: Long)

    // --- Filme und Serien ---
    @RawQuery(observedEntities = [VodEntity::class, CategoryEntity::class, SourceEntity::class, FavoriteEntity::class, ProfileCategoryEntity::class])
    fun pagedVod(query: SupportSQLiteQuery): PagingSource<Int, VodEntity>

    @RawQuery(observedEntities = [VodEntity::class, CategoryEntity::class, SourceEntity::class, FavoriteEntity::class, ProfileCategoryEntity::class])
    fun observeVodList(query: SupportSQLiteQuery): Flow<List<VodEntity>>

    @RawQuery
    suspend fun vodList(query: SupportSQLiteQuery): List<VodEntity>

    @Query("SELECT * FROM vod WHERE key = :key")
    fun observeVod(key: String): Flow<VodEntity?>

    @Query("SELECT * FROM vod WHERE key = :key")
    suspend fun vod(key: String): VodEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertVod(items: List<VodEntity>)

    @Query("DELETE FROM vod WHERE sourceId = :sourceId")
    suspend fun deleteVod(sourceId: Long)

    @Query("SELECT * FROM episodes WHERE seriesKey = :seriesKey ORDER BY season, number")
    fun observeEpisodes(seriesKey: String): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE seriesKey = :seriesKey ORDER BY season, number")
    suspend fun episodes(seriesKey: String): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE key = :key")
    suspend fun episode(key: String): EpisodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(items: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE sourceId = :sourceId")
    suspend fun deleteEpisodes(sourceId: Long)

    @Query("DELETE FROM episodes WHERE seriesKey = :seriesKey")
    suspend fun deleteEpisodesOf(seriesKey: String)

    // --- Eigene Gruppen ---
    @Upsert
    suspend fun upsertMembers(items: List<GroupMemberEntity>)

    @Query("DELETE FROM group_members WHERE groupKey = :groupKey AND channelKey = :channelKey")
    suspend fun removeMember(groupKey: String, channelKey: String)

    @Query("DELETE FROM group_members WHERE groupKey = :groupKey")
    suspend fun clearMembers(groupKey: String)

    @Query("SELECT * FROM group_members")
    suspend fun allMembers(): List<GroupMemberEntity>

    @Query("SELECT groupKey FROM group_members WHERE channelKey = :channelKey")
    suspend fun groupsOf(channelKey: String): List<String>
}

@Dao
interface EpgDao {
    @Insert
    suspend fun insert(items: List<EpgEntity>)

    @Query("DELETE FROM epg WHERE sourceId = :sourceId")
    suspend fun deleteSource(sourceId: Long)

    @Query("DELETE FROM epg WHERE sourceId = :sourceId AND channelId = :channelId")
    suspend fun deleteChannel(sourceId: Long, channelId: String)

    @Query("DELETE FROM epg WHERE `end` < :before")
    suspend fun deleteBefore(before: Long)

    @Query("SELECT * FROM epg WHERE sourceId = :sourceId AND channelId = :channelId AND `end` > :from AND start < :to ORDER BY start")
    suspend fun range(sourceId: Long, channelId: String, from: Long, to: Long): List<EpgEntity>

    @Query("SELECT * FROM epg WHERE sourceId = :sourceId AND channelId = :channelId AND `end` > :now ORDER BY start LIMIT 2")
    suspend fun nowNext(sourceId: Long, channelId: String, now: Long): List<EpgEntity>

    @Query("SELECT * FROM epg WHERE title LIKE '%' || :query || '%' AND `end` > :now ORDER BY start LIMIT :limit")
    suspend fun search(query: String, now: Long, limit: Int): List<EpgEntity>

    @Query("SELECT COUNT(*) FROM epg")
    fun observeCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM epg WHERE sourceId = :sourceId")
    suspend fun count(sourceId: Long): Int
}

@Dao
interface UserDao {
    // --- Profile ---
    @Query("SELECT * FROM profiles ORDER BY position, id")
    fun observeProfiles(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles ORDER BY position, id")
    suspend fun profiles(): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun profile(id: Long): ProfileEntity?

    @Upsert
    suspend fun upsertProfile(profile: ProfileEntity): Long

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun deleteProfile(id: Long)

    @Query("SELECT categoryKey FROM profile_categories WHERE profileId = :profileId")
    fun observeWhitelist(profileId: Long): Flow<List<String>>

    @Query("SELECT * FROM profile_categories")
    suspend fun allWhitelists(): List<ProfileCategoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addWhitelist(items: List<ProfileCategoryEntity>)

    @Query("DELETE FROM profile_categories WHERE profileId = :profileId AND categoryKey = :key")
    suspend fun removeWhitelist(profileId: Long, key: String)

    @Query("DELETE FROM profile_categories WHERE profileId = :profileId")
    suspend fun clearWhitelist(profileId: Long)

    // --- Favoriten ---
    @Query("SELECT itemKey FROM favorites WHERE profileId = :profileId")
    fun observeFavoriteKeys(profileId: Long): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM favorites WHERE profileId = :profileId AND itemKey = :key")
    suspend fun isFavorite(profileId: Long, key: String): Int

    @Query("SELECT * FROM favorites")
    suspend fun allFavorites(): List<FavoriteEntity>

    @Query("SELECT * FROM favorites WHERE profileId = :profileId AND kind = :kind ORDER BY position, addedAt")
    suspend fun favorites(profileId: Long, kind: ContentKind): List<FavoriteEntity>

    @Upsert
    suspend fun upsertFavorites(items: List<FavoriteEntity>)

    @Query("DELETE FROM favorites WHERE profileId = :profileId AND itemKey = :key")
    suspend fun removeFavorite(profileId: Long, key: String)

    @Query("DELETE FROM favorites WHERE profileId = :profileId")
    suspend fun clearFavorites(profileId: Long)

    // --- Verlauf ---
    @Query("SELECT * FROM history WHERE profileId = :profileId AND kind != 'LIVE' AND completed = 0 AND positionMs > 0 ORDER BY watchedAt DESC LIMIT 60")
    fun observeContinue(profileId: Long): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE profileId = :profileId AND itemKey = :key")
    suspend fun history(profileId: Long, key: String): HistoryEntity?

    @Query("SELECT * FROM history WHERE profileId = :profileId AND (itemKey = :key OR parentKey = :key)")
    fun observeHistoryFor(profileId: Long, key: String): Flow<List<HistoryEntity>>

    @Query("SELECT itemKey FROM history WHERE profileId = :profileId AND completed = 1")
    fun observeCompleted(profileId: Long): Flow<List<String>>

    @Query("SELECT * FROM history")
    suspend fun allHistory(): List<HistoryEntity>

    @Upsert
    suspend fun upsertHistory(items: List<HistoryEntity>)

    @Query("DELETE FROM history WHERE profileId = :profileId AND itemKey = :key")
    suspend fun removeHistory(profileId: Long, key: String)

    @Query("DELETE FROM history WHERE profileId = :profileId")
    suspend fun clearHistory(profileId: Long)

    // --- Intro-Marken ---
    @Query("SELECT * FROM skip_markers WHERE seriesKey = :key")
    suspend fun skipMarker(key: String): SkipMarkerEntity?

    @Query("SELECT * FROM skip_markers")
    suspend fun allSkipMarkers(): List<SkipMarkerEntity>

    @Upsert
    suspend fun upsertSkipMarkers(items: List<SkipMarkerEntity>)
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM reminders WHERE start > :now ORDER BY start")
    fun observeReminders(now: Long): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders ORDER BY start")
    suspend fun reminders(): List<ReminderEntity>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun reminder(id: Long): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE channelKey = :channelKey AND start = :start LIMIT 1")
    suspend fun reminderFor(channelKey: String, start: Long): ReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertReminder(item: ReminderEntity): Long

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteReminder(id: Long)

    @Query("DELETE FROM reminders WHERE `end` < :now")
    suspend fun deleteOldReminders(now: Long)

    @Query("SELECT * FROM recordings ORDER BY start DESC")
    fun observeRecordings(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE status = :status ORDER BY start")
    suspend fun recordings(status: RecordingStatus): List<RecordingEntity>

    @Query("SELECT * FROM recordings WHERE id = :id")
    suspend fun recording(id: Long): RecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRecording(item: RecordingEntity): Long

    @Update
    suspend fun updateRecording(item: RecordingEntity)

    @Query("UPDATE recordings SET bytes = :bytes WHERE id = :id")
    suspend fun setBytes(id: Long, bytes: Long)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteRecording(id: Long)
}
