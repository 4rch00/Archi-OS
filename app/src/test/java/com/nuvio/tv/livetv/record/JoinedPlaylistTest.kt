package com.nuvio.tv.livetv.record

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A joined recording plays through a one-entry VOD playlist, not as a bare `.ts`.
 *
 * A raw MPEG-TS gives a player no duration and no seek map: it plays, but it cannot be scrubbed.
 * The desktop app's recordings seek because it serves a playlist that names the one file, says
 * `#EXT-X-PLAYLIST-TYPE:VOD` and ends with `#EXT-X-ENDLIST`. The TV now does the same.
 *
 * These pin the playlist the join writes and the file playback goes through.
 */
class JoinedPlaylistTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun rec(dir: File, joined: String?, smb: Boolean = false) = LiveTvRecording(
        id = "rec1", channelKey = "ch", channelName = "Channel", channelLogo = null,
        title = "The King of Queens", startedAtMs = 1L, stopAtMs = 2L,
        status = RecordingStatus.DONE, durationSec = 2_442.5,
        dir = dir.absolutePath, smb = smb, joinedFile = joined
    )

    /** The folder as the join leaves it: one file, and the playlist the join writes. */
    private fun finished(joined: String = "The King of Queens - 2026-11-30 21.24.ts"): File {
        val dir = tmp.newFolder("rec")
        File(dir, joined).writeBytes(ByteArray(256) { 0x47 })
        JoinIndex.write(
            dir, JoinIndex.Mode.JOIN, "The King of Queens - 2026-11-30 21.24",
            listOf(JoinIndex.JoinFile(1, true, joined)), emptyList()
        )
        // What JoinIndex.finish writes once the file is named.
        JoinIndex.finish(dir, rec(dir, null).copy(status = RecordingStatus.DONE))
        return dir
    }

    @Test
    fun `the playlist names the joined file and marks it finished`() {
        val dir = finished()
        val text = File(dir, "index.m3u8").readText()

        assertTrue("player needs a version", text.contains("#EXT-X-VERSION"))
        assertTrue("says it is a finished recording", text.contains("#EXT-X-PLAYLIST-TYPE:VOD"))
        assertTrue("no player should treat it as live", text.contains("#EXT-X-ENDLIST"))
        assertTrue(
            "it must name the one file",
            text.lines().any {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) ==
                    "The King of Queens - 2026-11-30 21.24.ts"
            }
        )
    }

    @Test
    fun `the playlist carries the recording's length`() {
        val dir = finished()
        val text = File(dir, "index.m3u8").readText()

        // EXTINF is the duration the seek bar spans; without it there is nothing to seek in.
        assertTrue(text, text.contains("#EXTINF:2442.500,"))
        // TARGETDURATION is the longest entry, rounded up in whole seconds.
        assertTrue(text, text.contains("#EXT-X-TARGETDURATION:2443"))
    }

    @Test
    fun `a joined recording plays through its playlist`() {
        val dir = finished()
        val r = rec(dir, "The King of Queens - 2026-11-30 21.24.ts")

        assertEquals("index.m3u8", RecordingMedia.mediaFile(r).name)
    }

    @Test
    fun `a joined recording on a share plays through its playlist too`() {
        val r = rec(tmp.newFolder("s"), "Show.ts", smb = true)

        assertEquals("index.m3u8", RecordingMedia.mediaFile(r).name)
    }

    @Test
    fun `a recording that was not joined still plays its playlist`() {
        val r = rec(tmp.newFolder("plain"), joined = null)

        assertEquals("index.m3u8", RecordingMedia.mediaFile(r).name)
    }
}
