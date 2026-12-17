package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.model.ChannelGroup
import com.nuvio.app.livetv.model.CustomGroup
import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgChannelEntry
import com.nuvio.app.livetv.model.EpgSourceChannels
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.LiveUserState
import com.nuvio.app.livetv.parental.ParentalControls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Channel & group management and the parental-PIN pieces of the iOS Live TV screen, opened from
 * Settings → "Channels & groups". Everything is saved through the shared [IosLiveTvSession]
 * wrappers (which call `LiveTvPreferences`), so the Channels, Guide and Settings tabs update at
 * once from `session.channels` / `session.userState`.
 *
 * Tabs: "Channels" (search, per-channel rename / number / logo / hide / reset edits) and "Groups"
 * (rename, move, hide, PIN lock, reset, custom groups with a member editor, hidden-group restore
 * list). Locking a group without a PIN set first asks for a new 4-digit PIN.
 */

internal enum class LtvManageSection { Channels, Groups }

/** One channel as the Manage list shows it. */
private data class LtvManagedChannel(
    val channel: LiveChannel,
    val isHidden: Boolean,
    val isRenamed: Boolean,
    val isRenumbered: Boolean,
    val hasCustomLogo: Boolean,
    val hasGuideOverride: Boolean = false,
    val hasPlaybackPrefs: Boolean = false,
)

/** The quality labels a channel can be saved with (blank = default / no saved label). */
private val LtvChannelQualityOptions = listOf(
    "" to "Default",
    "SD" to "SD",
    "HD" to "HD",
    "FHD" to "FHD",
    "4K" to "4K",
)

/** One group row in Manage groups (standard playlist group, saved-only leftover, or custom group). */
internal data class LtvManagedGroup(
    val id: String,
    val name: String,
    val channelCount: Int,
    val hidden: Boolean,
    /** Explicitly locked in `userState.lockedGroups`. */
    val locked: Boolean,
    /** Needs the PIN right now (explicit lock or adult auto-lock, and not opened this session). */
    val needsPin: Boolean,
    val isCustom: Boolean,
    val isRenamed: Boolean,
)

/** Fallback title for a group id with no channels to read the title from. */
internal fun ltvGroupFallbackName(groupId: String): String = when {
    groupId.startsWith(ChannelGroup.CUSTOM_PREFIX) -> "My group"
    groupId.contains("::") -> groupId.substringAfter("::").ifBlank { groupId }
    else -> groupId.ifBlank { "Other" }
}

/**
 * Every group the user can manage, in the order the group bar shows them: your own (custom)
 * groups first, then the playlists' groups in channel order, with `userState.groupOrder` applied
 * on top. Groups that only exist in saved state (renamed, hidden, locked or ordered but with no
 * channels right now) are kept so they can still be renamed, unlocked or unhidden.
 */
internal fun ltvManagedGroups(
    channels: List<LiveChannel>,
    userState: LiveUserState,
    parentalPin: String,
    lockAdultContent: Boolean,
    unlocked: Set<String>,
): List<LtvManagedGroup> {
    val effective = ltvEffectiveLockedGroupIds(parentalPin, userState.lockedGroups, channels, lockAdultContent, unlocked)
    val adultAutoLock = parentalPin.length >= 4 && lockAdultContent
    val byId = LinkedHashMap<String, MutableList<LiveChannel>>()
    channels.forEach { channel -> byId.getOrPut(channel.groupId) { mutableListOf() }.add(channel) }
    val standard = LinkedHashMap<String, LtvManagedGroup>()
    byId.forEach { (id, list) ->
        // The channel store has already applied userState.groupNames to channel.group.
        val title = list.first().group.ifBlank { "Other" }
        standard[id] = LtvManagedGroup(
            id = id,
            name = title,
            channelCount = list.size,
            hidden = id in userState.hiddenGroups,
            locked = id in userState.lockedGroups,
            needsPin = id in effective,
            isCustom = false,
            isRenamed = id in userState.groupNames,
        )
    }
    val savedIds = LinkedHashSet<String>()
    savedIds.addAll(userState.groupOrder)
    savedIds.addAll(userState.hiddenGroups)
    savedIds.addAll(userState.lockedGroups)
    savedIds.addAll(userState.groupNames.keys)
    savedIds.forEach { id ->
        if (!ltvIsChannelGroupId(id) || id in standard || id.startsWith(ChannelGroup.CUSTOM_PREFIX)) return@forEach
        val name = userState.groupNames[id]?.takeIf { it.isNotBlank() } ?: ltvGroupFallbackName(id)
        standard[id] = LtvManagedGroup(
            id = id,
            name = name,
            channelCount = 0,
            hidden = id in userState.hiddenGroups,
            locked = id in userState.lockedGroups,
            needsPin = id in effective,
            isCustom = false,
            isRenamed = id in userState.groupNames,
        )
    }
    val presentKeys = channels.mapTo(HashSet()) { it.key }
    val custom = userState.customGroups.map { group ->
        LtvManagedGroup(
            id = group.id,
            name = group.name,
            channelCount = group.channelKeys.count { it in presentKeys },
            hidden = group.id in userState.hiddenGroups,
            locked = group.id in userState.lockedGroups,
            needsPin = group.id in effective || (adultAutoLock && ParentalControls.isAdult(group.name) && group.id !in unlocked),
            isCustom = true,
            isRenamed = false,
        )
    }
    val natural = custom + standard.values.toList()
    val naturalIndex = natural.withIndex().associate { (index, group) -> group.id to index }
    val orderIndex = userState.groupOrder.withIndex().associate { (index, id) -> id to index }
    return natural.sortedWith(
        compareBy<LtvManagedGroup>(
            { group -> orderIndex[group.id] ?: (1_000_000 + (naturalIndex[group.id] ?: 0)) },
            { group -> naturalIndex[group.id] ?: 0 },
        )
    )
}

