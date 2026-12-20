package com.dpjha.cloneout.data

import android.os.Environment
import android.os.StatFs

/** Space on the phone's internal storage, as Settings › Storage shows it. Needs no permission. */
data class StorageInfo(val total: Long, val free: Long) {
    val used: Long get() = (total - free).coerceAtLeast(0L)
    val usedFraction: Float get() = if (total > 0) (used.toFloat() / total).coerceIn(0f, 1f) else 0f

    /** Almost full: under 10% free, capped at 5 GB so big phones aren't nagged with plenty left. */
    val isLow: Boolean get() = total > 0 && free < minOf(total / 10, LOW_CAP)

    companion object {
        private const val LOW_CAP = 5L shl 30

        fun read(): StorageInfo? = try {
            val s = StatFs(Environment.getDataDirectory().path)
            StorageInfo(s.totalBytes, s.availableBytes)
        } catch (e: Exception) {
            null
        }
    }
}
