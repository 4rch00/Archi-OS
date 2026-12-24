package com.nuvio.app.music

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos

/*
 * Plays a block's motion (MusicSkinModel.kt, MusicSkinAnimation.kt) on top of the block. Everything moves inside a
 * graphics layer, so a frame of motion redraws the block but never recomposes it. With the Music motion scale at 0
 * no animation runs: the animations, the entrance and the events stay at rest, and the states snap to where their
 * conditions say they belong.
 */

/**
 * The motion a block adds to its own drawing: looping and one-shot animations, the entrance, the states that blend
 * in and out, and the event animations. It only changes how the block is drawn, never what it is.
 */
@Composable
internal fun Modifier.skinMotion(motion: SkinMotion, env: SkinEnv): Modifier {
    if (motion.isEmpty) return this
    val scale = LocalMotionScale.current
    val live by rememberUpdatedState(env)
    val clock = remember { SkinClockState() }
    val pose = remember { SkinPose() }
    val enterRun = remember(motion.enter) { Animatable(0f) }
    val weights = remember(motion.states) { motion.states.map { Animatable(if (it.condition.holds(env)) 1f else 0f) } }
    val runs = remember(motion.triggers) { motion.triggers.map { SkinTriggerRun(it) } }
    val needsClock = motion.animations.isNotEmpty() || motion.triggers.any { it.event == SkinEvent.Beat }
    val needsWall = motion.animations.any { it.always }
    val transition = motion.transition ?: MusicSkinAnimationParser.DefaultTransition

    // the clock only runs while something needs it: time since the block appeared, and the time the song has played
    if (needsClock) {
        LaunchedEffect(scale, needsWall) {
            if (scale <= 0f) return@LaunchedEffect
            var last = -1L
            while (true) {
                withFrameNanos { now ->
                    if (last >= 0L) {
                        val step = (now - last) / 1_000_000f
                        if (needsWall) clock.wall.floatValue += step
                        if (live.state.isPlaying) clock.play.floatValue += step
                    }
                    last = now
                }
            }
        }
    }

    // the entrance runs once, from its first frame to its last
    LaunchedEffect(motion.enter, scale) {
        val enter = motion.enter ?: return@LaunchedEffect
        val total = (enter.delayMs + enter.durationMs).toFloat()
        if (scale <= 0f) {
            enterRun.snapTo(total)
        } else {
            enterRun.animateTo(total, tween(durationFor(total, scale), easing = LinearEasing))
        }
    }

    // states blend between their poses over the transition, or snap when motion is off
    if (weights.isNotEmpty()) {
        val springSpec = motionSpring<Float>(dampingRatio = 0.62f, stiffness = 260f)
        val tweenSpec = motionTween<Float>(transition.durationMs, transition.easing)
        LaunchedEffect(motion.states, transition, scale) {
            coroutineScope {
                motion.states.forEachIndexed { i, state ->
                    launch {
                        snapshotFlow { state.condition.holds(live) }.distinctUntilChanged().collectLatest { on ->
                            val target = if (on) 1f else 0f
                            when {
                                scale <= 0f || transition.durationMs == 0 -> weights[i].snapTo(target)
                                transition.spring -> weights[i].animateTo(target, springSpec)
                                else -> weights[i].animateTo(target, tweenSpec)
                            }
                        }
                    }
                }
            }
        }
    }

    // the events: each one that a trigger listens for starts a short run of that trigger's keyframes
    if (runs.isNotEmpty()) {
        LaunchedEffect(runs, scale) {
            if (scale <= 0f) return@LaunchedEffect
            val events = runs.mapTo(HashSet()) { it.trigger.event }
            coroutineScope {
                if (SkinEvent.Song in events) launch {
                    snapshotFlow { live.song?.videoId }.distinctUntilChanged().drop(1)
                        .collect { fire(runs, SkinEvent.Song, scale) }
                }
                if (SkinEvent.Play in events || SkinEvent.Pause in events) launch {
                    snapshotFlow { live.state.isPlaying }.distinctUntilChanged().drop(1).collect { playing ->
                        fire(runs, if (playing) SkinEvent.Play else SkinEvent.Pause, scale)
                    }
                }
                if (SkinEvent.Like in events || SkinEvent.Unlike in events) launch {
                    // a new song that happens to be liked is not a like, so only a change on the same song counts
                    var before: Pair<String?, Boolean>? = null
                    snapshotFlow { live.song?.videoId to live.liked }.distinctUntilChanged().collect { now ->
                        val previous = before
                        before = now
                        if (previous != null && previous.first == now.first && previous.second != now.second) {
                            fire(runs, if (now.second) SkinEvent.Like else SkinEvent.Unlike, scale)
                        }
                    }
                }
                if (SkinEvent.Queue in events) launch {
                    snapshotFlow { live.state.queue }.distinctUntilChanged().drop(1)
                        .collect { fire(runs, SkinEvent.Queue, scale) }
                }
                if (SkinEvent.Line in events) launch {
                    snapshotFlow { lineIndex(live) }.distinctUntilChanged().drop(1).collect { index ->
                        if (index >= 0) fire(runs, SkinEvent.Line, scale)
                    }
                }
                if (SkinEvent.Beat in events) launch {
                    // no audio levels here: a beat is the bass pulse rising through its middle while the song plays
                    snapshotFlow { live.state.isPlaying && SkinClock.Bass.pulse(clock.play.floatValue) > 0.5f }
                        .distinctUntilChanged().filter { it }
                        .collect { fire(runs, SkinEvent.Beat, scale) }
                }
            }
        }
    }

    return graphicsLayer {
        val p = pose
        p.reset()
        val current = live
        val playing = current.state.isPlaying
        val playMs = clock.play.floatValue
        val wallMs = clock.wall.floatValue
        // states always show where their conditions put them, even with motion off
        motion.states.forEachIndexed { i, state ->
            val weight = weights[i].value
            if (weight > 0.001f) for ((prop, value) in state.values) p.add(prop, value, weight)
        }
        if (scale > 0f) {
            for (timeline in motion.animations) {
                p.addFrames(timeline.frames, timeline.progress(current, playMs, wallMs, playing), timeline.easing)
            }
            for (run in runs) {
                val elapsed = run.elapsed.value
                if (elapsed > 0f && elapsed < run.totalMs) {
                    val timeline = run.trigger.timeline
                    p.addFrames(timeline.frames, timeline.position(elapsed), timeline.easing)
                }
            }
        }
        motion.enter?.let { enter ->
            val elapsed = enterRun.value
            if (elapsed < (enter.delayMs + enter.durationMs).toFloat()) {
                p.addFrames(enter.frames, enter.position(elapsed), enter.easing)
            }
        }
        translationX = p.x.dp.toPx()
        translationY = p.y.dp.toPx()
        scaleX = p.scaleX
        scaleY = p.scaleY
        rotationZ = p.rotate
        rotationX = p.rotateX
        rotationY = p.rotateY
        // a tilt seen from a little further away, so a turned block doesn't stretch toward the viewer
        if (p.rotateX != 0f || p.rotateY != 0f) cameraDistance = 14f * density
        alpha = p.alpha.coerceIn(0f, 1f)
        renderEffect = if (p.blur > 0.5f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radius = p.blur.dp.toPx()
            BlurEffect(radius, radius, TileMode.Decal)
        } else {
            null
        }
    }
}