/** Name to show for a locked group id in the Parental controls summary. */
internal fun ltvLockedGroupLabel(
    groupId: String,
    groupNames: Map<String, String>,
    customGroups: List<CustomGroup>,
    channels: List<LiveChannel>,
): String {
    groupNames[groupId]?.takeIf { it.isNotBlank() }?.let { return it }
    customGroups.firstOrNull { it.id == groupId }?.let { return it.name }
    channels.firstOrNull { it.groupId == groupId }?.group?.takeIf { it.isNotBlank() }?.let { return it }
    return ltvGroupFallbackName(groupId)
}

/** A one-line text prompt (rename group, new custom group, rename On Demand category). */
internal data class LtvPromptSpec(
    val title: String,
    val label: String,
    val initial: String,
    val placeholder: String,
    val hint: String?,
    val confirmText: String,
    val onConfirm: (String) -> Unit,
)

@Composable
internal fun IosLiveTvManageView(
    initialSection: LtvManageSection,
    bottomPadding: Dp,
    onBack: () -> Unit,
) {
    val session = remember { IosLiveTvSession }
    val scope = rememberCoroutineScope()
    val channels by session.channels.collectAsState()
    val user by session.userState.collectAsState()
    val settings by session.settings.collectAsState()
    val unlocked by session.unlockedGroups.collectAsState()
    val guideSources by session.guideSources.collectAsState()
    val guideSourcesLoading by session.guideSourcesLoading.collectAsState()

    var section by remember { mutableStateOf(initialSection) }
    var channelQuery by remember { mutableStateOf("") }
    var banner by remember { mutableStateOf<LtvBanner?>(null) }
    var bannerSerial by remember { mutableStateOf(0) }
    var editChannelKey by remember { mutableStateOf<String?>(null) }
    var guidePickerKey by remember { mutableStateOf<String?>(null) }
    var actionGroupId by remember { mutableStateOf<String?>(null) }
    var memberGroupId by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<LtvPromptSpec?>(null) }
    var pinToCreate by remember { mutableStateOf<LtvManagedGroup?>(null) }
    var confirmResetChannels by remember { mutableStateOf(false) }
    var confirmResetEpg by remember { mutableStateOf(false) }
    var confirmResetGroups by remember { mutableStateOf(false) }
    var confirmDeleteGroup by remember { mutableStateOf<LtvManagedGroup?>(null) }

    // Reading the guides' channel lists only starts when the editor / guide picker needs them.
    LaunchedEffect(editChannelKey, guidePickerKey) {
        if (editChannelKey != null || guidePickerKey != null) session.prepareGuidePicker()
    }

    fun notify(text: String, isError: Boolean = false) {
        banner = LtvBanner(text = text, isError = isError)
        bannerSerial += 1
    }

    LaunchedEffect(bannerSerial) {
        val current = banner
        if (current != null) {
            delay(if (current.isError) 7_000L else 4_500L)
            banner = null
        }
    }

    fun launchAction(success: String? = null, action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                if (success != null) notify(success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                notify("Couldn't save the change: ${e.message ?: "unknown error"}", isError = true)
            }
        }
    }

    val memberGroup = memberGroupId?.let { id -> user?.customGroups?.firstOrNull { it.id == id } }
    val groups = remember(channels, user, settings.parentalPin, settings.lockAdultContent, unlocked) {
        val state = user ?: return@remember emptyList<LtvManagedGroup>()
        ltvManagedGroups(channels, state, settings.parentalPin, settings.lockAdultContent, unlocked)
    }
    val actionGroup = actionGroupId?.let { id -> groups.firstOrNull { it.id == id } }

    val handleBack: () -> Unit = {
        if (memberGroupId != null) {
            memberGroupId = null
        } else {
            onBack()
        }
    }
    PlatformBackHandler(enabled = true) { handleBack() }

    Box(Modifier.fillMaxSize().background(LiveTvIosColors.background)) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).clickable(onClick = handleBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = LiveTvIosColors.text,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (memberGroup != null) {
                            memberGroup.name
                        } else {
                            when (section) {
                                LtvManageSection.Channels -> "Manage channels"
                                LtvManageSection.Groups -> "Manage groups"
                            }
                        },
                        color = LiveTvIosColors.text,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (memberGroup != null) {
                            "Channels in this group · reorder, add or remove"
                        } else {
                            "Settings › Channels & groups"
                        },
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (memberGroup == null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LtvGroupChip(
                        label = "Channels",
                        selected = section == LtvManageSection.Channels,
                        onClick = { section = LtvManageSection.Channels },
                    )
                    LtvGroupChip(
                        label = "Groups",
                        selected = section == LtvManageSection.Groups,
                        onClick = { section = LtvManageSection.Groups },
                    )
                }
            }
            banner?.let { current -> LtvBannerBar(banner = current, onDismiss = { banner = null }) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val state = user
                if (state == null) {
                    LtvLoadingState(modifier = Modifier.fillMaxSize(), label = "Loading…")
                } else if (memberGroup != null) {
                    LtvCustomGroupMembersPane(
                        group = memberGroup,
                        channels = channels,
                        bottomPadding = bottomPadding,
                        onMove = { key, delta ->
                            launchAction { session.moveInCustomGroup(memberGroup.id, key, delta) }
                        },
                        onRemove = { key ->
                            launchAction("Removed from \"${memberGroup.name}\"") {
                                session.removeFromCustomGroup(memberGroup.id, key)
                            }
                        },
                        onAdd = { key ->
                            launchAction("Added to \"${memberGroup.name}\"") {
                                session.addToCustomGroup(memberGroup.id, key)
                            }
                        },
                    )
                } else if (section == LtvManageSection.Channels) {
                    LtvManageChannelsPane(
                        channels = channels,
                        user = state,
                        query = channelQuery,
                        onQueryChange = { channelQuery = it },
                        bottomPadding = bottomPadding,
                        onEditChannel = { channel -> editChannelKey = channel.key },
                        onResetAll = { confirmResetChannels = true },
                        onResetEpg = { confirmResetEpg = true },
                    )
                } else {
                    LtvManageGroupsPane(
                        groups = groups,
                        user = state,
                        bottomPadding = bottomPadding,
                        onOpenGroup = { group -> actionGroupId = group.id },
                        onNewGroup = {
                            prompt = LtvPromptSpec(
                                title = "New group",
                                label = "Group name",
                                initial = "",
                                placeholder = "e.g. Kids",
                                hint = "Your own group starts empty. Next you pick which channels go in it.",
                                confirmText = "Create",
                                onConfirm = { text ->
                                    val name = text.trim()
                                    if (name.isNotBlank()) {
                                        prompt = null
                                        scope.launch {
                                            try {
                                                val id = session.createCustomGroup(name)
                                                notify("Created \"$name\". Add channels to it.")
                                                memberGroupId = id
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Throwable) {
                                                notify(
                                                    "Couldn't create the group: ${e.message ?: "unknown error"}",
                                                    isError = true,
                                                )
                                            }
                                        }
                                    }
                                },
                            )
                        },
                        onResetAll = { confirmResetGroups = true },
                        onShowGroup = { group ->
                            launchAction("Showing \"${group.name}\"") { session.setGroupHidden(group.id, false) }
                        },
                        onShowAllHidden = {
                            launchAction("Showing all hidden groups") { session.clearHiddenGroups() }
                        },
                    )
                }
            }
        }

        // ---- Dialogs (drawn above the Manage panes) ----

        user?.let { state ->
            val channelToEdit = editChannelKey?.let { key -> channels.firstOrNull { it.key == key } }
            if (channelToEdit != null) {
                LtvChannelEditDialog(
                    channel = channelToEdit,
                    savedName = state.channelNames[channelToEdit.key],
                    savedNumber = state.channelNumbers[channelToEdit.key],
                    savedLogo = state.channelLogos[channelToEdit.key],
                    savedEpg = state.epgOverrides[channelToEdit.key],
                    savedAudio = state.channelAudio[channelToEdit.key],
                    savedCaptions = state.channelCaptions[channelToEdit.key],
                    savedQuality = state.channelQuality[channelToEdit.key],
                    guideSources = guideSources,
                    isHidden = channelToEdit.key in state.hiddenChannels,
                    onSave = { name, number, logo, audio, captions, quality ->
                        val key = channelToEdit.key
                        editChannelKey = null
                        guidePickerKey = null
                        launchAction("Saved \"${channelToEdit.name.ifBlank { "channel" }}\"") {
                            session.setChannelName(key, name)
                            session.setChannelNumber(key, number)
                            session.setChannelLogo(key, logo)
                            session.setChannelAudio(key, audio)
                            session.setChannelCaptions(key, captions)
                            session.setChannelQuality(key, quality)
                        }
                    },
                    onToggleHidden = {
                        val key = channelToEdit.key
                        val hide = key !in state.hiddenChannels
                        launchAction(if (hide) "Hid \"${channelToEdit.name.ifBlank { "channel" }}\"" else "Showed \"${channelToEdit.name.ifBlank { "channel" }}\"") {
                            session.setChannelHidden(key, hide)
                        }
                    },
                    onReset = {
                        val key = channelToEdit.key
                        launchAction("Edits reset") {
                            session.setChannelName(key, null)
                            session.setChannelNumber(key, null)
                            session.setChannelLogo(key, null)
                            session.setChannelAudio(key, null)
                            session.setChannelCaptions(key, null)
                            session.setChannelQuality(key, "")
                        }
                    },
                    onChangeGuide = { guidePickerKey = channelToEdit.key },
                    onDismiss = {
                        editChannelKey = null
                        guidePickerKey = null
                    },
                )
            }

            // "Change guide" picker: shown above the channel editor so unsaved edits are kept.
            val guideChannel = guidePickerKey?.let { key -> channels.firstOrNull { it.key == key } }
            if (guideChannel != null) {
                val currentAssignment = state.epgOverrides[guideChannel.key]
                LtvGuidePickerDialog(
                    channel = guideChannel,
                    current = currentAssignment,
                    sources = guideSources,
                    loading = guideSourcesLoading,
                    onPick = { assignment ->
                        guidePickerKey = null
                        val key = guideChannel.key
                        val label = when {
                            assignment == null -> "Automatic"
                            assignment.isNone -> "No guide"
                            else -> "the picked guide channel"
                        }
                        launchAction("Guide for \"${guideChannel.name.ifBlank { "channel" }}\" set to $label") {
                            session.setEpgOverride(key, assignment)
                        }
                    },
                    onDismiss = { guidePickerKey = null },
                )
            }

            val group = actionGroup
            if (group != null) {
                val index = groups.indexOfFirst { it.id == group.id }
                LtvGroupActionsDialog(
                    group = group,
                    canMoveUp = index > 0,
                    canMoveDown = index >= 0 && index < groups.lastIndex,
                    onRename = {
                        actionGroupId = null
                        prompt = LtvPromptSpec(
                            title = "Rename group",
                            label = "Group name",
                            initial = group.name,
                            placeholder = group.name,
                            hint = if (group.isCustom) {
                                "Leave it empty to keep the current name."
                            } else {
                                "Leave it empty to go back to the playlist's group name."
                            },
                            confirmText = "Save",
                            onConfirm = { text ->
                                prompt = null
                                launchAction("Group renamed") {
                                    session.setGroupName(group.id, text.ifBlank { null })
                                }
                            },
                        )
                    },
                    onMoveUp = {
                        actionGroupId = null
                        launchAction { session.moveGroup(group.id, -1, groups.map { it.id }) }
                    },
                    onMoveDown = {
                        actionGroupId = null
                        launchAction { session.moveGroup(group.id, 1, groups.map { it.id }) }
                    },
                    onToggleHidden = {
                        actionGroupId = null
                        val hide = !group.hidden
                        launchAction(if (hide) "Hid \"${group.name}\"" else "Showing \"${group.name}\"") {
                            session.setGroupHidden(group.id, hide)
                        }
                    },
                    onToggleLock = {
                        actionGroupId = null
                        if (group.locked) {
                            launchAction("Removed the PIN lock from \"${group.name}\"") {
                                session.setGroupLocked(group.id, false)
                            }
                        } else if (settings.parentalPin.isBlank()) {
                            // Locking needs a PIN first: ask for one, then lock the group.
                            pinToCreate = group
                        } else {
                            launchAction("\"${group.name}\" is now locked with your PIN") {
                                session.setGroupLocked(group.id, true)
                            }
                        }
                    },
                    onResetName = {
                        actionGroupId = null
                        launchAction("Group name reset") { session.setGroupName(group.id, null) }
                    },
                    onEditMembers = {
                        actionGroupId = null
                        memberGroupId = group.id
                    },
                    onDelete = {
                        actionGroupId = null
                        confirmDeleteGroup = group
                    },
                    onDismiss = { actionGroupId = null },
                )
            }

            prompt?.let { spec ->
                LtvTextPromptDialog(
                    spec = spec,
                    onDismiss = { prompt = null },
                )
            }

            pinToCreate?.let { target ->
                LtvPinDialog(
                    title = "Set a PIN to lock \"${target.name}\"",
                    setting = true,
                    onPin = { pin ->
                        pinToCreate = null
                        launchAction("PIN set. \"${target.name}\" is locked.") {
                            session.setParentalPin(pin)
                            session.setGroupLocked(target.id, true)
                        }
                    },
                    onDismiss = { pinToCreate = null },
                )
            }

            confirmDeleteGroup?.let { target ->
                LtvConfirmDialog(
                    title = "Delete \"${target.name}\"?",
                    message = "Your own group goes away. Its channels stay in their own groups.",
                    confirmText = "Delete",
                    destructive = true,
                    onConfirm = {
                        confirmDeleteGroup = null
                        if (memberGroupId == target.id) memberGroupId = null
                        launchAction("Deleted \"${target.name}\"") { session.deleteCustomGroup(target.id) }
                    },
                    onDismiss = { confirmDeleteGroup = null },
                )
            }

            if (confirmResetChannels) {
                LtvConfirmDialog(
                    title = "Reset channel edits?",
                    message = "Channel names and numbers go back to the playlist's; changed logos, preferred audio, captions and quality labels are cleared. Hidden channels, favorites and guide assignments stay as they are.",
                    confirmText = "Reset",
                    destructive = true,
                    onConfirm = {
                        confirmResetChannels = false
                        launchAction("Channel edits reset") { session.resetAllChannelEdits() }
                    },
                    onDismiss = { confirmResetChannels = false },
                )
            }

            if (confirmResetEpg) {
                LtvConfirmDialog(
                    title = "Reset guide (EPG) overrides?",
                    message = "Every channel goes back to automatic guide matching. Channels set to \"No guide\" get their listings back on the next match.",
                    confirmText = "Reset",
                    destructive = true,
                    onConfirm = {
                        confirmResetEpg = false
                        launchAction("Guide overrides reset. Rebuilding the guide…") { session.resetEpgOverrides() }
                    },
                    onDismiss = { confirmResetEpg = false },
                )
            }

            if (confirmResetGroups) {
                LtvConfirmDialog(
                    title = "Reset group edits?",
                    message = "Group names and the custom group order go back to the playlist's. Hidden groups, locked groups and your own groups stay as they are.",
                    confirmText = "Reset",
                    destructive = true,
                    onConfirm = {
                        confirmResetGroups = false
                        launchAction("Group edits reset") { session.resetGroupEdits() }
                    },
                    onDismiss = { confirmResetGroups = false },
                )
            }
        }
    }
}

