package de.limoderkater.tv.data.repo

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.core.Krypto
import de.limoderkater.tv.data.db.CategoryEntity
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.FavoriteEntity
import de.limoderkater.tv.data.db.HistoryEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.ProfileCategoryEntity
import de.limoderkater.tv.data.db.ProfileEntity
import de.limoderkater.tv.data.db.SkipMarkerEntity
import de.limoderkater.tv.data.db.Viewer
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.ContentKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Profile, Favoriten, Verlauf und Jugendschutz. */
@Singleton
class ProfileRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    db: LimoDatabase,
    private val settings: SettingsStore,
) {
    private val dao = db.user()
    private val catalog = db.catalog()

    val profiles: Flow<List<ProfileEntity>> = dao.observeProfiles()

    val active: Flow<ProfileEntity> = combine(dao.observeProfiles(), settings.flow.map { it.activeProfileId }.distinctUntilChanged()) { list, id ->
        list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }.filterNotNull().distinctUntilChanged()

    val viewer: Flow<Viewer> = active.map { Viewer(it.id, it.isKids) }.distinctUntilChanged()
    suspend fun viewer(): Viewer = viewer.first()

    /** Beim ersten Start gibt es noch kein Profil. */
    suspend fun ensureDefault() {
        if (dao.profiles().isEmpty()) {
            val id = dao.upsertProfile(ProfileEntity(name = context.getString(R.string.profil_standard)))
            settings.update { it.copy(activeProfileId = id) }
        }
    }

    suspend fun save(profile: ProfileEntity) {
        dao.upsertProfile(if (profile.id == 0L) profile.copy(position = dao.profiles().size) else profile)
    }

    suspend fun delete(id: Long): Boolean {
        val remaining = dao.profiles().filter { it.id != id }
        // Mindestens ein Erwachsenenprofil muss bleiben, sonst ließe sich nichts mehr freigeben.
        val fallback = remaining.firstOrNull { !it.isKids } ?: return false
        dao.deleteProfile(id)
        dao.clearFavorites(id); dao.clearHistory(id); dao.clearWhitelist(id)
        settings.update { if (it.activeProfileId == id) it.copy(activeProfileId = fallback.id) else it }
        return true
    }

    suspend fun activate(id: Long) { settings.update { it.copy(activeProfileId = id) }; lock() }

    fun whitelist(profileId: Long): Flow<Set<String>> = dao.observeWhitelist(profileId).map { it.toSet() }
    suspend fun setWhitelisted(profileId: Long, keys: List<String>, allowed: Boolean) {
        if (allowed) dao.addWhitelist(keys.map { ProfileCategoryEntity(profileId, it) }) else keys.forEach { dao.removeWhitelist(profileId, it) }
    }

    // --- Favoriten ---
    val favoriteKeys: Flow<Set<String>> = viewer.flatMapLatest { v -> dao.observeFavoriteKeys(v.profileId).map { it.toSet() } }

    /** Schaltet um und liefert den neuen Zustand. */
    suspend fun toggleFavorite(key: String, kind: ContentKind): Boolean {
        val id = viewer().profileId
        if (dao.isFavorite(id, key) > 0) { dao.removeFavorite(id, key); return false }
        val position = (dao.favorites(id, kind).maxOfOrNull { it.position } ?: 0) + 1
        dao.upsertFavorites(listOf(FavoriteEntity(id, key, kind, position, System.currentTimeMillis())))
        return true
    }

    suspend fun moveFavorite(key: String, kind: ContentKind, delta: Int) {
        val list = dao.favorites(viewer().profileId, kind).toMutableList()
        val from = list.indexOfFirst { it.itemKey == key }
        val to = (from + delta).coerceIn(0, list.lastIndex.coerceAtLeast(0))
        if (from < 0 || from == to) return
        list.add(to, list.removeAt(from))
        dao.upsertFavorites(list.mapIndexed { index, item -> item.copy(position = index + 1) })
    }

    // --- Verlauf ---
    val continueWatching: Flow<List<HistoryEntity>> = viewer.flatMapLatest { v -> dao.observeContinue(v.profileId) }
        // Pro Serie nur die zuletzt gesehene Episode.
        .map { list -> list.distinctBy { it.parentKey.ifEmpty { it.itemKey } }.take(20) }

    fun historyFor(key: String): Flow<List<HistoryEntity>> = viewer.flatMapLatest { dao.observeHistoryFor(it.profileId, key) }
    val completedKeys: Flow<Set<String>> = viewer.flatMapLatest { v -> dao.observeCompleted(v.profileId).map { it.toSet() } }
    suspend fun history(key: String): HistoryEntity? = dao.history(viewer().profileId, key)
    suspend fun saveHistory(entry: HistoryEntity) =
        dao.upsertHistory(listOf(entry.copy(profileId = viewer().profileId, watchedAt = System.currentTimeMillis())))
    suspend fun removeHistory(key: String) = dao.removeHistory(viewer().profileId, key)
    suspend fun clearHistory() = dao.clearHistory(viewer().profileId)

    suspend fun skipMarker(seriesKey: String) = dao.skipMarker(seriesKey)
    suspend fun saveSkipMarker(marker: SkipMarkerEntity) = dao.upsertSkipMarkers(listOf(marker))

    // --- Jugendschutz ---
    private val _unlocked = MutableStateFlow(false)
    /** Nach korrekter PIN offen, bis die App in den Hintergrund geht oder das Profil wechselt. */
    val unlocked: Flow<Boolean> = _unlocked
    val isUnlocked: Boolean get() = _unlocked.value
    fun lock() { _unlocked.value = false }

    suspend fun checkPin(pin: String): Boolean = withContext(Dispatchers.Default) {
        val s = settings.current()
        val ok = s.hasPin && Krypto.gleich(Krypto.pinHash(pin, s.pinSalt), s.pinHash)
        if (ok) _unlocked.value = true
        ok
    }

    suspend fun setPin(pin: String?) = withContext(Dispatchers.Default) {
        val salt = Krypto.b64(Krypto.zufall(16))
        settings.update {
            if (pin == null) it.copy(pinHash = "", pinSalt = "", lockSettings = false)
            else it.copy(pinHash = Krypto.pinHash(pin, salt), pinSalt = salt)
        }
        _unlocked.value = pin != null
    }

    suspend fun needsPin(channel: ChannelEntity): Boolean =
        needsPin(channel.locked, catalog.category(channel.categoryKey))

    suspend fun needsPin(categoryKey: String): Boolean = needsPin(false, catalog.category(categoryKey))

    private suspend fun needsPin(itemLocked: Boolean, category: CategoryEntity?): Boolean =
        !isUnlocked && (itemLocked || category?.locked == true) && settings.current().hasPin
}