/** Time the block's own motion has run: [play] while the song plays, [wall] all the time. Read only while drawing. */
private class SkinClockState {
    val play = mutableFloatStateOf(0f)
    val wall = mutableFloatStateOf(0f)
}

/** The pose a block ends up in this frame. Offsets and turns add, sizes and see-through multiply. Kept so a frame allocates nothing. */
private class SkinPose {
    var x = 0f
    var y = 0f
    var scaleX = 1f
    var scaleY = 1f
    var rotate = 0f
    var rotateX = 0f
    var rotateY = 0f
    var alpha = 1f
    var blur = 0f

    fun reset() {
        x = 0f
        y = 0f
        scaleX = 1f
        scaleY = 1f
        rotate = 0f
        rotateX = 0f
        rotateY = 0f
        alpha = 1f
        blur = 0f
    }

    fun add(prop: PoseProp, value: Float, weight: Float) {
        if (prop.multiplies) {
            val factor = 1f + (value - 1f) * weight
            when (prop) {
                PoseProp.Scale -> {
                    scaleX *= factor
                    scaleY *= factor
                }
                PoseProp.ScaleX -> scaleX *= factor
                PoseProp.ScaleY -> scaleY *= factor
                else -> alpha *= factor
            }
            return
        }
        val v = value * weight
        when (prop) {
            PoseProp.X -> x += v
            PoseProp.Y -> y += v
            PoseProp.Rotate -> rotate += v
            PoseProp.RotateX -> rotateX += v
            PoseProp.RotateY -> rotateY += v
            else -> blur += v
        }
    }

    fun addFrames(frames: SkinKeyframes, t: Float, fallback: Easing) {
        for (track in frames.tracks) add(track.prop, track.valueAt(t, fallback), 1f)
    }
}

