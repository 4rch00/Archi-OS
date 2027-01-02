package com.nuvio.app.features.franchise

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.big_shoulders_display
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.Font

internal object RoadColors {
    val Ink = Color(0xFF0A0A0B)
    val Ink2 = Color(0xFF111113)
    val Ink3 = Color(0xFF19191C)
    val Line = Color.White.copy(alpha = 0.1f)
    val LineStrong = Color.White.copy(alpha = 0.22f)
    val Text = Color(0xFFF5F5F4)
    val Soft = Color(0xFFB9B9B5)
    val Muted = Color(0xFFA3A3A0)
    val Doom = Color(0xFF5CE39A)
    fun on(accent: Color): Color = if (accent.luminance() > 0.3f) Ink else Color.White
}

/** How large one unit of the design is here. */
internal val LocalUnit = staticCompositionLocalOf { 1.dp }
internal val Float.u: Dp @Composable get() = LocalUnit.current * this
internal val Int.u: Dp @Composable get() = LocalUnit.current * this

private val Tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Headings and labels: heavy, narrow capitals. They belong to the picture, so they grow with it and not with the system's text. */
@Composable
internal fun DisplayText(
    text: String, size: Int, modifier: Modifier = Modifier, color: Color = RoadColors.Text, spacing: Float = 0f,
    line: Float = 1.05f, align: TextAlign = TextAlign.Start, maxLines: Int = 1
) {
    val density = LocalDensity.current
    val font = Font(Res.font.big_shoulders_display)
    val one = with(density) { LocalUnit.current.toSp() }
    BasicText(
        text.uppercase(), modifier, overflow = TextOverflow.Ellipsis, maxLines = maxLines,
        style = TextStyle(
            fontFamily = remember(font) { FontFamily(font) }, fontSize = one * size, color = color, letterSpacing = one * (size * spacing),
            lineHeight = one * (size * line), lineHeightStyle = Tight, textAlign = align
        )
    )
}

@Composable
internal fun BodyText(text: String, size: Int, modifier: Modifier = Modifier, color: Color = RoadColors.Muted, bold: Boolean = false, align: TextAlign = TextAlign.Start, maxLines: Int = 1) {
    val one = with(LocalDensity.current) { LocalUnit.current.toSp() }
    BasicText(
        text, modifier, overflow = TextOverflow.Ellipsis, maxLines = maxLines,
        style = MaterialTheme.typography.bodyMedium.copy(fontSize = one * size, color = color, lineHeight = one * (size * 1.4f), textAlign = align, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
    )
}

private val Grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** [fallback]: for a title the usual picture does not exist for. */
@Composable
internal fun RoadImage(
    url: String?, modifier: Modifier, grey: Boolean = false, scale: ContentScale = ContentScale.Crop, alignment: Alignment = Alignment.Center,
    fallback: String? = null, onMissing: () -> Unit = {}
) {
    var failed by remember(url) { mutableStateOf(url == null) }
    val model = if (failed) fallback else url
    if (model != null) AsyncImage(
        model = model, contentDescription = null, modifier = modifier, contentScale = scale, alignment = alignment, colorFilter = if (grey) Grey else null,
        onError = { if (!failed) { failed = true; if (fallback == null) onMissing() } }
    )
}

internal fun tmdbImage(path: String, size: String): String = "https://image.tmdb.org/t/p/$size/${path.removePrefix("/")}"

/** A franchise's own writing: a file of the app, one from the net, or null where its name is simply written. */
@OptIn(ExperimentalResourceApi::class)
@Composable
internal fun logoOf(f: Franchise): Any? {
    val name = f.logo ?: f.nodes.firstOrNull { FranchiseFacts.plain(it.title) == FranchiseFacts.plain(f.name) }?.art("logo")
    if (name == null || name.startsWith("http")) return name
    val bytes by produceState<ByteArray?>(null, name) { value = runCatching { Res.readBytes("files/franchises/$name") }.getOrNull() }
    return bytes
}

/** The drawing that stands for a franchise, in any colour. */
@Composable
internal fun Emblem(name: String, size: Dp, brush: Brush, modifier: Modifier = Modifier) {
    val all by FranchiseRepository.emblems.collectAsState()
    val emblem = all[name] ?: all["clapperboard"]
    val paths = remember(emblem) { emblem?.paths?.map { d -> PathParser().parsePathString(d).toPath().apply { if (emblem.size < 100f) fillType = PathFillType.EvenOdd } }.orEmpty() }
    Box(modifier.size(size).drawBehind {
        if (emblem == null) return@drawBehind
        val k = this.size.width / emblem.size
        scale(k, k, Offset.Zero) { paths.forEach { drawPath(it, brush) } }
    })
}

/** A tick, drawn to fill [size]. */
@Composable
internal fun Tick(size: Dp, color: Color, stroke: Dp) = Box(Modifier.size(size).drawBehind {
    val s = this.size.width
    drawPath(
        Path().apply { moveTo(s * .12f, s * .52f); lineTo(s * .40f, s * .80f); lineTo(s * .90f, s * .20f) }, color,
        style = Stroke(stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
})

/** A comic book's printed dots, over the dark of a card. */
internal fun Modifier.dots(step: Dp): Modifier = drawBehind {
    val s = step.toPx().coerceAtLeast(4f)
    val (w, h) = size
    val points = ArrayList<Offset>()
    var y = s / 2
    while (y < h) {
        var x = s / 2
        while (x < w) { points += Offset(x, y); x += s }
        y += s
    }
    drawPoints(points, androidx.compose.ui.graphics.PointMode.Points, Color.White.copy(alpha = .09f), strokeWidth = s * .3f, cap = StrokeCap.Round)
}