// ---- Channels pane -----------------------------------------------------------

@Composable
private fun LtvManageChannelsPane(
    channels: List<LiveChannel>,
    user: LiveUserState,
    query: String,
    onQueryChange: (String) -> Unit,
    bottomPadding: Dp,
    onEditChannel: (LiveChannel) -> Unit,
    onResetAll: () -> Unit,
    onResetEpg: () -> Unit,
) {
    val hiddenKeys = user.hiddenChannels
    val prepared = remember(
        channels,
        hiddenKeys,
        user.channelNames,
        user.channelNumbers,
        user.channelLogos,
        user.channelAudio,
        user.channelCaptions,
        user.channelQuality,
        user.epgOverrides,
    ) {
        channels.map { channel ->
            LtvManagedChannel(
                channel = channel,
                isHidden = channel.key in hiddenKeys,
                isRenamed = channel.key in user.channelNames,
                isRenumbered = channel.key in user.channelNumbers,
                hasCustomLogo = channel.key in user.channelLogos,
                hasGuideOverride = channel.key in user.epgOverrides,
                hasPlaybackPrefs = channel.key in user.channelAudio ||
                    channel.key in user.channelCaptions ||
                    !user.channelQuality[channel.key].isNullOrBlank(),
            )
        }
    }
    val filtered = remember(prepared, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            prepared
        } else {
            prepared.filter { item ->
                val channel = item.channel
                channel.name.lowercase().contains(q) ||
                    channel.group.lowercase().contains(q) ||
                    (channel.number > 0 && channel.number.toString() == q)
            }
        }
    }
    val hiddenCount = remember(prepared) { prepared.count { it.isHidden } }
    val hasEdits = user.channelNames.isNotEmpty() || user.channelNumbers.isNotEmpty() || user.channelLogos.isNotEmpty() ||
        user.channelAudio.isNotEmpty() || user.channelCaptions.isNotEmpty() ||
        user.channelQuality.values.any { it.isNotBlank() }
    val guideOverrideCount = user.epgOverrides.size
    Column(Modifier.fillMaxSize()) {
        LtvSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = "Search channels",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = buildString {
                        append(channels.size).append(" channel").append(if (channels.size == 1) "" else "s")
                        if (hiddenCount > 0) append(" · ").append(hiddenCount).append(" hidden")
                    },
                    color = LiveTvIosColors.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Tap a channel to change its name, number, logo, guide, audio, captions or quality, hide it, or reset its edits.",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            LtvPillButton(
                text = "Reset edits",
                onClick = onResetAll,
                icon = Icons.Default.Refresh,
                enabled = hasEdits,
            )
        }
        if (guideOverrideCount > 0) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "$guideOverrideCount channel${if (guideOverrideCount == 1) "" else "s"} with a hand-picked guide",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                LtvPillButton(
                    text = "Reset EPG overrides",
                    onClick = onResetEpg,
                    icon = Icons.Default.Refresh,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        when {
            channels.isEmpty() -> LtvEmptyState(
                icon = Icons.Default.Search,
                title = "No channels yet",
                message = "Add a playlist in the Playlists tab first. Its channels then show up here.",
                modifier = Modifier.fillMaxSize(),
            )
            filtered.isEmpty() -> LtvEmptyState(
                icon = Icons.Default.Search,
                title = "No channels match \"${query.trim()}\"",
                message = "Try a different name, group or number, or clear the search.",
                modifier = Modifier.fillMaxSize(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 2.dp, bottom = bottomPadding + 24.dp),
            ) {
                items(filtered, key = { item -> item.channel.key }) { item ->
                    LtvManageChannelRow(item = item, onClick = { onEditChannel(item.channel) })
                }
            }
        }
    }
}

