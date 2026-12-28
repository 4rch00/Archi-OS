package com.nuvio.app.core.ui

import com.nuvio.app.core.i18n.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.alucard
import nuvio.composeapp.generated.resources.alucard_coffin
import nuvio.composeapp.generated.resources.alucard_peek
import org.jetbrains.compose.resources.painterResource

private const val TAPS_TO_WAKE_HIM = 5

/** Alucard, the house vampire. Here is nothing to see, so he sleeps. */
@Composable
internal fun AlucardAsleep(modifier: Modifier = Modifier, height: Dp = 96.dp) {
    Image(
        painter = painterResource(Res.drawable.alucard_coffin),
        contentDescription = null,
        modifier = modifier.height(height),
    )
}

/** Says hello where someone arrives for the first time. */
@Composable
internal fun AlucardAwake(modifier: Modifier = Modifier, height: Dp = 110.dp) =
    Image(painterResource(Res.drawable.alucard), contentDescription = null, modifier = modifier.height(height))

/** Looks over the edge of something. */
@Composable
internal fun AlucardPeek(modifier: Modifier = Modifier, height: Dp = 34.dp) =
    Image(painterResource(Res.drawable.alucard_peek), contentDescription = null, modifier = modifier.height(height))

/** Hides behind the logo: five taps wake him, on Halloween he is up anyway. */
@Composable
internal fun AlucardBehindLogo(modifier: Modifier = Modifier, logo: @Composable () -> Unit) {
    var taps by remember { mutableIntStateOf(0) }
    val halloween = remember { CurrentDateProvider.todayIsoDate().endsWith("-10-31") }
    Column(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { taps++ },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AnimatedVisibility(
            visible = halloween || taps >= TAPS_TO_WAKE_HIM,
            enter = slideInVertically { it / 2 } + fadeIn(),
        ) {
            Image(
                painter = painterResource(Res.drawable.alucard),
                contentDescription = tr("Alucard"),
                modifier = Modifier.height(110.dp).padding(bottom = 8.dp),
            )
        }
        logo()
    }
}
