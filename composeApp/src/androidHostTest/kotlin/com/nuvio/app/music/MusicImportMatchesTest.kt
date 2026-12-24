package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicImportMatchesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun store(): MusicImportMatches = MusicImportMatches.forFile(File(folder.root, "matches.json"))

    private fun song(id: String, title: String = "Halo", artist: String = "Beyonce") =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = "https://img/$id", durationText = "4:21", albumName = "I Am")

    @Test
    fun aRememberedMatchIsReusedForTheSameSongOfTheSameLength() {
        val matches = store()
        matches.remember("Halo", "Beyonce", 261.0, song("abc"))
        assertEquals("abc", matches.remembered("Halo", "Beyonce", 262.5)?.videoId)
        assertEquals("abc", matches.remembered("HALO (Remastered)", "beyonce", 261.0)?.videoId)
    }

    @Test
    fun aDifferentLengthIsADifferentRecording() {
        val matches = store()
        matches.remember("Halo", "Beyonce", 261.0, song("abc"))
        assertNull(matches.remembered("Halo", "Beyonce", 330.0))
        assertNotNull(matches.remembered("Halo", "Beyonce", null))
    }

    @Test
    fun aHandPickWinsAndAnImportNeverReplacesIt() {
        val matches = store()
        matches.pin("Halo", "Beyonce", 261.0, song("mine"))
        matches.remember("Halo", "Beyonce", 261.0, song("other"))
        assertEquals("mine", matches.pinned("Halo", "Beyonce")?.videoId)
        // a pick is used whatever length the new track states
        assertEquals("mine", matches.remembered("Halo", "Beyonce", 400.0)?.videoId)
    }

    @Test
    fun anAutomaticMatchIsNotAHandPick() {
        val matches = store()
        matches.remember("Halo", "Beyonce", 261.0, song("abc"))
        assertNull(matches.pinned("Halo", "Beyonce"))
    }

    @Test
    fun matchesSurviveARestartOnceFlushed() {
        val first = store()
        first.remember("Halo", "Beyonce", 261.0, song("abc"))
        first.pin("Crazy In Love", "Beyonce", 236.0, song("pin", title = "Crazy In Love"))
        first.flush()
        val second = store()
        assertEquals(2, second.count())
        assertEquals("abc", second.remembered("Halo", "Beyonce", 261.0)?.videoId)
        assertEquals("pin", second.pinned("Crazy In Love", "Beyonce")?.videoId)
        assertEquals("I Am", second.remembered("Halo", "Beyonce", 261.0)?.albumName)
    }

    @Test
    fun unpinningKeepsTheSongButLetsImportsSearchAgain() {
        val matches = store()
        matches.pin("Halo", "Beyonce", 261.0, song("mine"))
        matches.unpin("Halo", "Beyonce")
        assertNull(matches.pinned("Halo", "Beyonce"))
        assertEquals("mine", matches.remembered("Halo", "Beyonce", 261.0)?.videoId)
        matches.remember("Halo", "Beyonce", 261.0, song("fresh"))
        assertEquals("fresh", matches.remembered("Halo", "Beyonce", 261.0)?.videoId)
    }

    @Test
    fun forgettingAutomaticMatchesKeepsTheHandPicks() {
        val matches = store()
        matches.remember("Halo", "Beyonce", 261.0, song("abc"))
        matches.pin("Crazy In Love", "Beyonce", 236.0, song("pin", title = "Crazy In Love"))
        matches.forgetAutomatic()
        assertEquals(1, matches.count())
        assertEquals("pin", matches.pinned("Crazy In Love", "Beyonce")?.videoId)
    }

    @Test
    fun aTrackWithNoArtistIsNotRemembered() {
        val matches = store()
        matches.remember("Halo", "", 261.0, song("abc"))
        assertEquals(0, matches.count())
    }

    @Test
    fun aDamagedFileStartsEmptyInsteadOfFailing() {
        File(folder.root, "matches.json").writeText("not json {")
        assertEquals(0, store().count())
    }
}
