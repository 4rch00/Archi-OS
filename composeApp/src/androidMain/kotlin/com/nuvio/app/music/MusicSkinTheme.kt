package com.nuvio.app.music

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/** The corners a whole-app theme asks for: the app's own rounding, or square everywhere. */
internal enum class SkinCorners { Default, Square }

/** How a tap is drawn: the app's soft highlight, or a flat square that flickers out. */
internal enum class SkinPressStyle { Default, Flicker }

/** The page motion a whole-app theme asks for: the app's slides and springs, or stepped transitions. */
internal enum class SkinMotionStyle { Default, Flicker, Glitch }

/** The colours a whole-app theme lays over the app's dark ones. A null colour keeps the app's own. */
internal data class SkinThemeColors(
    val background: SkinColor? = null,
    val surface: SkinColor? = null,
    val ink: SkinColor? = null,
    val muted: SkinColor? = null,
    val accent: SkinColor? = null,
    val line: SkinColor? = null,
    val press: SkinColor? = null,
)

/** A tap effect, and the condition that switches it off when present. */
internal data class SkinThemePress(val style: SkinPressStyle = SkinPressStyle.Default, val condition: SkinCondition? = null)

/** The page motion, its frame rate for stepped styles, and the condition that switches it off when present. */
internal data class SkinThemeMotion(
    val style: SkinMotionStyle = SkinMotionStyle.Default,
    val fps: Int? = null,
    val condition: SkinCondition? = null,
)

/** Dropdown menus and chevrons: outlined with pure lines, with the chevron text the theme chooses. */
internal data class SkinDropdown(
    val outlined: Boolean = false,
    val chevron: String? = null,
    val chevronOpen: String? = null,
    val condition: SkinCondition? = null,
)

/**
 * The `theme` object of a module: one block that restyles every screen the app draws itself. It is data only; the
 * screens read it from [MusicSkinHost.theme]. The default value means the theme sets nothing.
 */
internal data class SkinTheme(
    val corners: SkinCorners = SkinCorners.Default,
    /** Outline width in dp, 0 to 4. Above 0, switches, chips, cards and the bars are drawn as a line. */
    val outlineDp: Float = 0f,
    val colors: SkinThemeColors = SkinThemeColors(),
    val press: SkinThemePress = SkinThemePress(),
    val motion: SkinThemeMotion = SkinThemeMotion(),
    /** False turns off frosted glass, progressive blur, element blur, cover blur and backdrop blur. */
    val blur: Boolean = true,
    /** False turns off the colours taken from covers on playlists, albums, artists and the home screen. */
    val coverTint: Boolean = true,
    /** True hides the app's top and screen title bars. */
    val topBarHidden: Boolean = false,
    val dropdown: SkinDropdown = SkinDropdown(),
    /** The lyrics page style (`"terminal"`) or null for the app's own. */
    val lyricsStyle: String? = null,
    /** The queue style (`"tree"`) or null for the app's own. */
    val queueStyle: String? = null,
    /** The detail page layout (`"terminal"` or `"compact"`) or null for the app's own. */
    val detailLayout: String? = null,
) {
    /** True when the theme sets anything at all. */
    val isSet: Boolean get() = this != SkinTheme()
}

/** Reads a module's `theme` object. Forgiving: a word or a boolean written as text still counts, and an unknown value keeps the app's own look. */
internal object MusicSkinTheme {
    fun parse(element: JsonElement?): SkinTheme {
        val o = element as? JsonObject ?: return SkinTheme()
        val tintFlag = o.flag("coverTint") ?: (o["coverTint"] as? JsonObject)?.flag("tint") ?: o.flag("tint")
        return SkinTheme(
            corners = if (o.text("corners")?.lowercase() == "square") SkinCorners.Square else SkinCorners.Default,
            outlineDp = (o.number("outline") ?: 0f).coerceIn(0f, 4f),
            colors = colors(o["colors"] as? JsonObject),
            press = press(o["press"]),
            motion = motion(o["motion"]),
            blur = o.flag("blur") ?: true,
            coverTint = tintFlag ?: true,
            topBarHidden = o.text("topBar")?.lowercase() == "hidden" || o.flag("hideTopBar") == true,
            dropdown = dropdown(o["dropdown"]),
            lyricsStyle = styleName(o["lyrics"]),
            queueStyle = styleName(o["queue"]),
            detailLayout = o.text("detailLayout")?.lowercase()?.take(16),
        )
    }

    private fun colors(o: JsonObject?): SkinThemeColors {
        if (o == null) return SkinThemeColors()
        fun colour(name: String): SkinColor? = o.text(name)?.let { MusicSkinParser.color(it) }
        return SkinThemeColors(
            background = colour("background"),
            surface = colour("surface"),
            ink = colour("ink"),
            muted = colour("muted"),
            accent = colour("accent"),
            line = colour("line"),
            press = colour("press"),
        )
    }

    private fun press(element: JsonElement?): SkinThemePress {
        val style = when (styleName(element)) {
            "flicker" -> SkinPressStyle.Flicker
            else -> SkinPressStyle.Default
        }
        return SkinThemePress(style, condition(element))
    }

    private fun motion(element: JsonElement?): SkinThemeMotion {
        val style = when (styleName(element)) {
            "flicker" -> SkinMotionStyle.Flicker
            "glitch" -> SkinMotionStyle.Glitch
            else -> SkinMotionStyle.Default
        }
        val fps = (element as? JsonObject)?.number("fps")?.toInt()?.coerceIn(1, 60)
        return SkinThemeMotion(style, fps, condition(element))
    }

    private fun dropdown(element: JsonElement?): SkinDropdown {
        val o = element as? JsonObject
        val style = styleName(element)
        return SkinDropdown(
            outlined = style == "outlined",
            chevron = o?.text("chevron")?.take(8),
            chevronOpen = o?.text("chevronOpen")?.take(8),
            condition = condition(element),
        )
    }

    /** A style word: a plain string, or the `style` field of an object. Lowercased and short. */
    private fun styleName(element: JsonElement?): String? = when (element) {
        is JsonObject -> element.text("style")?.lowercase()?.take(16)
        is JsonPrimitive -> element.takeUnless { it is JsonNull }?.contentOrNull?.trim()?.lowercase()?.take(16)?.takeIf { it.isNotEmpty() }
        else -> null
    }

    /** The `when` of an object form, read as a condition the same way a block's `when` is. */
    private fun condition(element: JsonElement?): SkinCondition? =
        (element as? JsonObject)?.text("when")?.let(MusicSkinAnimationParser::condition)

    private fun JsonObject.text(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.number(name: String): Float? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.floatOrNull ?: it.contentOrNull?.trim()?.toFloatOrNull() }?.takeIf { it.isFinite() }

    private fun JsonObject.flag(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.booleanOrNull ?: it.contentOrNull?.trim()?.lowercase()?.toBooleanStrictOrNull() }
}