@Composable
private fun LtvManageChannelRow(
    item: LtvManagedChannel,
    onClick: () -> Unit,
) {
    val channel = item.channel
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(9.dp)).background(LiveTvIosColors.surface),
            contentAlignment = Alignment.Center,
        ) {
            val logo = channel.logo
            if (!logo.isNullOrBlank()) {
                AsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            } else {
                Text(
                    text = channel.name.trim().take(1).uppercase().ifBlank { "?" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = channel.name.ifBlank { "Unnamed channel" },
                    color = if (item.isHidden) LiveTvIosColors.textMuted else LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.isHidden) LtvTag(text = "HIDDEN")
            }
            val subtitle = liveTvChannelSubtitle(channel, showNumber = true)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val edits = listOfNotNull(
                if (item.isRenamed) "renamed" else null,
                if (item.isRenumbered) "new number" else null,
                if (item.hasCustomLogo) "new logo" else null,
                if (item.hasGuideOverride) "custom guide" else null,
                if (item.hasPlaybackPrefs) "playback prefs" else null,
            )
            if (edits.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = edits.joinToString(" · "),
                    color = LiveTvIosColors.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        Icon(
            imageVector = Icons.Default.Edit,
            contentDescription = "Edit channel",
            tint = LiveTvIosColors.textMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

// ---- Groups pane -------------------------------------------------------------

@Composable
private fun LtvManageGroupsPane(
    groups: List<LtvManagedGroup>,
    user: LiveUserState,
    bottomPadding: Dp,
    onOpenGroup: (LtvManagedGroup) -> Unit,
    onNewGroup: () -> Unit,
    onResetAll: () -> Unit,
    onShowGroup: (LtvManagedGroup) -> Unit,
    onShowAllHidden: () -> Unit,
) {
    val hidden = remember(groups) { groups.filter { it.hidden } }
    val hasEdits = user.groupNames.isNotEmpty() || user.groupOrder.isNotEmpty()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "groups-header") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append(groups.size).append(" group").append(if (groups.size == 1) "" else "s")
                            if (hidden.isNotEmpty()) append(" · ").append(hidden.size).append(" hidden")
                        },
                        color = LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Tap a group to rename, move, hide, lock with your PIN or delete it.",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
                LtvPillButton(text = "New group", onClick = onNewGroup, icon = Icons.Default.Add, accent = true)
            }
        }
        item(key = "groups-reset") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LtvPillButton(
                    text = "Reset group edits",
                    onClick = onResetAll,
                    icon = Icons.Default.Refresh,
                    enabled = hasEdits,
                )
            }
        }
        if (groups.isEmpty()) {
            item(key = "groups-empty") {
                LtvInlineEmptyCard(
                    title = "No groups yet",
                    message = "Groups come from your playlists once channels have loaded. You can also make your own group with New group.",
                    actionText = "New group",
                    actionIcon = Icons.Default.Add,
                    onAction = onNewGroup,
                )
            }
        } else {
            items(groups, key = { group -> "group:${group.id}" }) { group ->
                LtvManageGroupRow(group = group, onClick = { onOpenGroup(group) })
            }
        }
        item(key = "hidden-groups") {
            LtvHiddenGroupsSection(
                hidden = hidden,
                onShowGroup = onShowGroup,
                onShowAll = onShowAllHidden,
            )
        }
    }
}

