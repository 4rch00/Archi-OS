package com.nuvio.app.music

/**
 * What a theme module's `player`, `appBackground` and `settings` parts say, once read ([MusicSkinParser]) and checked.
 * It describes a layout; it never holds code. Every number is already inside a safe range, every path is a plain
 * relative path inside the module's own folder, and a block the app does not know is simply left out.
 */

/** A colour a skin names: a fixed one, one of the player's own tones, or one the listener picks in the module's settings. */
internal sealed interface SkinColor {
    data class Fixed(val argb: Int) : SkinColor
    data object Ink : SkinColor
    data object InkSoft : SkinColor
    /** The colour taken from the song's cover. */
    data object Cover : SkinColor
    /** The listener's accent. */
    data object Accent : SkinColor
    /** `"$key|#fallback"`: the module setting [key] while it holds a colour, [fallback] otherwise. */
    data class Setting(val key: String, val fallback: SkinColor) : SkinColor
}

internal enum class SkinAlign { Start, Center, End }

internal enum class SkinCoverShape { Circle, Square, Rounded }

/** How a block's text is drawn. A null field keeps the player's own value. */
internal data class SkinText(
    val sizeSp: Float? = null,
    val weight: Int? = null,
    val color: SkinColor? = null,
    val align: SkinAlign? = null,
    val upper: Boolean = false,
    val letterSpacingEm: Float = 0f,
    val wrap: Boolean = false,
    val maxLines: Int? = null,
)

/**
 * Where a block sits and how it is shown: a shift from where the layout puts it, a turn, a size, a condition and the
 * motion it plays.
 */
internal data class SkinPlace(
    val x: Float = 0f,
    val y: Float = 0f,
    val rotate: Float = 0f,
    val widthDp: Float? = null,
    val heightDp: Float? = null,
    val opacity: Float = 1f,
    /** The block shows only while this holds; null shows it always. */
    val condition: SkinCondition? = null,
    /** The animations, entrance, states and event animations the block plays; [SkinMotion.None] for a still block. */
    val motion: SkinMotion = SkinMotion.None,
)

internal enum class SkinProgressStyle { Line, Thick, Wave, Dot }

internal enum class SkinControlStyle { Plain, Pill, Circle }

internal sealed interface SkinBlock {
    val place: SkinPlace

    data class Title(val text: SkinText, override val place: SkinPlace = SkinPlace()) : SkinBlock
    data class Artist(val text: SkinText, override val place: SkinPlace = SkinPlace()) : SkinBlock
    data class Album(val text: SkinText, override val place: SkinPlace = SkinPlace()) : SkinBlock
    data class Label(val value: String, val text: SkinText, override val place: SkinPlace = SkinPlace()) : SkinBlock

