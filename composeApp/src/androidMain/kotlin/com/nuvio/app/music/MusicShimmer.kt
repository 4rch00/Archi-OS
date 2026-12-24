package com.nuvio.app.music

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

/**
 * A quiet placeholder fill that breathes slowly while something loads. Flat when animations are off, and drawn in
 * the same charcoal as the cards so it reads as "a card is coming" rather than as a new element.
 */
internal fun Modifier.musicShimmer(): Modifier = composed {
    val scale = LocalMotionScale.current
    val transition = rememberInfiniteTransition(label = "musicShimmer")
    val pulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "musicShimmerAlpha"
    )
    val alpha = if (scale <= 0f) 0.8f else pulse
    background(Color.White.copy(alpha = 0.075f * alpha))
}

/** A grid tile that has not arrived yet: a square cover and two lines under it, the shape of a real tile. */
@Composable
internal fun MusicTileSkeleton(modifier: Modifier = Modifier) {
    Column(
        // nothing here is for a screen reader: the page announces that it is loading instead
        modifier.clearAndSetSemantics { }.padding(2.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(musicCoverCorner(24.dp)))
                .musicShimmer()
        )
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth(0.7f)
                .height(14.dp)
                .clip(RoundedCornerShape(7.dp))
                .musicShimmer()
        )
        Spacer(Modifier.height(7.dp))
        Box(
            Modifier
                .width(64.dp)
                .height(11.dp)
                .clip(RoundedCornerShape(6.dp))
                .musicShimmer()
        )
    }
}
