package de.limoderkater.tv.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dagger.hilt.android.AndroidEntryPoint
import de.limoderkater.tv.MainActivity
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.RecordingEntity
import de.limoderkater.tv.data.recording.RecordingStorage
import de.limoderkater.tv.data.recording.StreamRecorder
import de.limoderkater.tv.data.repo.StreamResolver
import de.limoderkater.tv.data.repo.fehlertext
import de.limoderkater.tv.domain.RecordingStatus
import de.limoderkater.tv.domain.UserException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/** Vordergrunddienst für Aufnahmen; läuft weiter, wenn die App geschlossen wird. */
@AndroidEntryPoint
class RecordingService : Service() {
    @Inject lateinit var db: LimoDatabase
    @Inject lateinit var storage: RecordingStorage
    @Inject lateinit var recorder: StreamRecorder
    @Inject lateinit var resolver: StreamResolver

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = HashMap<Long, Job>()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(ID, 0) ?: 0
        when (intent?.action) {
            START -> {
                foreground()
                if (id != 0L && jobs[id]?.isActive != true) {
                    running += id
                    jobs[id] = scope.launch { run(id) }.also { job ->
                        job.invokeOnCompletion { scope.launch { finished(id) } }
                    }
                }
            }
            STOP -> { jobs[id]?.cancel(); stopIfIdle() }
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    private suspend fun run(firstId: Long) {
        val dao = db.schedule()
        var item: RecordingEntity? = dao.recording(firstId) ?: return
        var part = 1
        while (item != null) {
            val current = item.copy(status = RecordingStatus.LAEUFT, error = null)
            item = null
            var state = current
            try {
                val channel = db.catalog().channel(current.channelKey) ?: throw UserException(getString(R.string.fehler_sender_fehlt))
                val (path, stream) = storage.create(current.title, System.currentTimeMillis())
                state = current.copy(path = path)
                dao.updateRecording(state)
                val end = stream.use {
                    recorder.record(
                        resolve = { resolver.live(channel).getOrElse { e -> throw java.io.IOException(e.message, e) } }, output = it, until = { current.end },
                        maxBytes = storage.maxFileSize(), onBytes = { bytes -> state = state.copy(bytes = bytes); dao.setBytes(current.id, bytes) },
                    )
                }
                dao.updateRecording(state.copy(status = RecordingStatus.FERTIG))
                if (end == StreamRecorder.Ende.GROESSE) {
                    part++
                    val base = current.title.substringBefore(TEIL)
                    val next = current.copy(id = 0, title = "$base$TEIL$part", start = System.currentTimeMillis(), path = "", bytes = 0)
                    item = next.copy(id = dao.insertRecording(next)).also { running += it.id }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    dao.updateRecording(state.copy(status = if (state.bytes > 0) RecordingStatus.FERTIG else RecordingStatus.ABGEBROCHEN, end = System.currentTimeMillis()))
                }
                throw e
            } catch (e: Exception) {
                LogBuch.fehler("Aufnahme", "Aufnahme fehlgeschlagen", e)
                dao.updateRecording(state.copy(status = RecordingStatus.FEHLER, error = fehlertext(e)))
            } finally {
                running -= current.id
            }
        }
    }

    private fun finished(id: Long) { jobs.remove(id); running -= id; stopIfIdle() }

    private fun stopIfIdle() {
        if (jobs.values.none { it.isActive }) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun foreground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.kanal_aufnahmen), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_kater_mono).setContentTitle(getString(R.string.aufnahme_laeuft))
            .setContentIntent(open).setOngoing(true).build()
        ServiceCompat.startForeground(this, 1, notification, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "limo:aufnahme").apply { acquire(24 * 3_600_000L) }
            @Suppress("DEPRECATION")
            wifiLock = getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "limo:aufnahme")?.apply { acquire() }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    companion object {
        const val START = "de.limoderkater.tv.AUFNAHME_START"
        const val STOP = "de.limoderkater.tv.AUFNAHME_STOP"
        private const val ID = "id"
        private const val CHANNEL = "aufnahmen"
        private const val TEIL = " – Teil "

        /** Aufnahmen, die gerade in diesem Prozess laufen. */
        val running: MutableSet<Long> = ConcurrentHashMap.newKeySet()

        fun intent(context: Context, action: String, id: Long): Intent =
            Intent(context, RecordingService::class.java).setAction(action).putExtra(ID, id)
    }
}
