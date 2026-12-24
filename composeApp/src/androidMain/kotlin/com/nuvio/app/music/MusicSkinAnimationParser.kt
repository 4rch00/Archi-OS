package com.nuvio.app.music

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/**
 * Reads a player's animations out of its manifest: the named keyframes, easings, clocks, states, transitions, entrances
 * and events. Forgiving like the rest of the skin reader: a number written as text still counts, an unknown key is left
 * out, and every number is held to a safe range. Nothing here can run code.
 */
internal object MusicSkinAnimationParser {

    /** The default transition between states when a block asks for states but no transition. */
    val DefaultTransition = SkinTransition(DefaultTransitionMs, FastOutSlowInEasing, spring = false)

    /** The player's named keyframes: an array of frames with `at`, or an object keyed by `from`, `to` or percentages. */
    fun library(element: JsonElement?): Map<String, SkinKeyframes> =
        (element as? JsonObject).orEmpty().entries
            .mapNotNull { (name, value) -> keyframes(value)?.let { name.trim().lowercase() to it } }
            .take(MaxLibrary)
            .toMap()

    /** One set of keyframes, written as a list of frames with `at`, or as an object keyed by `from`, `to` or percentages. */
    fun keyframes(element: JsonElement?): SkinKeyframes? {
        val frames: List<Pair<Float, JsonObject>> = when (element) {
            is JsonArray -> element.mapNotNull { frame -> (frame as? JsonObject)?.let { o -> at(o["at"])?.let { it to o } } }
            is JsonObject -> element.entries.mapNotNull { (key, frame) ->
                (frame as? JsonObject)?.let { o -> at(JsonPrimitive(key))?.let { it to o } }
            }
            else -> return null
        }
        return build(frames.take(MaxFrames))
    }

    /**
     * Each property gets its own track over the frames that set it. A track starts and ends on its neutral value when
     * the first or last frame leaves it out, the way css keyframes do.
     */
    private fun build(frames: List<Pair<Float, JsonObject>>): SkinKeyframes? {
        val sorted = frames.sortedBy { it.first }
        val tracks = PoseProp.entries.mapNotNull { prop ->
            val points = sorted.mapNotNull { (at, o) -> value(o, prop)?.let { Point(at, it, easing(o.text("easing"))) } }
            if (points.isEmpty()) return@mapNotNull null
            val full = buildList {
                if (points.first().at > 0f) add(Point(0f, prop.neutral, null))
                addAll(points)
                if (points.last().at < 1f) add(Point(1f, prop.neutral, null))
            }
            SkinTrack(
                prop = prop,
                at = FloatArray(full.size) { full[it].at },
                values = FloatArray(full.size) { full[it].value },
                easings = full.map { it.easing },
            )
        }
        return tracks.takeIf { it.isNotEmpty() }?.let(::SkinKeyframes)
    }

    private class Point(val at: Float, val value: Float, val easing: Easing?)

