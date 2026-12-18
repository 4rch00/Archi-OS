package com.nuvio.tv.youtube

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * The OneTube "Stage" look, taken from the mockup in interface-mockups-v2/onetube-new. The mockup is
 * a 1920x1080 canvas and OneTube runs at 88% by default, so one mockup pixel is 0.568dp, the same
 * unit Music uses (mpx and msp). Values here are written in mockup pixels so they can be checked
 * against style.css line for line.
 */

/** Text and soft fills stay the same in every look. */
internal val OtInk = Color(0xFFF5F5F5)
internal val OtInk2 = Color(0xBDF5F5F5)
internal val OtInk3 = Color(0x8FF5F5F5)
internal val OtSoft = Color(0x1AFFFFFF)
internal val OtCur = Color(0x29FFFFFF)
internal val OtLive = Color(0xFFE5392F)

/**
 * The colours that follow Nuvio's own Appearance settings: the page colour (pure black with AMOLED
 * on) and the colour of focus. The White colour theme gives the mockup's Studio look, white focus
 * with dark text; any other colour theme gives that theme's focus colour.
 */
@Stable
internal class OtLook(val bg: Color, val focusFill: Color, val focusInk: Color)

private val OtStudioLook = OtLook(Color(0xFF0D0D0D), Color.White, Color(0xFF0D0D0D))

internal val LocalOtLook = compositionLocalOf { OtStudioLook }

@Composable
internal fun rememberOtLook(): OtLook {
    val colors = NuvioTheme.colors
    val palette = NuvioTheme.palette
    return remember(colors, palette) {
        val ring = palette.focusRing
        val studio = ring.luminance() > 0.92f
        val fill = if (studio) Color.White else ring
        val ink = if (fill.luminance() > 0.45f) Color(0xFF0D0D0D) else Color.White
        OtLook(bg = if (studio && colors.Background.luminance() > 0.01f) Color(0xFF0D0D0D) else colors.Background, focusFill = fill, focusInk = ink)
    }
}

/** The page colour. */
internal val OtBg: Color
    @Composable @ReadOnlyComposable get() = LocalOtLook.current.bg

/** The fill of a focused button, and the ring around a focused picture. */
internal val OtFocusFill: Color
    @Composable @ReadOnlyComposable get() = LocalOtLook.current.focusFill

/** Text and icons on a focused fill. */
internal val OtFocusInk: Color
    @Composable @ReadOnlyComposable get() = LocalOtLook.current.focusInk

/** What the wash behind the page is wearing: two colours taken from the focused video's picture. */
@Stable
internal class OtWashState {
    var colors by mutableStateOf<Pair<Color, Color>?>(null)
}

internal val LocalOtWash = compositionLocalOf<OtWashState?> { null }

private val otColorCache = object : LinkedHashMap<String, Pair<Color, Color>>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Color, Color>>?) = size > 96
}

/** Two colours for [url]'s picture: a vivid one and a deep one. Small sample, cached. */
private suspend fun otThumbColors(context: Context, url: String): Pair<Color, Color>? {
    synchronized(otColorCache) { otColorCache[url] }?.let { return it }
    return withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context).data(url).size(48, 27).build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: return@runCatching null
            val bmp = result.image.toBitmap().copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            var r1 = 0.0; var g1 = 0.0; var b1 = 0.0; var wt = 0.0
            var r2 = 0.0; var g2 = 0.0; var b2 = 0.0
            val hsv = FloatArray(3)
            for (p in px) {
                val r = android.graphics.Color.red(p)
                val g = android.graphics.Color.green(p)
                val b = android.graphics.Color.blue(p)
                android.graphics.Color.colorToHSV(p, hsv)
                val weight = hsv[1] * hsv[2] + 0.02
                r1 += r * weight; g1 += g * weight; b1 += b * weight; wt += weight
                r2 += r; g2 += g; b2 += b
            }
            val n = px.size.coerceAtLeast(1)
            val vivid = FloatArray(3)
            android.graphics.Color.RGBToHSV((r1 / wt).toInt(), (g1 / wt).toInt(), (b1 / wt).toInt(), vivid)
            vivid[1] = vivid[1].coerceAtLeast(0.55f)
            vivid[2] = vivid[2].coerceAtLeast(0.78f)
            val deep = FloatArray(3)
            android.graphics.Color.RGBToHSV((r2 / n).toInt(), (g2 / n).toInt(), (b2 / n).toInt(), deep)
            deep[1] = deep[1].coerceAtLeast(0.45f)
            deep[2] = (deep[2] * 0.55f).coerceIn(0.22f, 0.5f)
            val pair = Color(android.graphics.Color.HSVToColor(vivid)) to Color(android.graphics.Color.HSVToColor(deep))
            synchronized(otColorCache) { otColorCache[url] = pair }
            pair
        }.getOrNull()
    }
}

