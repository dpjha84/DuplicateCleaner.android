package com.dpjha.cloneout.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * Remembers content hashes of files so a rescan only reads files that are new or changed.
 * An entry is valid while the file's size and modified time (to the second, because MediaStore only
 * keeps seconds) are unchanged. Holds the sampled hash and, once computed, the full SHA-256.
 */
class FileHashCache(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "file_hashes.db", null, VERSION) {

    class Entry(val size: Long, val modifiedSec: Long, val sample: String, val complete: Boolean, val full: String?)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE h(path TEXT PRIMARY KEY, size INTEGER NOT NULL, modified INTEGER NOT NULL, " +
                "sample TEXT NOT NULL, complete INTEGER NOT NULL, full TEXT)"
        )
    }

    /** A change in how hashes are computed makes old entries meaningless, so start over. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS h")
        onCreate(db)
    }

    fun loadAll(): HashMap<String, Entry> {
        val out = HashMap<String, Entry>()
        try {
            readableDatabase.query("h", null, null, null, null, null, null).use { c ->
                val iPath = c.getColumnIndexOrThrow("path")
                val iSize = c.getColumnIndexOrThrow("size")
                val iMod = c.getColumnIndexOrThrow("modified")
                val iSample = c.getColumnIndexOrThrow("sample")
                val iComplete = c.getColumnIndexOrThrow("complete")
                val iFull = c.getColumnIndexOrThrow("full")
                while (c.moveToNext()) {
                    out[c.getString(iPath)] = Entry(
                        c.getLong(iSize), c.getLong(iMod), c.getString(iSample),
                        c.getInt(iComplete) != 0, if (c.isNull(iFull)) null else c.getString(iFull)
                    )
                }
            }
        } catch (e: Exception) {
            // A broken cache only costs speed.
        }
        return out
    }

    fun putAll(items: Collection<Pair<String, Entry>>) {
        if (items.isEmpty()) return
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for ((path, e) in items) {
                    val v = ContentValues(6)
                    v.put("path", path)
                    v.put("size", e.size)
                    v.put("modified", e.modifiedSec)
                    v.put("sample", e.sample)
                    v.put("complete", if (e.complete) 1 else 0)
                    if (e.full != null) v.put("full", e.full) else v.putNull("full")
                    db.insertWithOnConflict("h", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            // Ignore: the next scan just hashes again.
        }
    }

    /** Removes entries whose file is gone (cheap stat per entry not seen in [seen]). */
    fun pruneMissing(cached: Collection<String>, seen: Set<String>) {
        val gone = cached.filter { it !in seen && !File(it).exists() }
        if (gone.isEmpty()) return
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (p in gone) db.delete("h", "path = ?", arrayOf(p))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            // Ignore.
        }
    }

    companion object {
        private const val VERSION = 1

        fun sec(modifiedMs: Long) = modifiedMs / 1000L
    }
}
