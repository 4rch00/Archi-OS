package com.nuvio.app.youtube

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OneTubeStreamRefreshTest {
    private class FakeSource(private val result: YtPlayable?) : OneTubeStreamRefresh.Source {
        val forgotten = mutableListOf<String>()
        val refreshed = mutableListOf<String>()
        override fun forget(videoId: String) { forgotten += videoId }
        override suspend fun refresh(videoId: String): YtPlayable? { refreshed += videoId; return result }
    }

    private fun playable(id: String) =
        YtPlayable(url = "http://127.0.0.1:1234/yt/$id.mpd", title = "", poster = null, videoId = id, lookedUpAt = 0L)

    @Before fun reset() = OneTubeStreamRefresh.resetForTest()
    @After fun cleanUp() = OneTubeStreamRefresh.resetForTest()

    @Test fun `a video gets two refreshes within the window, then none until it passes`() {
        assertTrue(OneTubeStreamRefresh.takeAttempt("v", nowMs = 0L))
        assertTrue(OneTubeStreamRefresh.takeAttempt("v", nowMs = 1_000L))
        assertFalse(OneTubeStreamRefresh.takeAttempt("v", nowMs = 2_000L))
        assertTrue(OneTubeStreamRefresh.takeAttempt("other", nowMs = 2_000L))
        assertTrue(OneTubeStreamRefresh.takeAttempt("v", nowMs = OneTubeStreamRefresh.ATTEMPT_WINDOW_MS))
    }

    @Test fun `refresh marks the refused client and forgets the links in every view model`() = runBlocking {
        val older = FakeSource(null)
        val newer = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(older)
        OneTubeStreamRefresh.register(newer)
        OneTubeStreamRefresh.noteClient("v", "VISIONOS")

        assertFalse(OneTubeStreamRefresh.isRefused("VISIONOS"))
        val fresh = OneTubeStreamRefresh.refresh("v")

        assertEquals("v", fresh?.videoId)
        assertTrue(OneTubeStreamRefresh.isRefused("VISIONOS"))
        assertFalse(OneTubeStreamRefresh.isRefused("TVHTML5"))
        assertEquals(listOf("v"), older.forgotten)
        assertEquals(listOf("v"), newer.forgotten)
        assertEquals(emptyList<String>(), older.refreshed)
        assertEquals(listOf("v"), newer.refreshed)
    }

    @Test fun `no view model means no refresh`() = runBlocking {
        val source = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(source)
        OneTubeStreamRefresh.unregister(source)
        assertNull(OneTubeStreamRefresh.refresh("v"))
    }

    @Test fun `the error line names the client the links came from`() {
        assertNull(OneTubeStreamRefresh.errorDetail("v"))
        OneTubeStreamRefresh.noteClient("v", "VISIONOS")
        assertEquals("OneTube client: VISIONOS", OneTubeStreamRefresh.errorDetail("v"))
    }

    @Test fun `the local manifest url names the video, other urls do not`() {
        assertEquals("dQw4w9WgXcQ", oneTubeVideoIdFromSourceUrl("http://127.0.0.1:8765/yt/dQw4w9WgXcQ.mpd"))
        assertNull(oneTubeVideoIdFromSourceUrl("https://rr1---sn.googlevideo.com/videoplayback?id=1"))
        assertNull(oneTubeVideoIdFromSourceUrl("http://127.0.0.1:8765/yt/cap/dQw4w9WgXcQ/0"))
        assertNull(oneTubeVideoIdFromSourceUrl("http://192.168.1.2:8765/yt/abc.mpd"))
    }
}
