package com.nuvio.app.music

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.model.Song
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_lib_sort_album
import nuvio.composeapp.generated.resources.music_lib_sort_artist
import nuvio.composeapp.generated.resources.music_lib_sort_asc
import nuvio.composeapp.generated.resources.music_lib_sort_desc
import nuvio.composeapp.generated.resources.music_lib_sort_hint
import nuvio.composeapp.generated.resources.music_lib_sort_newest
import nuvio.composeapp.generated.resources.music_lib_sort_oldest
import nuvio.composeapp.generated.resources.music_lib_sort_recent
import nuvio.composeapp.generated.resources.music_lib_sort_title
import nuvio.composeapp.generated.resources.music_lib_sort_title_sheet
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** How the Library's Songs page is ordered. */
internal enum class LibrarySongSort(val key: String, val labelRes: StringResource) {
    /** The order the songs were liked in, the newest first. */
    RECENT("recent", Res.string.music_lib_sort_recent),
    TITLE("title", Res.string.music_lib_sort_title),
    ARTIST("artist", Res.string.music_lib_sort_artist),
    ALBUM("album", Res.string.music_lib_sort_album),
    ;

    /** True for the orders that group under A to Z letters and so get the letter strip. */
    val groupsByLetter: Boolean get() = this == TITLE || this == ARTIST

    companion object {
        fun fromKey(key: String?): LibrarySongSort = entries.firstOrNull { it.key == key } ?: TITLE
    }
}

/**
 * [songs] in the order [sort] asks for. [songs] is already newest first (the order of the likes), which is what
 * [LibrarySongSort.RECENT] shows. [descending] turns any order round: oldest first, or Z to A.
 */
internal fun sortLibrarySongs(songs: List<Song>, sort: LibrarySongSort, descending: Boolean): List<Song> {
    val ordered = when (sort) {
        LibrarySongSort.RECENT -> songs
        LibrarySongSort.TITLE ->
            songs.sortedWith(compareBy({ it.title.lowercase() }, { it.artist.lowercase() }))
        LibrarySongSort.ARTIST ->
            songs.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
        LibrarySongSort.ALBUM ->
            songs.sortedWith(
                compareBy<Song>({ it.albumName.isNullOrBlank() }, { it.albumName.orEmpty().lowercase() }, { it.title.lowercase() })
            )
    }
    return if (descending) ordered.reversed() else ordered
}

/** The A to Z letter a song files under for [sort], `#` for anything else. */
internal fun librarySongLetter(song: Song, sort: LibrarySongSort): Char {
    val text = if (sort == LibrarySongSort.ARTIST) song.artist else song.title
    return text.trim().firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'
}

/** The words that say which way an order runs, for the pill and the sheet. */
@Composable
internal fun librarySortDirectionText(sort: LibrarySongSort, descending: Boolean): String = stringResource(
    when (sort) {
        LibrarySongSort.RECENT -> if (descending) Res.string.music_lib_sort_oldest else Res.string.music_lib_sort_newest
        else -> if (descending) Res.string.music_lib_sort_desc else Res.string.music_lib_sort_asc
    }
)

/**
 * The sheet that picks the order of the Songs page. Each order is a row; the one in use says which way it runs, and
 * tapping it again turns it round. Picking another starts it in its usual direction.
 */
@Composable
internal fun SongSortSheet(
    sort: LibrarySongSort,
    descending: Boolean,
    onPick: (LibrarySongSort, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    DetailDialog {
        NpSheetHost(onDismiss = onDismiss) { close ->
            NpSheetHeader(title = stringResource(Res.string.music_lib_sort_title_sheet), subtitle = stringResource(Res.string.music_lib_sort_hint))
            Spacer(Modifier.height(10.dp))
            LibrarySongSort.entries.forEach { option ->
                val selected = option == sort
                NpSheetRow(
                    icon = when (option) {
                        LibrarySongSort.RECENT -> Icons.Default.History
                        LibrarySongSort.TITLE -> Icons.Default.SortByAlpha
                        LibrarySongSort.ARTIST -> Icons.Default.Person
                        LibrarySongSort.ALBUM -> Icons.Default.Album
                    },
                    title = stringResource(option.labelRes),
                    detail = if (selected) librarySortDirectionText(option, descending) else null,
                    onClick = {
                        if (selected) onPick(option, !descending) else onPick(option, false)
                        close()
                    }
                )
            }
        }
    }
}
