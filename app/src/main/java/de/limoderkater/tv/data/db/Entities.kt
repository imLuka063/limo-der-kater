package de.limoderkater.tv.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import de.limoderkater.tv.domain.ContentKind
import de.limoderkater.tv.domain.RecordingStatus
import de.limoderkater.tv.domain.SourceType
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "sources")
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: SourceType,
    /** Server-, Portal- oder Playlist-Adresse; bei lokalen Dateien der Dateipfad. */
    val url: String,
    val username: String = "",
    val password: String = "",
    val mac: String = "",
    val epgUrl: String = "",
    val epgOffsetMinutes: Int = 0,
    val userAgent: String = "",
    val enabled: Boolean = true,
    val position: Int = 0,
    /** 0 = nur manuell aktualisieren. */
    val refreshHours: Int = 24,
    val lastSync: Long = 0,
    val lastEpgSync: Long = 0,
    val lastError: String? = null,
    val expiresAt: Long = 0,
    val maxConnections: Int = 0,
    val serverTimezone: String = "",
)

/**
 * Kategorien aller Quellen. Eigene Gruppen liegen mit sourceId = 0 in derselben Tabelle.
 * Der Schlüssel ist über Aktualisierungen hinweg stabil, damit Umbenennungen erhalten bleiben.
 */
@Entity(tableName = "categories", indices = [Index("kind", "position"), Index("sourceId")])
data class CategoryEntity(
    @PrimaryKey val key: String,
    val sourceId: Long,
    val kind: ContentKind,
    val remoteId: String,
    val name: String,
    val customName: String? = null,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val position: Int = 0,
    val isCustom: Boolean = false,
    /** Vom Nutzer verschoben: Position beim Aktualisieren behalten. */
    val pinnedPosition: Boolean = false,
) {
    val displayName: String get() = customName?.takeIf { it.isNotBlank() } ?: name
}

@Entity(
    tableName = "channels",
    indices = [Index("categoryKey", "position"), Index("sourceId"), Index("searchName"), Index("number")],
)
data class ChannelEntity(
    @PrimaryKey val key: String,
    val sourceId: Long,
    val remoteId: String,
    val categoryKey: String,
    val name: String,
    val searchName: String,
    val logo: String = "",
    val number: Int = 0,
    val streamUrl: String = "",
    val epgId: String = "",
    val catchupType: String = "NONE",
    val catchupDays: Int = 0,
    val catchupSource: String = "",
    val userAgent: String = "",
    val referrer: String = "",
    val position: Int = 0,
    val customName: String? = null,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val pinnedPosition: Boolean = false,
) {
    val displayName: String get() = customName?.takeIf { it.isNotBlank() } ?: name
    val hasCatchup: Boolean get() = catchupType != "NONE"
}

@Entity(tableName = "vod", indices = [Index("categoryKey", "position"), Index("sourceId"), Index("searchName"), Index("kind", "added")])
data class VodEntity(
    @PrimaryKey val key: String,
    val sourceId: Long,
    val kind: ContentKind,
    val remoteId: String,
    val categoryKey: String,
    val title: String,
    val searchName: String,
    val poster: String = "",
    val backdrop: String = "",
    val plot: String = "",
    val cast: String = "",
    val director: String = "",
    val genre: String = "",
    val year: String = "",
    val rating: Float = 0f,
    val durationSecs: Int = 0,
    val trailer: String = "",
    val container: String = "",
    val streamUrl: String = "",
    val added: Long = 0,
    val position: Int = 0,
    val detailsLoaded: Boolean = false,
)

@Entity(tableName = "episodes", indices = [Index("seriesKey", "season", "number")])
data class EpisodeEntity(
    @PrimaryKey val key: String,
    val seriesKey: String,
    val sourceId: Long,
    val remoteId: String,
    val season: Int,
    val number: Int,
    val title: String,
    val plot: String = "",
    val image: String = "",
    val durationSecs: Int = 0,
    val container: String = "",
    val streamUrl: String = "",
)

/** Rohdaten aus XMLTV bzw. Portal; der Zeitversatz der Quelle wird erst beim Lesen angewendet. */
@Entity(tableName = "epg", indices = [Index("sourceId", "channelId", "start"), Index("end")])
data class EpgEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceId: Long,
    val channelId: String,
    val start: Long,
    val end: Long,
    val title: String,
    val description: String = "",
    val category: String = "",
)

@Serializable
@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Int = 0,
    val isKids: Boolean = false,
    val position: Int = 0,
)

@Serializable
@Entity(tableName = "profile_categories", primaryKeys = ["profileId", "categoryKey"])
data class ProfileCategoryEntity(val profileId: Long, val categoryKey: String)

@Serializable
@Entity(tableName = "favorites", primaryKeys = ["profileId", "itemKey"], indices = [Index("itemKey")])
data class FavoriteEntity(
    val profileId: Long,
    val itemKey: String,
    val kind: ContentKind,
    val position: Int = 0,
    val addedAt: Long = 0,
)

@Serializable
@Entity(tableName = "history", primaryKeys = ["profileId", "itemKey"], indices = [Index("profileId", "watchedAt")])
data class HistoryEntity(
    val profileId: Long,
    val itemKey: String,
    val kind: ContentKind,
    /** Bei Episoden der Schlüssel der Serie, sonst leer. */
    val parentKey: String = "",
    val title: String,
    val subtitle: String = "",
    val image: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val watchedAt: Long = 0,
    val completed: Boolean = false,
)

@Serializable
@Entity(tableName = "group_members", primaryKeys = ["groupKey", "channelKey"], indices = [Index("channelKey")])
data class GroupMemberEntity(val groupKey: String, val channelKey: String, val position: Int = 0)

@Serializable
@Entity(tableName = "skip_markers")
data class SkipMarkerEntity(@PrimaryKey val seriesKey: String, val introStartMs: Long, val introEndMs: Long)

@Serializable
@Entity(tableName = "reminders", indices = [Index("start")])
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelKey: String,
    val channelName: String,
    val title: String,
    val start: Long,
    val end: Long,
)

@Entity(tableName = "recordings", indices = [Index("status", "start")])
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val channelKey: String,
    val channelName: String,
    val title: String,
    val start: Long,
    val end: Long,
    val status: RecordingStatus,
    /** Dateipfad oder smb://-Adresse der Aufnahme. */
    val path: String = "",
    val bytes: Long = 0,
    val error: String? = null,
)
