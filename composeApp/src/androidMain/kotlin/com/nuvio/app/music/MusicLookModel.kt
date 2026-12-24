package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.pow

/*
 * The pure half of look modules: what a manifest may say, how every value is checked and clamped, which settings a
 * look may touch, how several looks stack, and how the value in use is worked out from the listener's own value plus
 * whatever the looks ask for. Nothing in here touches Android, Compose or a stored setting, so every rule can be
 * tested on its own. MusicLook.kt is the part that applies the result.
 */

/** Player style as a look module can name it. The names match [MusicPlayerStyle]. */
enum class LookPlayerStyle { COVER, TURNTABLE }

/** Player spacing as a look module can name it. The names match [MusicPlayerSpacing]. */
enum class LookSpacing { COMFORTABLE, COMPACT }

/** Blur level as a look module can name it. The names match [MotionBlur]. */
enum class LookBlur { OFF, LOW, FULL }

/**
 * The things a look may change, in the order they are listed to the listener. Each has one settings key, and those
 * keys are the whole allowlist a look is held to: nothing else is reachable, and the hard deny list (accounts,
 * tokens, backup, the Modules screen) still wins over any key.
 */
enum class MusicLookField(val settingKey: String) {
    ACCENT("look/accent"),
    CORNERS("look/corners"),
    BLUR("look/blur"),
    ANIMATION("look/animation"),
    PLAYER_STYLE("look/player_style"),
    PLAYER_SPACING("look/player_spacing"),
    FONT("look/font"),
}

object MusicLookKeys {
    /** Who registered these keys with [MusicModulePermissions]. */
    const val OWNER = "looks"

    /** Every settings key a look module may touch. */
    val ALL: Set<String> = MusicLookField.entries.map { it.settingKey }.toSet()
}

/** The safe ranges every number from a manifest is held to. */
object MusicLookLimits {
    const val CORNER_MIN = 0f
    const val CORNER_MAX = 2f
    const val SPEED_MIN = 0.5f
    const val SPEED_MAX = 2f

    /** Mochy writes cover rounding as 0 to 45; this much of it is a corner scale of 1. */
    const val COVER_RADIUS_MAX = 45f
    const val COVER_RADIUS_PER_SCALE = 12f

    /** An accent has to be readable on Music's black and charcoal; a darker one is lightened until it is (3:1). */
    const val MIN_ACCENT_LUMINANCE = 0.10

    /** Largest font file a look may bring. */
    const val MAX_FONT_BYTES = 8 * 1024 * 1024
}

/**
 * What one look module asks for. A null field is not asked for. Values here are already checked when they come from
 * [MusicLookParser]; [MusicLookResolver] checks them again, so a value built any other way is held to the same ranges.
 */
data class MusicLookValues(
    /** Opaque colour as 0xFFRRGGBB. */
    val accent: Int? = null,
    /** Multiplies the corner radius of covers, cards and panels. 1 is Nuvio's own. */
    val cornerScale: Float? = null,
    val blur: LookBlur? = null,
    /** Animation speed multiplier; 0 means animations off. */
    val speed: Float? = null,
    val playerStyle: LookPlayerStyle? = null,
    val playerSpacing: LookSpacing? = null,
    /** Path of the regular font file inside the module's own folder. */
    val fontPath: String? = null,
) {
    val isEmpty: Boolean
        get() = accent == null && cornerScale == null && blur == null && speed == null &&
            playerStyle == null && playerSpacing == null && fontPath == null

    fun has(field: MusicLookField): Boolean = when (field) {
        MusicLookField.ACCENT -> accent != null
        MusicLookField.CORNERS -> cornerScale != null
        MusicLookField.BLUR -> blur != null
        MusicLookField.ANIMATION -> speed != null
        MusicLookField.PLAYER_STYLE -> playerStyle != null
        MusicLookField.PLAYER_SPACING -> playerSpacing != null
        MusicLookField.FONT -> fontPath != null
    }

    /** These values with every number inside its range and every colour readable. Never changes the original. */
    fun sanitized(): MusicLookValues = copy(
        accent = accent?.let { MusicLookParser.readableAccent(it) },
        cornerScale = cornerScale?.takeIf { it.isFinite() }?.coerceIn(MusicLookLimits.CORNER_MIN, MusicLookLimits.CORNER_MAX),
        speed = speed?.takeIf { it.isFinite() && it >= 0f }?.let { if (it <= 0f) 0f else it.coerceIn(MusicLookLimits.SPEED_MIN, MusicLookLimits.SPEED_MAX) },
        fontPath = fontPath?.takeIf { MusicLookParser.isFontPath(it) },
    )
}

/** One enabled look module's values, with the module they came from. */
data class MusicLookLayer(val moduleId: String, val values: MusicLookValues)

/** The font the looks ask for and the module whose folder holds it. */
data class MusicLookFontRef(val moduleId: String, val path: String)

