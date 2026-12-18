package com.nuvio.tv.ui.screens.curio

/**
 * A genre handed from Watch stats to the dice. "Roll one like this" on the Taste DNA leaves the genre here and goes
 * back to Curio, which opens the dice already set to it. It is read once, so reopening Curio later does not
 * roll again.
 */
internal object CurioDicePreset {
    @Volatile
    private var genre: String? = null

    fun set(value: String) {
        genre = value
    }

    /** The genre waiting, or null; asking clears it. */
    fun take(): String? = genre.also { genre = null }
}
