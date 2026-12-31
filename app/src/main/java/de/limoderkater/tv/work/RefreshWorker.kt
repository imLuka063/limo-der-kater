package de.limoderkater.tv.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import de.limoderkater.tv.data.backup.BackupManager
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.repo.EpgRepository
import de.limoderkater.tv.data.repo.SourceRepository
import java.util.concurrent.TimeUnit

/** Prüft stündlich, ob Playlists, EPG oder das automatische Backup fällig sind. */
@HiltWorker
class RefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sources: SourceRepository,
    private val epg: EpgRepository,
    private val backup: BackupManager,
    private val db: LimoDatabase,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        sources.syncDue()
        epg.syncDue()
        db.epg().deleteBefore(System.currentTimeMillis() - 8 * 86_400_000L)
        backup.autoBackup()
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("auffrischen", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
