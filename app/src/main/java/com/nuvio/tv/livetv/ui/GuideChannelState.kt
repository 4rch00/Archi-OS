package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.model.EpgAssignment
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveUserState

/**
 * Effective guide assignment for a channel: hand-picked override (including explicit
 * unassigned), otherwise an automatic match, otherwise a Nuvio-generated 24/7 schedule.
 */
internal fun isGuideAssignedByEffective(
    channel: LiveChannel,
    user: LiveUserState,
    autoMatches: Map<String, EpgAssignment>
): Boolean {
    val override = user.epgOverrides[channel.key]
    if (override != null) return !override.isNone
    if (channel.key in autoMatches) return true
    return SeriesChannels.is24Ref(channel.url)
}

/** Distinguishes channels with no guide from mapped-but-unloaded and confirmed-empty listings. */
internal enum class GuideChannelState {
    UNMAPPED,
    MAPPED_UNLOADED,
    CONFIRMED_EMPTY,
    LOADED
}

internal fun guideChannelState(
    channel: LiveChannel,
    assigned: Boolean,
    programs: List<EpgProgram>?,
    confirmedEmptyKeys: Set<String>
): GuideChannelState = when {
    !programs.isNullOrEmpty() -> GuideChannelState.LOADED
    !assigned -> GuideChannelState.UNMAPPED
    channel.key in confirmedEmptyKeys -> GuideChannelState.CONFIRMED_EMPTY
    else -> GuideChannelState.MAPPED_UNLOADED
}