    /** `0.5`, `50` (read as a percentage), `"50%"`, `"from"` or `"to"`. */
    private fun at(element: JsonElement?): Float? {
        val raw = (element as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: return null
        val number = when (raw) {
            "from" -> 0f
            "to" -> 1f
            else -> if (raw.endsWith("%")) raw.dropLast(1).toFloatOrNull()?.div(100f)
            else raw.toFloatOrNull()?.let { if (it > 1f) it / 100f else it }
        }
        return number?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    }

    /** The pose values an object sets: a state, or a keyframe. */
    private fun pose(o: JsonObject): Map<PoseProp, Float> =
        PoseProp.entries.mapNotNull { prop -> value(o, prop)?.let { prop to it } }.toMap()

    private fun value(o: JsonObject, prop: PoseProp): Float? = when (prop) {
        PoseProp.X -> o.number("x")?.coerceIn(-800f, 800f)
        PoseProp.Y -> o.number("y")?.coerceIn(-800f, 800f)
        PoseProp.Scale -> o.number("scale")?.coerceIn(0f, 5f)
        PoseProp.ScaleX -> o.number("scaleX")?.coerceIn(0f, 5f)
        PoseProp.ScaleY -> o.number("scaleY")?.coerceIn(0f, 5f)
        PoseProp.Rotate -> (o.number("rotate") ?: o.number("rotation"))?.coerceIn(-3600f, 3600f)
        PoseProp.RotateX -> o.number("rotateX")?.coerceIn(-360f, 360f)
        PoseProp.RotateY -> o.number("rotateY")?.coerceIn(-360f, 360f)
        PoseProp.Opacity -> (o.number("opacity") ?: o.number("alpha"))?.coerceIn(0f, 1f)
        PoseProp.Blur -> o.number("blur")?.coerceIn(0f, MaxBlur)
    }

    /** `"ease"`, `"easeInOut"`, `"back"`, `"bounce"`, `"elastic"`, `"steps(4)"` or `"cubic-bezier(0.2, 0.8, 0.2, 1)"`. */
    fun easing(raw: String?): Easing? {
        val text = raw?.trim()?.lowercase() ?: return null
        if (text.startsWith("cubic-bezier(") || text.startsWith("cubicbezier(")) {
            val n = NumberPattern.findAll(text.substringAfter('(')).mapNotNull { it.value.toFloatOrNull() }.toList()
            if (n.size != 4) return null
            return CubicBezierEasing(n[0].coerceIn(0f, 1f), n[1].coerceIn(-2f, 3f), n[2].coerceIn(0f, 1f), n[3].coerceIn(-2f, 3f))
        }
        if (text.startsWith("steps(")) {
            val count = NumberPattern.find(text)?.value?.toFloatOrNull()?.toInt()?.coerceIn(1, 60) ?: return null
            return Easing { t -> if (t >= 1f) 1f else floor(t * count) / count }
        }
        return when (text.replace("-", "").replace("_", "").replace(" ", "")) {
            "linear" -> LinearEasing
            "ease" -> CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
            "easein" -> CubicBezierEasing(0.42f, 0f, 1f, 1f)
            "easeout" -> CubicBezierEasing(0f, 0f, 0.58f, 1f)
            "easeinout" -> CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
            "smooth", "standard" -> FastOutSlowInEasing
            "back", "overshoot", "easeoutback" -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
            "anticipate", "easeinback" -> CubicBezierEasing(0.36f, 0f, 0.66f, -0.56f)
            "bounce" -> Bounce
            "elastic" -> Elastic
            else -> null
        }
    }

    /** An animation using keyframes: `{ "keyframes": "wobble" or inline, "duration", "delay", "repeat", "easing", "clock", "run" }`. */
    fun timeline(o: JsonObject, library: Map<String, SkinKeyframes>, repeat: SkinRepeat, durationMs: Int): SkinTimeline? {
        val frames = when (val k = o["keyframes"]) {
            is JsonPrimitive -> k.contentOrNull?.trim()?.lowercase()?.let(library::get)
            else -> keyframes(k)
        } ?: return null
        val clock = when (o.text("clock")?.trim()?.lowercase()) {
            "progress", "song" -> SkinClock.Progress
            "level", "loudness", "volume" -> SkinClock.Level
            "bass", "low" -> SkinClock.Bass
            "mid", "middle" -> SkinClock.Mid
            "treble", "high" -> SkinClock.Treble
            "line", "lyric", "lyrics" -> SkinClock.Line
            "word" -> SkinClock.Word
            else -> SkinClock.Time
        }
        return SkinTimeline(
            frames = frames,
            durationMs = (o.number("duration") ?: durationMs.toFloat()).coerceIn(50f, 120_000f).toInt(),
            delayMs = (o.number("delay") ?: 0f).coerceIn(0f, 20_000f).toInt(),
            repeat = repeatOf(o["repeat"]) ?: repeat,
            clock = clock,
            // music moves its clock straight, so only a time animation takes the smooth default
            easing = easing(o.text("easing")) ?: if (clock == SkinClock.Time) FastOutSlowInEasing else LinearEasing,
            always = o.text("run")?.trim()?.lowercase() == "always" || o.flag("always") == true,
        )
    }

    private fun repeatOf(element: JsonElement?): SkinRepeat? {
        val p = element as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return if (it) SkinRepeat.Loop else SkinRepeat.Once }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "once", "1", "none" -> SkinRepeat.Once
            "loop", "infinite", "forever" -> SkinRepeat.Loop
            "pingpong", "alternate", "yoyo", "bounce" -> SkinRepeat.PingPong
            else -> null
        }
    }

    /** `"states": [ { "when": "@paused", "scale": 0.9 } ]` or `{ "@paused": { "scale": 0.9 } }`. */
    fun states(element: JsonElement?): List<SkinState> {
        val pairs: List<Pair<String, JsonObject>> = when (element) {
            is JsonArray -> element.mapNotNull { item ->
                (item as? JsonObject)?.let { o -> o.text("when")?.let { w -> w to o } }
            }
            is JsonObject -> element.entries.mapNotNull { (key, o) -> (o as? JsonObject)?.let { key to it } }
            else -> emptyList()
        }
        return pairs.mapNotNull { (raw, o) ->
            val condition = condition(raw) ?: return@mapNotNull null
            pose(o).takeIf { it.isNotEmpty() }?.let { SkinState(condition, it) }
        }.take(MaxStates)
    }

    /** `400`, `"spring"`, or `{ "duration": 400, "easing": "back" }`. */
    fun transition(element: JsonElement?): SkinTransition? = when (element) {
        is JsonPrimitive -> element.contentOrNull?.trim()?.lowercase()?.let { text ->
            if (text == "spring") SkinTransition(DefaultTransitionMs, FastOutSlowInEasing, spring = true)
            else text.toFloatOrNull()?.let { SkinTransition(it.coerceIn(0f, 10_000f).toInt(), FastOutSlowInEasing, spring = false) }
        }
        is JsonObject -> SkinTransition(
            durationMs = (element.number("duration") ?: DefaultTransitionMs.toFloat()).coerceIn(0f, 10_000f).toInt(),
            easing = easing(element.text("easing")) ?: FastOutSlowInEasing,
            spring = element.text("type")?.lowercase() == "spring" || element.flag("spring") == true,
        )
        else -> null
    }

    /** `"on": { "song": "pop", "pause": { "keyframes": "sink", "duration": 500 } }`. */
    fun triggers(element: JsonElement?, library: Map<String, SkinKeyframes>): List<SkinTrigger> =
        (element as? JsonObject).orEmpty().entries.mapNotNull { (name, value) ->
            val event = event(name) ?: return@mapNotNull null
            val o = when (value) {
                is JsonPrimitive -> JsonObject(mapOf("keyframes" to value))
                is JsonObject -> value
                else -> return@mapNotNull null
            }
            // a one-shot animation is always timed by the clock of its own, never by the song's progress
            timeline(o, library, SkinRepeat.Once, DefaultTriggerMs)
                ?.copy(clock = SkinClock.Time, always = true)
                ?.let { SkinTrigger(event, it) }
        }.take(MaxTriggers)

    private fun event(raw: String): SkinEvent? = when (raw.trim().lowercase()) {
        "song", "track", "change", "next" -> SkinEvent.Song
        "play", "resume" -> SkinEvent.Play
        "pause" -> SkinEvent.Pause
        "like" -> SkinEvent.Like
        "unlike" -> SkinEvent.Unlike
        "beat", "kick" -> SkinEvent.Beat
        "line", "lyric" -> SkinEvent.Line
        "queue" -> SkinEvent.Queue
        else -> null
    }

    /**
     * `"key"`, `"!key"`, `"key=value"`, `"key!=value"`, `"$key"`, or a built-in `"@playing"`, `"!@lyrics"` and so on.
     */
    fun condition(raw: String): SkinCondition? {
        val text = raw.trim().take(120)
        if (text.isEmpty()) return null
        val condition = when {
            "!=" in text -> text.indexOf("!=").let { at ->
                SkinCondition(clean(text.substring(0, at)), text.substring(at + 2).trim().take(60), negate = true)
            }
            "=" in text -> text.indexOf('=').let { at ->
                SkinCondition(clean(text.substring(0, at)), text.substring(at + 1).trim().take(60), negate = false)
            }
            text.startsWith("!") -> SkinCondition(clean(text.drop(1)), null, negate = true)
            else -> SkinCondition(clean(text), null, negate = false)
        }
        return condition.takeIf { ConditionKey.matches(it.key) }
    }

    private fun clean(raw: String): String = raw.trim().removePrefix("$").trim()

    /**
     * The motion of one block, read from its own object: `animate` (one animation or a list), `enter`, `states`,
     * `transition` and `on`. Animations are looping unless they say otherwise; an entrance plays once.
     */
    fun motion(o: JsonObject, library: Map<String, SkinKeyframes>): SkinMotion {
        val animate = o["animate"]
        val loops = ((animate as? JsonArray)?.toList() ?: listOfNotNull(animate)).take(MaxAnimations)
        val animations = loops.mapNotNull { loop ->
            (loop as? JsonObject)?.takeIf { "keyframes" in it }?.let { timeline(it, library, SkinRepeat.Loop, DefaultLoopMs) }
        }
        val enter = (o["enter"] as? JsonObject)?.takeIf { "keyframes" in it }
            ?.let { timeline(it, library, SkinRepeat.Once, DefaultEnterMs) }
            ?.let { it.copy(delayMs = it.delayMs.coerceAtMost(3_000), durationMs = it.durationMs.coerceIn(100, 5_000)) }
        val states = states(o["states"])
        val transition = transition(o["transition"]) ?: DefaultTransition.takeIf { states.isNotEmpty() }
        return SkinMotion(
            animations = animations,
            enter = enter,
            states = states,
            transition = transition,
            triggers = triggers(o["on"], library),
        )
    }

    // a ball dropped on the floor, settling in three bounces
    private val Bounce = Easing { t ->
        val n = 7.5625f
        val d = 2.75f
        when {
            t < 1f / d -> n * t * t
            t < 2f / d -> (t - 1.5f / d).let { n * it * it + 0.75f }
            t < 2.5f / d -> (t - 2.25f / d).let { n * it * it + 0.9375f }
            else -> (t - 2.625f / d).let { n * it * it + 0.984375f }
        }
    }

    // a spring let go: past the end and back a few times
    private val Elastic = Easing { t ->
        if (t <= 0f || t >= 1f) t else (2.0.pow(-10.0 * t) * sin((t * 10.0 - 0.75) * (2.0 * PI / 3.0)) + 1.0).toFloat()
    }

    private val NumberPattern = Regex("""-?\d+(?:\.\d+)?""")
    private val ConditionKey = Regex("@?[A-Za-z0-9_]{1,40}")

    const val MaxBlur = 60f
    private const val MaxLibrary = 24
    private const val MaxFrames = 24
    private const val MaxStates = 8
    private const val MaxTriggers = 7
    private const val MaxAnimations = 4
    private const val DefaultTransitionMs = 350
    private const val DefaultTriggerMs = 600
    private const val DefaultEnterMs = 600
    private const val DefaultLoopMs = 2000

    // JSON readers: a number or boolean written as text still counts, JSON null reads as missing
    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.number(name: String): Float? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.floatOrNull ?: it.contentOrNull?.trim()?.toFloatOrNull() }?.takeIf { it.isFinite() }

    private fun JsonObject.flag(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.booleanOrNull ?: it.contentOrNull?.trim()?.lowercase()?.toBooleanStrictOrNull() }
}