@Composable
private fun LtvManageGroupRow(
    group: LtvManagedGroup,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = group.name,
                    color = if (group.hidden) LiveTvIosColors.textMuted else LiveTvIosColors.text,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (group.isCustom) LtvTag(text = "MY GROUP")
                if (group.hidden) LtvTag(text = "HIDDEN")
                if (group.locked) {
                    LtvTag(
                        text = if (group.needsPin) "PIN" else "PIN · OPEN",
                        background = if (group.needsPin) LiveTvIosColors.accent else LiveTvIosColors.surfaceRaised,
                        foreground = if (group.needsPin) Color.White else LiveTvIosColors.textSecondary,
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    append(group.channelCount).append(" channel").append(if (group.channelCount == 1) "" else "s")
                    if (group.isRenamed) append(" · renamed")
                    if (group.needsPin && !group.locked) append(" · needs PIN (adult name)")
                },
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (group.needsPin) Icons.Default.Lock else Icons.Default.Edit,
            contentDescription = if (group.needsPin) "Locked group" else "Group actions",
            tint = when {
                group.needsPin -> LiveTvIosColors.accent
                group.hidden -> LiveTvIosColors.textMuted
                else -> LiveTvIosColors.textSecondary
            },
            modifier = Modifier.size(18.dp),
        )
    }
}

