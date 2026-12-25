package com.nuvio.tv.music

import androidx.annotation.StringRes
import com.nuvio.tv.R

/** Where a Now Playing button sits in the control row. */
enum class NowButtonGroup { LEFT, CENTER, RIGHT }

/**
 * The round buttons around the transport controls on Now Playing. The listener can hide each one
 * and set the order inside its group (see Settings, Now Playing).
 */
enum class NowButton(val id: String, @StringRes val labelRes: Int, val group: NowButtonGroup) {
    LIKE("like", R.string.music_p2_like, NowButtonGroup.LEFT),
    DISLIKE("dislike", R.string.music_np_dislike, NowButtonGroup.LEFT),
    PLAYLIST("playlist", R.string.music_screen_playlist, NowButtonGroup.LEFT),
    RADIO("radio", R.string.music_p2_radio, NowButtonGroup.LEFT),
    SHUFFLE("shuffle", R.string.music_p2_shuffle, NowButtonGroup.CENTER),
    REPEAT("repeat", R.string.music_p2_repeat, NowButtonGroup.CENTER),
    VIDEO("video", R.string.music_p2_music_video, NowButtonGroup.RIGHT),
    DOWNLOAD("download", R.string.music_p2_download_this_track, NowButtonGroup.RIGHT),
    SOURCE("source", R.string.music_source_title, NowButtonGroup.RIGHT),
    CANVAS("canvas", R.string.music_p2_canvas_lyrics, NowButtonGroup.RIGHT);

    companion object {
        fun fromId(id: String): NowButton? = entries.firstOrNull { it.id == id }
    }
}

/** What Back does on the Music root page. */
enum class MusicBackAction(val label: String) {
    NUVIO_MENU("Open the Nuvio menu"),
    HOME("Go to Home"),
    PLAYER("Go to the player bar")
}
