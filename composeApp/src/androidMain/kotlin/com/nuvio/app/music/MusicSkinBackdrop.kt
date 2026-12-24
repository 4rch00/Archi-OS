package com.nuvio.app.music

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.music.engine.data.model.artworkAt
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Size of the cover picture used for a cover-blur layer. A blurred backdrop does not need more detail. */
private const val BACKDROP_COVER_PX = 480

/**
 * Draws a module's background layers, back to front, each at its own opacity, then a black dim over all of them.
 * A layer with no picture or cover to show draws nothing. With no layers at all, nothing is drawn.
 */
@Composable
internal fun SkinBackdrop(
    moduleId: String,
    layers: List<SkinBackground>,
    dim: Float,
    coverUrl: String?,
    env: SkinEnv?,
    modifier: Modifier = Modifier,
) {
    if (layers.isEmpty()) return
    Box(modifier) {
        layers.forEach { layer ->
            Box(Modifier.matchParentSize().alpha(layer.opacity.coerceIn(0f, 1f))) {
                when (layer) {
                    is SkinBackground.Image -> BackdropImage(moduleId, layer)
                    is SkinBackground.Color -> Box(
                        Modifier
                            .matchParentSize()
                            .background(layer.color.backdropColor(moduleId, env, MusicPalette.background)),
                    )
                    is SkinBackground.CoverBlur -> BackdropCover(coverUrl, layer.blurDp, layer.dim)
                    is SkinBackground.Gradient -> BackdropGradient(moduleId, env, layer)
                }
            }
        }
        if (dim > 0f) {
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = dim.coerceIn(0f, 1f))))
        }
    }
}

/** The app's background backdrop for a theme: its background layers, with no dim and no song cover of its own. */
@Composable
internal fun SkinAppBackdrop(skin: ActiveSkin, coverUrl: String?, modifier: Modifier = Modifier) {
    SkinBackdrop(skin.moduleId, skin.module.appBackground, 0f, coverUrl, null, modifier)
}

@Composable
private fun BackdropImage(moduleId: String, layer: SkinBackground.Image) {
    val file = MusicSkinHost.file(moduleId, layer.path) ?: return
    AsyncImage(
        model = file,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().skinBackdropBlur(layer.blurDp),
    )
}

@Composable
private fun BackdropCover(coverUrl: String?, blurDp: Float, dim: Float) {
    val url = coverUrl.artworkAt(BACKDROP_COVER_PX) ?: return
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().skinBackdropBlur(blurDp),
    )
    if (dim > 0f) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim.coerceIn(0f, 1f))))
    }
}

/**
 * A linear gradient of the layer's colours. The angle runs from the positive x axis: 0 is left to right and 90 is top
 * to bottom, which is the parser's default.
 */
@Composable
private fun BackdropGradient(moduleId: String, env: SkinEnv?, layer: SkinBackground.Gradient) {
    val colours = layer.colors.map { it.backdropColor(moduleId, env, MusicPalette.background) }
    if (colours.isEmpty()) return
    val stops = if (colours.size == 1) listOf(colours[0], colours[0]) else colours
    val radians = Math.toRadians(layer.angleDeg.toDouble())
    val dirX = cos(radians).toFloat()
    val dirY = sin(radians).toFloat()
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                // half the length of the box's extent along the direction, so the gradient spans the whole box
                val half = (abs(size.width * dirX) + abs(size.height * dirY)) / 2f
                val cx = size.width / 2f
                val cy = size.height / 2f
                drawRect(
                    brush = Brush.linearGradient(
                        colors = stops,
                        start = Offset(cx - dirX * half, cy - dirY * half),
                        end = Offset(cx + dirX * half, cy + dirY * half),
                    ),
                )
            },
    )
}

/** Blurs what it is on, on Android 12 and later only. Below that the picture is drawn sharp. */
private fun Modifier.skinBackdropBlur(blurDp: Float): Modifier =
    if (blurDp > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) this.blur(blurDp.dp) else this

/**
 * A skin colour for a backdrop. With an env it is the same as [SkinColor.resolve]. Without one, the ink is white, the
 * cover and accent colours use the Music accent, and a module setting reads the listener's saved choice.
 */
private fun SkinColor?.backdropColor(moduleId: String, env: SkinEnv?, fallback: Color): Color {
    if (env != null) return resolve(env, fallback)
    return when (this) {
        null -> fallback
        is SkinColor.Fixed -> Color(argb)
        SkinColor.Ink -> Color.White
        SkinColor.InkSoft -> Color.White.copy(alpha = 0.66f)
        SkinColor.Cover, SkinColor.Accent -> MusicPalette.accent
        is SkinColor.Setting -> MusicSkinHost.valueOf(moduleId, key)
            ?.let { MusicSkinParser.hex(it) }
            ?.let { Color(it) }
            ?: this.fallback.backdropColor(moduleId, null, fallback)
    }
}
