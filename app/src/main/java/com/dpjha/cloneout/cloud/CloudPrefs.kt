package com.dpjha.cloneout.cloud

import android.content.Context

/**
 * Connected accounts and the last known numbers for Home. Not part of Android's backup, so a new phone starts
 * out disconnected. No access tokens are kept here.
 */
class CloudPrefs(context: Context) {
    private val p = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)

    fun account(id: String): CloudAccount? {
        val email = p.getString("$id.email", null) ?: return null
        return CloudAccount(
            email, p.getLong("$id.used", 0), p.getLong("$id.total", -1).takeIf { it >= 0 }, p.getLong("$id.trashed", 0)
        )
    }

    fun save(id: String, a: CloudAccount) = p.edit()
        .putString("$id.email", a.email)
        .putLong("$id.used", a.used)
        .putLong("$id.total", a.total ?: -1)
        .putLong("$id.trashed", a.trashed)
        .apply()

    /** What the last scan found in extra copies; null = never scanned. */
    fun reclaimable(id: String): Long? = p.getLong("$id.reclaimable", -1).takeIf { it >= 0 }

    fun setReclaimable(id: String, bytes: Long) = p.edit().putLong("$id.reclaimable", bytes).apply()

    fun forget(id: String) = p.edit().apply { p.all.keys.filter { it.startsWith("$id.") }.forEach { remove(it) } }.apply()
}
