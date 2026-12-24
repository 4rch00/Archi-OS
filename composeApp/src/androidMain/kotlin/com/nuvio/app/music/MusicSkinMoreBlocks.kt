package com.nuvio.app.music

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A vector picture drawn from SVG path data, in the colour the skin names. Its `d` is the path, its `viewBox` sets the
 * drawing's own units and its `size` is the picture's side in dp.
 */
internal data class SkinPathBlock(
    val pathData: String,
    val viewBoxWidth: Float,
    val viewBoxHeight: Float,
    val fill: SkinColor?,
    val sizeDp: Float,
    override val place: SkinPlace = SkinPlace(),
) : SkinBlock

/** `{"type":"path","d":"M0 0L24 24","viewBox":"0 0 24 24","fill":"$accent|#FF5A1F","size":24}`; without `d` it is left out. */
internal fun parseSkinPathBlock(o: JsonObject, place: SkinPlace): SkinPathBlock? {
    val data = o.moreStr("d")?.takeIf { it.length <= 4000 } ?: return null
    val box = o.moreStr("viewBox")?.split(' ', ',')?.filter { it.isNotBlank() }?.mapNotNull { it.toFloatOrNull() }
    val width = box?.getOrNull(2)?.takeIf { it > 0f && it.isFinite() } ?: 24f
    val height = box?.getOrNull(3)?.takeIf { it > 0f && it.isFinite() } ?: 24f
    return SkinPathBlock(
        pathData = data,
        viewBoxWidth = width,
        viewBoxHeight = height,
        fill = MusicSkinParser.color(o.moreStr("fill")),
        sizeDp = (o.moreNum("size") ?: 24f).coerceIn(4f, 200f),
        place = place,
    )
}

/** Draws one path picture in its colour; the path is read once per change of its data, box or colour. */
@Composable
internal fun SkinPathBlockContent(block: SkinPathBlock, env: SkinEnv, modifier: Modifier) {
    val color = block.fill.resolve(env, Color.White)
    val picture = remember(block.pathData, block.viewBoxWidth, block.viewBoxHeight, block.sizeDp, color) {
        ImageVector.Builder(
            name = "SkinPath",
            defaultWidth = block.sizeDp.dp,
            defaultHeight = block.sizeDp.dp,
            viewportWidth = block.viewBoxWidth,
            viewportHeight = block.viewBoxHeight,
        ).addPath(
            pathData = PathParser().parsePathString(block.pathData).toNodes(),
            fill = SolidColor(color),
        ).build()
    }
    Icon(
        imageVector = picture,
        contentDescription = null,
        modifier = modifier.size(block.sizeDp.dp).skinPlace(block.place),
        tint = Color.Unspecified,
    )
}

/**
 * Draws the blocks this file owns. Returns false for any other block, so the caller can try the next list.
 */
@Composable
internal fun SkinMoreBlockHost(block: SkinBlock, env: SkinEnv, modifier: Modifier): Boolean {
    when (block) {
        is SkinPathBlock -> SkinPathBlockContent(block, env, modifier)
        else -> return false
    }
    return true
}

/**
 * A time block may name its readout with `show` (`elapsed`, `length` or `remaining`) instead of `kind`. `length` is the
 * whole duration. A block that already has `kind` is read as it is.
 */
internal fun skinTimeObject(o: JsonObject): JsonObject {
    if (o["kind"] != null) return o
    val show = o.moreStr("show")?.lowercase() ?: return o
    val kind = if (show == "length") "duration" else show
    return JsonObject(o + ("kind" to JsonPrimitive(kind)))
}

/**
 * A shader block may name its program as a plain path next to its `uniforms`, not as a source object. Such a block is
 * rewritten into the source form the shader reader already takes; any other shader block is returned as it is.
 */
internal fun skinShaderObject(o: JsonObject): JsonObject {
    if (o["shader"] !is JsonPrimitive) return o
    val file = o.moreStr("shader") ?: return o
    val source = JsonObject(
        mapOf(
            "file" to JsonPrimitive(file),
            "uniforms" to (o["uniforms"] ?: JsonObject(emptyMap())),
        ),
    )
    return JsonObject(o + ("shader" to source))
}

/**
 * A box laid out as a row (`"direction":"row"`) is its children in one row with the box's gap between them. The box
 * keeps its own fill, corners and padding around that row. Any other box keeps its children as they are.
 */
internal fun skinBoxRow(o: JsonObject, children: List<SkinBlock>): List<SkinBlock> {
    if (children.isEmpty() || o.moreStr("direction")?.lowercase() != "row") return children
    val gap = (o.moreNum("gap") ?: 0f).coerceIn(0f, 64f)
    return listOf(SkinBlock.Row(children, gap))
}

/** The visualizer's `wave` is drawn as the nearest style the player has, a line. */
internal fun skinVisualizerStyleAlias(style: String): String = if (style == "wave") "line" else style

private fun JsonObject.moreStr(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.moreNum(name: String): Float? =
    (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.contentOrNull?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() }
