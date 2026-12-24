// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

/**
 * Audio effects a listener can put on the outgoing song or the incoming song of a Mix It transition.
 * The engine turns these into per-block DSP parameters; the screen labels them through string resources.
 */
enum class MusicMixItEffect(
    /** Beats the outgoing effect keeps ringing after the window ends (echo and reverb tails). */
    val tailBeats: Int = 0,
    val forOutgoing: Boolean = true,
    val forIncoming: Boolean = true,
) {
    NONE,
    CROSSFADE,
    ECHO(tailBeats = 10),
    DUB_ECHO(forIncoming = false, tailBeats = 12),
    REVERB(tailBeats = 12),
    LOW_PASS,
    HIGH_PASS,
    BACKSPIN(forIncoming = false),
    TAPE_STOP(forIncoming = false),
    LOOP_ROLL(forIncoming = false),
    STUTTER_GATE(forIncoming = false),
    RISER(forIncoming = false, tailBeats = 4),
    PHASER,
    LOFI_MELT,
    ORBIT(tailBeats = 6),
    DAMPEN(forIncoming = false, tailBeats = 6);

    companion object {
        fun fromName(name: String?): MusicMixItEffect =
            entries.firstOrNull { it.name == name } ?: CROSSFADE

        val outgoingOptions: List<MusicMixItEffect> get() = entries.filter { it.forOutgoing }
        val incomingOptions: List<MusicMixItEffect> get() = entries.filter { it.forIncoming }
    }
}

/** How tempos line up across a Mix It transition. */
enum class MusicMixItBeatMatchMode {
    AUTO,
    MATCH_OUT,
    MATCH_IN,
    OFF;

    companion object {
        fun fromName(name: String?): MusicMixItBeatMatchMode =
            entries.firstOrNull { it.name == name } ?: AUTO
    }
}

/** What pairs without a saved Mix It transition do during playback. */
enum class MusicMixItFallbackMode {
    APP_DEFAULT,
    AUTO_CROSSFADE,
    OFF;

    companion object {
        fun fromName(name: String?): MusicMixItFallbackMode =
            entries.firstOrNull { it.name == name } ?: APP_DEFAULT
    }
}