/** "Hidden groups" restore list: every hidden group with Show, plus Show all. */
@Composable
private fun LtvHiddenGroupsSection(
    hidden: List<LtvManagedGroup>,
    onShowGroup: (LtvManagedGroup) -> Unit,
    onShowAll: () -> Unit,
) {
    LtvSettingsSection(title = "Hidden groups") {
        if (hidden.isEmpty()) {
            LtvInfoRow(
                title = "No hidden groups",
                value = "None",
                description = "Hide a group from its actions menu. Its channels leave the Channels and Guide lists; it can be shown again here.",
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${hidden.size} hidden group${if (hidden.size == 1) "" else "s"}",
                        color = LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Hidden groups are left out of the Channels and Guide lists until you show them again.",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
                LtvPillButton(text = "Show all", onClick = onShowAll, icon = Icons.Default.Visibility)
            }
            hidden.forEach { group ->
                LtvDivider()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = group.name,
                            color = LiveTvIosColors.text,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${group.channelCount} channel${if (group.channelCount == 1) "" else "s"}" +
                                if (group.isCustom) " · my group" else "",
                            color = LiveTvIosColors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                    LtvPillButton(
                        text = "Show",
                        onClick = { onShowGroup(group) },
                        icon = Icons.Default.Visibility,
                    )
                }
            }
        }
    }
}

// ---- Custom group members pane ----------------------------------------------