    data class Cover(
        val shape: SkinCoverShape,
        /** Width as a share of the layout's width, used when [place] does not fix it in dp. */
        val sizeFraction: Float,
        val spin: Boolean,
        val spinSpeed: Float,
        /** A picture drawn around the cover, as a module path. */
        val frame: String?,
        val shadow: Boolean,
        val cornerDp: Float,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Image(
        val path: String,
        val fit: Boolean,
        val tint: SkinColor?,
        val blurDp: Float,
        val cornerDp: Float,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Controls(
        val sizeDp: Float,
        val style: SkinControlStyle,
        val color: SkinColor?,
        val icon: SkinColor?,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Progress(
        val style: SkinProgressStyle,
        val color: SkinColor?,
        val track: SkinColor?,
        val times: Boolean,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    /** One of the player's own actions (`playpause`, `next`, `prev`, `shuffle`, `repeat`, `like`, `queue`, `lyrics`, ...). */
    data class Button(
        val action: String,
        val sizeDp: Float,
        val fill: SkinColor?,
        val color: SkinColor?,
        val image: String?,
        val imageOn: String?,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Lyrics(
        val heightDp: Float?,
        val sizeSp: Float?,
        val color: SkinColor?,
        val active: SkinColor?,
        val align: SkinAlign?,
        val activeScale: Float,
        val linesAbove: Int,
        val pastOpacity: Float,
        val nextOpacity: Float,
        val edgeFade: Boolean,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Queue(
        val limit: Int,
        val covers: Boolean,
        val coverSizeDp: Float,
        val color: SkinColor?,
        val artistColor: SkinColor?,
        val cornerDp: Float,
        val sizeSp: Float?,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Visualizer(
        val style: String,
        val color: SkinColor?,
        val heightDp: Float,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Space(val sizeDp: Float, val grow: Boolean, override val place: SkinPlace = SkinPlace()) : SkinBlock

    data class Row(val blocks: List<SkinBlock>, val gapDp: Float, override val place: SkinPlace = SkinPlace()) : SkinBlock

    data class Column(val blocks: List<SkinBlock>, val gapDp: Float, override val place: SkinPlace = SkinPlace()) : SkinBlock

    /** Blocks laid over one another, each placed with its own x and y; [heightDp] fixes the stack's height. */
    data class Stack(
        val blocks: List<SkinBlock>,
        val heightDp: Float?,
        val align: SkinAlign,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class Scroll(val blocks: List<SkinBlock>, val gapDp: Float, override val place: SkinPlace = SkinPlace()) : SkinBlock

    data class Box(
        val blocks: List<SkinBlock>,
        val fill: SkinColor?,
        val stroke: SkinColor?,
        val strokeDp: Float,
        val cornerDp: Float,
        val paddingDp: Float,
        val gapDp: Float,
        val glass: Boolean,
        val action: String?,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock

    data class BottomBar(
        val fill: SkinColor?,
        val color: SkinColor?,
        val cornerDp: Float,
        val heightDp: Float,
        val glass: Boolean,
        /** "pills" (Lyrics and Queue buttons), "cards" (the sung line and what is next) or "volume". */
        val style: String = "cards",
        val gapDp: Float = 10f,
        override val place: SkinPlace = SkinPlace(),
    ) : SkinBlock
}

/** One layer behind a layout or behind the whole app. The first layer in a list is at the back. */
internal sealed interface SkinBackground {
    val opacity: Float

    data class Image(val path: String, override val opacity: Float, val blurDp: Float = 0f) : SkinBackground
    data class Color(val color: SkinColor, override val opacity: Float) : SkinBackground
    /** The cover of the song playing, blurred and dimmed. */
    data class CoverBlur(val blurDp: Float, val dim: Float, override val opacity: Float) : SkinBackground
    data class Gradient(val colors: List<SkinColor>, val angleDeg: Float, override val opacity: Float) : SkinBackground
}

internal data class SkinPlayer(
    val name: String,
    val background: List<SkinBackground>,
    /** Darkening over the background, 0 to 0.9. */
    val dim: Float,
    val paddingDp: Float,
    val align: SkinAlign,
    val header: List<SkinBlock>,
    val blocks: List<SkinBlock>,
    /** True when the whole layout scrolls. */
    val scroll: Boolean,
    /** The player's customise sheet: the module settings it offers, or null for none. */
    val customise: SkinCustomise? = null,
    /** Sub-styles of this player, each a whole player with a few things changed. */
    val variants: List<SkinVariant> = emptyList(),
)

/** One choice in a module setting. [look] holds look values the module wants while this choice is picked. */
internal data class SkinOption(
    val value: String,
    val label: String,
    val description: String?,
    val look: MusicLookValues?,
)

internal enum class SkinSettingType { Select, Toggle, Color, Slider }

internal data class SkinSetting(
    val key: String,
    val label: String,
    val type: SkinSettingType,
    val default: String,
    val options: List<SkinOption>,
    val min: Float = 0f,
    val max: Float = 1f,
)

/** The look parts beyond [MusicLookValues] that a theme asks for. */
internal data class SkinLookExtras(
    val pureBlack: Boolean = false,
    val dynamicTheme: Boolean = false,
    val lyricsMotionStyle: String? = null,
    val blurStrengthDp: Float? = null,
    val progressiveBlur: Boolean = false,
)

/** Everything a theme module adds beyond the basic look: a player layout, app background layers and its own settings. */
internal data class SkinModule(
    val moduleId: String,
    val name: String,
    val player: SkinPlayer?,
    val appBackground: List<SkinBackground>,
    val settings: List<SkinSetting>,
    val extras: SkinLookExtras,
    /** Where the module's font is used: `"app"` for everywhere, `"player"` for its player only. */
    val fontScope: String?,
    /** The module's whole-app `theme` object; the default sets nothing. */
    val theme: SkinTheme = SkinTheme(),
    /** The look's mini player: blocks in a row over the pill, or null for Music's own mini player. */
    val mini: SkinPlayer? = null,
    /** The look's sheet colours and shape for the More and song menus, or null for Music's own. */
    val sheet: SkinSheetLook? = null,
    /** The look's menu tile colours and shape for the More sheet and song menu, or null for Music's own. */
    val menu: SkinMenuLook? = null,
) {
    val isEmpty: Boolean
        get() = player == null && appBackground.isEmpty() && settings.isEmpty() && extras == SkinLookExtras() && !theme.isSet &&
            mini == null && sheet == null && menu == null
}
