package com.nuvio.app.features.games

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Another game, chosen on the phone of whoever leads: nobody has to get up for the remote. */
internal object GameWish {
    var next by mutableStateOf<GameLogo?>(null)

    /** Who asked; he leads the next game too. */
    @Volatile var leader: String? = null

    /** False: there is no such game now. */
    fun ask(file: String, id: String): Boolean {
        val logo = GameLogo.entries.firstOrNull { it.file == file } ?: return false
        if (logo == GameLogo.MUSIC && QuizSongs.TITLE !in QuizSongs.modes || logo == GameLogo.MOVIES && QuizSongs.FILMS !in QuizSongs.modes) return false
        leader = id
        next = logo
        return true
    }

    /** For the phones: every game with its name. */
    val script: String by lazy { "const GAMES=[" + GameLogo.entries.joinToString(",") { "['${it.file}','${it.title.replace("'", "’")}']" } + "];" }
}
