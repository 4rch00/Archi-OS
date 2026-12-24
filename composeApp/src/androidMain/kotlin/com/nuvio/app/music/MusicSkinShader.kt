package com.nuvio.app.music

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * A theme module's own AGSL program: [file] is a module path to an `.agsl` text file, [uniforms] are fixed float
 * values, and [bindings] map a uniform name to a module setting key whose current value becomes that uniform.
 */
internal data class SkinShaderSource(
    val file: String,
    val uniforms: Map<String, Float>,
    val bindings: Map<String, String>,
)

/**
 * Checks an AGSL program before it is compiled. A program passes only when it is small, has a `main` function, has no
 * preprocessor includes or extensions, and every loop has a literal or `const` bound of at most 64 iterations, nested
 * at most 3 deep. `while` and `do` loops are refused outright because they have no bound to check.
 */
internal object MusicSkinShaderGuard {
    const val MaxBytes = 24 * 1024
    private const val MaxIterations = 64L
    private const val MaxNesting = 3
    private const val MaxCached = 32

    private val Comments = Regex("""/\*[\s\S]*?\*/|//[^\n]*""")
    private val ForbiddenDirective = Regex("""#\s*(include|extension)\b""")
    private val MainFunction = Regex("""\bmain\s*\(""")
    private val UnboundedKeyword = Regex("""\b(while|do)\b""")
    private val ConstInt = Regex("""\bconst\s+int\s+([A-Za-z_]\w*)\s*=\s*(-?\d+)\s*;""")
    private val ForStart = Regex("""\bfor\s*\(""")
    private val InitPart = Regex("""\s*(?:int\s+)?([A-Za-z_]\w*)\s*=\s*(-?\d+)\s*""")
    private val CondPart = Regex("""\s*([A-Za-z_]\w*)\s*(<=|<)\s*([A-Za-z_]\w*|-?\d+)\s*""")
    private val StepPart = Regex(
        """\s*(?:\+\+\s*([A-Za-z_]\w*)|([A-Za-z_]\w*)\s*\+\+|([A-Za-z_]\w*)\s*\+=\s*([1-9]\d{0,3}))\s*""",
    )

    private val cache = LinkedHashMap<String, Pair<Long, String?>>()

    /** True when the program may be compiled. */
    fun check(source: String): Boolean {
        if (source.toByteArray(Charsets.UTF_8).size >= MaxBytes) return false
        if (ForbiddenDirective.containsMatchIn(source)) return false
        val code = Comments.replace(source, " ")
        if (!MainFunction.containsMatchIn(code)) return false
        if (UnboundedKeyword.containsMatchIn(code)) return false
        val consts = ConstInt.findAll(code)
            .mapNotNull { m -> m.groupValues[2].toLongOrNull()?.let { m.groupValues[1] to it } }
            .toMap()
        val loops = ArrayList<IntRange>()
        for (m in ForStart.findAll(code)) {
            val open = m.range.last
            val close = matchingClose(code, open, '(', ')') ?: return false
            if (!loopCountOk(code.substring(open + 1, close), consts)) return false
            val end = loopBodyEnd(code, close + 1) ?: return false
            loops += m.range.first..end
        }
        for (i in loops.indices) {
            val enclosing = loops.indices.count { j ->
                j != i && loops[j].first < loops[i].first && loops[i].first <= loops[j].last
            }
            if (enclosing + 1 > MaxNesting) return false
        }
        return true
    }

    /**
     * The program text of a module's `.agsl` file, or null when the file is missing, too big or fails [check].
     * Kept per module, path and file time, so a file is read again only when it changes.
     */
    fun load(moduleId: String, path: String): String? {
        val file = MusicSkinHost.file(moduleId, path) ?: return null
        val stamp = file.lastModified()
        val key = "$moduleId/$path"
        synchronized(cache) {
            cache[key]?.let { (cachedStamp, cachedText) ->
                if (cachedStamp == stamp) return cachedText
            }
        }
        val text = if (file.length() >= MaxBytes) {
            null
        } else {
            runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { check(it) }
        }
        synchronized(cache) {
            cache[key] = stamp to text
            while (cache.size > MaxCached) cache.remove(cache.keys.first())
        }
        return text
    }