@Composable
private fun LtvCustomGroupMembersPane(
    group: CustomGroup,
    channels: List<LiveChannel>,
    bottomPadding: Dp,
    onMove: (key: String, delta: Int) -> Unit,
    onRemove: (key: String) -> Unit,
    onAdd: (key: String) -> Unit,
) {
    var query by remember(group.id) { mutableStateOf("") }
    val byKey = remember(channels) { channels.associateBy { it.key } }
    val memberKeys = group.channelKeys
    val memberSet = remember(memberKeys) { memberKeys.toSet() }
    val results = remember(channels, memberSet, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            emptyList<LiveChannel>()
        } else {
            channels.asSequence()
                .filter { it.key !in memberSet }
                .filter { channel ->
                    channel.name.lowercase().contains(q) ||
                        channel.group.lowercase().contains(q) ||
                        (channel.number > 0 && channel.number.toString() == q)
                }
                .take(80)
                .toList()
        }
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            text = "${memberKeys.size} channel${if (memberKeys.size == 1) "" else "s"} in \"${group.name}\". " +
                "Use the arrows to change their order, or remove one. Channels stay in their own groups too.",
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        )
        LtvSearchField(
            value = query,
            onValueChange = { query = it },
            placeholder = "Search channels to add",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "members-header") {
                LtvManageListHeading(title = "In this group", detail = memberKeys.size.toString())
            }
            if (memberKeys.isEmpty()) {
                item(key = "members-empty") {
                    LtvInlineEmptyCard(
                        title = "No channels yet",
                        message = "Search for a channel below and tap Add to put it in this group.",
                    )
                }
            } else {
                itemsIndexed(memberKeys, key = { _, key -> "member:$key" }) { index, key ->
                    val channel = byKey[key]
                    LtvCustomMemberRow(
                        name = channel?.name?.takeIf { it.isNotBlank() } ?: ltvHiddenChannelFallbackName(key),
                        subtitle = if (channel != null) {
                            liveTvChannelSubtitle(channel, showNumber = true)
                        } else {
                            "Not in your channel list any more"
                        },
                        canMoveUp = index > 0,
                        canMoveDown = index < memberKeys.lastIndex,
                        onMoveUp = { onMove(key, -1) },
                        onMoveDown = { onMove(key, 1) },
                        onRemove = { onRemove(key) },
                    )
                }
            }
            item(key = "add-header") {
                LtvManageListHeading(
                    title = "Add channels",
                    detail = if (query.isBlank()) null else "${results.size}${if (results.size >= 80) "+" else ""}",
                )
            }
            if (query.isBlank()) {
                item(key = "add-hint") {
                    Text(
                        text = "Type a channel or group name in the search box above to find channels to add.",
                        color = LiveTvIosColors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            } else if (results.isEmpty()) {
                item(key = "add-empty") {
                    Text(
                        text = "No channels outside this group match \"${query.trim()}\".",
                        color = LiveTvIosColors.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            } else {
                items(results, key = { channel -> "add:${channel.key}" }) { channel ->
                    LtvCustomAddRow(
                        name = channel.name.ifBlank { "Unnamed channel" },
                        subtitle = liveTvChannelSubtitle(channel, showNumber = true),
                        onAdd = { onAdd(channel.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LtvManageListHeading(title: String, detail: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            color = LiveTvIosColors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            modifier = Modifier.weight(1f),
        )
        if (detail != null) {
            Text(
                text = detail,
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun LtvSmallIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean = true,
    tint: Color = LiveTvIosColors.textSecondary,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (enabled) LiveTvIosColors.surfaceRaised else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else LiveTvIosColors.textMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun LtvCustomMemberRow(
    name: String,
    subtitle: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LtvSmallIconButton(
            icon = Icons.Default.KeyboardArrowUp,
            contentDescription = "Move up",
            enabled = canMoveUp,
            onClick = onMoveUp,
        )
        LtvSmallIconButton(
            icon = Icons.Default.KeyboardArrowDown,
            contentDescription = "Move down",
            enabled = canMoveDown,
            onClick = onMoveDown,
        )
        LtvSmallIconButton(
            icon = Icons.Default.Close,
            contentDescription = "Remove from group",
            tint = LiveTvIosColors.error,
            onClick = onRemove,
        )
    }
}

@Composable
private fun LtvCustomAddRow(
    name: String,
    subtitle: String,
    onAdd: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LtvPillButton(text = "Add", onClick = onAdd, icon = Icons.Default.Add)
    }
}

// ---- Dialogs -----------------------------------------------------------------

/** Centered text prompt card: rename a group or channel, name a new custom group or rename an On Demand category. */
@Composable
internal fun LtvTextPromptDialog(
    spec: LtvPromptSpec,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    var text by remember(spec) { mutableStateOf(spec.initial) }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .imePadding()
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
                text = spec.title,
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!spec.hint.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = spec.hint,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(12.dp))
            LtvTextField(
                label = spec.label,
                value = text,
                onValueChange = { input -> text = input.take(80) },
                placeholder = spec.placeholder,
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
                    text = spec.confirmText,
                    onClick = { spec.onConfirm(text.trim()) },
                    accent = true,
                )
            }
        }
    }
}

/** One channel's editor: rename, renumber, logo, guide, audio, captions, quality, hide/show and reset. */
@Composable
private fun LtvChannelEditDialog(
    channel: LiveChannel,
    savedName: String?,
    savedNumber: Int?,
    savedLogo: String?,
    savedEpg: EpgAssignment?,
    savedAudio: String?,
    savedCaptions: String?,
    savedQuality: String?,
    guideSources: List<EpgSourceChannels>,
    isHidden: Boolean,
    onSave: (name: String?, number: Int?, logo: String?, audio: String?, captions: String?, quality: String) -> Unit,
    onToggleHidden: () -> Unit,
    onReset: () -> Unit,
    onChangeGuide: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    var name by remember(channel.key) { mutableStateOf(savedName.orEmpty()) }
    var number by remember(channel.key) { mutableStateOf(savedNumber?.toString().orEmpty()) }
    var logo by remember(channel.key) { mutableStateOf(savedLogo.orEmpty()) }
    var audio by remember(channel.key) { mutableStateOf(savedAudio.orEmpty()) }
    var captions by remember(channel.key) { mutableStateOf(savedCaptions.orEmpty()) }
    var quality by remember(channel.key) { mutableStateOf(savedQuality.orEmpty()) }
    val guideLabel = remember(savedEpg, guideSources) {
        val epg = savedEpg
        if (epg == null) {
            "Automatic — matched from your guide sources"
        } else if (epg.isNone) {
            "No guide — listings are not shown"
        } else {
            val source = guideSources.firstOrNull { it.sourceId == epg.sourceId }
            val entry = source?.channels?.firstOrNull { it.id == epg.xmltvId }
            listOfNotNull(
                source?.name?.takeIf { it.isNotBlank() } ?: epg.sourceId,
                entry?.displayName?.takeIf { it.isNotBlank() } ?: epg.xmltvId,
            ).joinToString(" · ")
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .imePadding()
            .clickable(onClick = onDismiss)
            .padding(horizontal = 20.dp, vertical = 16.dp),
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
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                text = "Edit channel",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = channel.name.ifBlank { "Unnamed channel" } +
                    if (channel.group.isNotBlank()) " · ${channel.group}" else "",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            LtvTextField(
                label = "Name",
                value = name,
                onValueChange = { name = it },
                placeholder = channel.name.ifBlank { "Playlist name" },
                supportingText = "Leave empty to use the playlist's name.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            LtvTextField(
                label = "Channel number",
                value = number,
                onValueChange = { input -> number = input.filter { it in '0'..'9' }.take(5) },
                placeholder = if (channel.number > 0) channel.number.toString() else "Playlist number",
                keyboardType = KeyboardType.Number,
                supportingText = "Leave empty to use the playlist's number.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            LtvTextField(
                label = "Logo URL",
                value = logo,
                onValueChange = { logo = it },
                placeholder = channel.logo?.takeIf { it.isNotBlank() } ?: "No logo",
                keyboardType = KeyboardType.Uri,
                supportingText = "Leave empty to use the playlist's or guide's logo.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Guide (EPG)",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = guideLabel,
                        color = LiveTvIosColors.text,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                LtvPillButton(text = "Change guide", onClick = onChangeGuide, icon = Icons.Default.Tv)
            }
            Spacer(Modifier.height(12.dp))
            LtvTextField(
                label = "Preferred audio",
                value = audio,
                onValueChange = { audio = it },
                placeholder = "Default audio track",
                supportingText = "Saved for this channel as language|label|channels (e.g. en|English|2). Leave empty for default.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            LtvTextField(
                label = "Captions",
                value = captions,
                onValueChange = { captions = it },
                placeholder = "Default",
                supportingText = "Use on or off (or a language code), saved for playback. Leave empty for default.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Picture quality",
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvChannelQualityOptions.forEach { (value, label) ->
                    LtvGroupChip(
                        label = label,
                        selected = quality == value,
                        onClick = { quality = value },
                    )
                }
            }
            Text(
                text = "Saved for this channel. Leave on Default to clear the label.",
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 5.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(
                    text = if (isHidden) "Show channel" else "Hide channel",
                    onClick = onToggleHidden,
                    icon = if (isHidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                )
                LtvPillButton(
                    text = "Reset edits",
                    onClick = {
                        name = ""
                        number = ""
                        logo = ""
                        audio = ""
                        captions = ""
                        quality = ""
                        onReset()
                    },
                    icon = Icons.Default.Refresh,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
                LtvPillButton(
                    text = "Save",
                    onClick = {
                        onSave(
                            name.trim().ifBlank { null },
                            number.trim().toIntOrNull(),
                            logo.trim().ifBlank { null },
                            audio.trim().ifBlank { null },
                            captions.trim().ifBlank { null },
                            quality,
                        )
                    },
                    accent = true,
                )
            }
        }
    }
}

/** One hit from the guide picker: a guide source and a channel inside it. */
private data class LtvGuidePick(
    val source: EpgSourceChannels,
    val entry: EpgChannelEntry,
)

/**
 * "Change guide" picker: Automatic (null), No guide ([EpgAssignment.None]), or any guide channel
 * from the loaded guide sources, searched by name or id (seeded with the channel's own name, like
 * Android's `GuidePickerDialog`).
 */
@Composable
private fun LtvGuidePickerDialog(
    channel: LiveChannel,
    current: EpgAssignment?,
    sources: List<EpgSourceChannels>,
    loading: Boolean,
    onPick: (EpgAssignment?) -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    var query by remember(channel.key) { mutableStateOf(channel.name.take(30)) }
    val subtitle = channel.name.ifBlank { "Unnamed channel" } +
        if (channel.group.isNotBlank()) " · ${channel.group}" else ""
    val trimmed = query.trim()
    val results = remember(sources, trimmed) {
        val q = trimmed.lowercase()
        if (q.length < 2) {
            emptyList()
        } else {
            sources.asSequence()
                .flatMap { source ->
                    source.channels.asSequence()
                        .filter { entry ->
                            entry.id.lowercase().contains(q) ||
                                entry.names.any { name -> name.lowercase().contains(q) }
                        }
                        .take(40)
                        .map { entry -> LtvGuidePick(source, entry) }
                }
                .take(80)
                .toList()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .imePadding()
            .clickable(onClick = onDismiss)
            .padding(horizontal = 18.dp, vertical = 18.dp),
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
                .padding(16.dp),
        ) {
            Text(
                text = "Change guide",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            LtvSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search guide channels",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LtvGuidePickerOption(
                label = "Automatic",
                detail = "Let the app match this channel from your guide sources",
                selected = current == null,
                onClick = { onPick(null) },
            )
            LtvGuidePickerOption(
                label = "No guide",
                detail = "Don't show listings for this channel, even if a guide matches",
                selected = current?.isNone == true,
                onClick = { onPick(EpgAssignment.None) },
            )
            Spacer(Modifier.height(6.dp))
            when {
                loading && sources.isEmpty() -> LtvLoadingBanner(text = "Reading guide channel lists…")
                sources.isEmpty() -> Text(
                    text = "No guide channel lists are available yet. Refresh the guide from the Playlists tab, then open this picker again.",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
                trimmed.length < 2 -> Text(
                    text = "Type at least 2 letters of a guide channel's name or id to search " +
                        "${sources.size} guide source${if (sources.size == 1) "" else "s"}.",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
                results.isEmpty() -> Text(
                    text = "No guide channels match \"$trimmed\".",
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                )
                else -> {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Guide channels",
                            color = LiveTvIosColors.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${results.size}${if (results.size >= 80) "+" else ""}",
                            color = LiveTvIosColors.textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(results, key = { pick -> "${pick.source.sourceId}|${pick.entry.id}" }) { pick ->
                            val entry = pick.entry
                            val source = pick.source
                            val selected = current != null && current.sourceId == source.sourceId && current.xmltvId == entry.id
                            val detail = listOfNotNull(
                                source.name.takeIf { it.isNotBlank() },
                                entry.id.takeIf { it.isNotBlank() && it != entry.displayName },
                                if (entry.id in source.usedIds) "in use" else null,
                            ).joinToString(" · ")
                            LtvGuidePickerOption(
                                label = entry.displayName,
                                detail = detail,
                                selected = selected,
                                onClick = { onPick(EpgAssignment(source.sourceId, entry.id)) },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun LtvGuidePickerOption(
    label: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = if (selected) LiveTvIosColors.accent else LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = detail,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = LiveTvIosColors.accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** One group's actions: rename, move, hide, PIN lock, edit members / delete (custom), reset name. */
@Composable
private fun LtvGroupActionsDialog(
    group: LtvManagedGroup,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleHidden: () -> Unit,
    onToggleLock: () -> Unit,
    onResetName: () -> Unit,
    onEditMembers: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 24.dp, vertical = 16.dp),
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = group.name,
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = buildString {
                    append(group.channelCount).append(" channel").append(if (group.channelCount == 1) "" else "s")
                    if (group.isCustom) append(" · my group")
                    if (group.hidden) append(" · hidden")
                    if (group.locked) append(" · locked with PIN")
                },
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
            LtvManageActionRow(
                label = "Rename",
                icon = Icons.Default.Edit,
                onClick = onRename,
            )
            LtvManageActionRow(
                label = "Move up",
                icon = Icons.Default.KeyboardArrowUp,
                onClick = onMoveUp,
                detail = "Earlier",
                enabled = canMoveUp,
            )
            LtvManageActionRow(
                label = "Move down",
                icon = Icons.Default.KeyboardArrowDown,
                onClick = onMoveDown,
                detail = "Later",
                enabled = canMoveDown,
            )
            LtvManageActionRow(
                label = if (group.hidden) "Show group" else "Hide group",
                icon = if (group.hidden) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                onClick = onToggleHidden,
            )
            LtvManageActionRow(
                label = if (group.locked) "Remove PIN lock" else "Lock with PIN",
                icon = if (group.locked) Icons.Default.LockOpen else Icons.Default.Lock,
                onClick = onToggleLock,
                detail = if (group.needsPin) "Needs PIN" else null,
            )
            if (group.isCustom) {
                LtvManageActionRow(
                    label = "Edit channels",
                    icon = Icons.Default.Add,
                    onClick = onEditMembers,
                    detail = group.channelCount.toString(),
                )
            }
            if (group.isRenamed) {
                LtvManageActionRow(
                    label = "Reset name",
                    icon = Icons.Default.Refresh,
                    onClick = onResetName,
                )
            }
            if (group.isCustom) {
                LtvManageActionRow(
                    label = "Delete group",
                    icon = Icons.Default.Delete,
                    onClick = onDelete,
                    destructive = true,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LtvPillButton(text = "Done", onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun LtvManageActionRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    detail: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = when {
                !enabled -> LiveTvIosColors.textMuted
                destructive -> LiveTvIosColors.error
                else -> LiveTvIosColors.textSecondary
            },
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = when {
                !enabled -> LiveTvIosColors.textMuted
                destructive -> LiveTvIosColors.error
                else -> LiveTvIosColors.text
            },
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                color = LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 120.dp),
            )
        }
    }
}
