package com.nuvio.app.music

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.OneTubeStreamRefresh
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicStreamRecoveryTest {
    @Before
    fun reset() = OneTubeStreamRefresh.resetForTest()

    private fun httpError(code: Int): PlaybackException {
        val http = HttpDataSource.InvalidResponseCodeException(
            code,
            null,
            null,
            emptyMap(),
            DataSpec(Uri.parse("https://example.test/stream")),
            ByteArray(0),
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
}
