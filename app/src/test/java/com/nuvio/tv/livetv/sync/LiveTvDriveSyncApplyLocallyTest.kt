package com.nuvio.tv.livetv.sync

import android.content.Context
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.vpn.android.VpnPlaybackProtection
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test

class LiveTvDriveSyncApplyLocallyTest {
    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<LiveTvPreferences>(relaxed = true)
    private val repository = mockk<LiveTvRepository>(relaxed = true)
    private lateinit var sync: LiveTvDriveSync

    @Before
    fun setUp() {
        mockkStatic(VpnPlaybackProtection::class)
        every { VpnPlaybackProtection.isPlaybackActive() } returns false
        every { context.applicationContext } returns context
        every { prefs.accountEpoch } returns 1L
        coEvery { prefs.currentPlaylists() } returns emptyList()
        coEvery { prefs.importFromSync(any(), any(), any()) } returns emptySet()
        sync = LiveTvDriveSync(context, prefs, repository)
    }

    @After
    fun tearDown() {
        unmockkStatic(VpnPlaybackProtection::class)
    }

    @Test
    fun `music-only synced change skips Live TV reload`() = runBlocking {
        val before = JSONObject().put("music_liked", entry("a"))
        val after = JSONObject().put("music_liked", entry("b"))
        coEvery { prefs.exportForSync() } returnsMany listOf(before, after)

        sync.applyLocallyAtEpoch(JSONObject(), 1L)

        verify(exactly = 0) { repository.reloadAfterSync(any()) }
    }

    @Test
    fun `changed playlist still reloads Live TV`() = runBlocking {
        val before = JSONObject().put("playlists", entry("[]"))
        val after = JSONObject().put("playlists", entry("[changed]")).put("music_liked", entry("b"))
        coEvery { prefs.exportForSync() } returnsMany listOf(before, after)
        coEvery { prefs.importFromSync(any(), any(), any()) } returns setOf("playlist-1")

        sync.applyLocallyAtEpoch(JSONObject(), 1L)

        verify(exactly = 1) { repository.reloadAfterSync(setOf("playlist-1")) }
    }

    private fun entry(value: String) = JSONObject().put("t", "str").put("v", value)
}
