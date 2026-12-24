package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * Reads the layout parts of a theme module's manifest: the `player` layout, the `appBackground` layers, the module's
 * own `settings` and the extra look keys. Forgiving like the look reader: a number written as text still counts, an
 * unknown block or key is left out, every number is held to a safe range and every path to a plain relative path
 * inside the module's own folder. Nothing here can run code.
 */
internal object MusicSkinParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val MAX_BLOCKS = 80
    private const val MAX_DEPTH = 6
    private const val MAX_LAYERS = 8
    private const val MAX_SETTINGS = 24
    private const val MAX_OPTIONS = 24

    /** The skin parts of a manifest's text, or null when it has none. */
    fun parse(moduleId: String, text: String): SkinModule? {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject
            ?: return null
        val look = root["look"] as? JsonObject
        val font = root["font"] as? JsonObject
        val module = SkinModule(
            moduleId = moduleId,
            name = root.str("name")?.take(60) ?: moduleId,
            player = root["player"]?.let { player(it) },
            appBackground = backgrounds(root["appBackground"]),
            settings = settings(root["settings"]),
            extras = SkinLookExtras(
                pureBlack = look?.bool("pureBlack") ?: false,
                dynamicTheme = look?.bool("dynamicTheme") ?: false,
                lyricsMotionStyle = look?.str("lyricsMotionStyle")?.take(24),
                blurStrengthDp = look?.num("blurStrengthPx")?.coerceIn(0f, 80f),
                progressiveBlur = look?.bool("enableProgressiveBlur") ?: false,
            ),
            fontScope = font?.str("scope")?.lowercase()?.take(12),
            theme = MusicSkinTheme.parse(root["theme"]),
            mini = MusicSkinPages.mini(root["mini"]),
            sheet = MusicSkinPages.sheet(root["sheet"]),
            menu = MusicSkinPages.menu(root["menu"]) ?: MusicSkinPages.menu(root["menuStyle"])
                ?: MusicSkinPages.menu((root["player"] as? JsonObject)?.get("menuStyle")),
        )
        return module.takeUnless { it.isEmpty }
    }

    /** A layout read from one JSON object, as the look's mini player is; null when it has no block Music knows. */
    internal fun playerLayout(element: JsonElement): SkinPlayer? = player(element)

    // ---- the player ----

    private fun player(element: JsonElement): SkinPlayer? {
        val o = element as? JsonObject ?: return null
        // the player's named keyframes, which its blocks' animations and entrances can name
        val library = MusicSkinAnimationParser.library(o["keyframes"])
        val sheet = MusicSkinStyles.sheet(o["styles"])
        val blocks = blocks(MusicSkinStyles.styled(o["blocks"], sheet), 0, library)
        if (blocks.isEmpty()) return null
        val layers = backgrounds(o["background"])
        return SkinPlayer(
            name = o.str("name")?.take(40) ?: "",
            background = layers,
            dim = (o.num("dim") ?: layers.firstNotNullOfOrNull { (it as? SkinBackground.CoverBlur)?.dim } ?: 0f).coerceIn(0f, 0.9f),
            paddingDp = (o.num("padding") ?: 24f).coerceIn(0f, 64f),
            align = align(o.str("align")) ?: SkinAlign.Center,
            header = blocks(MusicSkinStyles.styled(o["header"], sheet), 1, library).take(6),
            blocks = blocks,
            scroll = o.bool("scroll") ?: false,
            customise = MusicSkinStyles.customise(o["customise"]),
            variants = MusicSkinStyles.variants(o) { player(it) },
        )
    }

    private fun blocks(element: JsonElement?, depth: Int, library: Map<String, SkinKeyframes>): List<SkinBlock> {
        if (depth > MAX_DEPTH) return emptyList()
        val list = element as? JsonArray ?: return emptyList()
        return list.asSequence().take(MAX_BLOCKS)
            .mapNotNull { (it as? JsonObject)?.let { o -> block(o, depth, library) } }
            .toList()
    }

    private fun block(o: JsonObject, depth: Int, library: Map<String, SkinKeyframes>): SkinBlock? {
        val type = o.str("type")?.lowercase()?.replace("_", "") ?: return null
        val place = place(o, library)
        return when (type) {
            "title" -> SkinBlock.Title(text(o), place)
            "artist" -> SkinBlock.Artist(text(o), place)
            "album" -> SkinBlock.Album(text(o), place)
            "text", "label" -> SkinBlock.Label(o.str("text")?.take(120) ?: o.str("value")?.take(120) ?: return null, text(o), place)
            "cover" -> SkinBlock.Cover(
                shape = when (o.str("shape")?.lowercase()) {
                    "square" -> SkinCoverShape.Square
                    "rounded", "round" -> SkinCoverShape.Rounded
                    else -> SkinCoverShape.Circle
                },
                sizeFraction = (o.num("size") ?: 0.7f).let { if (it > 1f) it / 100f else it }.coerceIn(0.1f, 1f),
                spin = o.bool("spin") ?: false,
                spinSpeed = (o.num("spinSpeed") ?: 1f).coerceIn(0.05f, 4f),
                frame = path(o.str("frame")),
                shadow = o.bool("shadow") ?: false,
                cornerDp = (o.num("corner") ?: 24f).coerceIn(0f, 80f),
                place = place,
            )
            "image" -> SkinBlock.Image(
                path = path(o.str("image")) ?: return null,
                fit = o.bool("fit") ?: (o.str("fit")?.lowercase() == "fit"),
                tint = color(o.str("tint")),
                blurDp = (o.num("blur") ?: 0f).coerceIn(0f, 60f),
                cornerDp = (o.num("corner") ?: 0f).coerceIn(0f, 80f),
                place = place,
            )
            "controls" -> SkinBlock.Controls(
                sizeDp = (o.num("size") ?: 56f).coerceIn(24f, 96f),
                style = when (o.str("style")?.lowercase()) {
                    "pill" -> SkinControlStyle.Pill
                    "circle", "round" -> SkinControlStyle.Circle
                    else -> SkinControlStyle.Plain
                },
                color = color(o.str("color")),
                icon = color(o.str("icon")),
                place = place,
            )
            "progress" -> SkinBlock.Progress(
                style = when (o.str("style")?.lowercase()) {
                    "thick" -> SkinProgressStyle.Thick
                    "wave" -> SkinProgressStyle.Wave
                    "dot" -> SkinProgressStyle.Dot
                    "pill" -> SkinProgressStyle.Thick
                    else -> SkinProgressStyle.Line
                },
                color = color(o.str("color")),
                track = color(o.str("track")),
                times = o.bool("times") ?: true,
                place = place,
            )
            "button" -> SkinBlock.Button(
                action = SkinButtonTargets.canonical(o.str("action")) ?: return null,
                sizeDp = (o.num("size") ?: 44f).coerceIn(20f, 96f),
                fill = color(o.str("fill")),
                color = color(o.str("color")),
                image = path(o.str("image")),
                imageOn = path(o.str("imageOn")),
                place = place,
            )
            "lyrics" -> SkinBlock.Lyrics(
                heightDp = o.num("height")?.coerceIn(60f, 900f),
                sizeSp = o.num("size")?.coerceIn(10f, 64f),
                color = color(o.str("color")),
                active = color(o.str("active")),
                align = align(o.str("align")),
                activeScale = (o.num("activeScale") ?: 1.08f).coerceIn(1f, 1.6f),
                linesAbove = (o.num("linesAbove") ?: 1f).toInt().coerceIn(0, 6),
                pastOpacity = (o.num("pastOpacity") ?: 0.4f).coerceIn(0f, 1f),
                nextOpacity = (o.num("nextOpacity") ?: 0.5f).coerceIn(0f, 1f),
                edgeFade = o.bool("edgeFade") ?: true,
                place = place,
            )
            "queue" -> SkinBlock.Queue(
                limit = (o.num("limit") ?: 5f).toInt().coerceIn(1, 30),
                covers = o.bool("covers") ?: true,
                coverSizeDp = (o.num("coverSize") ?: 40f).coerceIn(20f, 96f),
                color = color(o.str("color")),
                artistColor = color(o.str("artistColor")),
                cornerDp = (o.num("corner") ?: 10f).coerceIn(0f, 40f),
                sizeSp = o.num("size")?.coerceIn(10f, 40f),
                place = place,
            )
            "visualizer" -> SkinBlock.Visualizer(
                style = o.str("style")?.lowercase()?.take(16)?.let(::skinVisualizerStyleAlias) ?: "bars",
                color = color(o.str("color")),
                heightDp = (o.num("height") ?: 48f).coerceIn(12f, 240f),
                place = place,
            )
            "space" -> SkinBlock.Space(
                sizeDp = (o.num("size") ?: 12f).coerceIn(0f, 400f),
                grow = o.bool("grow") ?: false,
                place = place,
            )
            "row" -> SkinBlock.Row(blocks(o["blocks"], depth + 1, library), (o.num("gap") ?: 8f).coerceIn(0f, 64f), place)
            "column" -> SkinBlock.Column(blocks(o["blocks"], depth + 1, library), (o.num("gap") ?: 8f).coerceIn(0f, 64f), place)
            "stack" -> SkinBlock.Stack(
                blocks = blocks(o["blocks"], depth + 1, library),
                heightDp = o.num("height")?.coerceIn(20f, 900f),
                align = align(o.str("align")) ?: SkinAlign.Center,
                place = place,
            )
            "scroll" -> SkinBlock.Scroll(blocks(o["blocks"], depth + 1, library), (o.num("gap") ?: 0f).coerceIn(0f, 64f), place)
            "box" -> SkinBlock.Box(
                blocks = skinBoxRow(o, blocks(o["blocks"], depth + 1, library)),
                fill = color(o.str("fill")),
                stroke = color(o.str("strokeColor")),
                strokeDp = (o.num("stroke") ?: 0f).coerceIn(0f, 8f),
                cornerDp = (o.num("corner") ?: 0f).coerceIn(0f, 80f),
                paddingDp = (o.num("padding") ?: 0f).coerceIn(0f, 64f),
                gapDp = (o.num("gap") ?: 0f).coerceIn(0f, 64f),
                glass = o.bool("glass") ?: ((o.num("glass") ?: 0f) > 0f),
                action = SkinButtonTargets.canonical(o.str("action")),
                place = place,
            )
            "bottombar" -> SkinBlock.BottomBar(
                fill = color(o.str("fill")),
                color = color(o.str("color")),
                cornerDp = (o.num("corner") ?: 28f).coerceIn(0f, 60f),
                heightDp = (o.num("height") ?: 72f).coerceIn(40f, 160f),
                glass = o.bool("glass") ?: ((o.num("glass") ?: 0f) > 0f),
                style = when (o.str("style")?.lowercase()) {
                    "pills", "pill", "buttons" -> "pills"
                    "volume" -> "volume"
                    else -> "cards"
                },
                gapDp = (o.num("gap") ?: 10f).coerceIn(0f, 40f),
                place = place,
            )
            "shader" -> parseSkinShaderBlock(skinShaderObject(o), place)
            "time" -> parseSkinTimeBlock(skinTimeObject(o), place)
            "path" -> parseSkinPathBlock(o, place)
            else -> parseSkinExtraBlock(type, o, place)
        }
    }

    private fun place(o: JsonObject, library: Map<String, SkinKeyframes>): SkinPlace = SkinPlace(
        x = (o.num("x") ?: 0f).coerceIn(-600f, 600f),
        y = (o.num("y") ?: 0f).coerceIn(-900f, 900f),
        rotate = (o.num("rotate") ?: 0f).coerceIn(-360f, 360f),
        widthDp = o.num("width")?.coerceIn(0f, 900f),
        heightDp = o.num("height")?.coerceIn(0f, 1200f),
        opacity = (o.num("opacity") ?: 1f).coerceIn(0f, 1f),
        condition = o.str("when")?.let(MusicSkinAnimationParser::condition),
        motion = MusicSkinAnimationParser.motion(o, library),
    )

    private fun text(o: JsonObject): SkinText = SkinText(
        sizeSp = o.num("size")?.coerceIn(8f, 96f),
        weight = weight(o.str("weight")),
        color = color(o.str("color")),
        align = align(o.str("align")),
        upper = o.bool("upper") ?: false,
        letterSpacingEm = (o.num("spacing") ?: 0f).coerceIn(-0.2f, 1f),
        wrap = o.bool("wrap") ?: false,
        maxLines = o.num("lines")?.toInt()?.coerceIn(1, 6),
    )

    // ---- backgrounds ----

    fun backgrounds(element: JsonElement?): List<SkinBackground> {
        val raw = when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
        return raw.take(MAX_LAYERS).mapNotNull { o ->
            val opacity = (o.num("opacity") ?: 1f).coerceIn(0f, 1f)
            when (o.str("type")?.lowercase()?.replace("_", "")) {
                "image" -> path(o.str("image") ?: o.str("path"))?.let { SkinBackground.Image(it, opacity, (o.num("blur") ?: 0f).coerceIn(0f, 80f)) }
                "color", "solid" -> color(o.str("color"))?.let { SkinBackground.Color(it, opacity) }
                "coverblur", "cover", "blurredcover", "ambient", "livecover" -> SkinBackground.CoverBlur(
                    blurDp = (o.num("blur") ?: 40f).coerceIn(0f, 100f),
                    dim = (o.num("dim") ?: 0.2f).coerceIn(0f, 0.9f),
                    opacity = opacity,
                )
                "gradient" -> {
                    val colors = ((o["colors"] as? JsonArray).orEmpty()).mapNotNull { color((it as? JsonPrimitive)?.contentOrNull) }.take(6)
                    if (colors.size >= 2) SkinBackground.Gradient(colors, (o.num("angle") ?: 90f).coerceIn(0f, 360f), opacity) else null
                }
                else -> null
            }
        }
    }

    // ---- settings ----

    private fun settings(element: JsonElement?): List<SkinSetting> {
        val list = element as? JsonArray ?: return emptyList()
        return list.asSequence().mapNotNull { (it as? JsonObject)?.let(::setting) }
            .distinctBy { it.key }.take(MAX_SETTINGS).toList()
    }

    private fun setting(o: JsonObject): SkinSetting? {
        val key = o.str("key")?.trim()?.takeIf { Regex("[A-Za-z0-9_]{1,40}").matches(it) } ?: return null
        val type = when (o.str("type")?.lowercase()) {
            "toggle", "switch", "bool", "boolean" -> SkinSettingType.Toggle
            "color", "colour" -> SkinSettingType.Color
            "slider", "range", "number" -> SkinSettingType.Slider
            else -> SkinSettingType.Select
        }
        val options = ((o["options"] as? JsonArray).orEmpty()).asSequence()
            .mapNotNull { (it as? JsonObject)?.let(::option) }.take(MAX_OPTIONS).toList()
        return SkinSetting(
            key = key,
            label = o.str("label")?.take(60) ?: key,
            type = type,
            default = o.str("default")?.take(80) ?: options.firstOrNull()?.value.orEmpty(),
            options = options,
            min = o.num("min") ?: 0f,
            max = o.num("max") ?: 1f,
        )
    }

    private fun option(o: JsonObject): SkinOption? {
        val value = o.str("value")?.take(80) ?: return null
        val lookObject = o["look"] as? JsonObject
        val look = lookObject?.let { MusicLookParser.parse(JsonObject(mapOf("look" to it)).toString()) }
            ?.takeUnless { it.isEmpty }
        return SkinOption(value, o.str("label")?.take(60) ?: value, o.str("description")?.take(120), look)
    }

    // ---- values ----

    /** `"#RRGGBB"`, `"#AARRGGBB"`, a tone name, or `"$key|#fallback"` for a module setting. */
    internal fun color(raw: String?): SkinColor? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return when (text.lowercase()) {
            "ink", "text" -> SkinColor.Ink
            "inksoft", "textsoft" -> SkinColor.InkSoft
            "cover" -> SkinColor.Cover
            "accent" -> SkinColor.Accent
            else -> if (text.startsWith("$")) {
                val parts = text.removePrefix("$").split('|', limit = 2)
                val key = parts[0].trim().takeIf { Regex("[A-Za-z0-9_]{1,40}").matches(it) } ?: return null
                val fallback = color(parts.getOrNull(1)) ?: SkinColor.Ink
                SkinColor.Setting(key, fallback)
            } else {
                hex(text)?.let(SkinColor::Fixed)
            }
        }
    }

    internal fun hex(raw: String): Int? {
        val digits = raw.trim().removePrefix("#")
        val value = digits.toLongOrNull(16) ?: return null
        return when (digits.length) {
            6 -> (0xFF000000L or value).toInt()
            8 -> value.toInt()
            else -> null
        }
    }

    private fun weight(raw: String?): Int? = when (raw?.trim()?.lowercase()) {
        "thin" -> 100
        "light" -> 300
        "normal", "regular" -> 400
        "medium" -> 500
        "semibold" -> 600
        "bold" -> 700
        "black" -> 900
        else -> raw?.trim()?.toIntOrNull()?.coerceIn(100, 900)
    }

    private fun align(raw: String?): SkinAlign? = when (raw?.trim()?.lowercase()) {
        "start", "left" -> SkinAlign.Start
        "center", "centre" -> SkinAlign.Center
        "end", "right" -> SkinAlign.End
        else -> null
    }

    /** A plain relative path inside the module's folder, or null. */
    private fun path(raw: String?): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } ?: return null
        return MusicModuleSecurity.safeRelativePath(text)
    }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.num(name: String): Float? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.floatOrNull ?: it.contentOrNull?.trim()?.toFloatOrNull() }?.takeIf { it.isFinite() }

    private fun JsonObject.bool(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
            ?.let { it.booleanOrNull ?: it.contentOrNull?.trim()?.lowercase()?.toBooleanStrictOrNull() }
}
