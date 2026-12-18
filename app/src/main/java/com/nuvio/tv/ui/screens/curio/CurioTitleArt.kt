package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.tv.ui.theme.InterFamily

/**
 * A title as its own logo when it has one, and as plain type when it has none. The logo sits left-aligned in a fixed
 * box ([logoHeight] tall, [logoWidth] wide at most), so what is under it never moves. The type never shows while a logo
 * is expected: [textAllowed] says there is none coming, so moving between titles never flashes the name before its
 * logo. The type also stays if a logo cannot be loaded. A long title in type steps down in size until it fits on one
 * line, never below [minTextSize].
 */
@Composable
internal fun CurioTitleArt(
    title: String,
    logo: String?,
    textAllowed: Boolean,
    logoHeight: Dp,
    logoWidth: Dp,
    textSize: Float,
    minTextSize: Float,
    modifier: Modifier = Modifier,
) {
    var logoLoaded by remember(logo) { mutableStateOf(false) }
    var logoFailed by remember(logo) { mutableStateOf(false) }
    var size by remember(title, textSize) { mutableStateOf(textSize) }
    val logoAlpha by animateFloatAsState(if (logoLoaded) 1f else 0f, tween(260), label = "title-logo")
    val hasLogo = !logo.isNullOrBlank() && !logoFailed
    Box(modifier.height(logoHeight), contentAlignment = Alignment.CenterStart) {
        if (!hasLogo && (textAllowed || logoFailed)) {
            Text(
                text = title,
                color = StudioInk,
                fontFamily = InterFamily,
                fontSize = size.sp,
                lineHeight = (size * 1.05f).sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.02).em,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow && size > minTextSize) size -= 1f },
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 18f)),
            )
        }
        if (hasLogo) {
            AsyncImage(
                model = logo,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                onSuccess = { logoLoaded = true },
                onError = { logoFailed = true },
                modifier = Modifier.size(width = logoWidth, height = logoHeight).alpha(logoAlpha),
            )
        }
    }
}
