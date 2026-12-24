package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHomeRowsMigrationTest {
    private val legacyIds = MusicHomeRow.legacy.map { it.id }
    private val slimHidden = MusicHomeRow.entries.filter { it.defaultHidden }.toSet()
    private val newRows = listOf(
        MusicHomeRow.HERO,
        MusicHomeRow.MOST_PLAYED,
        MusicHomeRow.HISTORY,
        MusicHomeRow.MORE_LIKE,
        MusicHomeRow.LIVE_SHOWS,
        MusicHomeRow.NEW_FROM_ARTISTS,
        MusicHomeRow.ARTIST_LIST,
    )

    @Test
    fun theDefaultOrderListsEveryRowExactlyOnceWithTheBannerFirst() {
        assertEquals(MusicHomeRow.entries.toSet(), MusicHomeRow.defaultOrder.toSet())
        assertEquals(MusicHomeRow.entries.size, MusicHomeRow.defaultOrder.size)
        assertEquals(MusicHomeRow.HERO, MusicHomeRow.defaultOrder.first())
    }

    @Test
    fun theTenOriginalRowsKeepTheirIdsAndOrderInTheEnum() {
        assertEquals(
            listOf(
                "recents", "playlists", "gemini_tracks", "gemini_albums", "quick_picks",
                "daily_mixes", "music_videos", "on_repeat", "because", "forgotten"
            ),
            MusicHomeRow.entries.take(10).map { it.id }
        )
        assertEquals(legacyIds, MusicHomeRow.legacy.map { it.id })
    }

    @Test
    fun everyRowHasADistinctId() {
        assertEquals(MusicHomeRow.entries.size, MusicHomeRow.entries.map { it.id }.toSet().size)
    }

    @Test
    fun aFreshProfileGetsTheNewOrderWithTheSlimmedRowsOff() {
        val result = migrateMusicHomeRows(
            savedOrder = listOf(""),
            savedHidden = emptyList(),
            savedKnown = null,
            hasStoredLayout = false,
        )
        assertEquals(MusicHomeRow.defaultOrder, result.order)
        assertEquals(slimHidden, result.hidden)
        assertEquals(MusicHomeRow.entries.toSet(), result.known)
    }

    @Test
    fun anExistingOrderIsKeptAndNewRowsComeAfterIt() {
        val saved = listOf("forgotten", "recents", "playlists", "quick_picks")
        val result = migrateMusicHomeRows(
            savedOrder = saved,
            savedHidden = listOf("playlists"),
            savedKnown = null,
            hasStoredLayout = true,
        )
        // The banner is pinned first; after it comes the saved order, with Recommended for you, which is new to this
        // profile, placed right under Recently played; then everything else appended.
        assertEquals(MusicHomeRow.HERO, result.order.first())
        val withoutHero = result.order.drop(1)
        assertEquals(
            listOf(
                MusicHomeRow.FORGOTTEN, MusicHomeRow.RECENTS, MusicHomeRow.RECOMMENDED,
                MusicHomeRow.PLAYLISTS, MusicHomeRow.QUICK_PICKS
            ),
            withoutHero.take(5)
        )
        assertEquals(MusicHomeRow.entries.toSet(), result.order.toSet())
        assertEquals(MusicHomeRow.entries.size, result.order.size)
        // Rows the profile never ordered keep the order they had before, then the new rows follow.
        val appended = withoutHero.drop(5)
        assertEquals(
            listOf(
                MusicHomeRow.GEMINI_TRACKS, MusicHomeRow.GEMINI_ALBUMS, MusicHomeRow.DAILY_MIXES,
                MusicHomeRow.MUSIC_VIDEOS, MusicHomeRow.ON_REPEAT, MusicHomeRow.BECAUSE
            ),
            appended.take(6)
        )
    }

    @Test
    fun newRowsAppendedToAnExistingProfileStartOnExceptTheSlimmedOnes() {
        val result = migrateMusicHomeRows(
            savedOrder = legacyIds,
            savedHidden = listOf("playlists"),
            savedKnown = null,
            hasStoredLayout = true,
        )
        assertEquals(setOf(MusicHomeRow.PLAYLISTS) + (newRows.toSet() intersect slimHidden), result.hidden)
        newRows.filter { it !in slimHidden }.forEach { row ->
            assertFalse("${row.id} should start on", row in result.hidden)
        }
    }

    @Test
    fun theOldOrderOfLegacyRowsIsUntouched() {
        val reversed = legacyIds.reversed()
        val result = migrateMusicHomeRows(reversed, emptyList(), null, true)
        assertEquals(
            reversed,
            result.order.filter { it in MusicHomeRow.legacy }.map { it.id }
        )
    }

    @Test
    fun aRowTheProfileHasAlreadySeenIsNotHiddenAgain() {
        // The listener switched History on; it is in the saved known list, so it stays on.
        val result = migrateMusicHomeRows(
            savedOrder = MusicHomeRow.defaultOrder.map { it.id },
            savedHidden = emptyList(),
            savedKnown = MusicHomeRow.entries.map { it.id },
            hasStoredLayout = true,
        )
        assertTrue(result.hidden.isEmpty())
    }

    @Test
    fun aRowAddedByALaterBuildIsTreatedAsNew() {
        val allButArtistList = MusicHomeRow.entries.filter { it != MusicHomeRow.ARTIST_LIST }.map { it.id }
        val result = migrateMusicHomeRows(
            savedOrder = allButArtistList,
            savedHidden = emptyList(),
            savedKnown = allButArtistList,
            hasStoredLayout = true,
        )
        assertEquals(MusicHomeRow.ARTIST_LIST, result.order.last())
        assertFalse(MusicHomeRow.ARTIST_LIST in result.hidden)
        assertTrue(MusicHomeRow.HISTORY !in result.hidden)
    }

    @Test
    fun aBannerSavedAwayFromTheTopIsBroughtBack() {
        val saved = listOf("recents", "hero", "quick_picks")
        val result = migrateMusicHomeRows(saved, emptyList(), MusicHomeRow.entries.map { it.id }, true)
        assertEquals(MusicHomeRow.HERO, result.order.first())
        assertEquals(1, result.order.count { it == MusicHomeRow.HERO })
        assertEquals(listOf(MusicHomeRow.RECENTS, MusicHomeRow.QUICK_PICKS), result.order.drop(1).take(2))
    }

    @Test
    fun unknownIdsInSavedLayoutAreIgnored() {
        val result = migrateMusicHomeRows(
            savedOrder = listOf("retired_row", "recents", "", "quick_picks"),
            savedHidden = listOf("another_retired_row"),
            savedKnown = null,
            hasStoredLayout = true,
        )
        assertEquals(MusicHomeRow.entries.toSet(), result.order.toSet())
        assertEquals(newRows.toSet() intersect slimHidden, result.hidden)
    }

    @Test
    fun theBannerStaysFirstInTheNormalizedRowOrder() {
        val config = MusicHomeRowConfig(
            order = listOf(MusicHomeRow.RECENTS, MusicHomeRow.HERO),
            serviceShelves = listOf(MusicServiceHomeRow("service:a", "A")),
            serviceShelfOrder = listOf("service:a"),
            rowOrder = listOf("service:a", "recents", "hero"),
        )
        assertEquals(listOf("hero", "service:a", "recents"), config.normalizedRowOrder())
        assertEquals("hero", config.orderedSettingsRows().first().id)
    }

    @Test
    fun pinningTheBannerLeavesOtherOrdersAlone() {
        assertEquals(listOf("a", "b"), pinMusicHomeHeroFirst(listOf("a", "b")))
        assertEquals(listOf("hero", "a", "b"), pinMusicHomeHeroFirst(listOf("a", "b", "hero")))
    }

    @Test
    fun heroKindsHaveStableIds() {
        assertEquals(
            listOf("because", "on_repeat", "jump_back_in", "new_from_artist", "your_mix"),
            MusicHomeHeroKind.entries.map { it.id }
        )
        assertEquals(MusicHomeHeroKind.YOUR_MIX, MusicHomeHeroKind.fromId("your_mix"))
        assertEquals(null, MusicHomeHeroKind.fromId("year_in_review"))
    }
}