/**
 * What all enabled looks ask for together, after stacking. Nothing in here is the listener's own value: it is only
 * the overlay, and it is empty when no look is on.
 */
data class MusicLookOverlay(
    val values: MusicLookValues = MusicLookValues(),
    val font: MusicLookFontRef? = null,
    /** The fields some look is changing, in the listed order. */
    val changed: List<MusicLookField> = emptyList(),
) {
    companion object {
        val EMPTY = MusicLookOverlay()
    }
}

/** The listener's own saved values for the things a look can change. A look never writes these. */
data class MusicLookUserValues(
    val playerStyle: LookPlayerStyle = LookPlayerStyle.COVER,
    val playerSpacing: LookSpacing = LookSpacing.COMFORTABLE,
    val blur: LookBlur = LookBlur.FULL,
    /** The speed multiplier of the listener's own animation setting. */
    val speed: Float = 1f,
    /** The listener has no accent of their own: null is Nuvio's accent. */
    val accent: Int? = null,
    val cornerScale: Float = 1f,
)

/** What the app draws with: the listener's value, or a look's where one is on. A null accent is Nuvio's own. */
data class MusicLookEffectiveValues(
    val playerStyle: LookPlayerStyle,
    val playerSpacing: LookSpacing,
    val blur: LookBlur,
    val speed: Float,
    val accent: Int?,
    val cornerScale: Float,
    val font: MusicLookFontRef?,
)

object MusicLookResolver {
    /**
     * Stacks [layers] (earliest to latest module order) into one overlay. Per field the latest layer that sets it wins.
     * A field whose settings key [mayTouch] refuses is skipped, whatever the layers say. Every value is checked again
     * here. With no layers, or none that set anything, the overlay is empty.
     */
    fun resolve(layers: List<MusicLookLayer>, mayTouch: (String) -> Boolean): MusicLookOverlay {
        val clean = layers.map { it.copy(values = it.values.sanitized()) }
        fun <T> pick(field: MusicLookField, read: (MusicLookValues) -> T?): T? {
            if (!mayTouch(field.settingKey)) return null
            return clean.asReversed().firstNotNullOfOrNull { read(it.values) }
        }

        val fontLayer = if (mayTouch(MusicLookField.FONT.settingKey)) clean.lastOrNull { it.values.fontPath != null } else null
        val values = MusicLookValues(
            accent = pick(MusicLookField.ACCENT) { it.accent },
            cornerScale = pick(MusicLookField.CORNERS) { it.cornerScale },
            blur = pick(MusicLookField.BLUR) { it.blur },
            speed = pick(MusicLookField.ANIMATION) { it.speed },
            playerStyle = pick(MusicLookField.PLAYER_STYLE) { it.playerStyle },
            playerSpacing = pick(MusicLookField.PLAYER_SPACING) { it.playerSpacing },
            fontPath = fontLayer?.values?.fontPath,
        )
        val font = fontLayer?.let { MusicLookFontRef(it.moduleId, it.values.fontPath.orEmpty()) }
        return MusicLookOverlay(
            values = values,
            font = font,
            changed = MusicLookField.entries.filter { values.has(it) },
        )
    }

    /** The value in use for each field: the overlay's where a look sets it, the listener's own everywhere else. */
    fun effective(user: MusicLookUserValues, overlay: MusicLookOverlay): MusicLookEffectiveValues {
        val v = overlay.values.sanitized()
        return MusicLookEffectiveValues(
            playerStyle = v.playerStyle ?: user.playerStyle,
            playerSpacing = v.playerSpacing ?: user.playerSpacing,
            blur = v.blur ?: user.blur,
            speed = v.speed ?: user.speed,
            accent = v.accent ?: user.accent,
            cornerScale = v.cornerScale ?: user.cornerScale,
            font = overlay.font?.takeIf { v.fontPath != null },
        )
    }
}

