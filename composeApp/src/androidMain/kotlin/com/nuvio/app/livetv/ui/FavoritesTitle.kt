package com.nuvio.app.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.profiles.ProfileRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_filter_favorites
import org.jetbrains.compose.resources.stringResource

/** "Favorites", with the profile's name when there is more than one: everyone has their own. */
@Composable
internal fun favoritesTitle(): String {
    val profiles by ProfileRepository.state.collectAsStateWithLifecycle()
    val title = stringResource(Res.string.live_tv_filter_favorites)
    val owner = profiles.profiles.takeIf { it.size > 1 }
        ?.firstOrNull { it.profileIndex == ProfileRepository.activeProfileId }?.name?.trim()
    return if (owner.isNullOrEmpty()) title else "$title · $owner"
}
