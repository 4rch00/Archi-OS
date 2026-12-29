package com.nuvio.app.features.profiles

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.AlucardAwake
import com.nuvio.app.core.ui.AlucardPeek
import com.nuvio.app.core.ui.NuvioAsyncImage
import nuvio.composeapp.generated.resources.*
import nuvio.composeapp.generated.resources.alucard_hands
import org.jetbrains.compose.resources.stringResource

/*
 * The profile page as a stage: every profile a tall portrait. The one in the light has its colours,
 * the others wait in black and white. Alucard looks over the edge of the portrait in the light.
 * Only flat colours and gradients, and nothing moves by itself, so it costs no battery.
 */

private val PortraitShape = RoundedCornerShape(24.dp)

/** One portrait, [lit] when it is the chosen one. */
@Composable
internal fun ProfilePortrait(
    name: String,
    imageUrl: String?,
    color: Color,
    lit: Boolean,
    modifier: Modifier = Modifier,
    locked: Boolean = false,
    editing: Boolean = false,
    peeking: Boolean = lit,
) {
    val light by animateFloatAsState(if (lit) 1f else 0f, tween(220))
    Box(modifier) {
        AlucardPeeking(peeking, Modifier.align(Alignment.TopCenter))
        Box(
            Modifier
                .padding(top = PeekRoom)
                .aspectRatio(0.72f)
                .clip(PortraitShape)
                .background(Brush.verticalGradient(listOf(lerp(Color(0xFF2A2A2E), color, 0.30f * light), Color(0xFF101012))))
                .border(if (lit) 2.5.dp else 1.dp, Color.White.copy(alpha = 0.14f + 0.82f * light), PortraitShape),
        ) {
            if (imageUrl != null) {
                NuvioAsyncImage(
                    model = imageUrl,
                    contentDescription = name,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.5f + 0.5f * light },
                    contentScale = ContentScale.Crop,
                    colorFilter = if (light < 1f) ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(light) }) else null,
                )
            } else {
                Text(
                    text = name.take(1).uppercase().ifBlank { "?" },
                    fontSize = 84.sp,
                    fontWeight = FontWeight.Black,
                    color = Color.White.copy(alpha = 0.35f + 0.5f * light),
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.46f)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))),
            )
            Text(
                text = name,
                color = Color.White.copy(alpha = 0.72f + 0.28f * light),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 13.dp),
            )
            if (editing || locked) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(10.dp).size(30.dp).clip(CircleShape).background(if (editing) Color.White else Color(0xB3000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (editing) Icons.Rounded.Edit else Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = if (editing) Color(0xFF111111) else Color.White,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
        // He holds the picture from above: his fingers lie over its edge.
        AnimatedVisibility(
            peeking, Modifier.align(Alignment.TopCenter).padding(top = PeekRoom - 6.dp),
            enter = fadeIn(tween(160, delayMillis = 140)), exit = fadeOut(tween(100)),
        ) {
            androidx.compose.foundation.Image(org.jetbrains.compose.resources.painterResource(Res.drawable.alucard_hands), contentDescription = null)
        }
    }
}

/** The empty frame for one more profile. */
@Composable
internal fun NewProfilePortrait(text: String, lit: Boolean, modifier: Modifier = Modifier) {
    val light by animateFloatAsState(if (lit) 1f else 0f, tween(220))
    Column(
        modifier
            .padding(top = PeekRoom)
            .aspectRatio(0.72f)
            .clip(PortraitShape)
            .background(Color.White.copy(alpha = 0.03f + 0.05f * light))
            .border(1.dp, Color.White.copy(alpha = 0.16f + 0.5f * light), PortraitShape),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White.copy(alpha = 0.6f + 0.4f * light), modifier = Modifier.size(38.dp))
        Text(text, color = Color.White.copy(alpha = 0.6f + 0.4f * light), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.padding(horizontal = 10.dp))
    }
}

private val PeekRoom = 30.dp

@Composable
private fun AlucardPeeking(visible: Boolean, modifier: Modifier) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(260)) { it } + fadeIn(tween(120)),
        exit = slideOutVertically(tween(160)) { it } + fadeOut(tween(160)),
        modifier = modifier,
    ) {
        AlucardPeek(height = 36.dp)
    }
}

/** The light from above and, very faintly, the name of the one standing in it. */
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
internal fun AlucardAtTheDoor(modifier: Modifier = Modifier) {
    val lines = listOf(Res.string.alucard_door_1, Res.string.alucard_door_2, Res.string.alucard_door_3, Res.string.alucard_door_4)
    val line = remember { lines.random() }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AlucardAwake(height = 54.dp)
        Column {
            Text(stringResource(line), color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
            Text("4RCHI0S by Archi", color = Color.White.copy(alpha = 0.42f), fontSize = 11.sp, letterSpacing = 1.2.sp)
        }
    }
}

/** While somebody else's things are fetched: their portrait, not the start-up logo once more. */
@Composable
internal fun ProfileEntering(profile: NuvioProfile, avatars: List<AvatarCatalogItem>, modifier: Modifier = Modifier, width: Dp = 190.dp) {
    val avatar = profile.avatarId?.let { id -> avatars.find { it.id == id } }
    Box(modifier, contentAlignment = Alignment.Center) {
        ProfileStageLight(profile.name)
        ProfilePortrait(
            name = profile.name,
            imageUrl = profileAvatarImageUrl(profile, avatar),
            color = parseHexColor(avatar?.bgColor ?: profile.avatarColorHex),
            lit = true,
            modifier = Modifier.width(width),
        )
    }
}