/** Keeps the page's wash following [thumbnail] (the focused video's picture) while this is on screen. */
@Composable
internal fun OtWashEffect(thumbnail: String?) {
    val wash = LocalOtWash.current
    val context = LocalContext.current
    LaunchedEffect(wash, thumbnail) {
        if (thumbnail.isNullOrBlank()) {
            wash?.colors = null
            return@LaunchedEffect
        }
        // Moving fast through a row should not sample every card it passes over.
        delay(140)
        wash?.colors = otThumbColors(context, thumbnail)
    }
    DisposableEffect(wash) {
        onDispose { wash?.colors = null }
    }
}

/**
 * The wash: a wide glow from the focused video's colours at the top right and a smaller one at the
 * bottom left, fading to the page colour below. The colours animate and are read while drawing, so a
 * focus change redraws the background and recomposes nothing.
 */
internal fun Modifier.otWashBehind(state: OtWashState): Modifier = composed {
    val pageColor = OtBg
    val a = remember { Animatable(Color.Transparent) }
    val b = remember { Animatable(Color.Transparent) }
    LaunchedEffect(state) {
        snapshotFlow { state.colors }.collect { pair ->
            val on = pair != null
            val first = (pair?.first ?: Color.Transparent).copy(alpha = if (on) 0.50f else 0f)
            val second = (pair?.second ?: Color.Transparent).copy(alpha = if (on) 0.42f else 0f)
            launch { a.animateTo(first, tween(520)) }
            launch { b.animateTo(second, tween(520)) }
        }
    }
    drawBehind {
        drawRect(
            Brush.radialGradient(
                0f to a.value,
                0.72f to Color.Transparent,
                center = Offset(size.width * 0.82f, size.height * 0.04f),
                radius = size.width * 0.60f
            )
        )
        drawRect(
            Brush.radialGradient(
                0f to b.value,
                0.74f to Color.Transparent,
                center = Offset(size.width * 0.04f, size.height * 1.0f),
                radius = size.width * 0.47f
            )
        )
        drawRect(
            Brush.verticalGradient(
                0.5f to Color.Transparent,
                1f to pageColor
            )
        )
    }
}

/** A dark gap, then a white ring, around a focused picture: the mockup's Studio focus. */
internal fun Modifier.otFocusRing(focused: Boolean, corner: Dp): Modifier = composed {
    val pageColor = OtBg
    val ringColor = OtFocusFill
    if (!focused) Modifier else Modifier.drawWithContent {
        drawContent()
        val gap = 4.mpx.toPx()
        val ring = 8.mpx.toPx()
        val r = corner.toPx()
        // Strokes are centred on their path, so each sits half its width outside the one before.
        drawRoundRect(
            color = pageColor,
            topLeft = Offset(-gap / 2f, -gap / 2f),
            size = Size(size.width + gap, size.height + gap),
            cornerRadius = CornerRadius(r + gap / 2f),
            style = Stroke(gap)
        )
        drawRoundRect(
            color = ringColor,
            topLeft = Offset(-gap - ring / 2f, -gap - ring / 2f),
            size = Size(size.width + 2 * gap + ring, size.height + 2 * gap + ring),
            cornerRadius = CornerRadius(r + gap + ring / 2f),
            style = Stroke(ring)
        )
    }
}

/** A soft drop shadow under a button or the preview; deeper while focused, so the page has layers. */
internal fun Modifier.otDepth(shape: Shape, focused: Boolean = false, elevation: Dp = if (focused) 18.dp else 7.dp): Modifier =
    shadow(elevation, shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)

/** A hairline that is lit along the top edge and fades down, so a button reads as raised. */
internal fun Modifier.otRim(shape: Shape, strength: Float = 1f): Modifier =
    border(
        1.dp,
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.30f * strength), Color.White.copy(alpha = 0.04f * strength))),
        shape
    )

private val OtAvatarColors = listOf(
    Color(0xFFE8743B), Color(0xFFE8436B), Color(0xFF2FB38A), Color(0xFF3B82E8),
    Color(0xFFB05BE8), Color(0xFF8BA31F), Color(0xFFD9A81E), Color(0xFF3BB6C4)
)

/** Channel pictures by lower-case channel name, when the feed has them. */
internal val LocalOtAvatars = compositionLocalOf<Map<String, String>> { emptyMap() }

/** A channel's picture when it is known; until then, or when it isn't, the first letter on a colour taken from its name. */
@Composable
internal fun OtAvatar(name: String?, size: Dp, modifier: Modifier = Modifier) {
    val url = name?.trim()?.lowercase()?.let { LocalOtAvatars.current[it] }
    val letter = name?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
    val color = OtAvatarColors[(name ?: "").hashCode().let { if (it < 0) -(it + 1) else it } % OtAvatarColors.size]
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(
            letter,
            color = Color.White,
            fontSize = (size.value * 0.46f).sp,
            fontWeight = FontWeight.ExtraBold
        )
        if (url != null) {
            coil3.compose.AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape)
            )
        }
    }
}

private val Float.sp get() = androidx.compose.ui.unit.TextUnit(this, androidx.compose.ui.unit.TextUnitType.Sp)
