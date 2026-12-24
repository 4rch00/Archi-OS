// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
// The small card a site check shows when the site wants a tap. It sits over the screen at the top and stays out of sight, but still attached, while the check passes on its own.

package com.nuvio.app.music

import android.view.ViewGroup
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.SideEffect
import android.view.WindowManager
import android.view.Gravity
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.music_states_check_body
import nuvio.composeapp.generated.resources.music_states_check_show
import nuvio.composeapp.generated.resources.music_states_check_title
import org.jetbrains.compose.resources.stringResource

private val CardShape = RoundedCornerShape(24.dp)

/**
 * Shows a running site check once it wants a tap. Place it as the last child of a full-screen
 * overlay, such as a Box that fills the screen, so it floats above the content. While the check
 * passes on its own, the card's page stays attached but parked off screen.
 */
@Composable
fun MusicWebCheckCard() {
    LifecycleStartEffect(Unit) {
        MusicWebCheck.screenShowing(true)
        onStopOrDispose { MusicWebCheck.screenShowing(false) }
    }
    val running by MusicWebCheck.running.collectAsState()
    val check = running ?: return
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    var dismissedFor by remember { mutableStateOf<Any?>(null) }
    if (check.needsTap && dismissedFor !== check) {
        // a check that wants a tap gets a window of its own, so it shows over the player and every other page; a tap
        // outside it, or Back, puts it away until the next check
        Dialog(
            onDismissRequest = { dismissedFor = check },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        dismissedFor = check
                    },
                contentAlignment = Alignment.TopCenter
            ) {
                WebCheckBody(
                    check = check,
                    modifier = Modifier
                        .padding(top = top + 8.dp, start = 14.dp, end = 14.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                )
            }
        }
        return
    }
    if (check.needsTap) {
        // put away with a tap outside or Back: a small pill stays up, over everything, to bring the card back
        WebCheckPill(topInset = top, onShow = { dismissedFor = null })
    }
    val shown by animateFloatAsState(
        targetValue = 0f,
        animationSpec = motionSpring(dampingRatio = 0.8f, stiffness = 420f),
        label = "musicWebCheckShown",
    )
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        WebCheckBody(
            check = check,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = top + 8.dp, start = 14.dp, end = 14.dp)
                .graphicsLayer {
                    alpha = shown
                    // fully hidden it is parked above the screen, so it can't take a touch meant for the app
                    translationY = if (shown < 0.01f) {
                        -(size.height + with(density) { 400.dp.toPx() })
                    } else {
                        (1f - shown) * -with(density) { 24.dp.toPx() }
                    }
                }
        )
    }
}

/** The card itself: what the check is for, and the site's own page under it. */
@Composable
private fun WebCheckBody(check: MusicWebCheck.Running, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .clip(CardShape)
            .background(MusicStateWarnColor)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(musicCorner(12.dp)))
                    .background(MusicPalette.surfaceRaised),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.music_states_check_title),
                    color = MusicPalette.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                Text(
                    text = stringResource(Res.string.music_states_check_body, check.site),
                    color = MusicPalette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                )
            }
        }
        key(check) {
            AndroidView(
                factory = {
                    // a recreated screen takes the same view over, so the old parent lets go of it first
                    (check.view.parent as? ViewGroup)?.removeView(check.view)
                    check.view
                },
                modifier = Modifier
                    .padding(top = 12.dp)
                    .size(MusicWebCheck.CardWidthDp.dp, MusicWebCheck.CardHeightDp.dp),
            )
        }
    }
}

/**
 * "Verification needed - Show": a small pill at the top that stays over the app after the card was put away, so a check
 * that is still waiting is never lost. It lives in a window of its own with no dimming and no hold on the screen, so only
 * the pill itself takes a touch.
 */
@Composable
private fun WebCheckPill(topInset: androidx.compose.ui.unit.Dp, onShow: () -> Unit) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.apply {
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
        Row(
            Modifier
                .padding(top = topInset + 8.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(MusicStateWarnColor)
                .clickable(onClick = onShow)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(Res.string.music_states_check_title),
                color = MusicPalette.text,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            Text(
                text = stringResource(Res.string.music_states_check_show),
                color = MusicPalette.accent,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
        }
    }
}
