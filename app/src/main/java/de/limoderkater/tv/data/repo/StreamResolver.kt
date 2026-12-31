package de.limoderkater.tv.data.repo

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.EpisodeEntity
import de.limoderkater.tv.data.db.SourceEntity
import de.limoderkater.tv.data.db.VodEntity
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.StreamRequest
import de.limoderkater.tv.domain.UserException
import javax.inject.Inject
import javax.inject.Singleton

/** Ermittelt kurz vor der Wiedergabe die tatsächliche Stream-Adresse. */
@Singleton
class StreamResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sources: SourceRepository,
    private val catalog: CatalogRepository,
) {
    private suspend fun source(id: Long): SourceEntity =
        sources.byId(id) ?: throw UserException(context.getString(R.string.fehler_quelle_fehlt))

    suspend fun live(channel: ChannelEntity): Result<StreamRequest> = sources.guarded {
        source(channel.sourceId).let { sources.client(it.type).live(it, channel) }
    }

    suspend fun catchup(channel: ChannelEntity, program: Program): Result<StreamRequest> = sources.guarded {
        source(channel.sourceId).let { sources.client(it.type).catchup(it, channel, program) }
            ?: throw UserException(context.getString(R.string.fehler_kein_replay))
    }

    suspend fun movie(movie: VodEntity): Result<StreamRequest> = sources.guarded {
        source(movie.sourceId).let { sources.client(it.type).movie(it, movie) }
    }

    suspend fun episode(episode: EpisodeEntity): Result<StreamRequest> = sources.guarded {
        source(episode.sourceId).let { sources.client(it.type).episode(it, catalog.vodItem(episode.seriesKey), episode) }
    }
}
