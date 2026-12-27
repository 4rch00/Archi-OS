package com.nuvio.app.livetv.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.AlucardAwake
import com.nuvio.app.features.profiles.ProfileRepository
import androidx.compose.ui.unit.dp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.favorites_offer_hint
import nuvio.composeapp.generated.resources.favorites_offer_own
import nuvio.composeapp.generated.resources.favorites_offer_take_over
import nuvio.composeapp.generated.resources.favorites_offer_title
import org.jetbrains.compose.resources.stringResource

/** Asked once in a profile without favorites: start its own, or take over the first profile's. */
@Composable
internal fun FavoritesOffer(vm: LiveTvViewModel) {
    val offer by vm.favoritesOffer.collectAsStateWithLifecycle()
    val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
    val first = profiles.profiles.firstOrNull { it.profileIndex == 1 }?.name?.trim()
    if (!offer || first.isNullOrEmpty()) return
    AlertDialog(
        onDismissRequest = { vm.answerFavoritesOffer(false) },
        icon = { AlucardAwake(height = 56.dp) },
        title = { Text(stringResource(Res.string.favorites_offer_title)) },
        text = { Text(stringResource(Res.string.favorites_offer_hint)) },
        confirmButton = { TextButton(onClick = { vm.answerFavoritesOffer(false) }) { Text(stringResource(Res.string.favorites_offer_own)) } },
        dismissButton = { TextButton(onClick = { vm.answerFavoritesOffer(true) }) { Text(stringResource(Res.string.favorites_offer_take_over, first)) } },
    )
}