/** One event animation on a block: how far into it, in ms, and how long it lasts. */
private class SkinTriggerRun(val trigger: SkinTrigger) {
    val elapsed = Animatable(0f)
    val totalMs: Float = (trigger.timeline.delayMs +
        trigger.timeline.durationMs * (if (trigger.timeline.repeat == SkinRepeat.PingPong) 2 else 1)).toFloat()

    suspend fun play(scale: Float) {
        elapsed.snapTo(0f)
        elapsed.animateTo(totalMs, tween(durationFor(totalMs, scale), easing = LinearEasing))
    }
}

private fun CoroutineScope.fire(runs: List<SkinTriggerRun>, event: SkinEvent, scale: Float) {
    for (run in runs) {
        if (run.trigger.event == event) launch { run.play(scale) }
    }
}

/** A run's length in ms at the Music motion speed. Callers only ask while the scale is above 0. */
private fun durationFor(baseMs: Float, scale: Float): Int = motionDuration(baseMs.toInt(), scale).coerceAtLeast(1)

/** Where a time-driven animation is on its clock for this frame: 0 to 1. */
private fun SkinTimeline.progress(env: SkinEnv, playMs: Float, wallMs: Float, playing: Boolean): Float = when (clock) {
    SkinClock.Time -> position(if (always) wallMs else playMs)
    SkinClock.Progress -> songProgress(env)
    SkinClock.Level -> SkinClock.Level.pulse(playMs).takeIf { playing } ?: 0f
    SkinClock.Bass -> SkinClock.Bass.pulse(playMs).takeIf { playing } ?: 0f
    SkinClock.Mid -> SkinClock.Mid.pulse(playMs).takeIf { playing } ?: 0f
    SkinClock.Treble -> SkinClock.Treble.pulse(playMs).takeIf { playing } ?: 0f
    SkinClock.Line -> lineProgress(env) ?: songProgress(env)
    SkinClock.Word -> wordProgress(env) ?: songProgress(env)
}

private fun songProgress(env: SkinEnv): Float =
    (env.state.positionMs.toFloat() / env.state.durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)

/**
 * A slow stand-in for a loudness reading: a soft wave with its own period per clock. There is no audio data to read,
 * so this is only ever a pulse while the song plays.
 */
private fun SkinClock.pulse(playMs: Float): Float {
    val periodMs = when (this) {
        SkinClock.Bass -> 1_100.0
        SkinClock.Mid -> 1_500.0
        SkinClock.Treble -> 2_300.0
        else -> 1_800.0
    }
    val phase = (playMs / periodMs) * 2.0 * PI
    return (0.5 - 0.5 * cos(phase)).toFloat()
}

private fun lyricLines(env: SkinEnv): List<LyricLine> =
    (env.lyricsState as? MusicLyricsViewModel.State.Ready)?.lyrics?.lines.orEmpty()

/** The line being sung, or -1 when the lyrics are not timed or none has started. */
private fun lineIndex(env: SkinEnv): Int {
    val lines = lyricLines(env)
    if (lines.none { it.timeMs > 0L }) return -1
    return lines.indexOfLast { it.timeMs <= env.lyricsPositionMs }
}

/** How far through the sung line the song is, or null when the lyrics are not timed. */
private fun lineProgress(env: SkinEnv): Float? {
    val lines = lyricLines(env)
    if (lines.none { it.timeMs > 0L }) return null
    val position = env.lyricsPositionMs
    val index = lines.indexOfLast { it.timeMs <= position }
    if (index < 0) return 0f
    val start = lines[index].timeMs
    val end = lines.getOrNull(index + 1)?.timeMs ?: (start + DefaultLineMs)
    return ((position - start).toFloat() / (end - start).coerceAtLeast(1L)).coerceIn(0f, 1f)
}

/** How far through the sung line the song is by word, or null when the line has no word timing. */
private fun wordProgress(env: SkinEnv): Float? {
    val lines = lyricLines(env)
    if (lines.none { it.timeMs > 0L }) return null
    val position = env.lyricsPositionMs
    val index = lines.indexOfLast { it.timeMs <= position }
    if (index < 0) return 0f
    val words = lines[index].words
    if (words.isEmpty()) return null
    val k = words.indexOfLast { it.startMs <= position }
    if (k < 0) return 0f
    val word = words[k]
    val within = ((position - word.startMs).toFloat() / (word.endMs - word.startMs).coerceAtLeast(1L)).coerceIn(0f, 1f)
    return ((k + within) / words.size).coerceIn(0f, 1f)
}

private const val DefaultLineMs = 4_000L
