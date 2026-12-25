package com.nuvio.tv.livetv.multiview

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test

class MultiviewPlaybackDiagnosticsTest {
    @Test fun `one report samples all readers and stops after their owners close`() {
        var now = 0L
        var reads = 0
        var cpuReads = 0
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { cpuReads++; "app_cpu_pct_of_one_core=25" })
        val one = diagnostics.register { reads++; snapshot(buffer = 8_000) }
        val two = diagnostics.register { reads++; snapshot(buffer = 4_000) }
        repeat(4) { diagnostics.sample() }
        assertEquals(0, reads)
        now = 10_000
        repeat(4) { diagnostics.sample() }
        assertEquals(1, lines.size)
        assertEquals(2, reads)
        assertEquals(1, cpuReads)
        assertTrue(lines.single().contains("R1{"))
        assertTrue(lines.single().contains("R2{"))
        assertTrue(lines.single().contains("buf_ms=8000"))
        one.close(); two.close()
        now = 100_000
        diagnostics.sample()
        assertEquals(2, reads)
        assertEquals(1, cpuReads)
        val replacement = diagnostics.register { snapshot() }
        diagnostics.sample()
        assertEquals(1, lines.size)
        now += 10_000
        diagnostics.sample()
        assertTrue(lines.last().contains("R3{"))
        replacement.close()
    }

    @Test fun `startup and intentional pause are excluded from later delivery stalls`() {
        var now = 0L
        var value = snapshot(state = Player.STATE_BUFFERING, playing = false)
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "cpu=unavailable" })
        val reader = diagnostics.register { value }
        fun state(at: Long, state: Int, intent: Boolean = true, playing: Boolean = false) {
            now = at
            value = value.copy(state = state, playWhenReady = intent, isPlaying = playing)
            reader.stateChanged(state, intent, playing)
        }
        state(0, Player.STATE_BUFFERING)
        assertTrue(lines.isEmpty())
        state(1_000, Player.STATE_READY, playing = true)
        state(3_000, Player.STATE_BUFFERING)
        assertTrue(lines.last().contains("rebuf=1/0ms"))
        state(3_500, Player.STATE_READY, playing = true)
        state(4_000, Player.STATE_READY, intent = false)
        state(5_000, Player.STATE_BUFFERING, intent = false)
        state(6_000, Player.STATE_BUFFERING)
        state(7_000, Player.STATE_READY, playing = true)
        state(8_000, Player.STATE_BUFFERING)
        now = 18_000
        diagnostics.sample()
        assertTrue(lines.last().contains("rebuf=2/10500ms"))
        reader.close()
    }

    @Test fun `decoder replacement and unknown buffer cannot invent negative frame deltas`() {
        var now = 0L
        val decoder = Any()
        var value = snapshot(decoder = decoder, rendered = 100, dropped = 5)
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "cpu=unavailable" })
        val reader = diagnostics.register { value }
        now = 10_000; diagnostics.sample()
        value = value.copy(rendered = 160, dropped = 7)
        now = 20_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=60 drop=2"))
        value = value.copy(decoder = Any(), rendered = 4, dropped = 0, bufferedMs = Long.MIN_VALUE, isPlaying = false)
        now = 21_000; reader.failed(2004)
        assertTrue(lines.last().contains("buf_ms=?"))
        assertTrue(lines.last().contains("render=? drop=?"))
        assertTrue(lines.last().contains("error=2004"))
        repeat(20) { reader.failed(2004) }
        assertEquals(3, lines.size)
        reader.close()
    }

    @Test fun `pane samples report position frame age decoder resolution surface audio and focus`() {
        var now = 0L
        val decoder = Any()
        val surface = Any()
        var value = snapshot(
            decoder = decoder, rendered = 100, dropped = 2,
            position = 1_000, lastFrameAt = 0, decoderName = "c2.example.avc.decoder",
            decoderMode = "default", videoWidth = 1280, videoHeight = 720,
            surfaceKind = "window", surfaceWidth = 1920, surfaceHeight = 1080, surfaceId = surface,
            audioSelected = false, focused = false, audioFocus = true, foreground = true,
        )
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "cpu=unavailable" })
        val reader = diagnostics.register { value }
        now = 10_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=? drop=? pos_ms=? frame_age_ms=?"))
        assertTrue(lines.last().contains("decoder=c2.example.avc.decoder/default video=1280x720 surface=window:1920x1080 audio=off focus=0/1/1"))

        value = value.copy(
            rendered = 160, dropped = 5, positionMs = 6_000, lastFrameAtMs = 9_500,
            audioSelected = true, focused = true,
        )
        now = 20_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=60 drop=3 pos_ms=5000 frame_age_ms=10500"))
        assertTrue(lines.last().contains("audio=on focus=1/1/1"))

        value = value.copy(
            decoder = Any(), rendered = 1, dropped = 0, positionMs = 1, lastFrameAtMs = 19_000,
            decoderName = "c2." + "a".repeat(80) + " token=secret",
            surfaceKind = "surface view", surfaceWidth = null, surfaceHeight = null, surfaceId = Any(),
            audioSelected = null, focused = null, hasAudioFocus = null, foreground = null,
        )
        now = 30_000; diagnostics.sample()
        val bounded = lines.last()
        assertTrue(bounded.contains("decoder=c2." + "a".repeat(45) + "/default"))
        assertFalse(bounded.contains("secret"))
        assertTrue(bounded.contains("surface=surface_view:none"))
        assertTrue(bounded.contains("audio=? focus=?/?/?"))
        assertTrue(bounded.contains("frame_age_ms=?"))
        reader.close()
    }

    @Test fun `decoder or surface replacement resets position and frame deltas until counters recover`() {
        var now = 0L
        val decoder = Any()
        val surface = Any()
        var value = snapshot(
            decoder = decoder, rendered = 10, dropped = 1,
            position = 1_000, lastFrameAt = 0, surfaceId = surface,
        )
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "cpu=unavailable" })
        val reader = diagnostics.register { value }
        now = 10_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=? drop=? pos_ms=? frame_age_ms=?"))

        value = value.copy(rendered = 40, dropped = 2, positionMs = 6_000, lastFrameAtMs = 9_000)
        now = 20_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=30 drop=1 pos_ms=5000 frame_age_ms=11000"))

        value = value.copy(
            surfaceId = Any(), rendered = 2, dropped = 0,
            positionMs = 6_100, lastFrameAtMs = 29_000,
        )
        now = 30_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=? drop=? pos_ms=? frame_age_ms=?"))

        value = value.copy(rendered = 12, dropped = 1, positionMs = 9_000, lastFrameAtMs = 39_000)
        now = 40_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=10 drop=1 pos_ms=2900 frame_age_ms=1000"))

        // A position rollback (seek/reconnect) must not show a negative delta.
        value = value.copy(rendered = 14, dropped = 1, positionMs = 8_000, lastFrameAtMs = 49_000)
        now = 50_000; diagnostics.sample()
        assertTrue(lines.last().contains("render=2 drop=0 pos_ms=? frame_age_ms=1000"))
        reader.close()
    }

    @Test fun `forced sample bypasses event throttle for pre-focus snapshots`() {
        var now = 0L
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "cpu=unavailable" })
        val reader = diagnostics.register { snapshot(focused = false) }
        now = 10_000; diagnostics.sample()
        assertEquals(1, lines.size)
        now = 10_100; diagnostics.sample(transition = true)
        assertEquals(1, lines.size)
        diagnostics.sample(transition = true, force = true)
        assertEquals(2, lines.size)
        assertTrue(lines.last().contains("focus=0/?/?"))
        reader.close()
    }

    @Test fun `four readers share the 700 character diagnostics budget`() {
        var now = 0L
        val lines = mutableListOf<String>()
        val diagnostics = MultiviewPlaybackDiagnostics(lines::add, { now }, { "app_cpu_pct_of_one_core=25" })
        val longDecoder = "decoder-" + "x".repeat(180)
        val decoders = (1..4).map { Any() }
        val droppedCounters = IntArray(5) { it * 5 }
        val renderedCounters = IntArray(5) { it * 100 }
        val readers = (1..4).map { i ->
            diagnostics.register {
                snapshot(
                    buffer = 8_000L + i * 100L,
                    rendered = renderedCounters[i],
                    dropped = droppedCounters[i],
                    decoder = decoders[i - 1],
                    decoderName = longDecoder + i,
                    decoderMode = "queued-mode-" + "y".repeat(60) + i,
                    videoWidth = 1920,
                    videoHeight = 1080,
                    surfaceKind = "TextureView-surface-" + "z".repeat(60) + i,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    audioSelected = true,
                    focused = i == 1,
                    audioFocus = i == 1,
                    foreground = true,
                )
            }
        }
        now = 10_000
        diagnostics.sample()
        assertEquals(1, lines.size)
        val first = lines.single()
        assertTrue("within diagnostics budget", first.length <= 700)
        for (i in 1..4) {
            assertTrue("reader $i id retained", first.contains("R$i{"))
            assertTrue("reader $i buffer retained", first.contains("buf_ms=${8_000 + i * 100}"))
        }
        assertTrue(first.contains("vpn_intent=HTTP_ONLY/http/protected"))

        // Advance counters and sample again: dropped-frame deltas are retained in the compact
        // form alongside each reader ID, buffer and route.
        for (i in 1..4) {
            renderedCounters[i] += 10 * i
            droppedCounters[i] += 5 * i
        }
        now = 20_000
        diagnostics.sample()
        assertEquals(2, lines.size)
        val second = lines.last()
        assertTrue("second sample within budget", second.length <= 700)
        for (i in 1..4) {
            assertTrue(second.contains("R$i{"))
            assertTrue(second.contains("buf_ms=${8_000 + i * 100}"))
            assertTrue(second.contains("drop=${5 * i}"))
        }
        assertEquals(4, Regex("""\bR[1-4]\{""").findAll(second).count())
        assertTrue(second.contains("vpn_intent=HTTP_ONLY/http/protected"))
        readers.forEach { it.close() }
    }

    private fun snapshot(
        state: Int = Player.STATE_READY,
        playing: Boolean = true,
        buffer: Long = 8_000,
        decoder: Any? = null,
        rendered: Int? = null,
        dropped: Int? = null,
        position: Long? = null,
        lastFrameAt: Long? = null,
        decoderName: String? = null,
        decoderMode: String? = null,
        videoWidth: Int? = null,
        videoHeight: Int? = null,
        surfaceKind: String? = null,
        surfaceWidth: Int? = null,
        surfaceHeight: Int? = null,
        surfaceId: Any? = null,
        audioSelected: Boolean? = null,
        focused: Boolean? = null,
        audioFocus: Boolean? = null,
        foreground: Boolean? = null,
    ) = MultiviewPlaybackDiagnostics.Snapshot(
        state, true, playing, buffer, decoder, rendered, dropped, "HTTP_ONLY/http/protected",
        positionMs = position,
        lastFrameAtMs = lastFrameAt,
        decoderName = decoderName,
        decoderMode = decoderMode,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        surfaceKind = surfaceKind,
        surfaceWidth = surfaceWidth,
        surfaceHeight = surfaceHeight,
        surfaceId = surfaceId,
        audioSelected = audioSelected,
        focused = focused,
        hasAudioFocus = audioFocus,
        foreground = foreground,
    )
}
