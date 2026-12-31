package de.limoderkater.tv.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        SourceEntity::class, CategoryEntity::class, ChannelEntity::class, VodEntity::class,
        EpisodeEntity::class, EpgEntity::class, ProfileEntity::class, ProfileCategoryEntity::class,
        FavoriteEntity::class, HistoryEntity::class, GroupMemberEntity::class,
        SkipMarkerEntity::class, ReminderEntity::class, RecordingEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class LimoDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao
    abstract fun catalog(): CatalogDao
    abstract fun epg(): EpgDao
    abstract fun user(): UserDao
    abstract fun schedule(): ScheduleDao
}
