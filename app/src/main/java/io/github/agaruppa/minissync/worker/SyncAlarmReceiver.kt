package io.github.agaruppa.minissync.worker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.agaruppa.minissync.App
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

object SyncScheduler {
    const val ACTION_SCHEDULED_SYNC = "io.github.agaruppa.minissync.ACTION_SCHEDULED_SYNC"
    private const val REQ_CODE = 8798

    fun schedule(context: Context, intervalMinutes: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntent(context)
        am.cancel(pi)
        if (intervalMinutes <= 0) return
        val intervalMs = intervalMinutes.coerceAtLeast(15) * 60_000L
        val triggerAt = System.currentTimeMillis() + intervalMs
        am.setInexactRepeating(AlarmManager.RTC_WAKEUP, triggerAt, intervalMs, pi)
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, SyncAlarmReceiver::class.java).apply {
            action = ACTION_SCHEDULED_SYNC
        }
        return PendingIntent.getBroadcast(
            context,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class SyncAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? App ?: return
        val action = intent?.action ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val cfg = app.settings.config.first()
                when (action) {
                    Intent.ACTION_BOOT_COMPLETED -> {
                        if (cfg.autoSyncIntervalMin > 0) {
                            SyncScheduler.schedule(app, cfg.autoSyncIntervalMin)
                        }
                    }
                    SyncScheduler.ACTION_SCHEDULED_SYNC -> {
                        if (cfg.autoSyncIntervalMin > 0) {
                            app.rcloneEngine.runAllEnabled()
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