/** Reads the look parts of a module's manifest.json. Unknown fields, and anything out of range or odd, are ignored. */
object MusicLookParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val HexColor = Regex("([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
    private val PlainNumber = Regex("-?[0-9]{1,6}(\\.[0-9]{1,6})?")

    /** The look values of a manifest's text; empty when it has none or is not readable. */
    fun parse(text: String): MusicLookValues {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject
            ?: return MusicLookValues()
        val look = table(root["look"])

        val accent = (look["accentcolor"] ?: look["accent"])?.let { parseAccent(it) }

        val cornerScale = look["cornerscale"]?.let { plainNumber(it) }
            ?.coerceIn(MusicLookLimits.CORNER_MIN, MusicLookLimits.CORNER_MAX)
            ?: (look["thumbnailcornerradius"] ?: look["coverrounding"])?.let { plainNumber(it) }?.let { radius ->
                (radius.coerceIn(0f, MusicLookLimits.COVER_RADIUS_MAX) / MusicLookLimits.COVER_RADIUS_PER_SCALE)
                    .coerceIn(MusicLookLimits.CORNER_MIN, MusicLookLimits.CORNER_MAX)
            }

        val blur = look["blurlevel"]?.let { parseBlur(it) } ?: look["blur"]?.let { raw ->
            when (bool(raw)) {
                true -> LookBlur.FULL
                false -> LookBlur.OFF
                null -> null
            }
        }

        val speed = when {
            bool(look["animations"]) == false -> 0f
            else -> look["animationspeed"]?.let { plainNumber(it) }?.coerceIn(MusicLookLimits.SPEED_MIN, MusicLookLimits.SPEED_MAX)
        }

        val playerStyle = look["playerstyle"]?.let { parsePlayerStyle(it) }
        val playerSpacing = look["playerspacing"]?.let { parseSpacing(it) }

        return MusicLookValues(
            accent = accent,
            cornerScale = cornerScale,
            blur = blur,
            speed = speed,
            playerStyle = playerStyle,
            playerSpacing = playerSpacing,
            fontPath = parseFont(root["font"]),
        )
    }

    /** A manifest's `look` as lower-case keys to plain text. Values that are not plain text or numbers are dropped. */
    private fun table(element: JsonElement?): Map<String, String> {
        val o = element as? JsonObject ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((key, value) in o) {
            val text = (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 }
                ?: continue
            out[key.trim().lowercase()] = text
        }
        return out
    }

    private fun bool(raw: String?): Boolean? = when (raw?.trim()?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    /** A plain decimal number only: no exponent, no suffix, no NaN or infinity. */
    internal fun plainNumber(raw: String?): Float? {
        val t = raw?.trim() ?: return null
        if (!PlainNumber.matches(t)) return null
        return t.toFloatOrNull()?.takeIf { it.isFinite() }
    }

    /**
     * `#RRGGBB` (the # is optional) or `#FFRRGGBB`. Any other length, any non-hex digit, or an alpha that is not
     * fully opaque is refused. A colour too dark to read on Music's black is lightened.
     */
    fun parseAccent(raw: String?): Int? {
        val text = raw?.trim()?.removePrefix("#") ?: return null
        if (!HexColor.matches(text)) return null
        val rgbDigits = if (text.length == 8) {
            if (!text.startsWith("FF", ignoreCase = true)) return null
            text.substring(2)
        } else {
            text
        }
        val rgb = rgbDigits.toInt(16)
        return readableAccent(rgb)
    }

    /** [argb] made opaque and, if it is too dark to read on black, lightened toward white until it is not. */
    internal fun readableAccent(argb: Int): Int {
        val rgb = argb and 0x00FFFFFF
        var step = 0
        var out = rgb
        while (relativeLuminance(out) < MusicLookLimits.MIN_ACCENT_LUMINANCE && step < LIFT_STEPS) {
            step++
            out = towardWhite(rgb, step)
        }
        return OPAQUE or out
    }

    private const val LIFT_STEPS = 20
    private const val OPAQUE = -0x1000000

    private fun towardWhite(rgb: Int, step: Int): Int {
        fun channel(shift: Int): Int {
            val c = (rgb shr shift) and 0xFF
            return c + (255 - c) * step / LIFT_STEPS
        }
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** WCAG relative luminance of an RGB colour, 0 (black) to 1 (white). */
    internal fun relativeLuminance(rgb: Int): Double {
        fun linear(shift: Int): Double {
            val c = ((rgb shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    private fun parseBlur(raw: String): LookBlur? = when (raw.trim().lowercase()) {
        "off", "none" -> LookBlur.OFF
        "low" -> LookBlur.LOW
        "full", "high" -> LookBlur.FULL
        else -> null
    }

    /** Mochy's Flagship and Classic players are a cover across the top, so they read as Cover; other styles are ignored. */
    private fun parsePlayerStyle(raw: String): LookPlayerStyle? = when (raw.trim().lowercase()) {
        "cover", "flagship", "classic" -> LookPlayerStyle.COVER
        "turntable" -> LookPlayerStyle.TURNTABLE
        else -> null
    }

    private fun parseSpacing(raw: String): LookSpacing? = when (raw.trim().lowercase()) {
        "comfortable" -> LookSpacing.COMFORTABLE
        "compact" -> LookSpacing.COMPACT
        else -> null
    }

    /** `"font": { "regular": "fonts/Sora-Regular.ttf" }` or the path as plain text. Only a safe .ttf or .otf path counts. */
    private fun parseFont(element: JsonElement?): String? {
        val raw = when (element) {
            is JsonObject -> (element["regular"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
            is JsonPrimitive -> element.takeIf { it !is JsonNull }?.contentOrNull
            else -> null
        } ?: return null
        val path = MusicModuleSecurity.safeRelativePath(raw.trim()) ?: return null
        return path.takeIf { isFontPath(it) }
    }

    internal fun isFontPath(path: String): Boolean {
        if (MusicModuleSecurity.safeRelativePath(path) != path) return false
        val ext = path.substringAfterLast('.', "").lowercase()
        return ext == "ttf" || ext == "otf"
    }
}