    /** Index of the bracket that closes the one at [openAt], or null when it never closes. */
    private fun matchingClose(code: String, openAt: Int, open: Char, close: Char): Int? {
        var depth = 0
        for (i in openAt until code.length) {
            when (code[i]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    /** Last index of a loop body: its closing brace, or the `;` ending a body without braces. */
    private fun loopBodyEnd(code: String, from: Int): Int? {
        var i = from
        while (i < code.length && code[i].isWhitespace()) i++
        if (i >= code.length) return null
        if (code.startsWith("for", i)) return null
        return if (code[i] == '{') {
            matchingClose(code, i, '{', '}')
        } else {
            code.indexOf(';', i).takeIf { it >= 0 }
        }
    }

    /** True when a `for` header counts up or down from a literal start to a literal or `const` bound in at most 64 steps. */
    private fun loopCountOk(header: String, consts: Map<String, Long>): Boolean {
        val parts = header.split(';')
        if (parts.size != 3) return false
        val init = InitPart.matchEntire(parts[0]) ?: return false
        val name = init.groupValues[1]
        val start = init.groupValues[2].toLongOrNull() ?: return false
        val cond = CondPart.matchEntire(parts[1]) ?: return false
        if (cond.groupValues[1] != name) return false
        val bound = cond.groupValues[3].toLongOrNull() ?: consts[cond.groupValues[3]] ?: return false
        val step = StepPart.matchEntire(parts[2]) ?: return false
        val stepName = (1..3).map { step.groupValues[it] }.first { it.isNotEmpty() }
        if (stepName != name) return false
        val by = step.groupValues[4].ifEmpty { "1" }.toLongOrNull() ?: return false
        if (by < 1L) return false
        val inclusive = if (cond.groupValues[2] == "<=") 1L else 0L
        val span = bound - start + inclusive
        val count = if (span <= 0L) 0L else (span + by - 1L) / by
        return count <= MaxIterations
    }
}

/**
 * Reads a `{"file": "shaders/x.agsl", "uniforms": {...}}` object. Numbers may be written as text and booleans as 1 or 0.
 * A string value starting with `$` is a binding to a module setting. Reserved names are dropped, the path must be a
 * safe relative path ending in `.agsl`, and at most 24 uniforms are kept. Returns null when the file is not usable.
 */
internal fun parseSkinShaderSource(o: JsonObject): SkinShaderSource? {
    val file = o.skinShaderString("file")
        ?.takeIf { it.length <= 200 }
        ?.let { MusicModuleSecurity.safeRelativePath(it) }
        ?: return null
    if (!file.endsWith(".agsl")) return null
    val fixed = LinkedHashMap<String, Float>()
    val bindings = LinkedHashMap<String, String>()
    val uniforms = o["uniforms"] as? JsonObject
    if (uniforms != null) {
        for ((name, value) in uniforms.entries) {
            if (fixed.size + bindings.size >= SkinShaderMaxUniforms) break
            if (!SkinShaderUniformName.matches(name) || name in SkinShaderReservedNames) continue
            val prim = value as? JsonPrimitive ?: continue
            val text = prim.contentOrNull?.trim() ?: continue
            if (text.startsWith('$')) {
                val key = text.substring(1).trim()
                if (SkinShaderSettingKey.matches(key)) bindings[name] = key
                continue
            }
            val number = prim.booleanOrNull?.let { if (it) 1f else 0f }
                ?: prim.floatOrNull?.takeIf { it.isFinite() }
                ?: text.toFloatOrNull()?.takeIf { it.isFinite() }
                ?: continue
            fixed[name] = number
        }
    }
    return SkinShaderSource(file = file, uniforms = fixed, bindings = bindings)
}

/** A shader drawn as a box among a module's blocks. [widthDp] null fills the width; [fallback] is the colour where shaders can't run. */
internal data class SkinShaderBlock(
    val source: SkinShaderSource,
    val widthDp: Float?,
    val heightDp: Float,
    val cornerDp: Float,
    val fallback: SkinColor?,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/**
 * Reads a `{"type": "shader", "shader": {...} or "file": "...", "width", "height", "corner", "fallback"}` block.
 * Returns null when no usable shader is named.
 */
internal fun parseSkinShaderBlock(o: JsonObject, place: SkinPlace): SkinShaderBlock? {
    val source = (o["shader"] as? JsonObject)?.let { parseSkinShaderSource(it) }
        ?: o.skinShaderString("file")?.let { parseSkinShaderSource(JsonObject(mapOf("file" to JsonPrimitive(it)))) }
        ?: return null
    val width = o.skinShaderNumber("width")?.takeIf { it > 0f }?.coerceIn(1f, 4000f)
    val height = (o.skinShaderNumber("height") ?: 160f).coerceIn(8f, 1200f)
    val corner = (o.skinShaderNumber("corner") ?: 0f).coerceIn(0f, 200f)
    val fallback = MusicSkinParser.color(o.skinShaderString("fallback"))
    return SkinShaderBlock(
        source = source,
        widthDp = width,
        heightDp = height,
        cornerDp = corner,
        fallback = fallback,
        place = place,
    )
}

/** Draws a shader block: its box clipped to the corner, the fallback colour where the shader can't run. */
@Composable
internal fun SkinShaderBlockContent(block: SkinShaderBlock, env: SkinEnv, modifier: Modifier) {
    val width = block.widthDp
    val box = modifier
        .then(if (width != null) Modifier.width(width.dp) else Modifier.fillMaxWidth())
        .height(block.heightDp.dp)
        .clip(RoundedCornerShape(block.cornerDp.dp))
    val duration = env.state.durationMs
    val progress = if (duration > 0L) (env.state.positionMs.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val fallbackColor = block.fallback.resolve(env, Color.Transparent)
    SkinShaderFill(
        moduleId = env.moduleId,
        source = block.source,
        values = env.values,
        isPlaying = env.state.isPlaying,
        progress = progress,
        modifier = box,
    ) {
        Spacer(box.background(fallbackColor))
    }
}

/**
 * A module's AGSL program drawn as a fill of [modifier]'s box. Uniforms are set while drawing, from a clock that only
 * the draw phase reads, so the shader moves without recomposing. Falls back to [fallback] below Android 13, when the
 * file is missing or refused by [MusicSkinShaderGuard], or when the program does not compile. Never throws.
 */
@Composable
internal fun SkinShaderFill(
    moduleId: String,
    source: SkinShaderSource,
    values: Map<String, String>,
    isPlaying: Boolean,
    progress: Float,
    modifier: Modifier,
    fallback: @Composable () -> Unit,
) {
    val stamp = MusicSkinHost.file(moduleId, source.file)?.lastModified() ?: 0L
    val text = remember(moduleId, source.file, stamp) { MusicSkinShaderGuard.load(moduleId, source.file) }
    if (text == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        fallback()
        return
    }
    SkinShaderRuntimeFill(text, source, values, isPlaying, progress, modifier, fallback)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun SkinShaderRuntimeFill(
    text: String,
    source: SkinShaderSource,
    values: Map<String, String>,
    isPlaying: Boolean,
    progress: Float,
    modifier: Modifier,
    fallback: @Composable () -> Unit,
) {
    val shader = remember(text) { compileSkinRuntimeShader(text) }
    if (shader == null) {
        fallback()
        return
    }
    val brush = remember(shader) { ShaderBrush(shader) }
    val motion = LocalMotionScale.current
    val playingNow = rememberUpdatedState(isPlaying)
    val motionNow = rememberUpdatedState(motion)
    val progressNow = rememberUpdatedState(progress)
    val valuesNow = rememberUpdatedState(values)
    // seconds of shader time; advances only while the song plays and motion is on, and is read only in the draw phase
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(shader) {
        var last = -1L
        while (true) {
            withFrameNanos { now ->
                val speed = motionNow.value
                if (last >= 0L && playingNow.value && speed > 0f) {
                    clock.floatValue += (now - last) / 1_000_000_000f * speed
                }
                last = now
            }
        }
    }
    Spacer(
        modifier.drawBehind {
            applySkinUniforms(
                shader = shader,
                source = source,
                values = valuesNow.value,
                playing = playingNow.value,
                progress = progressNow.value,
                time = clock.floatValue,
            )
            drawRect(brush)
        },
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun compileSkinRuntimeShader(text: String): RuntimeShader? =
    try {
        RuntimeShader(text)
    } catch (e: Exception) {
        null
    }

// the built-in uniforms first, then the module's fixed values and its setting bindings; a name the program doesn't declare is skipped
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun DrawScope.applySkinUniforms(
    shader: RuntimeShader,
    source: SkinShaderSource,
    values: Map<String, String>,
    playing: Boolean,
    progress: Float,
    time: Float,
) {
    try {
        shader.setFloatUniform("size", size.width, size.height)
    } catch (e: IllegalArgumentException) {
        // not declared by this program
    }
    try {
        shader.setFloatUniform("resolution", size.width, size.height)
    } catch (e: IllegalArgumentException) {
        // not declared by this program
    }
    skinSetFloat(shader, "time", time)
    skinSetFloat(shader, "progress", progress)
    skinSetFloat(shader, "playing", if (playing) 1f else 0f)
    for ((name, value) in source.uniforms) skinSetFloat(shader, name, value)
    for ((name, key) in source.bindings) {
        val value = skinShaderSettingFloat(values[key]) ?: continue
        skinSetFloat(shader, name, value)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun skinSetFloat(shader: RuntimeShader, name: String, value: Float) {
    try {
        shader.setFloatUniform(name, value)
    } catch (e: IllegalArgumentException) {
        // not declared by this program
    }
}

/** A setting value as a float: booleans become 1 or 0, numbers pass through, anything else is null. */
private fun skinShaderSettingFloat(raw: String?): Float? {
    val text = raw?.trim()?.lowercase().orEmpty()
    return when (text) {
        "" -> null
        "true", "on", "yes" -> 1f
        "false", "off", "no" -> 0f
        else -> text.toFloatOrNull()?.takeIf { it.isFinite() }
    }
}

private const val SkinShaderMaxUniforms = 24
private val SkinShaderUniformName = Regex("""[A-Za-z_][A-Za-z0-9_]{0,40}""")
private val SkinShaderSettingKey = Regex("""[A-Za-z0-9_]{1,60}""")
private val SkinShaderReservedNames = setOf("size", "time", "progress", "playing", "resolution")

private fun JsonObject.skinShaderString(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.skinShaderNumber(name: String): Float? {
    val prim = this[name] as? JsonPrimitive ?: return null
    return (prim.floatOrNull ?: prim.contentOrNull?.trim()?.toFloatOrNull())?.takeIf { it.isFinite() }
}
