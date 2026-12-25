package com.nuvio.tv.youtube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OneTubeStreamRefreshTest {
    private class FakeSource(
        private val result: YtPlayable?,
        var cached: YtPlayable? = null
    ) : OneTubeStreamRefresh.Source {
        val forgotten = mutableListOf<String>()
        val canceled = mutableListOf<String>()
        val refreshed = mutableListOf<String>()
        val remembered = mutableListOf<String>()
        var invalidations = 0
        var knownAtRefresh: YtPlayable? = null

        override fun forget(videoId: String): YtPlayable? {
            forgotten += videoId
            return cached?.also { cached = null }
        }

        override fun cancelPendingLookup(videoId: String) {
            canceled += videoId
        }

        override fun invalidateLookupCache() {
            invalidations += 1
        }

        override fun rememberRefreshed(videoId: String, playable: YtPlayable) {
            remembered += videoId
        }

        override suspend fun refresh(videoId: String, known: YtPlayable?): YtPlayable? {
            refreshed += videoId
            knownAtRefresh = known
            return result
        }
    }

    private fun playable(id: String, title: String = "", poster: String? = null) =
        YtPlayable(url = "http://127.0.0.1/yt/$id.mpd", title = title, poster = poster, videoId = id, lookedUpAt = 0L)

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
        assertEquals(listOf("v"), older.canceled)
        assertEquals(listOf("v"), newer.canceled)
        assertEquals(emptyList<String>(), older.refreshed)
        assertEquals(listOf("v"), newer.refreshed)
        assertEquals(0, older.invalidations)
        assertEquals(1, newer.invalidations)
    }

    @Test fun `refresh captures metadata before eviction and passes it to the lookup`() = runBlocking {
        val cached = playable("v", title = "Big Buck Bunny", poster = "https://example.invalid/poster.jpg")
        val source = FakeSource(playable("v"), cached = cached)
        OneTubeStreamRefresh.register(source)

        assertNotNull(OneTubeStreamRefresh.refresh("v"))

        assertEquals(listOf("v"), source.forgotten)
        assertEquals(listOf("v"), source.canceled)
        assertNull(source.cached)
        assertEquals(cached, source.knownAtRefresh)
        assertEquals("Big Buck Bunny", source.knownAtRefresh?.title)
        assertEquals(1, source.invalidations)
        assertEquals("cache is filled only after session validation", emptyList<String>(), source.remembered)
    }

    @Test fun `refresh keeps metadata from an older cache while evicting every cache once`() = runBlocking {
        val cached = playable("v", title = "Cached title")
        val older = FakeSource(null, cached = cached)
        val newer = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(older)
        OneTubeStreamRefresh.register(newer)

        assertNotNull(OneTubeStreamRefresh.refresh("v"))

        assertEquals(listOf("v"), older.forgotten)
        assertEquals(listOf("v"), newer.forgotten)
        assertEquals(cached, newer.knownAtRefresh)
        assertEquals(0, older.invalidations)
        assertEquals(1, newer.invalidations)
    }

    @Test fun `refresh uses player metadata when no cache entry survived`() = runBlocking {
        val source = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(source)

        assertNotNull(
            OneTubeStreamRefresh.refresh(
                videoId = "v",
                fallbackTitle = "Fallback title",
                fallbackPoster = "https://example.invalid/poster.jpg"
            )
        )

        assertEquals("Fallback title", source.knownAtRefresh?.title)
        assertEquals("https://example.invalid/poster.jpg", source.knownAtRefresh?.poster)
    }

    @Test fun `remember refreshes only after the caller validates the session`() {
        val source = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(source)
        val fresh = playable("v", title = "Fresh")

        OneTubeStreamRefresh.rememberRefreshed("v", fresh)

        assertEquals(listOf("v"), source.remembered)
        assertEquals(emptyList<String>(), source.refreshed)
    }

    @Test fun `refresh propagates cancellation from a slow lookup`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val source = object : OneTubeStreamRefresh.Source {
            override fun forget(videoId: String): YtPlayable? = null
            override suspend fun refresh(videoId: String, known: YtPlayable?): YtPlayable? {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        OneTubeStreamRefresh.register(source)

        val job = launch { OneTubeStreamRefresh.refresh("v") }
        started.await()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
    }

    @Test fun `forget evicts every cache and invalidates the shared cache once without looking up`() = runBlocking {
        val older = FakeSource(playable("v"))
        val newer = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(older)
        OneTubeStreamRefresh.register(newer)

        OneTubeStreamRefresh.forget("v")

        assertEquals(listOf("v"), older.forgotten)
        assertEquals(listOf("v"), newer.forgotten)
        assertEquals(emptyList<String>(), older.canceled)
        assertEquals(emptyList<String>(), newer.canceled)
        assertEquals(emptyList<String>(), older.refreshed)
        assertEquals(emptyList<String>(), newer.refreshed)
        assertEquals(0, older.invalidations)
        assertEquals(1, newer.invalidations)
    }

    @Test fun `no view model means no refresh`() = runBlocking {
        val source = FakeSource(playable("v"))
        OneTubeStreamRefresh.register(source)
        OneTubeStreamRefresh.unregister(source)
        assertNull(OneTubeStreamRefresh.refresh("v"))
    }

    private fun fallbackKnown(
        cachedTitle: String = "",
        cachedPoster: String? = null,
        fallbackTitle: String = "",
        fallbackPoster: String? = null
    ): YtPlayable = OneTubeStreamRefresh.oneTubeKnownMetadata(
        cached = if (cachedTitle.isNotBlank() || cachedPoster != null) {
            YtPlayable(url = "", title = cachedTitle, poster = cachedPoster, videoId = "v", lookedUpAt = 0L)
        } else {
            null
        },
        videoId = "v",
        fallbackTitle = fallbackTitle,
        fallbackPoster = fallbackPoster
    )!!

    @Test
    fun `metadata falls back to player title and poster when cache has none`() {
        val known = fallbackKnown(
            fallbackTitle = "Player title",
            fallbackPoster = "https://example.invalid/poster.jpg"
        )
        assertEquals("Player title", known.title)
        assertEquals("https://example.invalid/poster.jpg", known.poster)
    }

    @Test
    fun `cached metadata wins and a blank cached title is filled from fallback`() {
        val complete = fallbackKnown(
            cachedTitle = "Cached title",
            cachedPoster = "https://example.invalid/cached.jpg",
            fallbackTitle = "Player title",
            fallbackPoster = "https://example.invalid/fallback.jpg"
        )
        assertEquals("Cached title", complete.title)
        assertEquals("https://example.invalid/cached.jpg", complete.poster)

        val filled = fallbackKnown(
            cachedTitle = "",
            cachedPoster = "https://example.invalid/cached.jpg",
            fallbackTitle = "Player title",
            fallbackPoster = "https://example.invalid/fallback.jpg"
        )
        assertEquals("Player title", filled.title)
        assertEquals("https://example.invalid/cached.jpg", filled.poster)
    }

    @Test fun `the error line names the client the links came from`() {
        assertNull(OneTubeStreamRefresh.errorDetail("v"))
        OneTubeStreamRefresh.noteClient("v", "VISIONOS")
        assertEquals("OneTube client: VISIONOS", OneTubeStreamRefresh.errorDetail("v"))
    }
}
