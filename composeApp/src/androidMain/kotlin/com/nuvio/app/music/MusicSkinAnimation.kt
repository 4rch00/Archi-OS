package com.nuvio.app.music

import androidx.compose.animation.core.Easing

/*
 * The animation part of a theme's player blocks: keyframes that move a block on a clock, the poses it takes while a
 * condition holds, its entrance, and the one-shot animations that events set off. This file is the model only.
 * MusicSkinAnimationParser.kt reads it out of a manifest and MusicSkinAnimator.kt plays it. Every number here has
 * already been held to a safe range by the parser.
 */

/** What a keyframe can move. [neutral] is the value that changes nothing; a track starts and ends on it when a frame leaves it out. */
internal enum class PoseProp(val neutral: Float) {
    X(0f), Y(0f), Scale(1f), ScaleX(1f), ScaleY(1f), Rotate(0f), RotateX(0f), RotateY(0f), Opacity(1f), Blur(0f);

    /** Offsets and turns add up; sizes and see-through multiply, so stacked animations combine the way people expect. */
    val multiplies: Boolean
        get() = this == Scale || this == ScaleX || this == ScaleY || this == Opacity
}

/**
 * One property's keyframes: where each sits (0 to 1 along the animation), its value there, and the easing from it to
 * the next one (null takes the animation's own easing).
 */
internal class SkinTrack(val prop: PoseProp, val at: FloatArray, val values: FloatArray, val easings: List<Easing?>) {
    fun valueAt(t: Float, fallback: Easing): Float {
        if (at.size == 1 || t <= at[0]) return values[0]
        val last = at.size - 1
        if (t >= at[last]) return values[last]
        var i = 0
        while (i < last - 1 && t >= at[i + 1]) i++
        val span = (at[i + 1] - at[i]).coerceAtLeast(0.0001f)
        val local = (easings[i] ?: fallback).transform(((t - at[i]) / span).coerceIn(0f, 1f))
        return values[i] + (values[i + 1] - values[i]) * local
    }
}

/** A named set of keyframes: one track per property it moves. */
internal class SkinKeyframes(val tracks: List<SkinTrack>)

/** How many times an animation runs: once, round and round, or there and back. */
internal enum class SkinRepeat { Once, Loop, PingPong }

/**
 * What moves an animation along: the time, the song's progress, the sung line or word, or a slow pulse standing in for
 * how loud a part of the music is (this app has no audio levels to read).
 */
internal enum class SkinClock { Time, Progress, Level, Bass, Mid, Treble, Line, Word }

/** Keyframes played over [durationMs] by a [clock]. [always] keeps a time animation going while the song is paused. */
internal data class SkinTimeline(
    val frames: SkinKeyframes,
    val durationMs: Int,
    val delayMs: Int,
    val repeat: SkinRepeat,
    val clock: SkinClock,
    val easing: Easing,
    val always: Boolean,
) {
    /** Where the animation is, 0 to 1, [elapsedMs] after it started. Before its delay it rests on its first frame. */
    fun position(elapsedMs: Float): Float {
        val run = elapsedMs - delayMs
        if (run <= 0f) return 0f
        val cycles = run / durationMs.coerceAtLeast(1)
        return when (repeat) {
            SkinRepeat.Once -> cycles.coerceAtMost(1f)
            SkinRepeat.Loop -> cycles - cycles.toInt()
            SkinRepeat.PingPong -> (cycles % 2f).let { if (it > 1f) 2f - it else it }
        }
    }
}

/** A pose a block takes while its [condition] holds. It is blended in and out over the block's transition. */
internal data class SkinState(val condition: SkinCondition, val values: Map<PoseProp, Float>)

/** How a block moves between its states: [durationMs] and [easing], or a [spring] that settles. */
internal data class SkinTransition(val durationMs: Int, val easing: Easing, val spring: Boolean)

/** What can set off a one-shot animation on a block. */
internal enum class SkinEvent { Song, Play, Pause, Like, Unlike, Beat, Line, Queue }

/** A one-shot animation a block plays each time [event] happens. */
internal data class SkinTrigger(val event: SkinEvent, val timeline: SkinTimeline)

/** The built-in conditions, written with an `@` in `when` and `states`: they follow the player rather than a setting. */
internal enum class SkinFlag(val key: String) {
    Playing("@playing"),
    Paused("@paused"),
    Liked("@liked"),
    Shuffle("@shuffle"),
    Repeat("@repeat"),
    RepeatOne("@repeatOne"),
    Lyrics("@lyrics"),
    /** There is another song after this one in the queue. */
    HasNext("@hasNext"),
    /** There is a song before this one in the queue. */
    HasPrev("@hasPrev"),
    /** The stream playing now is lossless. */
    Lossless("@lossless");

    companion object {
        fun of(key: String): SkinFlag? {
            val clean = key.trim()
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: when (clean.lowercase()) {
                "@next" -> HasNext
                "@prev", "@previous" -> HasPrev
                else -> null
            }
        }
    }
}

/** Where a condition reads its values from. The player implements it; a test can use a small fake. */
internal interface SkinConditionSource {
    /** Whether a built-in flag holds right now. */
    fun flag(flag: SkinFlag): Boolean

    /** A module setting's value as text, or null when it is not set. */
    fun setting(key: String): String?
}

/**
 * A condition: `@flag`, `!@flag`, `key`, `!key`, `key=value` or `key!=value`. A leading `$` on a key is allowed and
 * ignored. A setting counts as on when it reads true, on, yes or 1. An unknown `@flag` never holds.
 */
internal data class SkinCondition(val key: String, val value: String?, val negate: Boolean) {
    fun holds(source: SkinConditionSource): Boolean {
        val matches = if (key.startsWith("@")) {
            val flag = SkinFlag.of(key)
            if (flag == null) false
            else if (value == null) source.flag(flag)
            else source.flag(flag).toString().equals(value, ignoreCase = true)
        } else {
            val now = source.setting(key)?.trim()
            if (value == null) now != null && now.lowercase() in OnWords else now.equals(value, ignoreCase = true)
        }
        return matches != negate
    }

    private companion object {
        val OnWords = setOf("true", "on", "yes", "1")
    }
}

/**
 * Everything a block's motion does: looping or one-shot animations from `animate`, its entrance from `enter`, the poses
 * it takes from `states` (with the [transition] between them), and the animations that events set off from `on`.
 */
internal data class SkinMotion(
    val animations: List<SkinTimeline> = emptyList(),
    val enter: SkinTimeline? = null,
    val states: List<SkinState> = emptyList(),
    val transition: SkinTransition? = null,
    val triggers: List<SkinTrigger> = emptyList(),
) {
    val isEmpty: Boolean
        get() = animations.isEmpty() && enter == null && states.isEmpty() && triggers.isEmpty()

    companion object {
        /** A block that moves on nothing. */
        val None = SkinMotion()
    }
}
