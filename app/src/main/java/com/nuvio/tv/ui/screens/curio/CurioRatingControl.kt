package com.nuvio.tv.ui.screens.curio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.withFrameNanos
import com.nuvio.tv.R
import com.nuvio.tv.core.curio.contract.CurioRating
import com.nuvio.tv.ui.theme.InterFamily
import kotlinx.coroutines.delay

/** How long the choices wait after focus leaves them before folding back into Rate, so moving between them never shuts them. */
private const val RATING_CLOSE_PAUSE_MS = 150L

/**
 * The Rate control, as in the design. It sits in the button row as one pill. When focus reaches it, Rate is replaced
 * by the three choices, Not for me, Like it and Love it, each a pill like its neighbours, with the one already
 * given ticked. Choosing one folds them back into Rate, which then shows the rating; choosing the ticked one
 * takes the rating off. Moving focus away folds them back too.
 */
@Composable
internal fun CurioRatingDrawer(
    onRate: (CurioRating) -> Unit,
    focusDown: FocusRequester?,
    currentRating: CurioRating?,
) {
    var open by remember { mutableStateOf(false) }
    // Which choices hold focus. The row folds back only when none does, after a short pause.
    var focusedIds by remember { mutableStateOf(setOf<String>()) }
    // Set while focus is being handed back to Rate after a choice, so arriving there does not open the row again.
    var holdClosed by remember { mutableStateOf(false) }
    var refocusRate by remember { mutableStateOf(false) }
    val rateFocus = remember { FocusRequester() }
    val firstChoice = remember { FocusRequester() }

    fun setFocus(id: String, gained: Boolean) {
        focusedIds = if (gained) focusedIds + id else focusedIds - id
    }

    LaunchedEffect(focusedIds, open) {
        if (open && focusedIds.isEmpty()) {
            delay(RATING_CLOSE_PAUSE_MS)
            if (focusedIds.isEmpty()) open = false
        }
    }
    // Rate has just been replaced by the choices: focus moves to the first of them.
    LaunchedEffect(open) {
        if (open) {
            withFrameNanos { }
            runCatching { firstChoice.requestFocus() }
        } else if (refocusRate) {
            withFrameNanos { }
            runCatching { rateFocus.requestFocus() }
            refocusRate = false
            delay(300)
            holdClosed = false
        }
    }

    fun choose(choice: CurioRating) {
        holdClosed = true
        refocusRate = true
        open = false
        onRate(if (choice == currentRating) CurioRating.Cleared else choice)
    }

    if (!open) {
        StudioButton(
            label = stringResource(
                when (currentRating) {
                    CurioRating.NotForMe -> R.string.curio_rate_not_for_me
                    CurioRating.Liked -> R.string.curio_rate_like
                    CurioRating.Loved -> R.string.curio_rate_love
                    else -> R.string.curio_action_rate
                },
            ),
            tone = if (currentRating != null) StudioTone.Current else StudioTone.Soft,
            onClick = { open = true },
            icon = when (currentRating) {
                CurioRating.NotForMe -> Icons.Filled.ThumbDown
                CurioRating.Loved -> null
                else -> Icons.Filled.ThumbUp
            },
            iconSize = 14.dp,
            height = 30.dp,
            horizontalPadding = 13.dp,
            fontSize = 12.sp,
            iconSlot = if (currentRating == CurioRating.Loved) { ink -> DoubleThumbUpIcon(tint = ink, size = 12.dp) } else null,
            focusRequester = rateFocus,
            focusDown = focusDown,
            onFocusChange = { gained -> if (gained && !holdClosed) open = true },
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            RatingChoice(
                label = stringResource(R.string.curio_rate_not_for_me),
                current = currentRating == CurioRating.NotForMe,
                icon = { ink -> Icon(Icons.Filled.ThumbDown, null, tint = ink, modifier = Modifier.size(14.dp)) },
                focusRequester = firstChoice,
                focusDown = focusDown,
                onFocusChange = { setFocus("hidden", it) },
                onClick = { choose(CurioRating.NotForMe) },
            )
            RatingChoice(
                label = stringResource(R.string.curio_rate_like),
                current = currentRating == CurioRating.Liked,
                icon = { ink -> Icon(Icons.Filled.ThumbUp, null, tint = ink, modifier = Modifier.size(14.dp)) },
                focusDown = focusDown,
                onFocusChange = { setFocus("liked", it) },
                onClick = { choose(CurioRating.Liked) },
            )
            RatingChoice(
                label = stringResource(R.string.curio_rate_love),
                current = currentRating == CurioRating.Loved,
                icon = { ink -> DoubleThumbUpIcon(tint = ink, size = 12.dp) },
                focusDown = focusDown,
                onFocusChange = { setFocus("loved", it) },
                onClick = { choose(CurioRating.Loved) },
            )
        }
    }
}

/** One of the three ratings: a Studio pill with its icon, its name, and a tick when it is the rating already given. */
@Composable
private fun RatingChoice(
    label: String,
    current: Boolean,
    icon: @Composable (Color) -> Unit,
    onClick: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
    focusDown: FocusRequester?,
    focusRequester: FocusRequester? = null,
) {
    StudioButton(
        label = "",
        onClick = onClick,
        tone = if (current) StudioTone.Current else StudioTone.Soft,
        height = 30.dp,
        horizontalPadding = 13.dp,
        focusRequester = focusRequester,
        focusDown = focusDown,
        onFocusChange = onFocusChange,
        content = { ink ->
            icon(ink)
            Spacer(Modifier.width(7.dp))
            Text(label, color = ink, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (current) {
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Filled.Check, contentDescription = null, tint = ink, modifier = Modifier.size(13.dp))
            }
        },
    )
}
