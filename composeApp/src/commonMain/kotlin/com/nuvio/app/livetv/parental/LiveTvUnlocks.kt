package com.nuvio.app.livetv.parental

import kotlin.time.Clock
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Groups and On Demand categories opened with the PIN, and when. How long they stay open is a setting:
 * until you leave Live TV ([LEAVE]), for a number of minutes, or until the app closes ([UNTIL_CLOSED]).
 */
object LiveTvUnlocks {
    /** Lock again as soon as you leave the Live TV page. */
    const val LEAVE = -1

    /** Stay open until the app is closed. */
    const val UNTIL_CLOSED = 0

    private val lock = SynchronizedObject()
    private val opened = HashMap<String, Long>()

    fun unlock(id: String) {
        val now = Clock.System.now().toEpochMilliseconds()
        synchronized(lock) { opened[id] = now }
    }

    /** What's open now, given the setting; anything past its time is locked again. */
    fun active(relockMinutes: Int): Set<String> = synchronized(lock) {
        if (relockMinutes > 0) {
            val limit = Clock.System.now().toEpochMilliseconds() - relockMinutes * 60_000L
            opened.entries.removeAll { it.value < limit }
        }
        opened.keys.toSet()
    }

    fun lockAll() {
        synchronized(lock) { opened.clear() }
    }
}