/** One-tap starting points. The listener can tweak every value afterwards. */
enum class MusicMixItPreset(
    /** Stored in [MusicMixItTransition.presetName]; kept as the English title so saved rows keep matching. */
    val title: String,
    val durationBeats: Int,
    val outEffect: MusicMixItEffect,
    val inEffect: MusicMixItEffect,
    val outFadeStart: Float,
    val outFadeEnd: Float,
    val inFadeStart: Float,
    val inFadeEnd: Float,
    val bassSwap: Boolean,
    val swapFrac: Float,
    val beatMatchMode: MusicMixItBeatMatchMode = MusicMixItBeatMatchMode.AUTO,
) {
    SMOOTH_BLEND(
        title = "Smooth Blend",
        durationBeats = 12,
        outEffect = MusicMixItEffect.CROSSFADE,
        inEffect = MusicMixItEffect.CROSSFADE,
        outFadeStart = 0.20f,
        outFadeEnd = 0.95f,
        inFadeStart = 0.05f,
        inFadeEnd = 0.80f,
        bassSwap = true,
        swapFrac = 0.50f,
    ),
    CLUB_BASS_SWAP(
        title = "Club Bass Swap",
        durationBeats = 16,
        outEffect = MusicMixItEffect.CROSSFADE,
        inEffect = MusicMixItEffect.HIGH_PASS,
        outFadeStart = 0.52f,
        outFadeEnd = 0.98f,
        inFadeStart = 0.02f,
        inFadeEnd = 0.48f,
        bassSwap = true,
        swapFrac = 0.50f,
    ),
    ECHO_DROP(
        title = "Echo Drop",
        durationBeats = 8,
        outEffect = MusicMixItEffect.ECHO,
        inEffect = MusicMixItEffect.NONE,
        outFadeStart = 0.55f,
        outFadeEnd = 0.82f,
        inFadeStart = 0.72f,
        inFadeEnd = 0.92f,
        bassSwap = false,
        swapFrac = 0.78f,
    ),
    FILTER_RIDE(
        title = "Filter Ride",
        durationBeats = 16,
        outEffect = MusicMixItEffect.LOW_PASS,
        inEffect = MusicMixItEffect.HIGH_PASS,
        outFadeStart = 0.35f,
        outFadeEnd = 0.98f,
        inFadeStart = 0.05f,
        inFadeEnd = 0.65f,
        bassSwap = true,
        swapFrac = 0.50f,
    ),
    DREAMY_REVERB(
        title = "Dreamy Reverb",
        durationBeats = 16,
        outEffect = MusicMixItEffect.REVERB,
        inEffect = MusicMixItEffect.REVERB,
        outFadeStart = 0.15f,
        outFadeEnd = 0.88f,
        inFadeStart = 0.25f,
        inFadeEnd = 0.92f,
        bassSwap = true,
        swapFrac = 0.55f,
    ),
    VINYL_BACKSPIN(
        title = "Vinyl Backspin",
        durationBeats = 6,
        outEffect = MusicMixItEffect.BACKSPIN,
        inEffect = MusicMixItEffect.NONE,
        outFadeStart = 0.75f,
        outFadeEnd = 0.88f,
        inFadeStart = 0.82f,
        inFadeEnd = 0.92f,
        bassSwap = false,
        swapFrac = 0.85f,
    ),
    TAPE_STOP_DROP(
        title = "Tape Stop",
        durationBeats = 6,
        outEffect = MusicMixItEffect.TAPE_STOP,
        inEffect = MusicMixItEffect.NONE,
        outFadeStart = 0.72f,
        outFadeEnd = 0.88f,
        inFadeStart = 0.84f,
        inFadeEnd = 0.93f,
        bassSwap = false,
        swapFrac = 0.86f,
    ),
    HYPE_LOOP_ROLL(
        title = "Hype Loop Roll",
        durationBeats = 8,
        outEffect = MusicMixItEffect.LOOP_ROLL,
        inEffect = MusicMixItEffect.NONE,
        outFadeStart = 0.82f,
        outFadeEnd = 0.94f,
        inFadeStart = 0.88f,
        inFadeEnd = 0.95f,
        bassSwap = false,
        swapFrac = 0.90f,
    ),
    LOFI_MELT(
        title = "Lo-Fi Melt",
        durationBeats = 12,
        outEffect = MusicMixItEffect.LOFI_MELT,
        inEffect = MusicMixItEffect.LOFI_MELT,
        outFadeStart = 0.22f,
        outFadeEnd = 0.95f,
        inFadeStart = 0.12f,
        inFadeEnd = 0.82f,
        bassSwap = true,
        swapFrac = 0.50f,
    ),
    SPATIAL_ORBIT(
        title = "3D Orbit",
        durationBeats = 16,
        outEffect = MusicMixItEffect.ORBIT,
        inEffect = MusicMixItEffect.ORBIT,
        outFadeStart = 0.25f,
        outFadeEnd = 0.95f,
        inFadeStart = 0.10f,
        inFadeEnd = 0.80f,
        bassSwap = true,
        swapFrac = 0.50f,
    );

    /** Applies this preset to [base], converting its beat count into milliseconds at [beatMs]. */
    fun applyTo(base: MusicMixItTransition, beatMs: Double): MusicMixItTransition {
        val targetDuration = (durationBeats * beatMs).toLong()
            .coerceIn(MusicMixItLimits.MinDurationMs, MusicMixItLimits.MaxDurationMs)
        return base.copy(
            durationMs = targetDuration,
            outEffect = outEffect,
            inEffect = inEffect,
            outFadeStart = outFadeStart,
            outFadeEnd = outFadeEnd,
            inFadeStart = inFadeStart,
            inFadeEnd = inFadeEnd,
            bassSwap = bassSwap,
            swapFrac = swapFrac,
            beatMatchMode = beatMatchMode,
            presetName = title,
        )
    }

    companion object {
        fun fromStoredName(name: String?): MusicMixItPreset? =
            entries.firstOrNull { it.title == name }
    }
}

/**
 * A user-made transition between two songs in a queue, keyed by the song ids so it stays attached
 * to its pair when the queue is reordered. Positions and durations are in milliseconds.
 */
