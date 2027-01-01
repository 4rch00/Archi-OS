package com.nuvio.tv.ui.components.posteroptions

import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Divider
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import com.nuvio.tv.core.curio.CurioReactions
import com.nuvio.tv.core.curio.curioRatingOf
import com.nuvio.tv.ui.screens.curio.MenuRateButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalImpact
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalConfirmation
import com.nuvio.tv.core.tracking.LOCAL_LIBRARY_LIST_KEY
import com.nuvio.tv.core.tracking.supportsMembershipFor
import com.nuvio.tv.domain.model.LibraryListTab
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.domain.model.localizedMembershipTitle
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.ui.components.NuvioDialog
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch
import com.nuvio.tv.core.curio.CurioStoreEntryPoint
import com.nuvio.tv.core.curio.curioRatingKey
import com.nuvio.tv.livetv.data.CustomChannelDef
import com.nuvio.tv.livetv.ui.AddToChannelDialog
import com.nuvio.tv.livetv.ui.metaMovieEntry
import com.nuvio.tv.livetv.ui.metaSeasonOptions

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PosterOptionsDialog(
    title: String,
    isInLibrary: Boolean,
    isLibraryPending: Boolean,
    showManageLists: Boolean,
    isWatched: Boolean,
    isWatchedPending: Boolean,
    onDismiss: () -> Unit,
    onDetails: () -> Unit,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
    /** Live TV fork: the Calendar's bell for a show ("Ring the bell…"), when offered. */
    bellLabel: String? = null,
    onBell: () -> Unit = {},
    /** Live TV fork: turn a series into a 24/7 channel ("Add as Live TV channel"), when offered. */
    seriesChannelLabel: String? = null,
    onSeriesChannel: () -> Unit = {},
    seriesChannelPending: Boolean = false,
    /** Curio ratings: Rate, opening Not for me, Like it and Love it. Offered for films and series. */
    showRate: Boolean = false,
    onRate: (com.nuvio.tv.core.curio.CurioReaction) -> Unit = {},
    currentRating: com.nuvio.tv.core.curio.CurioReaction? = null,
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.home_poster_dialog_subtitle)
    ) {
        if (showRate) {
            MenuRateButton(currentRating = currentRating, onRate = onRate)
        }

        Button(
            onClick = onDetails,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(primaryFocusRequester),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(stringResource(R.string.cw_action_go_to_details))
        }

        Button(
            onClick = onToggleLibrary,
            enabled = !isLibraryPending,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(
                if (showManageLists) {
                    stringResource(R.string.library_manage_lists)
                } else {
                    if (isInLibrary) {
                        stringResource(R.string.hero_remove_from_library)
                    } else {
                        stringResource(R.string.hero_add_to_library)
                    }
                }
            )
        }

        if (bellLabel != null) {
            Button(
                onClick = onBell,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(bellLabel)
            }
        }

        if (seriesChannelLabel != null) {
            Button(
                onClick = onSeriesChannel,
                enabled = !seriesChannelPending,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(seriesChannelLabel)
            }
        }

        Button(
            onClick = onToggleWatched,
            enabled = !isWatchedPending,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(
                if (isWatched) {
                    stringResource(R.string.hero_mark_unwatched)
                } else {
                    stringResource(R.string.hero_mark_watched)
                }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun PosterListPickerDialog(
    title: String,
    tabs: List<LibraryListTab>,
    membership: Map<String, Boolean>,
    isPending: Boolean,
    error: String?,
    onToggle: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val primaryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        primaryFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.detail_lists_subtitle),
        width = 500.dp
    ) {
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFFB6B6)
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(tabs, key = { it.key }) { tab ->
                val selected = membership[tab.key] == true
                Button(
                    onClick = { onToggle(tab.key) },
                    enabled = !isPending,
                    modifier = (if (tab.key == tabs.firstOrNull()?.key) {
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(primaryFocusRequester)
                    } else {
                        Modifier.fillMaxWidth()
                    }).semantics {
                        role = Role.Checkbox
                        toggleableState = if (selected) ToggleableState.On else ToggleableState.Off
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = NuvioTheme.colors.BackgroundCard,
                        contentColor = NuvioTheme.colors.TextPrimary
                    )
                ) {
                    Text(
                        text = tab.localizedMembershipTitle(),
                        modifier = Modifier.weight(1f),
                        fontWeight = if (selected) FontWeight.SemiBold else null,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .size(20.dp)
                        )
                    }
                }
            }
        }

        Divider(color = NuvioTheme.colors.Border, thickness = NuvioTheme.spacing.hairline)

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Button(
                onClick = onSave,
                enabled = !isPending,
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary
                )
            ) {
                Text(if (isPending) stringResource(R.string.action_saving) else stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
fun PosterOptionsHost(
    state: PosterOptionsState,
    controller: PosterOptionsController,
    onNavigateToDetail: (id: String, type: String, addonBaseUrl: String) -> Unit,
    /** Live TV fork: offer the Calendar's bell for shows (Search). */
    calendarBell: Boolean = false
) {
    val target = state.target
    // Lives as long as the host, not the dialog: the bell dismisses the dialog on tap, and a scope made
    // inside the dialog would be cancelled before the save finished. Curio's ratings from the poster menu
    // run here too, for the same reason.
    val hostScope = rememberCoroutineScope()
    // Curio ratings from the poster menu. The store is reached through its entry point, so callers need no change.
    val context = LocalContext.current
    val curioStore = remember(context) {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java).curioStore()
        }.getOrNull()
    }
    val curioReactions = remember(curioStore) { curioStore?.reactions ?: MutableStateFlow(CurioReactions()) }
    val reactionsNow by curioReactions.collectAsState()
    if (target != null) {
        val rateKey = curioRatingKey(target.apiType, state.originalItemId ?: target.id)
        val isSeries = isSeriesLikeType(target.apiType)
        val bell = if (calendarBell && isSeries) {
            com.nuvio.tv.livetv.calendar.rememberShowBell(
                id = target.id,
                imdbId = null,
                name = target.name,
                poster = target.poster,
                background = target.background,
                scope = hostScope,
            )
        } else null
        PosterOptionsDialog(
            title = target.name,
            isInLibrary = state.isInLibrary,
            isLibraryPending = state.isLibraryPending,
            showManageLists = state.libraryListTabs.isNotEmpty() || state.librarySourceMode != LibrarySourceMode.LOCAL,
            isWatched = state.isWatched,
            isWatchedPending = state.isWatchedPending,
            onDismiss = { controller.dismiss() },
            onDetails = {
                onNavigateToDetail(target.id, target.apiType, state.addonBaseUrl)
                controller.dismiss()
            },
            onToggleLibrary = {
                if (state.librarySourceMode != LibrarySourceMode.LOCAL) {
                    controller.openListPicker()
                } else {
                    controller.toggleLibrary()
                    controller.dismiss()
                }
            },
            onToggleWatched = {
                if (isSeries) {
                    controller.toggleSeriesWatched()
                } else {
                    controller.toggleMovieWatched()
                }
                controller.dismiss()
            },
            bellLabel = bell?.let { if (it.on) tr("Turn off the bell") else tr("Ring the bell (new episodes on your Calendar)") },
            onBell = {
                bell?.toggle?.invoke()
                controller.dismiss()
            },
            // Add to a 24/7 channel (a series in the seasons picked, or the film itself): opens
            // the channel card instead of toggling a one-series channel on the spot.
            seriesChannelLabel = if (isSeries || target.apiType.equals("movie", ignoreCase = true)) {
                when {
                    state.seriesChannelPending -> context.getString(R.string.series_channel_adding)
                    else -> context.getString(R.string.channel_add_to_menu)
                }
            } else null,
            onSeriesChannel = { controller.openAddToChannel() },
            seriesChannelPending = state.seriesChannelPending,
            showRate = rateKey != null && curioStore != null,
            // Rating keeps the menu open, so Rate shows the rating that was chosen, as on the Curio page.
            currentRating = rateKey?.let { curioRatingOf(reactionsNow, it) },
            onRate = { reaction ->
                val store = curioStore
                if (store != null && rateKey != null) {
                    hostScope.launch { runCatching { store.react(rateKey, reaction) } }
                }
            },
        )
    }

    if (state.listPickerActive) {
        val localTab = LibraryListTab(
            key = LOCAL_LIBRARY_LIST_KEY,
            title = stringResource(R.string.trakt_library_source_nuvio),
            type = LibraryListTab.Type.WATCHLIST
        )
        val contentType = state.listPickerContentType.orEmpty()
        val destinationTabs = state.libraryListTabs.filter { tab ->
            tab.supportsMembershipFor(contentType)
        }
        PosterListPickerDialog(
            title = state.listPickerTitle.orEmpty(),
            tabs = listOf(localTab) + destinationTabs,
            membership = state.listPickerMembership,
            isPending = state.listPickerPending,
            error = state.listPickerError,
            onToggle = { key -> controller.toggleListMembership(key) },
            onSave = { controller.saveListPicker() },
            onDismiss = { controller.dismissListPicker() }
        )
    }

    // Live TV fork: the "add to a 24/7 channel" card for this title, over the poster menu.
    val addMeta = state.addChannelMeta
    if (state.showAddToChannel && addMeta != null) {
        var customDefs by remember(addMeta.id) { mutableStateOf<List<CustomChannelDef>>(emptyList()) }
        LaunchedEffect(addMeta.id) { customDefs = controller.loadCustomChannels() }
        AddToChannelDialog(
            title = addMeta.name,
            seasons = remember(addMeta.id) { metaSeasonOptions(addMeta) },
            movie = remember(addMeta.id) { metaMovieEntry(addMeta) },
            existingChannels = customDefs,
            onDismiss = { controller.dismissAddToChannel() },
            onConfirm = { targetId, newName, shuffle, entries ->
                controller.addToCustomChannel(targetId, newName, shuffle, entries)
            },
        )
    }

    val confirmations = state.removalConfirmations
    if (confirmations.isNotEmpty()) {
        TrackingRemovalConfirmationDialog(
            itemTitle = state.listPickerTitle.orEmpty(),
            confirmations = confirmations,
            isPending = state.listPickerPending,
            onConfirm = controller::confirmDestructiveRemoval,
            onDismiss = controller::cancelDestructiveRemoval
        )
    }
}

@Composable
fun TrackingRemovalConfirmationDialog(
    itemTitle: String,
    confirmations: List<TrackingMembershipRemovalConfirmation>,
    isPending: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val providers = confirmations.joinToString { confirmation ->
        confirmation.providerId.storageId.replaceFirstChar(Char::uppercase)
    }
    val impacts = confirmations.flatMapTo(linkedSetOf()) { confirmation -> confirmation.impacts }
    val impact = when (impacts) {
        setOf(TrackingMembershipRemovalImpact.WATCHED_HISTORY) ->
            stringResource(R.string.tracking_removal_impact_history)
        setOf(TrackingMembershipRemovalImpact.RATING) ->
            stringResource(R.string.tracking_removal_impact_rating)
        else -> stringResource(R.string.tracking_removal_impact_history_rating)
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.tracking_removal_title, providers),
        subtitle = stringResource(R.string.tracking_removal_message, itemTitle, providers, impact),
        width = 560.dp,
        suppressFirstKeyUp = false
    ) {
        Button(
            onClick = onConfirm,
            enabled = !isPending,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.action_remove_anyway))
        }
        Button(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                contentColor = NuvioTheme.colors.TextPrimary
            )
        ) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}
