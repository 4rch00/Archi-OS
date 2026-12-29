package com.nuvio.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R

/*
 * The profile page as a stage, the same on every device: tall portraits, the one in the light in
 * colour, the others in black and white, and Alucard looking over the edge of the chosen one.
 * Only flat colours and gradients, and nothing moves by itself.
 */

/** [light]: 0 in the dark, 1 in the light. */
@Composable
internal fun ProfilePortrait(
    name: String,
    colorHex: String,
    imageUrl: String?,
    light: () -> Float,
    width: Dp,
    modifier: Modifier = Modifier,
    note: String? = null,
    locked: Boolean = false,
    peeking: Boolean = false,
) {
    val color = remember(colorHex) { runCatching { Color(android.graphics.Color.parseColor(colorHex)) }.getOrDefault(Color(0xFF3A3A3F)) }
    val shape = remember(width) { RoundedCornerShape(width * 0.14f) }
    val amount = light()
    Box(modifier.width(width).height(width * PORTRAIT_RATIO + PeekRoom)) {
        if (peeking) AlucardPeek(Modifier.align(Alignment.TopCenter).graphicsLayer {
            alpha = light()
            translationY = (1f - light()) * size.height
        }, height = 36.dp)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .size(width, width * PORTRAIT_RATIO)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(lerp(Color(0xFF2A2A2E), color, 0.30f * amount), Color(0xFF101012))))
                .border(if (amount > 0.5f) 3.dp else 1.dp, Color.White.copy(alpha = 0.14f + 0.82f * amount), shape),
        ) {
            if (imageUrl != null) {
                val context = LocalContext.current
                val request = remember(context, imageUrl) { ImageRequest.Builder(context).data(imageUrl).crossfade(false).build() }
                AsyncImage(
                    model = request,
                    contentDescription = name,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f + 0.5f * light() },
                    contentScale = ContentScale.Crop,
                    colorFilter = if (amount < 1f) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(amount) }) else null,
                )
            } else {
                Text(
                    text = name.take(1).uppercase().ifBlank { "?" },
                    fontSize = (width.value * 0.5f).sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White.copy(alpha = 0.35f + 0.5f * amount),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.48f)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))),
            )
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 12.dp, vertical = 11.dp)) {
                Text(
                    text = name,
                    color = Color.White.copy(alpha = 0.72f + 0.28f * amount),
                    fontSize = (width.value * 0.115f).coerceAtLeast(14f).sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note != null) Text(note, color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            if (locked) {
                Box(Modifier.align(Alignment.TopStart).padding(9.dp).size(26.dp).clip(CircleShape).background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(13.dp))
                }
            }
        }
        // He holds the picture from above: his fingers lie over its edge.
        if (peeking) androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(com.nuvio.tv.R.drawable.alucard_hands), contentDescription = null,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = PeekRoom - 6.dp).graphicsLayer { alpha = light() },
        )
    }
}

internal const val PORTRAIT_RATIO = 1.39f
internal val PeekRoom = 26.dp

/** Light from above and, very faintly, the name of the one standing in it. */
@Composable
internal fun ProfileStageLight(name: String, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().drawBehind {
            drawRect(
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.13f), Color.Transparent),
                    center = Offset(size.width / 2f, -size.height * 0.12f),
                    radius = size.height * 1.05f,
                ),
            )
        },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            text = name.uppercase(),
            fontSize = 200.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-6).sp,
            color = Color.White.copy(alpha = 0.035f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible,
        )
    }
}

/** Alucard's word for whoever stands at the door, and whose house this is. */
@Composable
internal fun AlucardAtTheDoor(hint: String, modifier: Modifier = Modifier) {
    val line = remember { listOf(R.string.alucard_door_1, R.string.alucard_door_2, R.string.alucard_door_3, R.string.alucard_door_4).random() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AlucardAwake(height = 50.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(stringResource(line), color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp)
            ArchiSignature()
        }
        Text(hint, color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun ArchiSignature(modifier: Modifier = Modifier) =
    Text("4RCHI0S by Archi", modifier = modifier, color = Color.White.copy(alpha = 0.42f), fontSize = 11.sp, letterSpacing = 1.2.sp, maxLines = 1)
