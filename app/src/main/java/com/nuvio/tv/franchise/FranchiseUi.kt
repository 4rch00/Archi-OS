package com.nuvio.tv.franchise

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.InterFamily

/** The look of Doomsday's road maps (tjklint/jellyfin-doomsday, GPL-3.0), sized for a TV. */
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

internal val DisplayFont = FontFamily(Font(R.font.big_shoulders_display))

/** One design unit: the page is 1440 of them wide, 960 dp. */
internal val Float.u: Dp get() = (this * 2f / 3f).dp
internal val Int.u: Dp get() = toFloat().u
internal val Int.t: TextUnit get() = (this * 2f / 3f).sp

private val tightLines = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

internal fun displayStyle(size: Int, color: Color, spacing: Float = 0f, line: Float = 1.05f, align: TextAlign = TextAlign.Start) = TextStyle(
    fontFamily = DisplayFont, fontSize = size.t, color = color, letterSpacing = (size * spacing * 2f / 3f).sp,
    lineHeight = (size * line * 2f / 3f).sp, lineHeightStyle = tightLines, textAlign = align,
    platformStyle = PlatformTextStyle(includeFontPadding = false)
)

/** Headings and labels: heavy, narrow capitals. */
@Composable
internal fun DisplayText(
    text: String, size: Int, modifier: Modifier = Modifier, color: Color = RoadColors.Text, spacing: Float = 0f,
    line: Float = 1.05f, align: TextAlign = TextAlign.Start, maxLines: Int = 1
) = BasicText(
    text.uppercase(), modifier, displayStyle(size, color, spacing, line, align), overflow = TextOverflow.Ellipsis, maxLines = maxLines
)

@Composable
internal fun BodyText(
    text: String, size: Int, modifier: Modifier = Modifier, color: Color = RoadColors.Muted, bold: Boolean = false,
    align: TextAlign = TextAlign.Start, maxLines: Int = 1
) = BasicText(
    text, modifier,
    TextStyle(
        fontFamily = InterFamily, fontSize = size.t, color = color, lineHeight = (size * 1.4f * 2f / 3f).sp, textAlign = align,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, platformStyle = PlatformTextStyle(includeFontPadding = false)
    ),
    overflow = TextOverflow.Ellipsis, maxLines = maxLines
)

/** Sizes a full-screen page so 960 dp is always its width, whatever the TV or the interface size. */
@Composable
internal fun RoadStage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize().background(RoadColors.Ink)) {
        val density = Density(constraints.maxWidth / 960f, 1f)
        CompositionLocalProvider(LocalDensity provides density, content = content)
    }
}

private data class Place(val x: Float, val y: Float, val z: Float) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@Place
}

/** Where a child of [RoadPlane] goes, in design units. */
internal fun Modifier.at(x: Float, y: Float, z: Float = 0f): Modifier = this.then(Place(x, y, z))

/** Puts its children at fixed places on a page of any height; the caller scrolls it as one layer. */
@Composable
internal fun RoadPlane(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val placed = measurables.map { (it.parentData as? Place ?: Place(0f, 0f, 0f)) to it.measure(Constraints()) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEach { (at, p) -> p.place(at.x.u.roundToPx(), at.y.u.roundToPx(), at.z) }
        }
    }
}

/** The remote's highlight: always a white ring standing clear of the element. */
internal fun Modifier.focusRing(focused: Boolean, radius: Float, gap: Float = 4f): Modifier = if (!focused) this else drawBehind {
    val out = (gap + 2f).u.toPx()
    drawRoundRect(
        Color.White, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out),
        CornerRadius(radius.u.toPx() + out), Stroke(4.u.toPx())
    )
}

private val greyscale = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(0f)
    timesAssign(ColorMatrix().apply { setToScale(0.72f, 0.72f, 0.72f, 1f) })
})

/** A picture that isn't there (or won't load) shows [fallback] instead, then nothing. */
@Composable
internal fun RoadImage(
    url: String?, modifier: Modifier, grey: Boolean = false, scale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center, onMissing: () -> Unit = {}, fallback: (suspend () -> String?)? = null
) {
    var failed by remember(url) { mutableStateOf(url == null) }
    val other by produceState<String?>(null, failed, url) { value = if (failed) fallback?.invoke() else null }
    val model = if (failed) other else url
    if (model != null) AsyncImage(
        model = model, contentDescription = null, modifier = modifier, contentScale = scale, alignment = alignment,
        colorFilter = if (grey) greyscale else null, onError = { if (!failed) { failed = true; onMissing() } }
    )
}

/** Usual artwork for a title, the same source the add-ons' posters come from. */
internal fun artOf(node: FranchiseNode, kind: String): String? =
    node.imdb?.let { "https://images.metahub.space/$kind/medium/$it/img" }

internal fun tmdbImage(path: String, size: String): String = "https://image.tmdb.org/t/p/$size/${path.removePrefix("/")}"

@Composable
internal fun Emblem(url: String, size: Float, brush: Brush, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Fit,
        modifier = modifier.size(size.u).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
            drawContent()
            drawRect(brush, blendMode = BlendMode.SrcIn)
        }
    )
}

@Composable
internal fun RoadButton(
    text: String, focused: Boolean, modifier: Modifier = Modifier, fill: Color? = null, playIcon: Boolean = false, enabled: Boolean = true
) {
    val shape = RoundedCornerShape(4.u)
    val ink = if (fill != null) RoadColors.on(fill) else RoadColors.Text
    Row(
        modifier.height(52.u).focusRing(focused, 4f).graphicsLayer { alpha = if (enabled) 1f else 0.55f }
            .background(fill ?: Color(0xCC18181A), shape).border(1.u, fill ?: RoadColors.LineStrong, shape)
            .padding(horizontal = 26.u),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.u)
    ) {
        if (playIcon) Box(Modifier.size(15.u).drawBehind {
            drawPath(Path().apply { moveTo(size.width * .15f, 0f); lineTo(size.width, size.height / 2); lineTo(size.width * .15f, size.height); close() }, ink)
        })
        DisplayText(text, 20, color = ink, spacing = 0.08f)
    }
}

/** A tick, drawn to fill [size]. */
@Composable
internal fun Tick(size: Float, color: Color, stroke: Float) = Box(Modifier.size(size.u).drawBehind {
    val s = this.size.width
    drawPath(
        Path().apply { moveTo(s * .12f, s * .52f); lineTo(s * .40f, s * .80f); lineTo(s * .90f, s * .20f) }, color,
        style = Stroke(stroke.u.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    )
})

/** A comic book's printed dots. */
@Composable
internal fun rememberDots(color: Color, spacing: Float, radius: Float): Brush {
    val density = LocalDensity.current
    return remember(density, color, spacing, radius) {
        val step = with(density) { spacing.u.toPx() }
        val side = step.toInt().coerceAtLeast(3)
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.argb((color.alpha * 255).toInt(), (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
        }
        android.graphics.Canvas(bmp).drawCircle(side / 2f, side / 2f, with(density) { radius.u.toPx() }, paint)
        ShaderBrush(ImageShader(bmp.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
    }
}
