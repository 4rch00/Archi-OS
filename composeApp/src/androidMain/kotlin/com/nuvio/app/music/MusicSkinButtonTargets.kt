package com.nuvio.app.music

/**
 * The button and box targets a theme may name, folded onto the names the player's blocks already answer to
 * (`playpause`, `prev`, `more`, `add`, `signalpath`, ...). A target the player has no action for keeps its own
 * lowercase name; the block then draws but does nothing when pressed.
 */
internal object SkinButtonTargets {
    private val aliases = mapOf(
        "previous" to "prev",
        "menu" to "more",
        "addtoplaylist" to "add",
        "streaminfo" to "signalpath",
        // the song details live in the player's more menu
        "songinfo" to "more",
        "songdetails" to "more",
    )

    /** The lowercase target name with its alias folded, or null when the theme names none. */
    fun canonical(raw: String?): String? {
        val name = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.take(24) ?: return null
        return aliases[name] ?: name
    }
}
