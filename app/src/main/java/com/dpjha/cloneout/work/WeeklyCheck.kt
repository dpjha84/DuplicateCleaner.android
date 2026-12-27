package com.dpjha.cloneout.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.dpjha.cloneout.MainActivity
import com.dpjha.cloneout.R
import com.dpjha.cloneout.data.DuplicateScanner
import com.dpjha.cloneout.data.FileFinder
import com.dpjha.cloneout.data.FileHashCache
import com.dpjha.cloneout.data.MediaLister
import com.dpjha.cloneout.data.Prefs
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.StorageAccessCheck
import com.dpjha.cloneout.formatSize
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Once a week, quietly checks what was added to the phone since the last check and, only when it is
 * worth it, posts one notification: new duplicates found, or a lot of new WhatsApp media.
 * Cheap: one MediaStore query, then sampled hashes of same-size files only (remembered between runs).
 * Never deletes or moves anything.
 */
object WeeklyCheck {
    const val EXTRA_OPEN = "cloneout_open"
    const val OPEN_SCAN = "scan"
    const val OPEN_WHATSAPP = "whatsapp"

    private const val WORK = "weekly_check"
    private const val CHANNEL = "weekly_check"
    private const val NOTIFICATION_ID = 7001

    /** Notify when at least this many new duplicates, or this many bytes of them, turned up. */
    private const val MIN_DUP_FILES = 3
    private const val MIN_DUP_BYTES = 20L shl 20
    /** Otherwise notify about WhatsApp when this much new media arrived. */
    private const val MIN_WA_BYTES = 150L shl 20
    /** Upper bound on files hashed per run, so a run stays short. */
    private const val MAX_HASHED = 600

    /** Schedules (or cancels) the weekly check. Safe to call on every app start. */
    fun sync(context: Context, enabled: Boolean) {
        try {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK)
                return
            }
            val prefs = Prefs(context)
            if (prefs.lastWeeklyCheckSec == 0L) prefs.lastWeeklyCheckSec = System.currentTimeMillis() / 1000
            val request = PeriodicWorkRequestBuilder<WeeklyCheckWorker>(7, TimeUnit.DAYS)
                // First look after 3 days: early enough to bring a new user back, late enough to have news.
                .setInitialDelay(3, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: Exception) {
            // WorkManager unavailable (should not happen): the app works without the reminder.
        }
    }

    class Finding(val title: String, val text: String, val open: String)

    /** Does the actual check. Returns what to tell the user, or null when there's nothing worth a ping. */
    suspend fun check(context: Context): Finding? {
        val prefs = Prefs(context)
        val now = System.currentTimeMillis() / 1000
        val since = prefs.lastWeeklyCheckSec.takeIf { it > 0 } ?: (now - TimeUnit.DAYS.toSeconds(7))

        // New duplicates: same filters as the Scan button, so tapping the notification finds them.
        val minBytes = maxOf(prefs.minSizeBytes, 100L * 1024)
        val rows = MediaLister.list(context, minBytes, kinds = prefs.scanKinds)
        val newPaths = rows.filter { it.dateAdded > since }.mapTo(HashSet()) { it.file.path }
        var dupFiles = 0
        var dupBytes = 0L
        if (newPaths.isNotEmpty()) {
            val sizeGroups = rows.map { it.file }.groupBy { it.size }
                .values.filter { g -> g.size > 1 && g.any { it.path in newPaths } }
            val toHash = ArrayList<com.dpjha.cloneout.data.MediaFile>()
            for (g in sizeGroups) {
                if (toHash.size + g.size > MAX_HASHED) break
                toHash += g
            }
            if (toHash.isNotEmpty()) {
                val cache = FileHashCache(context)
                val groups = DuplicateScanner(cache, parallelism = 2)
                    .findDuplicates(toHash, cache.loadAll(), verify = false)
                // What the results wouldn't tick isn't promised either.
                for (g in groups.filter { !it.unknownType && it.kind in prefs.scanKinds }) {
                    // Extra copies that are new; the original (or one copy) always stays.
                    val extraNew = minOf(g.files.count { it.path in newPaths }, g.files.size - 1)
                    dupFiles += extraNew
                    dupBytes += extraNew * g.size
                }
            }
        }

        // New WhatsApp media (WhatsApp keeps it under Android/media on newer phones).
        val waBytes = MediaLister.list(context, 1024, includeAndroidMedia = true, pathContains = "WhatsApp")
            .filter { it.dateAdded > since && FileFinder.isWhatsAppMedia(it.file.path) }
            .sumOf { it.file.size }

        prefs.lastWeeklyCheckSec = now
        return when {
            dupFiles >= MIN_DUP_FILES || dupBytes >= MIN_DUP_BYTES -> Finding(
                "$dupFiles new duplicate ${if (dupFiles == 1) "file" else "files"} found",
                "${formatSize(dupBytes)} you can free up. Tap to review them.",
                OPEN_SCAN
            )
            waBytes >= MIN_WA_BYTES -> Finding(
                "WhatsApp saved ${formatSize(waBytes)} of new media",
                "See which photos and videos are worth keeping.",
                OPEN_WHATSAPP
            )
            else -> null
        }
    }

    fun notify(context: Context, finding: Finding) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL, "Weekly storage check", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Once a week, tells you when new duplicates or WhatsApp media pile up."
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_OPEN, finding.open)
        val pending = PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(finding.title)
            .setContentText(finding.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(finding.text))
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

class WeeklyCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        try {
            if (!Prefs(ctx).weeklyCheck) return Result.success()
            if (StorageAccessCheck.current(ctx) == StorageAccess.NONE) return Result.success()
            // Nothing could be shown: don't spend battery looking.
            if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return Result.success()
            WeeklyCheck.check(ctx)?.let { WeeklyCheck.notify(ctx, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Try again next week rather than retrying now.
        }
        return Result.success()
    }
}
