package com.nuvio.tv.livetv.sports

import com.nuvio.tv.livetv.sports.probe.SportsProbeResult
import com.nuvio.tv.livetv.sports.probe.SportsProbeStatus
import com.nuvio.tv.livetv.sports.probe.sportsProbeChannelRows

enum class SportsAutoplayMode { OFF, IMMEDIATE, CHECK }

internal object SportsAutoplay {
    const val DEFAULT_CHECKS = 3
    // The queue-side budget is a backstop: the fork's probe engine already bounds a check at
    // 7 s (15 s for add-on sources), so a shorter queue timer would throw away its results.
    const val PER_STREAM_MS = 15_000L
    val checkChoices = listOf(1, 2, 3, 4, 5)

    fun checkCount(count: Int): Int = count.takeIf { it in checkChoices } ?: DEFAULT_CHECKS

    // Sequential checks: each can take its full budget plus cleanup. The old 20 s cap cut the
    // third check of the default 3 and made 4/5 unusable.
    fun checkWindow(count: Int): Long =
        minOf(60_000L, PER_STREAM_MS * count.coerceIn(1, checkChoices.last()) + 5_000L)

    fun candidates(matches: List<ChannelMatch>, sort: SportsChannelSort): List<ChannelMatch> =
        sort.ordered(matches.distinctBy { it.channel.key }) { 0 }

    fun pick(
        ranked: List<ChannelMatch>, checks: Map<String, SportsProbeResult>, sort: SportsChannelSort,
        eligible: (ChannelMatch) -> Boolean,
    ): ChannelMatch? {
        val confirmed = ranked.filter {
            checks[it.channel.key]?.let { check -> check.status == SportsProbeStatus.WORKING && !check.failedOver } == true
        }
        return confirmed.firstOrNull { SportsChannelSort.isPicked(it) && eligible(it) }
            ?: sportsProbeChannelRows(confirmed.map(::listOf), checks, automatic = true, channelSort = sort)
            .firstNotNullOfOrNull { it.first().takeIf(eligible) }
    }
}
