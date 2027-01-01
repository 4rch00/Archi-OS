package com.nuvio.tv.core.device

import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Watches whether the pages move smoothly. Only pictures that are drawn anyway are counted, so watching costs
 * nothing. Where it stutters for a long time, and not only while a page opens, [tired] says so once.
 */
object Smoothness {
    private val _tired = MutableStateFlow(false)
    val tired: StateFlow<Boolean> = _tired

    private var seen = 0
    private var slow = 0
    private var bad = 0

    fun frame(late: Boolean) {
        if (_tired.value) return
        seen++
        if (late) slow++
        if (seen < WINDOW) return
        // Twice in a row: one heavy page alone is no reason.
        bad = if (slow * 100 >= WINDOW * TOO_MANY) bad + 1 else 0
        seen = 0
        slow = 0
        if (bad >= 2) _tired.value = true
    }

    @VisibleForTesting
    internal fun reset() {
        seen = 0
        slow = 0
        bad = 0
        _tired.value = false
    }

    private const val WINDOW = 500
    private const val TOO_MANY = 25
}
