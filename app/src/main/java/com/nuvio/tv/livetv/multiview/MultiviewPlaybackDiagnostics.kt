package com.nuvio.tv.livetv.multiview

import android.os.SystemClock
import androidx.media3.common.Player
import com.nuvio.vpn.android.VpnPlaybackDiagnostics

/**
 * One bounded report for visible native readers, with IDs independent of movable screen slots.
 * State is I/B/R/E (idle/buffering/ready/ended); play is intent/actual, rebuf is count/total ms,
 * and render/drop are counter deltas or unknown after a decoder or surface change. Position
 * delta and last rendered-frame age use the same rule; missing counters are reported as unknown.
 * Decoder names and fixed tokens are bounded, and no timer or channel identity is logged.
 */
internal class MultiviewPlaybackDiagnostics(
    private val report: (String) -> Unit,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val appCpu: () -> String = VpnPlaybackDiagnostics::appCpuSample,
) {
    data class Snapshot(
        val state: Int,
        val playWhenReady: Boolean,
        val isPlaying: Boolean,
        val bufferedMs: Long,
        val decoder: Any?,
        val rendered: Int?,
        val dropped: Int?,
        val routeIntent: String,
        /** Monotonic playback position in ms, or null when not known. */
        val positionMs: Long? = null,
        /** Monotonic timestamp (same clock as nowMs) of the last frame about to render. */
        val lastFrameAtMs: Long? = null,
        /** Video decoder name reported by the player, or null while unknown. */
        val decoderName: String? = null,
        /** Queueing mode requested when the player was built, or null while unknown. */
        val decoderMode: String? = null,
        val videoWidth: Int? = null,
        val videoHeight: Int? = null,
        /** Bounded surface kind token, or null while unknown. */
        val surfaceKind: String? = null,
        val surfaceWidth: Int? = null,
        val surfaceHeight: Int? = null,
        /** Identity token that changes whenever the decoder's surface is replaced. */
        val surfaceId: Any? = null,
        /** Whether the pane requests an audio track, or null while unknown. */
        val audioSelected: Boolean? = null,
        val focused: Boolean? = null,
        val hasAudioFocus: Boolean? = null,
        val foreground: Boolean? = null,
    )

    private val readers = LinkedHashMap<Int, Reader>()
    private var nextId = 1
    private var lastReportAt: Long? = null
    private var activeSince = 0L

    fun register(snapshot: () -> Snapshot): Reader {
        if (readers.isEmpty()) { activeSince = nowMs(); lastReportAt = null }
        return Reader(nextId++, snapshot).also { readers[it.id] = it }
    }

    inner class Reader internal constructor(val id: Int, private val snapshot: () -> Snapshot) {
        private var readyForStall = false
        private var bufferingSince: Long? = null
        private var rebufferCount = 0
        private var rebufferMs = 0L
        private var previousDecoder: Any? = null
        private var previousSurface: Any? = null
        private var previousRendered: Int? = null
        private var previousDropped: Int? = null
        private var previousPosition: Long? = null
        private var errorCode: Int? = null

        /** Startup/resume buffering and an intentional pause are not a delivery stall. */
        fun stateChanged(state: Int, playWhenReady: Boolean, isPlaying: Boolean) {
            if (readers[id] !== this) return
            if (updateState(state, playWhenReady, isPlaying, nowMs())) sample(transition = true)
        }

        private fun updateState(state: Int, intent: Boolean, playing: Boolean, now: Long): Boolean {
            if (!intent) readyForStall = false
            if (state == Player.STATE_READY && intent) readyForStall = true
            if (playing) errorCode = null
            val stalled = intent && readyForStall && state == Player.STATE_BUFFERING
            val wasStalled = bufferingSince != null
            if (stalled && !wasStalled) { rebufferCount++; bufferingSince = now }
            if (!stalled && wasStalled) {
                rebufferMs += (now - bufferingSince!!).coerceAtLeast(0)
                bufferingSince = null
            }
            return stalled != wasStalled
        }

        fun failed(code: Int) {
            if (readers[id] !== this) return
            errorCode = code
            sample(transition = true)
        }

        fun close() { if (readers[id] === this) readers.remove(id) }

        internal fun line(now: Long): String {
            val value = snapshot()
            updateState(value.state, value.playWhenReady, value.isPlaying, now)
            val sameDecoder = value.decoder != null && previousDecoder === value.decoder
            // A pane with no surface information yet keeps the decoder-only comparison; once a
            // surface token exists, losing or replacing it also resets the frame/position deltas.
            val sameSurface = if (value.surfaceId == null && previousSurface == null) true
                else value.surfaceId != null && previousSurface === value.surfaceId
            val samePipeline = sameDecoder && sameSurface
            fun delta(current: Int?, previous: Int?): String =
                if (samePipeline && current != null && previous != null && current >= previous) (current - previous).toString() else "?"
            val rendered = delta(value.rendered, previousRendered)
            val dropped = delta(value.dropped, previousDropped)
            val positionDelta = value.positionMs?.let { current ->
                val previous = previousPosition
                if (samePipeline && previous != null && current >= previous) (current - previous).toString() else "?"
            } ?: "?"
            val frameAge = value.lastFrameAtMs?.let { at ->
                if (samePipeline && at >= 0 && at <= now) (now - at).toString() else "?"
            } ?: "?"
            previousDecoder = value.decoder
            previousSurface = value.surfaceId
            previousRendered = value.rendered
            previousDropped = value.dropped
            previousPosition = value.positionMs
            val bufferingMs = rebufferMs + (bufferingSince?.let { (now - it).coerceAtLeast(0) } ?: 0)
            val state = when (value.state) {
                Player.STATE_IDLE -> "I"
                Player.STATE_BUFFERING -> "B"
                Player.STATE_READY -> "R"
                Player.STATE_ENDED -> "E"
                else -> "?"
            }
            val videoWidth = value.videoWidth
            val videoHeight = value.videoHeight
            val resolution = if (videoWidth != null && videoHeight != null && videoWidth > 0 && videoHeight > 0)
                "${videoWidth}x${videoHeight}" else "?"
            val surfaceWidth = value.surfaceWidth
            val surfaceHeight = value.surfaceHeight
            val surface = if (value.surfaceKind == null) "?" else {
                val kind = token(value.surfaceKind, 16)
                if (surfaceWidth != null && surfaceHeight != null && surfaceWidth > 0 && surfaceHeight > 0)
                    "${kind}:${surfaceWidth}x${surfaceHeight}" else "${kind}:none"
            }
            val audio = when (value.audioSelected) { true -> "on"; false -> "off"; null -> "?" }
            val focus = when (value.focused) { true -> "1"; false -> "0"; null -> "?" }
            val audioFocus = when (value.hasAudioFocus) { true -> "1"; false -> "0"; null -> "?" }
            val foreground = when (value.foreground) { true -> "1"; false -> "0"; null -> "?" }
            return "R$id{state=$state play=${if (value.playWhenReady) 1 else 0}/${if (value.isPlaying) 1 else 0} " +
                "buf_ms=${value.bufferedMs.takeIf { it >= 0 } ?: "?"} " +
                "rebuf=$rebufferCount/${bufferingMs}ms render=$rendered drop=$dropped " +
                "pos_ms=$positionDelta frame_age_ms=$frameAge " +
                "decoder=${token(value.decoderName, 48)}/${token(value.decoderMode, 24)} video=$resolution " +
                "surface=$surface audio=$audio focus=$focus/$audioFocus/$foreground " +
                "vpn_intent=${value.routeIntent}" + (errorCode?.let { " error=$it" } ?: "") + "}"
        }
    }

    /**
     * Existing player ticks call this; all readers are captured together on the player thread.
     * A forced sample is used for the snapshot immediately before a focus change.
     */
    fun sample(transition: Boolean = false, force: Boolean = false) {
        if (readers.isEmpty()) return
        val now = nowMs()
        val since = (now - (lastReportAt ?: activeSince)).coerceAtLeast(0)
        if (!force) {
            if (transition) {
                if (lastReportAt != null && since < MIN_EVENT_MS) return
            } else if (since < SAMPLE_MS) return
        }
        val lines = readers.values.take(MAX_READERS).mapNotNull { reader ->
            try { reader.line(now) } catch (_: Exception) { null }
        }
        if (lines.isEmpty()) return
        lastReportAt = now
        val cpu = try { appCpu() } catch (_: Exception) { "app_cpu_pct_of_one_core=unavailable" }
        // The rolling report truncates a line at 700 characters. Share the space
        // across panes so the last pane's stalled frames and route remain visible.
        try {
            val header = "Multiview sample: engine=exo window_ms=$since $cpu "
            val full = lines.joinToString(" ")
            if (header.length + full.length <= 700) report(header + full)
            else {
                val budget = ((700 - header.length + 1) / lines.size - 1).coerceAtLeast(0)
                val compact = lines.joinToString(" ") { line ->
                    val fields = line.substringAfter('{').substringBeforeLast('}').split(' ').associateBy { it.substringBefore('=') }
                    val pane = StringBuilder(line.substringBefore('{') + "{")
                    for (name in listOf("state", "error", "buf_ms", "vpn_intent", "render", "drop", "frame_age_ms",
                        "focus", "pos_ms", "play", "rebuf", "audio", "video", "surface", "decoder")) {
                        val field = fields[name] ?: continue
                        if (pane.length + field.length + 2 > budget) continue
                        if (pane.last() != '{') pane.append(' ')
                        pane.append(field)
                    }
                    pane.append('}').toString()
                }
                report(header + compact)
            }
        }
        catch (_: Exception) { /* Diagnostics never interrupt playback. */ }
    }

    private fun token(value: String?, maxLength: Int): String {
        if (value.isNullOrBlank()) return "?"
        val bounded = buildString {
            for (character in value.trim()) {
                if (length >= maxLength) break
                append(if (character.isLetterOrDigit() || character == '.' || character == '_' || character == '-') character else '_')
            }
        }
        return bounded.ifEmpty { "?" }
    }

    companion object {
        const val SAMPLE_MS = 10_000L
        private const val MIN_EVENT_MS = 1_000L
        private const val MAX_READERS = 4
    }
}
