package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MusicLikedVersionsTest {
    private fun song(id: String, title: String, artist: String, video: Boolean = false, duration: String? = "3:20") =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration, isVideo = video)

    /** What the lookup does with one search answer. */
    private fun match(upload: Song, vararg songs: Song): String? = TrackMatcher.songsNamedBy(upload)
        .firstNotNullOfOrNull { TrackMatcher.bestOfficialAudioForVideo(songs.toList(), it) }?.videoId

    @Test
    fun likedVideosFindTheirSong() {
        val uploads = listOf(
            Triple("MANILA GREY - Silver Skies (Lyric Video)", "Manila Grey", song("a", "Silver Skies", "MANILA GREY")),
            Triple("Post Malone - rockstar (Official Music Video) ft. 21 Savage", "Post Malone", song("a", "rockstar (feat. 21 Savage)", "Post Malone, 21 Savage")),
            Triple("Charlie Puth - Attention", "Charlie Puth", song("a", "Attention", "Charlie Puth")),
            Triple("Ed Sheeran - Cross Me (feat. Chance The Rapper & PnB Rock) [Official Lyric Video]", "Ed Sheeran", song("a", "Cross Me (feat. Chance the Rapper & PnB Rock)", "Ed Sheeran")),
            Triple("Tory Lanez and T-Pain - Jerry Sprunger (Official Music Video)", "Tory Lanez", song("a", "Jerry Sprunger", "Tory Lanez & T-Pain")),
            Triple("Justin Bieber - Intentions (Official Lyric Video) ft. Quavo", "Justin Bieber", song("a", "Intentions (feat. Quavo)", "Justin Bieber")),
            Triple("Lil' Wayne - What About Me (Ft. Post Malone)", "Lil' Wayne Best rapper alive", song("a", "What About Me (feat. Post Malone)", "Lil Wayne")),
            Triple("The Chainsmokers - Who Do You Love (Official Video) ft. 5 Seconds of Summer", "The Chainsmokers", song("a", "Who Do You Love", "The Chainsmokers, 5 Seconds of Summer")),
            Triple("Tory Lanez - Yessirr (Official Audio)", "Tory Lanez", song("a", "Yessirr", "Tory Lanez")),
            Triple("Emotional Oranges - Your Best Friend Is A Hater (Audio)", "Emotional Oranges", song("a", "Your Best Friend Is a Hater", "Emotional Oranges")),
            Triple("Jay Park - Yacht ft. VIC MENSA", "Jay Park", song("a", "Yacht (feat. Vic Mensa)", "Jay Park")),
            Triple("THEY. \"What I Know Now\" feat. Wiz Khalifa [Official Audio]", "THEY.", song("a", "What I Know Now (feat. Wiz Khalifa)", "THEY.")),
            Triple("Monsta X - WHO DO U LOVE? (Audio) ft. French Montana", "Monsta X", song("a", "WHO DO U LOVE? (feat. French Montana)", "MONSTA X")),
            Triple("Justin Bieber - Yummy (Tik Tok Compilation Video)", "Justin Bieber", song("a", "Yummy", "Justin Bieber")),
        )
        val missed = uploads.filter { (title, artist, wanted) -> match(song("v", title, artist, video = true), wanted) != "a" }
        assertEquals(emptyList(), missed.map { it.first })
        assertEquals(emptyList(), uploads.filterNot { TrackMatcher.readsAsVideo(song("v", it.first, it.second)) }.map { it.first })
    }

    @Test
    fun anotherSongOrVersionIsNotTaken() {
        val video = song("v", "Jay Park - Yacht ft. VIC MENSA", "Jay Park", video = true)
        assertNull(match(video, song("a", "Yacht", "Someone Else")))
        assertNull(match(video, song("a", "Yacht (Remix)", "Jay Park")))
        assertNull(match(video, song("a", "Yacht Party", "Jay Park")))
        assertNull(match(song("v", "Jay Park - Yacht (Live)", "Jay Park", video = true), song("a", "Yacht", "Jay Park")))
        assertNull(match(song("v", "Fan \"Yacht\" live", "Jay Park", video = true), song("a", "Yacht", "Jay Park")))
    }

    @Test
    fun plainSongTitlesDoNotReadAsVideos() {
        listOf("Call Me Up - Sunny Remix", "Video Games", "Don't Stop 'Til You Get Enough", "Audio", "Rock 'n' Roll")
            .forEach { assertFalse(TrackMatcher.readsAsVideo(song("a", it, "Dibyo, Sig Roy")), it) }
    }

    @Test
    fun shownListsEachSongOnce() {
        val video = song("v1", "Charlie Puth - Attention", "Charlie Puth", video = true)
        val lyric = song("v2", "Charlie Puth - Attention (Lyric Video)", "Charlie Puth", video = true)
        val other = song("x", "Yessirr", "Tory Lanez")
        val audio = song("a", "Attention", "Charlie Puth")
        val versions = mapOf("v1" to audio, "v2" to audio)
        assertEquals(listOf("a", "x"), MusicLikedVersions.shown(listOf(video, other, lyric, audio), versions).map { it.videoId })
        assertEquals(listOf("v1", "a"), MusicLikedVersions.shown(listOf(video, lyric), versions, keep = setOf("v1")).map { it.videoId })
        assertEquals(listOf("v1", "v2"), MusicLikedVersions.shown(listOf(video, lyric), emptyMap()).map { it.videoId })
    }

    @Test
    fun looksUpOnlyWhatIsNew() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        val flagged = song("flag", "Intentions", "Justin Bieber", video = true)
        val titled = song("title", "Charlie Puth - Attention", "Charlie Puth")
        val plain = song("plain", "Yessirr", "Tory Lanez")
        val addon = song("addon:1:abc", "Tory Lanez - Yessirr (Audio)", "Tory Lanez", video = true)
        val all = listOf(flagged, titled, plain, addon, flagged)
        assertEquals(listOf("title", "flag"), MusicLikedVersions.toLookUp(all, emptyMap(), now).map { it.videoId })
        val known = mapOf(
            "title" to MusicLikedVersions.Entry(MusicLibrary.toStoredSong(plain), 0L),
            "flag" to MusicLikedVersions.Entry(null, now - 2 * day),
        )
        assertTrue(MusicLikedVersions.toLookUp(all, known, now).isEmpty())
        val old = mapOf("title" to known.getValue("title"), "flag" to MusicLikedVersions.Entry(null, now - 40 * day))
        assertEquals(listOf("flag"), MusicLikedVersions.toLookUp(all, old, now).map { it.videoId })
    }
}
