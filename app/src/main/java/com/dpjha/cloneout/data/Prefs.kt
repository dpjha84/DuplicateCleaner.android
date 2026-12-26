package com.dpjha.cloneout.data

import android.content.Context

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** What "Clean up" does: move to the recoverable Trash, or delete straight away. */
enum class CleanMode { TRASH, DELETE }

/** User settings and lifetime stats, stored on the device. */
class Prefs(context: Context) {

    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var scanKinds: Set<FileKind>
        get() = p.getString(KEY_KINDS, null)
            ?.split(',')
            ?.mapNotNull { n -> FileKind.entries.firstOrNull { it.name == n } }
            ?.toSet()
            ?: FileKind.entries.toSet()
        set(v) = p.edit().putString(KEY_KINDS, v.joinToString(",") { it.name }).apply()

    var minSizeBytes: Long
        get() = p.getLong(KEY_MIN_SIZE, 1024L)
        set(v) = p.edit().putLong(KEY_MIN_SIZE, v).apply()

    var scanSimilar: Boolean
        get() = p.getBoolean(KEY_SIMILAR, true)
        set(v) = p.edit().putBoolean(KEY_SIMILAR, v).apply()

    var similarLevel: Sensitivity
        get() = Sensitivity.entries.firstOrNull { it.name == p.getString(KEY_LEVEL, null) } ?: Sensitivity.BALANCED
        set(v) = p.edit().putString(KEY_LEVEL, v.name).apply()

    var themeMode: ThemeMode
        get() = ThemeMode.entries.firstOrNull { it.name == p.getString(KEY_THEME, null) } ?: ThemeMode.SYSTEM
        set(v) = p.edit().putString(KEY_THEME, v.name).apply()

    var dynamicColor: Boolean
        get() = p.getBoolean(KEY_DYNAMIC, false)
        set(v) = p.edit().putBoolean(KEY_DYNAMIC, v).apply()

    var cleanMode: CleanMode
        get() = CleanMode.entries.firstOrNull { it.name == p.getString(KEY_CLEAN, null) } ?: CleanMode.TRASH
        set(v) = p.edit().putString(KEY_CLEAN, v.name).apply()

    /** "Share anonymous usage data" (analytics and crash reports). On by default; only sent after consent. */
    var shareUsage: Boolean
        get() = p.getBoolean(KEY_SHARE, true)
        set(v) = p.edit().putBoolean(KEY_SHARE, v).apply()

    var lifetimeFreedBytes: Long
        get() = p.getLong(KEY_FREED, 0L)
        private set(v) = p.edit().putLong(KEY_FREED, v).apply()

    var lifetimeFiles: Int
        get() = p.getInt(KEY_FILES, 0)
        private set(v) = p.edit().putInt(KEY_FILES, v).apply()

    /** Successful cleans so far (any mode), for the "cleans" analytics user property. */
    var cleanCount: Int
        get() = p.getInt(KEY_CLEAN_COUNT, 0)
        set(v) = p.edit().putInt(KEY_CLEAN_COUNT, v).apply()

    /** The first scan of this install has happened (its event is sent once). */
    var firstScanLogged: Boolean
        get() = p.getBoolean(KEY_FIRST_SCAN, false)
        set(v) = p.edit().putBoolean(KEY_FIRST_SCAN, v).apply()

    /** The welcome page has been shown and answered. */
    var welcomeSeen: Boolean
        get() = p.getBoolean(KEY_WELCOME, false)
        set(v) = p.edit().putBoolean(KEY_WELCOME, v).apply()

    /**
     * The user turned down the photos & videos (or storage) prompt at least once. Android stops showing it
     * after a second no, so the next step has to be explained instead.
     */
    var storageDenied: Boolean
        get() = p.getBoolean(KEY_STORAGE_DENIED, false)
        set(v) = p.edit().putBoolean(KEY_STORAGE_DENIED, v).apply()

    /** Records space that was really freed (permanent deletes and emptied trash). */
    fun addFreed(bytes: Long, files: Int) {
        lifetimeFreedBytes += bytes
        lifetimeFiles += files
    }

    /** Weekly background check for new duplicates (notification). On by default. */
    var weeklyCheck: Boolean
        get() = p.getBoolean(KEY_WEEKLY, true)
        set(v) = p.edit().putBoolean(KEY_WEEKLY, v).apply()

    /** Notification when the phone is almost out of space. On by default. */
    var lowStorageAlert: Boolean
        get() = p.getBoolean(KEY_LOW_ALERT, true)
        set(v) = p.edit().putBoolean(KEY_LOW_ALERT, v).apply()

    /** When the low-storage notification was last shown (ms); 0 = never. */
    var lowAlertAt: Long
        get() = p.getLong(KEY_LOW_ALERT_AT, 0L)
        set(v) = p.edit().putLong(KEY_LOW_ALERT_AT, v).apply()

    /** When the weekly check last looked (seconds since epoch, MediaStore's unit); 0 = never. */
    var lastWeeklyCheckSec: Long
        get() = p.getLong(KEY_WEEKLY_AT, 0L)
        set(v) = p.edit().putLong(KEY_WEEKLY_AT, v).apply()

    /** True once the user has been asked about notifications (asked at most once). */
    var notificationsAsked: Boolean
        get() = p.getBoolean(KEY_NOTIF_ASKED, false)
        set(v) = p.edit().putBoolean(KEY_NOTIF_ASKED, v).apply()

    /** Last time the Play rating prompt was requested (ms), and how many times in total. */
    var reviewAskedAt: Long
        get() = p.getLong(KEY_REVIEW_AT, 0L)
        set(v) = p.edit().putLong(KEY_REVIEW_AT, v).apply()

    var reviewAskCount: Int
        get() = p.getInt(KEY_REVIEW_COUNT, 0)
        set(v) = p.edit().putInt(KEY_REVIEW_COUNT, v).apply()

    private companion object {
        const val KEY_FIRST_SCAN = "first_scan_logged"
        const val KEY_WELCOME = "welcome_seen"
        const val KEY_STORAGE_DENIED = "storage_denied"
        const val KEY_CLEAN_COUNT = "clean_count"
        const val KEY_LOW_ALERT = "low_storage_alert"
        const val KEY_LOW_ALERT_AT = "low_storage_alert_at"
        const val KEY_WEEKLY = "weekly_check"
        const val KEY_WEEKLY_AT = "weekly_check_at"
        const val KEY_NOTIF_ASKED = "notif_asked"
        const val KEY_REVIEW_AT = "review_at"
        const val KEY_REVIEW_COUNT = "review_count"
        const val KEY_KINDS = "kinds"
        const val KEY_MIN_SIZE = "min_size"
        const val KEY_SIMILAR = "scan_similar"
        const val KEY_LEVEL = "similar_level"
        const val KEY_THEME = "theme"
        const val KEY_DYNAMIC = "dynamic"
        const val KEY_CLEAN = "clean_mode"
        const val KEY_SHARE = "share_usage"
        const val KEY_FREED = "freed_bytes"
        const val KEY_FILES = "freed_files"
    }
}
