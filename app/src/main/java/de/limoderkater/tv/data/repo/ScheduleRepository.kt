package de.limoderkater.tv.data.repo

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import de.limoderkater.tv.R
import de.limoderkater.tv.data.db.ChannelEntity
import de.limoderkater.tv.data.db.LimoDatabase
import de.limoderkater.tv.data.db.RecordingEntity
import de.limoderkater.tv.data.db.ReminderEntity
import de.limoderkater.tv.data.recording.RecordingStorage
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.domain.Program
import de.limoderkater.tv.domain.RecordingStatus
import de.limoderkater.tv.work.AlarmReceiver
import de.limoderkater.tv.work.RecordingService
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/** Sendungserinnerungen und geplante Aufnahmen inklusive Wecker. */
@Singleton
class ScheduleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    db: LimoDatabase,
    private val settings: SettingsStore,
    private val storage: RecordingStorage,
) {
    private val dao = db.schedule()
    private val alarms = context.getSystemService(AlarmManager::class.java)

    val recordings: Flow<List<RecordingEntity>> = dao.observeRecordings()
    fun reminders(): Flow<List<ReminderEntity>> = dao.observeReminders(System.currentTimeMillis())
    suspend fun reminder(id: Long) = dao.reminder(id)
    suspend fun recording(id: Long) = dao.recording(id)

    /** Legt die Erinnerung an oder entfernt sie; liefert true, wenn sie jetzt aktiv ist. */
    suspend fun toggleReminder(channel: ChannelEntity, program: Program): Boolean {
        dao.reminderFor(channel.key, program.start)?.let {
            alarms.cancel(pending(AlarmReceiver.REMINDER, it.id))
            dao.deleteReminder(it.id)
            return false
        }
        val item = ReminderEntity(0, channel.key, channel.displayName, program.title, program.start, program.end)
        arm(item.copy(id = dao.insertReminder(item)))
        return true
    }

    suspend fun deleteReminder(id: Long) { alarms.cancel(pending(AlarmReceiver.REMINDER, id)); dao.deleteReminder(id) }

    suspend fun planRecording(channel: ChannelEntity, program: Program): RecordingEntity {
        val s = settings.current()
        val item = RecordingEntity(
            channelKey = channel.key, channelName = channel.displayName, title = program.title,
            start = program.start - s.recordingLeadMinutes * 60_000L, end = program.end + s.recordingTrailMinutes * 60_000L,
            status = RecordingStatus.GEPLANT,
        )
        return item.copy(id = dao.insertRecording(item)).also { arm(it) }
    }

    /** Sofortaufnahme bis zum Sendungsende, ohne EPG zwei Stunden lang. */
    suspend fun recordNow(channel: ChannelEntity, program: Program?): RecordingEntity {
        val now = System.currentTimeMillis()
        val end = program?.let { it.end + settings.current().recordingTrailMinutes * 60_000L } ?: (now + 2 * 3_600_000L)
        val item = RecordingEntity(
            channelKey = channel.key, channelName = channel.displayName,
            title = program?.title ?: context.getString(R.string.aufnahme_von, channel.displayName), start = now, end = end, status = RecordingStatus.GEPLANT,
        )
        return item.copy(id = dao.insertRecording(item)).also { start(it.id) }
    }

    fun start(id: Long) = ContextCompat.startForegroundService(context, RecordingService.intent(context, RecordingService.START, id))
    fun stop(id: Long) { context.startService(RecordingService.intent(context, RecordingService.STOP, id)) }

    suspend fun activeRecording(channelKey: String): RecordingEntity? =
        dao.recordings(RecordingStatus.LAEUFT).firstOrNull { it.channelKey == channelKey }

    suspend fun deleteRecording(item: RecordingEntity): Boolean {
        alarms.cancel(pending(AlarmReceiver.RECORDING, item.id))
        if (item.status == RecordingStatus.LAEUFT) return false
        if (item.path.isNotEmpty() && !storage.delete(item.path)) return false
        dao.deleteRecording(item.id)
        return true
    }

    /** Nach Neustart oder App-Start: Wecker neu stellen und Verwaistes aufräumen. */
    suspend fun restore(runningIds: Set<Long>) {
        val now = System.currentTimeMillis()
        dao.deleteOldReminders(now)
        dao.reminders().filter { it.start > now }.forEach(::arm)
        dao.recordings(RecordingStatus.LAEUFT).filter { it.id !in runningIds }.forEach {
            // Gerät war aus: Bis dahin Aufgezeichnetes bleibt abspielbar, der Rest läuft als neue Aufnahme weiter.
            dao.updateRecording(it.copy(status = if (it.bytes > 0) RecordingStatus.FERTIG else RecordingStatus.FEHLER, error = context.getString(R.string.fehler_aufnahme_unterbrochen)))
            if (it.end - now > 60_000) {
                val rest = it.copy(id = 0, start = now, status = RecordingStatus.GEPLANT, path = "", bytes = 0, error = null)
                arm(rest.copy(id = dao.insertRecording(rest)))
            }
        }
        dao.recordings(RecordingStatus.GEPLANT).forEach {
            if (it.end <= now) dao.updateRecording(it.copy(status = RecordingStatus.FEHLER, error = context.getString(R.string.fehler_aufnahme_verpasst))) else arm(it)
        }
    }

    private fun arm(item: ReminderEntity) {
        val lead = settings.state.value.reminderLeadMinutes * 60_000L
        exact((item.start - lead).coerceAtLeast(System.currentTimeMillis() + 500), pending(AlarmReceiver.REMINDER, item.id))
    }

    private fun arm(item: RecordingEntity) =
        exact(item.start.coerceAtLeast(System.currentTimeMillis() + 500), pending(AlarmReceiver.RECORDING, item.id))

    private fun exact(time: Long, intent: PendingIntent) {
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent)
    }

    private fun pending(action: String, id: Long): PendingIntent = PendingIntent.getBroadcast(
        context, id.toInt(), Intent(context, AlarmReceiver::class.java).setAction(action).putExtra(AlarmReceiver.ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
