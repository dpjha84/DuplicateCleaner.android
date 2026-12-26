package com.dpjha.cloneout.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dpjha.cloneout.MainActivity
import com.dpjha.cloneout.R
import com.dpjha.cloneout.data.Prefs
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.widget.StorageWidget
import java.util.concurrent.TimeUnit

/**
 * Twice a day, reads free space (one system call, no file access) and, when the phone is almost full,
 * posts one notification. At most once every 3 days, so it helps without nagging. Also keeps the
 * home-screen widget's number fresh.
 */
object StorageWatch {
    const val OPEN_HOME = "home"

    private const val WORK = "storage_watch"
    private const val CHANNEL = "storage_alerts"
    private const val NOTIFICATION_ID = 7002
    private val GAP_MS = TimeUnit.DAYS.toMillis(3)

    /** Schedules (or cancels) the check. Safe to call on every app start. */
    fun sync(context: Context, enabled: Boolean) {
        try {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK)
                return
            }
            val request = PeriodicWorkRequestBuilder<StorageWatchWorker>(12, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: Exception) {
            // WorkManager unavailable: the app works without the alert.
        }
    }

    /** True when the alert should be shown now (low, switched on, not shown in the last 3 days). */
    fun shouldAlert(info: StorageInfo?, enabled: Boolean, lastAlertAt: Long, now: Long): Boolean =
        enabled && info != null && info.isLow && now - lastAlertAt >= GAP_MS

    fun notify(context: Context, info: StorageInfo) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Low storage", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Tells you when your device is almost out of space."
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(WeeklyCheck.EXTRA_OPEN, OPEN_HOME)
        val pending = PendingIntent.getActivity(
            context, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = "Only ${formatSize(info.free)} left. Clear WhatsApp junk, duplicates and old screenshots to make room."
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Device storage almost full")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
            // Notification permission was revoked meanwhile.
        }
    }
}

class StorageWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        try {
            StorageWidget.updateAll(ctx)
            val prefs = Prefs(ctx)
            val info = StorageInfo.read()
            val now = System.currentTimeMillis()
            if (StorageWatch.shouldAlert(info, prefs.lowStorageAlert, prefs.lowAlertAt, now) &&
                NotificationManagerCompat.from(ctx).areNotificationsEnabled()
            ) {
                prefs.lowAlertAt = now
                StorageWatch.notify(ctx, info!!)
            }
        } catch (e: Exception) {
            // Try again at the next run.
        }
        return Result.success()
    }
}
