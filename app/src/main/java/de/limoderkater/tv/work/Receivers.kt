package de.limoderkater.tv.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dagger.hilt.android.AndroidEntryPoint
import de.limoderkater.tv.MainActivity
import de.limoderkater.tv.R
import de.limoderkater.tv.core.LogBuch
import de.limoderkater.tv.data.db.ReminderEntity
import de.limoderkater.tv.data.repo.ScheduleRepository
import de.limoderkater.tv.data.settings.SettingsStore
import de.limoderkater.tv.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Fällige Erinnerung für die Anzeige in der geöffneten App. */
object ReminderBus { val current = MutableStateFlow<ReminderEntity?>(null) }

private fun BroadcastReceiver.async(scope: CoroutineScope, block: suspend () -> Unit) {
    val result = goAsync()
    scope.launch { try { block() } catch (e: Exception) { LogBuch.fehler("Empfänger", "Fehler im Hintergrund", e) } finally { result.finish() } }
}

@AndroidEntryPoint
class AlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var schedule: ScheduleRepository
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(ID, 0)
        when (intent.action) {
            RECORDING -> schedule.start(id)
            REMINDER -> async(scope) {
                val item = schedule.reminder(id) ?: return@async
                schedule.deleteReminder(id)
                ReminderBus.current.value = item
                if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) notify(context, item)
            }
        }
    }

    private fun notify(context: Context, item: ReminderEntity) {
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Android TV zeigt normale Benachrichtigungen kaum an; mit Overlay-Freigabe öffnen wir die App direkt.
        if (Settings.canDrawOverlays(context)) { context.startActivity(open); return }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.kanal_erinnerungen), NotificationManager.IMPORTANCE_HIGH))
        manager.notify(
            1000 + item.id.toInt(),
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_kater_mono).setContentTitle(item.title)
                .setContentText(context.getString(R.string.erinnerung_text, item.channelName)).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE)).build(),
        )
    }

    companion object {
        const val REMINDER = "de.limoderkater.tv.ERINNERUNG"
        const val RECORDING = "de.limoderkater.tv.AUFNAHME"
        const val ID = "id"
        private const val CHANNEL = "erinnerungen"
    }
}

@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var schedule: ScheduleRepository
    @Inject lateinit var settings: SettingsStore
    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        async(scope) {
            schedule.restore(RecordingService.running)
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED && settings.current().autostart) {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(Intent.ACTION_BOOT_COMPLETED, "android.intent.action.QUICKBOOT_POWERON", Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
