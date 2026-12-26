package com.nuvio.tv.livetv.player

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.data.SeriesPlaybackPolicy
import com.nuvio.tv.livetv.data.SeriesPlaybackPolicy.Recovery
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.multiview.LiveTvMediaSourceBuilder
import com.nuvio.tv.livetv.sports.SportsAddonSource
import com.nuvio.tv.livetv.sports.SportsVideos
import com.nuvio.vpn.android.VpnPlaybackProtection
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A 24/7 episode that stops: the same link again at the same spot, then another source, then the next episode. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesStallRecoveryTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var controller: LiveTvPlaybackController
    private lateinit var player: ExoPlayer
    private val source = mockk<MediaSource>(relaxed = true)
    private val requests = mutableListOf<SourceRequest>()

    @Before fun createController() {
        mockkStatic(VpnPlaybackProtection::class)
        every { VpnPlaybackProtection.observeSettings(any()) } returns AutoCloseable { }
        mockkConstructor(LiveTvMediaSourceBuilder::class)
        every { anyConstructed<LiveTvMediaSourceBuilder>().build(any(), any(), any()) } answers {
            requests += SourceRequest(firstArg(), secondArg<Map<String, String>>().toMap(), thirdArg())
            source
        }
        val preferences = mockk<SharedPreferences>(relaxed = true)
        val context = mockk<Context> {
            every { cacheDir } returns temporary.root
            every { getSharedPreferences("livetv_start_guard", Context.MODE_PRIVATE) } returns preferences
            every { getSharedPreferences("livetv_audio_sync", Context.MODE_PRIVATE) } returns preferences
            every { getSharedPreferences("livetv_subtitle_sync", Context.MODE_PRIVATE) } returns preferences
        }
        every { context.applicationContext } returns context
        controller = LiveTvPlaybackController(context, mockk(relaxed = true))
        player = mockk(relaxed = true) {
            every { playbackState } returns Player.STATE_ENDED
            every { trackSelectionParameters } returns TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
            every { isCurrentMediaItemDynamic } returns false
            every { isCurrentMediaItemSeekable } returns true
        }
        set(controller, "_player", player)
        // Seeded tests already own a player. Drive its watchdog checks explicitly.
        set(controller, "stallJob", Job())
    }

    @After fun closeController() {
        if (::controller.isInitialized) {
            controller.releaseNow()
            listOf(controller, field(controller, "timeshift"), field(controller, "replayCache"))
                .forEach { (field(it, "scope") as CoroutineScope).cancel() }
        }
        unmockkConstructor(LiveTvMediaSourceBuilder::class)
        unmockkStatic(VpnPlaybackProtection::class)
    }

    @Test fun `a stopped episode reopens its link where it stopped`() = runTest {
        mockkStatic(SystemClock::class) {
            playing()
            stopped()
            checkStallAt(15_000L)
            assertTrue(requests.isEmpty())
            checkStallAt(16_500L)
            assertEquals(listOf(SourceRequest(link.url, link.headers, live = false)), requests)
            verify(exactly = 1) { player.seekTo(1_268_000L) }
            assertNull(controller.state.value.error)
            assertTrue(controller.state.value.isBuffering)
        }
    }

    @Test fun `an episode still loading keeps the longer wait`() = runTest {
        mockkStatic(SystemClock::class) {
            playing()
            stopped()
            for (step in 1..6) {
                every { player.bufferedPosition } returns 1_268_000L + step * 100L
                checkStallAt(10_000L + step * 2_000L)
            }
            assertTrue(requests.isEmpty())
        }
    }

    @Test fun `a link that stays dead is replaced by another source`() = runTest {
        mockkStatic(SystemClock::class) {
            playing()
            stopped()
            checkStallAt(16_500L)
            assertEquals(1, requests.size)
            checkStallAt(24_000L)
            assertEquals(1, field(controller, "seriesRecoveryTries"))
            checkStallAt(25_000L)
            assertEquals(2, field(controller, "seriesRecoveryTries"))
            assertEquals(setOf(link.url), field(controller, "stoppedSeriesUrls"))
            assertEquals(1_268_000L, field(controller, "seriesPositionMs"))
            assertEquals(1, requests.size)
        }
    }

    @Test fun `nothing is reopened with automatic reconnect off`() = runTest {
        mockkStatic(SystemClock::class) {
            controller.autoReconnect = false
            playing()
            stopped()
            checkStallAt(60_000L)
            assertTrue(requests.isEmpty())
        }
    }

    @Test fun `the same link is tried once unless the server refused it`() {
        assertEquals(Recovery.SAME_LINK, SeriesPlaybackPolicy.recovery(0, refused = false))
        assertEquals(Recovery.OTHER_SOURCE, SeriesPlaybackPolicy.recovery(0, refused = true))
        assertEquals(Recovery.OTHER_SOURCE, SeriesPlaybackPolicy.recovery(1, refused = false))
        assertEquals(Recovery.GIVE_UP, SeriesPlaybackPolicy.recovery(4, refused = false))
    }

    @Test fun `a fallback skips the links that stopped`() {
        val links = listOf("a", "b", "c").map { link.copy(url = it) }
        assertEquals("b", SeriesChannels.choose(links, 1, emptySet()).url)
        assertEquals("a", SeriesChannels.choose(links, 1, setOf("b")).url)
        assertEquals("c", SeriesChannels.choose(links, 2, setOf("a", "b")).url)
        assertEquals("c", SeriesChannels.choose(links, 2, setOf("a", "b", "c")).url)
    }

    private val link = SeriesChannels.Link(url = "https://fixture.invalid/episode.mkv", headers = mapOf("Referer" to "https://fixture.invalid/"))

    /** An episode on at 21:08 of 22:40, seen moving at ten seconds. */
    private fun playing() {
        val series = channel("series")
        set(controller, "currentChannel", series.copy(url = link.url))
        set(controller, "activeSeriesChannel", series)
        set(controller, "activeSeriesLink", link)
        set(controller, "currentUrl", link.url)
        set(controller, "awaitingFrame", false)
        @Suppress("UNCHECKED_CAST")
        (field(controller, "_state") as MutableStateFlow<LivePlaybackState>).value = LivePlaybackState(channelKey = series.key)
        every { player.duration } returns 1_360_000L
        every { player.currentPosition } returns 1_268_000L
        every { player.bufferedPosition } returns 1_268_000L
        every { player.mediaItemCount } returns 1
        every { player.playWhenReady } returns true
        every { player.isPlaying } returns true
        every { player.playbackState } returns Player.STATE_READY
        checkStallAt(10_000L)
    }

    private fun stopped() {
        every { player.isPlaying } returns false
        every { player.playbackState } returns Player.STATE_BUFFERING
    }

    private fun checkStallAt(nowMs: Long) {
        every { SystemClock.elapsedRealtime() } returns nowMs
        controller.javaClass.getDeclaredMethod("checkStall").apply { isAccessible = true }.invoke(controller)
    }

    private fun channel(id: String, extension: String = "ts") = LiveChannel(
        key = id, sourceId = "fixture-playlist", sourceName = "Fixture playlist", name = "Fixture $id",
        tvgId = null, tvgName = null, logo = null, groupId = "fixture-group", group = "Fixture group", number = 1,
        url = "https://fixture.invalid/live/fixture-user/fixture-password/$id.$extension",
        headers = mapOf("User-Agent" to "Fixture-player/$id", "Referer" to "https://fixture.invalid/$id"),
    )

    private data class SourceRequest(val url: String, val headers: Map<String, String>, val live: Boolean)

    private fun field(owner: Any, name: String): Any = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)!!

    private fun set(owner: Any, name: String, value: Any?) = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.set(owner, value)
}
