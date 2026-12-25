package com.nuvio.tv.music

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.music.bitchord.data.model.Song
import com.nuvio.tv.youtube.OneTubeStreamRefresh
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

class MusicStreamRecoveryTest {
    @Before
    fun reset() = OneTubeStreamRefresh.resetForTest()

    @After
    fun cleanup() = OneTubeStreamRefresh.resetForTest()

    private fun httpError(code: Int): PlaybackException {
        val http = HttpDataSource.InvalidResponseCodeException(
            code, null, null, emptyMap(), mockk<DataSpec>(relaxed = true), ByteArray(0)
        )
        return PlaybackException("io", IOException(http), PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
    }

    private fun song(id: String, localUri: String? = null) =
        Song(videoId = id, title = "t", artist = "a", thumbnailUrl = null, localUri = localUri)

    @Test
    fun `403 is retried twice, then given up`() {
        val s = song("abc")
        assertTrue(MusicStreamRecovery.shouldRetry(s, httpError(403)))
        assertTrue(MusicStreamRecovery.shouldRetry(s, httpError(403)))
        assertFalse(MusicStreamRecovery.shouldRetry(s, httpError(403)))
    }

    @Test
    fun `other errors and local files are not retried`() {
        assertFalse(MusicStreamRecovery.shouldRetry(song("abc"), httpError(404)))
        assertFalse(MusicStreamRecovery.shouldRetry(song("abc", localUri = "file:///x.mp3"), httpError(403)))
        assertFalse(MusicStreamRecovery.shouldRetry(null, httpError(403)))
    }

    @Test
    fun `a 403 marks the client that served the track as refused`() {
        OneTubeStreamRefresh.noteClient("abc", "VISIONOS")
        assertFalse(OneTubeStreamRefresh.isRefused("VISIONOS"))
        MusicStreamRecovery.shouldRetry(song("abc"), httpError(403))
        assertTrue(OneTubeStreamRefresh.isRefused("VISIONOS"))
    }

    @Test
    fun `music and OneTube attempt budgets stay independent for the same id`() {
        val song = song("shared")
        assertTrue(OneTubeStreamRefresh.takeAttempt("shared"))
        assertTrue(OneTubeStreamRefresh.takeAttempt("shared"))
        assertFalse(OneTubeStreamRefresh.takeAttempt("shared"))

        assertTrue(MusicStreamRecovery.shouldRetry(song, httpError(403)))
        assertTrue(MusicStreamRecovery.shouldRetry(song, httpError(403)))
        assertFalse(MusicStreamRecovery.shouldRetry(song, httpError(403)))
    }
}
