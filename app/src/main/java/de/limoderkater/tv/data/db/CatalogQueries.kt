package de.limoderkater.tv.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import de.limoderkater.tv.core.searchKey
import de.limoderkater.tv.domain.ContentKind

/** Sichtbarkeit aus Sicht des aktiven Profils. */
data class Viewer(val profileId: Long, val isKids: Boolean)

/** Welche Sender bzw. Titel eine Liste zeigt. */
sealed interface CatalogFilter {
    data object All : CatalogFilter
    data object Favorites : CatalogFilter
    data object Recent : CatalogFilter
    /** Sender mit Replay. */
    data object Catchup : CatalogFilter
    data class Category(val key: String, val isCustom: Boolean = false) : CatalogFilter
}

enum class VodSort { STANDARD, NEUESTE, NAME, BEWERTUNG }

/**
 * Baut die Katalogabfragen an einer Stelle. So gelten ausgeblendete Kategorien,
 * deaktivierte Quellen und die Kinderprofil-Freigabe überall gleich.
 */
object CatalogQueries {

    private fun visibility(alias: String, viewer: Viewer, args: MutableList<Any>): String = buildString {
        append(" JOIN sources s ON s.id = $alias.sourceId AND s.enabled = 1")
        append(" JOIN categories c ON c.key = $alias.categoryKey AND c.hidden = 0")
        if (viewer.isKids) {
            append(" JOIN profile_categories pc ON pc.categoryKey = $alias.categoryKey AND pc.profileId = ?")
            args += viewer.profileId
        }
    }

    fun categories(kind: ContentKind, viewer: Viewer, includeHidden: Boolean = false): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = buildString {
            append("SELECT c.* FROM categories c LEFT JOIN sources s ON s.id = c.sourceId")
            if (viewer.isKids) {
                append(" JOIN profile_categories pc ON pc.categoryKey = c.key AND pc.profileId = ?")
                args += viewer.profileId
            }
            append(" WHERE c.kind = ? AND (c.isCustom = 1 OR s.enabled = 1)")
            args += kind.name
            if (!includeHidden) append(" AND c.hidden = 0")
            append(" ORDER BY c.isCustom DESC, s.position, c.sourceId, c.position, c.name")
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun channels(
        filter: CatalogFilter,
        viewer: Viewer,
        select: String = "ch.*",
        includeHidden: Boolean = false,
        limit: Int? = null,
    ): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = buildString {
            append("SELECT $select FROM channels ch")
            if (includeHidden) {
                append(" JOIN sources s ON s.id = ch.sourceId AND s.enabled = 1")
                append(" JOIN categories c ON c.key = ch.categoryKey")
            } else {
                append(visibility("ch", viewer, args))
            }
            var order = "s.position, ch.sourceId, c.position, ch.position"
            val where = mutableListOf<String>()
            if (!includeHidden) where += "ch.hidden = 0"
            when (filter) {
                CatalogFilter.All -> Unit
                CatalogFilter.Catchup -> where += "ch.catchupType != 'NONE'"
                CatalogFilter.Favorites -> {
                    append(" JOIN favorites f ON f.itemKey = ch.key AND f.profileId = ?")
                    args += viewer.profileId
                    order = "f.position, f.addedAt"
                }
                CatalogFilter.Recent -> {
                    append(" JOIN history h ON h.itemKey = ch.key AND h.profileId = ?")
                    args += viewer.profileId
                    order = "h.watchedAt DESC"
                }
                is CatalogFilter.Category -> if (filter.isCustom) {
                    append(" JOIN group_members gm ON gm.channelKey = ch.key AND gm.groupKey = ?")
                    args += filter.key
                    order = "gm.position"
                } else {
                    where += "ch.categoryKey = ?"
                    args += filter.key
                    order = "ch.position"
                }
            }
            if (where.isNotEmpty()) append(where.joinToString(" AND ", prefix = " WHERE "))
            append(" ORDER BY $order")
            if (limit != null) append(" LIMIT $limit")
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun channelByNumber(number: Int, viewer: Viewer): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = "SELECT ch.* FROM channels ch" + visibility("ch", viewer, args) +
            " WHERE ch.hidden = 0 AND ch.number = ? ORDER BY s.position LIMIT 1"
        args += number
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun visibleChannel(key: String, viewer: Viewer): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = "SELECT ch.* FROM channels ch" + visibility("ch", viewer, args) +
            " WHERE ch.hidden = 0 AND ch.key = ? LIMIT 1"
        args += key
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun searchChannels(text: String, viewer: Viewer, limit: Int): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = "SELECT ch.* FROM channels ch" + visibility("ch", viewer, args) +
            " WHERE ch.hidden = 0 AND ch.searchName LIKE ? ESCAPE '\\' ORDER BY ch.searchName LIKE ? ESCAPE '\\' DESC, ch.name LIMIT $limit"
        args += "%${escape(text)}%"
        args += "${escape(text)}%"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun vod(kind: ContentKind, filter: CatalogFilter, viewer: Viewer, sort: VodSort = VodSort.STANDARD, limit: Int? = null): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = buildString {
            append("SELECT v.* FROM vod v")
            append(visibility("v", viewer, args))
            var order = when (sort) {
                VodSort.STANDARD -> "s.position, v.sourceId, c.position, v.position"
                VodSort.NEUESTE -> "v.added DESC, v.position"
                VodSort.NAME -> "v.searchName"
                VodSort.BEWERTUNG -> "v.rating DESC, v.searchName"
            }
            var where = " WHERE v.kind = ?"
            if (filter == CatalogFilter.Favorites) {
                append(" JOIN favorites f ON f.itemKey = v.key AND f.profileId = ?")
                args += viewer.profileId
                order = "f.position, f.addedAt"
            }
            args += kind.name
            if (filter is CatalogFilter.Category) {
                where += " AND v.categoryKey = ?"
                args += filter.key
            }
            append(where)
            append(" ORDER BY $order")
            if (limit != null) append(" LIMIT $limit")
        }
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    fun searchVod(kind: ContentKind, text: String, viewer: Viewer, limit: Int): SupportSQLiteQuery {
        val args = mutableListOf<Any>()
        val sql = "SELECT v.* FROM vod v" + visibility("v", viewer, args) +
            " WHERE v.kind = ? AND v.searchName LIKE ? ESCAPE '\\' ORDER BY v.searchName LIKE ? ESCAPE '\\' DESC, v.title LIMIT $limit"
        args += kind.name
        args += "%${escape(text)}%"
        args += "${escape(text)}%"
        return SimpleSQLiteQuery(sql, args.toTypedArray())
    }

    private fun escape(text: String) =
        text.searchKey().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}
