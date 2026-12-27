package com.nuvio.tv.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R

/** Alucard, the house vampire. Here is nothing to see, so he sleeps. */
@Composable
internal fun AlucardAsleep(modifier: Modifier = Modifier, height: Dp = 104.dp) =
    Image(painterResource(R.drawable.alucard_coffin), contentDescription = null, modifier = modifier.height(height))

/** Says hello where someone arrives for the first time. */
@Composable
internal fun AlucardAwake(modifier: Modifier = Modifier, height: Dp = 110.dp) =
    Image(painterResource(R.drawable.alucard), contentDescription = null, modifier = modifier.height(height))

/** Looks over the edge of something. */
@Composable
internal fun AlucardPeek(modifier: Modifier = Modifier, height: Dp = 34.dp) =
    Image(painterResource(R.drawable.alucard_peek), contentDescription = null, modifier = modifier.height(height))

/** With the clock: up in the evening and at night, by day he hangs asleep. */
@Composable
internal fun AlucardByTheClock(hour: Int, modifier: Modifier = Modifier, height: Dp = 34.dp) =
    Image(painterResource(if (hour >= 18 || hour < 7) R.drawable.alucard else R.drawable.alucard_sleeping), contentDescription = null, modifier = modifier.height(height))