data class MusicMixItTransition(
    val fromSongId: String,
    val toSongId: String,
    /** Where the transition window starts inside the outgoing song. */
    val outStartMs: Long = 0L,
    /** Where the incoming song sits at the left edge of the window. */
    val inStartMs: Long = 0L,
    /** Width of the window, typically 1.5s to 28s. */
    val durationMs: Long = MusicMixItLimits.DefaultDurationMs,
    val outEffect: MusicMixItEffect = MusicMixItEffect.CROSSFADE,
    val inEffect: MusicMixItEffect = MusicMixItEffect.CROSSFADE,
    /** Normalized 0..1 window position where the outgoing song starts fading down. */
    val outFadeStart: Float = 0.12f,
    /** Normalized 0..1 window position where the outgoing song reaches silence. */
    val outFadeEnd: Float = 0.92f,
    /** Normalized 0..1 window position where the incoming song starts fading up. */
    val inFadeStart: Float = 0.08f,
    /** Normalized 0..1 window position where the incoming song reaches full volume. */
    val inFadeEnd: Float = 0.85f,
    val beatMatchMode: MusicMixItBeatMatchMode = MusicMixItBeatMatchMode.AUTO,
    /** Snap drags and resizes to detected beats when beat data exists. */
    val snapToBeat: Boolean = true,
    /** Hand the low end from the outgoing song to the incoming song at [swapFrac]. */
    val bassSwap: Boolean = true,
    /** Normalized 0..1 point inside the window where the bass hands over. */
    val swapFrac: Float = 0.5f,
    /** Fine phase nudge in ms, -200..+200. */
    val beatNudgeMs: Int = 0,
    /** Manual speed for the incoming song, 0f for automatic. */
    val customSpeedRatio: Float = 0f,
    /** Preset title when the transition came from a preset; null when hand-tuned. */
    val presetName: String? = null,
    val outVoiceLevel: Float = 1f,
    val outBassLevel: Float = 1f,
    val outInstrumentLevel: Float = 1f,
    val inVoiceLevel: Float = 1f,
    val inBassLevel: Float = 1f,
    val inInstrumentLevel: Float = 1f,
)

/** Immutable DSP specification the engine evaluates for one transition. */
data class MusicMixItSpec(
    val outEffect: MusicMixItEffect,
    val inEffect: MusicMixItEffect,
    val outFadeStart: Float,
    val outFadeEnd: Float,
    val inFadeStart: Float,
    val inFadeEnd: Float,
    val bassSwap: Boolean,
    val swapFrac: Float,
    val presetName: String? = null,
    val outVoiceLevel: Float = 1f,
    val outBassLevel: Float = 1f,
    val outInstrumentLevel: Float = 1f,
    val inVoiceLevel: Float = 1f,
    val inBassLevel: Float = 1f,
    val inInstrumentLevel: Float = 1f,
) {
    val tailBeats: Int get() = outEffect.tailBeats

    companion object {
        private fun Float.finiteIn(min: Float, max: Float, fallback: Float): Float =
            if (isFinite()) coerceIn(min, max) else fallback

        /** Builds a spec from a stored transition, clamping any value that would break the envelope. */
        fun from(transition: MusicMixItTransition): MusicMixItSpec {
            val oStart = transition.outFadeStart.finiteIn(0f, 0.95f, 0.2f)
            val oEnd = transition.outFadeEnd.finiteIn(oStart + 0.03f, 1f, 0.95f)
            val iStart = transition.inFadeStart.finiteIn(0f, 0.95f, 0.05f)
            val iEnd = transition.inFadeEnd.finiteIn(iStart + 0.03f, 1f, 0.8f)
            return MusicMixItSpec(
                outEffect = transition.outEffect,
                inEffect = transition.inEffect,
                outFadeStart = oStart,
                outFadeEnd = oEnd,
                inFadeStart = iStart,
                inFadeEnd = iEnd,
                bassSwap = transition.bassSwap,
                swapFrac = transition.swapFrac.finiteIn(0.1f, 0.95f, 0.5f),
                presetName = transition.presetName,
                outVoiceLevel = transition.outVoiceLevel.finiteIn(0f, 1f, 1f),
                outBassLevel = transition.outBassLevel.finiteIn(0f, 1f, 1f),
                outInstrumentLevel = transition.outInstrumentLevel.finiteIn(0f, 1f, 1f),
                inVoiceLevel = transition.inVoiceLevel.finiteIn(0f, 1f, 1f),
                inBassLevel = transition.inBassLevel.finiteIn(0f, 1f, 1f),
                inInstrumentLevel = transition.inInstrumentLevel.finiteIn(0f, 1f, 1f),
            )
        }
    }
}

object MusicMixItLimits {
    const val MinDurationMs = 500L
    const val MaxDurationMs = 28_000L
    const val DefaultDurationMs = 8_000L
    const val MinTrackMs = 2_000L
    const val MaxAutoSpeedUp = 0.15f
    const val MaxManualSpeedShift = 0.25f
    const val MaxNudgeMs = 200
}
