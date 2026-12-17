package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.parental.ParentalControls

/**
 * Parental controls for the iOS Live TV screen.
 *
 * Rules (deterministic, applied in [IosLiveTvScreen]):
 *  - No 4-digit PIN in `settings.parentalPin` → nothing is locked, whatever `lockedGroups` holds.
 *  - With a PIN, a group needs it when its id is in `userState.lockedGroups` (On Demand "vod:"
 *    ids are ignored here) or, with "Lock adult groups automatically" on, when its display name
 *    looks adult ([ParentalControls.isAdult]).
 *  - An unlocked group stays open for the rest of the app session: unlocked ids live in
 *    [IosLiveTvSession.unlockedGroups] (memory only). They are forgotten when the app restarts,
 *    when the group is unlocked or deleted in Manage groups, when "Lock now" is tapped in
 *    Settings → Parental controls, or when the PIN is removed (which clears every group lock).
 *  - Locked groups keep a chip in the Channels and Guide group bars (with a lock icon); their
 *    channels are left out of All, Favorites, Recent, search, the Guide, Sports matching list and
 *    the player's channel switcher until the group is opened with the PIN.
 */

/** A pending PIN prompt raised from the Channels / Guide tabs or from starting playback. */
internal data class LtvUnlockRequest(
    /** Group ids the PIN opens when it is right. */
    val groupIds: Set<String>,
    /** Name shown in the message / toast ("Sports"). */
    val groupLabel: String,
    /** Channel to start playing once unlocked (Channels / Guide / Sports / Favorites / Recent). */
    val channel: LiveChannel? = null,
    /** Group name to select in the group bar once unlocked (locked group chip tap). */
    val selectGroup: String? = null,
)

/** True when [pin] is exactly four digits. */
internal fun ltvPinIsValid(pin: String): Boolean = pin.length == 4 && pin.all { it in '0'..'9' }

/**
 * Group ids that currently need the parental PIN. No PIN configured = nothing is locked. With a
 * PIN, explicit locks (`lockedGroups`, leaving out On Demand "vod:" ids) and, when
 * [lockAdultContent] is on, groups with an adult-looking display name are locked; ids in
 * [unlocked] stay open for this session.
 */
internal fun ltvEffectiveLockedGroupIds(
    parentalPin: String,
    lockedGroups: Set<String>,
    channels: List<LiveChannel>,
    lockAdultContent: Boolean,
    unlocked: Set<String>,
): Set<String> {
    if (parentalPin.isBlank()) return emptySet()
    val explicit = lockedGroups.asSequence().filter { !it.startsWith("vod:") }.toSet()
    val adult = if (lockAdultContent && parentalPin.length >= 4) {
        channels.asSequence().filter { ParentalControls.isAdult(it.group) }.map { it.groupId }.toSet()
    } else {
        emptySet()
    }
    return (explicit + adult) - unlocked
}

/** True when [groupId] should be offered as a lock in Manage groups (not an On Demand category). */
internal fun ltvIsChannelGroupId(groupId: String): Boolean = groupId.isNotBlank() && !groupId.startsWith("vod:")

/**
 * A four-digit PIN prompt, modeled on Android's `PinDialog`: with [setting] it asks for a new PIN
 * ("Choose four digits…"); with [expected] it checks the PIN against it and shows "That PIN is
 * wrong" on a mismatch. [onPin] is only called with a valid (and, when [expected] is given,
 * correct) PIN; the caller decides whether that closes the prompt or moves to the next step.
 */
@Composable
internal fun LtvPinDialog(
    title: String,
    setting: Boolean = false,
    expected: String? = null,
    onPin: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
        ) {
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(12.dp))
            LtvTextField(
                label = if (setting) "New PIN" else "PIN",
                value = pin,
                onValueChange = { text ->
                    pin = text.filter { it in '0'..'9' }.take(4)
                    wrong = false
                },
                placeholder = "4 digits",
                password = true,
                keyboardType = KeyboardType.NumberPassword,
                isError = wrong,
                supportingText = when {
                    wrong -> "That PIN is wrong. Try again."
                    setting -> "Choose four digits. You'll need them to open locked groups."
                    else -> "Enter your 4-digit parental PIN."
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
                LtvPillButton(
                    text = if (setting) "Set PIN" else "Unlock",
                    onClick = {
                        if (ltvPinIsValid(pin)) {
                            if (expected != null && pin != expected) wrong = true else onPin(pin)
                        } else {
                            wrong = true
                        }
                    },
                    accent = true,
                    enabled = pin.length == 4,
                )
            }
        }
    }
}
