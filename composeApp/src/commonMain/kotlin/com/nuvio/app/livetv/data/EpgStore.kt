package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgAssignment
import com.nuvio.app.livetv.model.EpgProgram

/** What's known about one guide channel's staged listings. */
class EpgStagedMeta(val count: Int, val lastStop: Long, val placeholders: Int)

/** One guide file being staged: [add] each channel's shows, then [finish] (or [abort]). */
interface EpgStageWriter {
    fun add(xid: String, programs: List<EpgProgram>, isPlaceholder: (String) -> Boolean)

    /** Stores the guide's channel list (for matching it again without reading the file) and the file's stamp. */
    fun finish(stamp: String, channels: List<Triple<String, List<String>, String?>>): Map<String, EpgStagedMeta>

    /** Something went wrong: what was written in this round is dropped (earlier parts stay until the next read). */
    fun abort()
}

/**
 * The TV guide on the device, TiviMate style: every listing is stored here after a guide
 * update, and the app reads only the hours it needs (what's on screen, plus a margin), so Live
 * TV opens straight away however big the guide is, and uses far less memory.
 *
 * Implemented with SQLite on Android ([EpgDatabase]) and in memory (with a cache snapshot so it
 * survives restarts) on iOS.
 */
interface EpgStore {
    /** Replaces the whole guide (after a guide update), in one transaction. */
    fun replaceAll(
        fingerprint: String,
        programs: Map<String, List<EpgProgram>>,
        auto: Map<String, EpgAssignment>,
        /** What the guide was built from, in parts (see LiveTvRepository.guideParts). */
        parts: String? = null
    )

    /**
     * Replaces just these channels' listings (Assign EPG: unassigned or given another guide
     * channel), drops their automatic matches, and stores the new fingerprint, in one go.
     */
    fun replaceChannels(
        fingerprint: String,
        channels: Set<String>,
        programs: Map<String, List<EpgProgram>>,
        /** Automatic matches found for these channels (kept for next time). */
        auto: Map<String, EpgAssignment> = emptyMap(),
        parts: String? = null
    )

    /** What the stored guide was built from, in parts, or null (stored by an older version). */
    fun parts(): String?

    /**
     * A playlist turned off or removed: drops its channels' listings and matches (every channel
     * key starts with its playlist's id and "|"), plus [channels], and stores the new fingerprint,
     * in one go. Nothing else in the guide changes, so no guide has to be read again.
     */
    fun dropPlaylists(
        playlistIds: Collection<String>,
        channels: Collection<String>,
        fingerprint: String,
        parts: String
    )

    /**
     * Re-stamps the stored guide without re-reading its listings. Listings and automatic matches
     * for [dropChannels] and for keys starting with [dropChannelPrefix] are dropped too (Nuvio-created
     * 24/7 channels are local schedules, not guide matches), and the fingerprint and parts are stored,
     * all in one go.
     */
    fun adoptFingerprint(
        fingerprint: String,
        parts: String?,
        dropChannels: Collection<String> = emptyList(),
        dropChannelPrefix: String? = null
    )

    fun fingerprint(): String?

    /**
     * Listings in [fromMs, toMs), by channel, in time order.
     *  - [light]: just the parts the guide grid needs (title, times, episode, image), without
     *    descriptions and cast. Much smaller in memory; details are fetched for the show you're
     *    looking at ([program]).
     *  - [channels]: only these channels (the group on screen first, the rest afterwards).
     */
    fun range(
        fromMs: Long,
        toMs: Long,
        onlyChannel: String? = null,
        light: Boolean = false,
        channels: Collection<String>? = null
    ): Map<String, List<EpgProgram>>

    /**
     * Sports: listings starting in [fromMs, toMs) and still on at [minStopMs] whose title (or, with
     * [inDescription], description) contains any of [words], ignoring case. Channel key -> show.
     */
    fun findByWords(
        fromMs: Long,
        toMs: Long,
        minStopMs: Long,
        words: Collection<String>,
        inDescription: Boolean = true,
        limit: Int = 4_000
    ): List<Pair<String, EpgProgram>>

    /** One show's full details (description, cast…), for the show you're looking at. */
    fun program(ch: String, startMs: Long): EpgProgram?

    /** One channel's listings across [fromMs, toMs) (overlay mode's full schedule, catch-up). */
    fun channelRange(ch: String, fromMs: Long, toMs: Long): List<EpgProgram>

    fun autoMatches(): Map<String, EpgAssignment>

    /**
     * Adds a channel's listings for a time span (Xtream catch-up archive), replacing anything
     * stored for that channel in that span.
     */
    fun putChannelRange(ch: String, fromMs: Long, toMs: Long, programs: List<EpgProgram>)

    /** Drops these channels' listings (channels hidden in every profile). */
    fun deleteChannels(channels: Collection<String>)

    // ------------------------------------------------------------ staged guides
    //
    // Each guide file's listings (for the channels it could match) are staged while the file is
    // read, a channel at a time, instead of being held in memory. The guide shown is then built
    // from the staged copies in one step (the best guide for each channel), and a guide file that
    // hasn't changed can be reused without reading it again.

    fun startStage(src: String): EpgStageWriter

    /** The stamp a guide was staged with, and when, or null. */
    fun stageInfo(src: String): Pair<String, Long>?

    fun stagedMeta(src: String): Map<String, EpgStagedMeta>

    /** A staged guide's channel list: id, display names, logo. */
    fun stagedChannels(src: String): List<Triple<String, List<String>, String?>>

    /** Several staged guide channels' listings (full details), in one pass over the guide. */
    fun stagedProgramsFor(src: String, xids: Collection<String>): Map<String, List<EpgProgram>>

    /** One staged guide channel's listings (full details), in time order. */
    fun stagedPrograms(src: String, xid: String): List<EpgProgram>

    /** A staged guide's listings in [fromMs, toMs), short form (no descriptions), by guide channel. */
    fun stagedWindow(src: String, fromMs: Long, toMs: Long): Map<String, List<EpgProgram>>

    /** Guides no longer used: their staged listings go. */
    fun dropStagesExcept(keep: Collection<String>)

    /**
     * Replaces the whole guide from the staged guides in one step: each channel in [choice] gets
     * the listings of its chosen guide channel (source, guide id) in [fromMs, toMs); [extra] are
     * listings given directly (hand-picked guides). Like [replaceAll], in one transaction.
     */
    fun replaceAllFromStage(
        fingerprint: String,
        choice: Map<String, EpgAssignment>,
        extra: Map<String, List<EpgProgram>>,
        auto: Map<String, EpgAssignment>,
        parts: String?,
        fromMs: Long,
        toMs: Long
    )

    /** Gives back space left empty by deleted listings. */
    fun compact(): Long

    fun clear()
}

/** Creates the platform's guide store: SQLite on Android, in-memory with a cache snapshot on iOS. */
expect fun createEpgStore(): EpgStore
