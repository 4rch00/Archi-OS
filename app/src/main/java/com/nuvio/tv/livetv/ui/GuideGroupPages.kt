package com.nuvio.tv.livetv.ui

import android.database.sqlite.SQLiteDatabase
import com.nuvio.tv.livetv.model.LiveChannel
import java.lang.ref.WeakReference

/**
 * Per-guide auxiliary database of contiguous group ranges. No playlist URLs, credentials,
 * titles, or user settings. Source positions are valid only for the exact immutable snapshot.
 * Accessed serially on the channel-indexing dispatcher. No SQL in a Compose list getter.
 */
internal class GuideGroupPages {
    private var source = WeakReference<List<LiveChannel>>(null)
    private var firstGroup: String? = null
    private var database: SQLiteDatabase? = null
    private var unavailable = false

    @Synchronized fun close() {
        runCatching { database?.close() }
        database = null
        firstGroup = null
        unavailable = false
        source.clear()
    }

    @Synchronized fun members(group: String, channels: List<LiveChannel>): List<LiveChannel>? {
        if (source.get() !== channels) {
            close()
            if (channels.size < 50_000) return null
            source = WeakReference(channels)
            firstGroup = group
            return null
        }
        // No startup build for a user who never switches between provider groups.
        if (unavailable || (database == null && group == firstGroup)) return null
        return try {
            val db = database ?: build(channels).also { database = it }
            val pages = ArrayList<Int>()
            var total = 0
            db.rawQuery("SELECT at_row, n FROM ranges WHERE grp=? ORDER BY at_row", arrayOf(group)).use { c ->
                while (c.moveToNext()) {
                    val at = c.getInt(0)
                    val n = c.getInt(1)
                    require(at in channels.indices && n in 1..(channels.size - at))
                    pages.add(total)
                    pages.add(at)
                    total += n
                }
            }
            RangeList(channels, pages.toIntArray(), total)
        } catch (_: Exception) {
            close()
            source = WeakReference(channels)
            unavailable = true
            null
        }
    }

    private fun build(channels: List<LiveChannel>): SQLiteDatabase {
        // Only run boundaries, bounded even for a playlist alternating groups per row.
        val db = SQLiteDatabase.create(null as SQLiteDatabase.CursorFactory?)
        try {
            db.execSQL("CREATE TABLE ranges(grp TEXT NOT NULL, at_row INTEGER NOT NULL, n INTEGER NOT NULL, PRIMARY KEY(grp, at_row)) WITHOUT ROWID")
            db.beginTransaction()
            try {
                db.compileStatement("INSERT INTO ranges VALUES(?,?,?)").use { insert ->
                    var at = 0
                    var runs = 0
                    while (at < channels.size) {
                        val id = channels[at].groupId
                        var end = at + 1
                        while (end < channels.size && channels[end].groupId == id) end++
                        check(++runs <= 8192 && id.length <= 512 && '\u0000' !in id)
                        insert.bindString(1, id)
                        insert.bindLong(2, at.toLong())
                        insert.bindLong(3, (end - at).toLong())
                        insert.execute()
                        at = end
                    }
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            return db
        } catch (e: Throwable) {
            db.close()
            throw e
        }
    }

    // A page is a contiguous interval in the visible list. The range offsets, rather
    // than a second list of channels, back random access and remote navigation.
    internal class RangeList(
        private val channels: List<LiveChannel>,
        private val pages: IntArray,
        override val size: Int
    ) : AbstractList<LiveChannel>(), java.util.RandomAccess {
        override fun get(index: Int): LiveChannel {
            if (index !in indices) throw IndexOutOfBoundsException()
            var low = 0
            var high = pages.size / 2
            while (low + 1 < high) {
                val middle = (low + high) ushr 1
                if (pages[2 * middle] <= index) low = middle else high = middle
            }
            return channels[pages[2 * low + 1] + (index - pages[2 * low])]
        }
    }
}
