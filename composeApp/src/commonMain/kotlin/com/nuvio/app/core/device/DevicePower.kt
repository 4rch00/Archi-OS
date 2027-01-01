package com.nuvio.app.core.device

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * How much this device can be asked to do. Looked at once at the start, without asking anybody, and watched
 * from then on: where the picture stutters or memory gets short, the app takes back one step by itself.
 *
 * Nobody's settings are changed, because they belong to the whole account: what a device cannot carry is
 * simply not shown on it.
 */
internal object DevicePower {
    enum class Level { WEAK, MIDDLE, STRONG }

    var level by mutableStateOf(Level.STRONG)
        private set

    /** Trailers and moving pictures behind the text. */
    val trailers: Boolean get() = level != Level.WEAK
    /** Glow and glass: pretty, and expensive to draw. */
    val shine: Boolean get() = level == Level.STRONG
    /** Pictures fade in. */
    val fades: Boolean get() = level != Level.WEAK
    /** The part of the app's memory that pictures may take. */
    val pictureShare: Double get() = when (level) { Level.WEAK -> 0.10; Level.MIDDLE -> 0.15; Level.STRONG -> 0.20 }

    private var keep: ((String) -> Unit)? = null
    private var version = ""

    /** [saved]: what was written by [save] last time; a new version of the app gets a new chance. */
    fun start(memoryMb: Long, cores: Int, weak: Boolean = false, version: String = "", saved: String? = null, save: (String) -> Unit = {}) {
        val first = rate(memoryMb, cores, weak)
        val before = saved?.split('|')?.takeIf { it.size == 2 && it[0] == version }?.let { s -> Level.entries.firstOrNull { it.name == s[1] } }
        level = if (before != null && before < first) before else first
        this.version = version
        keep = save
        slow = 0
        seen = 0
    }

    internal fun rate(memoryMb: Long, cores: Int, weak: Boolean): Level = when {
        weak || memoryMb in 1..<2_600 || cores in 1..2 -> Level.WEAK
        memoryMb in 1..<5_200 || cores in 1..4 -> Level.MIDDLE
        else -> Level.STRONG
    }

    private var seen = 0
    private var slow = 0

    /** One picture was drawn, or one look at the clock taken; [late]: it came so late that it could be seen. */
    fun drew(late: Boolean) {
        seen++
        if (late) slow++
        if (seen < WINDOW) return
        // A page that is opened may stutter once; only what goes on for the whole time counts.
        if (slow * 100 >= WINDOW * TOO_MANY) stepBack()
        seen = 0
        slow = 0
    }

    fun memoryIsShort() = stepBack()

    private fun stepBack() {
        if (level == Level.WEAK) return
        level = Level.entries[level.ordinal - 1]
        keep?.invoke("$version|${level.name}")
    }

    private const val WINDOW = 400
    private const val TOO_MANY = 22
}
