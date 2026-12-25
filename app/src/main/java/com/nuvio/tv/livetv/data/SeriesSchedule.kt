package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import java.util.Locale
import kotlin.random.Random

/**
 * A 24/7 channel's playout loop: its items in order, repeating from [anchorMs]. The channel is
 * always "showing" the item the loop has reached by the wall clock, so a channel tuned in late
 * joins mid-item and every device agrees on what is on.
 *
 * With [shuffle] on (custom channels built from several titles), each pass through the loop is a
 * shuffle bag: every item plays exactly once per pass in a seeded order, so the loop length never
 * changes, every device computes the same order for the same pass, and the guide can still say
 * what is on later. The seed is stable per channel (see SeriesChannels.writeSchedule).
 */
data class SeriesSchedule(
    val anchorMs: Long,
    val episodes: List<SeriesEpisode>,
    /** The series' original language (ISO code, "" when unknown): its episodes' default audio. */
    val language: String = "",
    /** Shuffle-bag playout instead of plain order (custom channels). */
    val shuffle: Boolean = false,
    /** Stable per-channel seed for the shuffle bags. */
    val seed: Long = 0L
) {
    val totalMs: Long get() = episodes.sumOf { it.durationMs }

    /** Entry order for one pass through the loop: plain order, or that pass's shuffle bag. */
    private fun orderForCycle(cycle: Long): List<Int> {
        val indices = episodes.indices.toList()
        if (!shuffle || indices.size < 2) return indices
        return indices.shuffled(Random(seed * 31L + cycle))
    }

    /** The slot covering [timeMs], or null when there is nothing to play. */
    fun at(timeMs: Long): SeriesSlot? {
        val total = totalMs
        if (episodes.isEmpty() || total <= 0L) return null
        val elapsed = timeMs - anchorMs
        val cycle = Math.floorDiv(elapsed, total)
        val intoCycle = Math.floorMod(elapsed, total)
        val cycleStart = anchorMs + cycle * total
        var acc = 0L
        for (index in orderForCycle(cycle)) {
            val ep = episodes[index]
            if (ep.durationMs <= 0L) continue
            if (intoCycle < acc + ep.durationMs) {
                return SeriesSlot(ep, index, intoCycle - acc, cycleStart + acc)
            }
            acc += ep.durationMs
        }
        return null
    }

    /** Baseline now/next only: the current showing and the one after it, without building a day. */
    fun nowNextAt(timeMs: Long, seriesName: String): List<EpgProgram> {
        if (episodes.isEmpty() || totalMs <= 0L) return emptyList()
        val current = at(timeMs) ?: return emptyList()
        fun program(slot: SeriesSlot): EpgProgram {
            val ep = slot.episode
            val title = ep.parentTitle.ifBlank { seriesName }
            return EpgProgram(
                startMs = slot.startsMs,
                stopMs = slot.startsMs + ep.durationMs,
                title = title,
                description = ep.title.takeIf { it.isNotBlank() && it != title },
                episode = episodeLabel(ep.season, ep.episode)
            )
        }
        val first = program(current)
        val duration = current.episode.durationMs.coerceAtLeast(1L)
        val nextSlot = at(current.startsMs + duration)
        if (nextSlot == null || nextSlot.startsMs <= current.startsMs) return listOf(first)
        return listOf(first, program(nextSlot))
    }

    /** Guide listings for the loop between [fromMs] and [toMs], titled with the channel's show. */
    fun programsInWindow(fromMs: Long, toMs: Long, seriesName: String): List<EpgProgram> {
        if (episodes.isEmpty() || totalMs <= 0L || toMs <= fromMs) return emptyList()
        val total = totalMs
        val first = at(fromMs) ?: return emptyList()
        val out = ArrayList<EpgProgram>()
        var cycle = Math.floorDiv(first.startsMs - anchorMs, total)
        var order = orderForCycle(cycle)
        var position = order.indexOf(first.index)
        if (position < 0) return emptyList()
        var start = first.startsMs
        var guard = 0
        while (start < toMs && guard++ < MAX_PROGRAMS) {
            val ep = episodes[order[position]]
            if (ep.durationMs > 0L) {
                val title = ep.parentTitle.ifBlank { seriesName }
                out += EpgProgram(
                    startMs = start,
                    stopMs = start + ep.durationMs,
                    title = title,
                    description = ep.title.takeIf { it.isNotBlank() && it != title },
                    episode = episodeLabel(ep.season, ep.episode)
                )
                start += ep.durationMs
            }
            position++
            if (position >= order.size) {
                cycle++
                order = orderForCycle(cycle)
                position = 0
            }
        }
        return out
    }

    companion object {
        const val MAX_PROGRAMS = 4096

        fun episodeLabel(season: Int?, episode: Int?): String? {
            if (season == null || episode == null) return null
            return String.format(Locale.ROOT, "S%02dE%02d", season, episode)
        }

        /** An episode's nominal runtime: its own, else the series', else the fallback. */
        fun durationMsOrDefault(
            episodeRuntimeMinutes: Int?,
            seriesRuntime: String?,
            fallbackMinutes: Int = 45
        ): Long {
            val minutes = episodeRuntimeMinutes?.takeIf { it > 0 }
                ?: parseRuntimeMinutes(seriesRuntime)
                ?: fallbackMinutes
            return minutes.coerceIn(1, 1440) * 60_000L
        }

        /** "1 h 30 m", "1:30", "45 min" and plain numbers of minutes, or null. */
        fun parseRuntimeMinutes(raw: String?): Int? {
            val s = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (s.isEmpty()) return null
            val hMatch = Regex("(\\d+)\\s*h").find(s)
            if (hMatch != null) {
                val hours = hMatch.groupValues[1].toIntOrNull() ?: 0
                val rest = s.substring(hMatch.range.last + 1)
                val mins = Regex("(\\d+)\\s*(?:m|min)").find(rest)
                    ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val total = hours * 60 + mins
                return total.takeIf { it > 0 }
            }
            val colon = Regex("""^(\d+):([0-5]?\d)(?::[0-5]?\d)?$""").matchEntire(s)
            if (colon != null) {
                val total = (colon.groupValues[1].toIntOrNull() ?: 0) * 60 +
                    (colon.groupValues[2].toIntOrNull() ?: 0)
                return total.takeIf { it > 0 }
            }
            return Regex("\\d+").find(s)?.value?.toIntOrNull()?.takeIf { it > 0 }
        }
    }
}
