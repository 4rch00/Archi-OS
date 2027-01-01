package com.nuvio.app.features.sports

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.profiles.ProfileRepository

/**
 * Sports settings. The section reads ESPN and the shared NuvioOne data files;
 * no API key is needed or stored.
 */
internal object SportsSettings {
    private val store = DesktopStorage.store("nuvio_sports")

    /** Each profile has its own clubs; the ones from before that belong to everyone until changed. */
    private val pinsKey: String get() = "pinnedTeams:${ProfileRepository.activeProfileId.coerceAtLeast(1)}"

    /** Teams the user pinned, stored as `id\u001Fname\u001Fbadge` lines. */
    fun pinnedTeams(): List<PinnedTeam> =
        (store.getString(pinsKey) ?: store.getString("pinnedTeams"))
            ?.lineSequence()
            ?.mapNotNull { line ->
                val parts = line.split('\u001F')
                val id = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                PinnedTeam(
                    id = id,
                    name = parts.getOrNull(1).orEmpty().ifBlank { "Team" },
                    badgeUrl = parts.getOrNull(2)?.takeIf { it.isNotBlank() },
                )
            }
            ?.toList()
            .orEmpty()

    fun setPinnedTeams(teams: List<PinnedTeam>) {
        store.putString(
            pinsKey,
            teams.joinToString("\n") { "${it.id}\u001F${it.name}\u001F${it.badgeUrl.orEmpty()}" },
        )
    }

    /** Spoiler-free mode: hide scores until a match is opened. */
    fun hideScores(): Boolean = store.getBoolean("hideScores") ?: false

    fun setHideScores(value: Boolean) {
        store.putBoolean("hideScores", value)
    }

    /** A game's channel that hangs too much makes way for the next one in the list. */
    fun nextWhenHanging(): Boolean = store.getBoolean("nextWhenHanging") ?: true

    fun setNextWhenHanging(value: Boolean) {
        store.putBoolean("nextWhenHanging", value)
    }

    /** Minutes between automatic hub refreshes; 0 turns it off. */
    fun autoRefreshMinutes(): Int = store.getInt("autoRefreshMinutes") ?: 0

    fun setAutoRefreshMinutes(value: Int) {
        store.putInt("autoRefreshMinutes", value)
    }

    /**
     * Score delay: IPTV runs behind the live game, so scores, clocks and
     * results wait this many minutes before showing (0 = off).
     */
    fun scoreDelayMinutes(): Int = store.getInt("scoreDelayMinutes") ?: 0

    fun setScoreDelayMinutes(value: Int) {
        store.putInt("scoreDelayMinutes", value)
    }

    /** Lists (by source id) that Sports leaves alone. */
    fun sourcesOff(): Set<String> = store.getStringSet("sourcesOff") ?: emptySet()

    fun setSourcesOff(value: Set<String>) {
        store.putStringSet("sourcesOff", value)
    }

    /** Channel groups that go to the top of every game's channel list. */
    fun preferredGroups(): List<String> =
        store.getString("preferredGroups").orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun setPreferredGroups(groups: List<String>) {
        store.putString("preferredGroups", groups.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n"))
    }

    /** Region or language whose channels a game lists first ("" = any). */
    fun channelRegion(): String = store.getString("channelRegion").orEmpty()

    fun setChannelRegion(value: String) {
        store.putString("channelRegion", value)
    }

    /** Changes to which leagues show (see [SportsLeagueChoice]). */
    fun leagueChanges(): Set<String> =
        store.getString("hiddenLeagues").orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun setLeagueChanges(value: Set<String>) {
        store.putString("hiddenLeagues", value.joinToString("\n"))
    }

    /** The well known leagues in the order you put them. */
    fun topLeagues(): List<String> = store.getString("topLeagues").orEmpty().lines().filter { it.isNotBlank() }

    fun setTopLeagues(value: List<String>) {
        store.putString("topLeagues", value.joinToString("\n"))
    }

    fun reminders(): List<SportsReminder> = store.getString("reminders").orEmpty().lineSequence()
        .mapNotNull { line ->
            val p = line.split('\u001F', limit = 4)
            val id = p.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val title = runCatching {
                String(java.util.Base64.getUrlDecoder().decode(p.getOrElse(1) { "" }), Charsets.UTF_8)
            }.getOrDefault("Game")
            val start = p.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
            SportsReminder(id, title, start, p.getOrNull(3)?.toBooleanStrictOrNull())
        }.toList()

    fun saveReminders(reminders: List<SportsReminder>) {
        store.putString("reminders", reminders.joinToString("\n") { reminder ->
            val title = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(reminder.title.toByteArray(Charsets.UTF_8))
            "${reminder.eventId}\u001F$title\u001F${reminder.startMs}\u001F${reminder.autoSwitch ?: ""}"
        })
    }

    fun remindersAutoSwitch(): Boolean = store.getBoolean("remindersAutoSwitch") ?: false
    fun setRemindersAutoSwitch(value: Boolean) = store.putBoolean("remindersAutoSwitch", value)

    fun toggleReminder(event: SportsEvent, now: Long = System.currentTimeMillis()): List<SportsReminder> {
        val current = reminders().filter { it.startMs >= now - 3 * 60 * 60_000L }
        val next = if (current.any { it.eventId == event.id }) current.filterNot { it.eventId == event.id }
        else current + SportsReminder(event.id, event.title, event.startEpochMs ?: now)
        saveReminders(next)
        return next
    }

    fun setReminderAutoSwitch(event: SportsEvent, enabled: Boolean): List<SportsReminder> {
        val current = reminders()
        val next = if (current.any { it.eventId == event.id }) {
            current.map { if (it.eventId == event.id) it.copy(autoSwitch = enabled) else it }
        } else {
            current + SportsReminder(event.id, event.title, event.startEpochMs ?: System.currentTimeMillis(), enabled)
        }
        saveReminders(next)
        return next
    }

    fun pickedChannel(eventId: String): String? = store.getString("pickedChannel:$eventId")
    fun pickChannel(eventId: String, channelKey: String?) = store.putString("pickedChannel:$eventId", channelKey)
    fun teamChannel(teamId: String?): String? = teamId?.let { loadChannelMap("teamChannels")[it] }
    fun leagueChannel(leagueId: String?): String? = leagueId?.let { loadChannelMap("leagueChannels")[it] }
    fun setTeamChannel(teamId: String, channelKey: String) = saveChannelMap("teamChannels", teamId, channelKey)
    fun setLeagueChannel(leagueId: String, channelKey: String) = saveChannelMap("leagueChannels", leagueId, channelKey)

    private fun loadChannelMap(key: String): Map<String, String> = store.getString(key).orEmpty().lineSequence()
        .mapNotNull { line ->
            val p = line.split('\u001F', limit = 2)
            val id = p.getOrNull(0)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val channel = p.getOrNull(1)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val decoded = runCatching { String(java.util.Base64.getUrlDecoder().decode(id), Charsets.UTF_8) }.getOrNull()
                ?: return@mapNotNull null
            decoded to channel
        }.toMap()

    private fun saveChannelMap(key: String, id: String, channelKey: String) {
        val map = loadChannelMap(key) + (id to channelKey)
        store.putString(key, map.entries.joinToString("\n") { (entryId, channel) ->
            "${java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(entryId.toByteArray(Charsets.UTF_8))}\u001F$channel"
        })
    }
    fun isBlocked(eventId: String, channelKey: String): Boolean = channelKey in
        (store.getStringSet("blockedChannels:$eventId") ?: emptySet())

    fun blockedChannels(eventId: String): Set<String> = store.getStringSet("blockedChannels:$eventId") ?: emptySet()

    fun blockChannel(eventId: String, channelKey: String) {
        val next = (store.getStringSet("blockedChannels:$eventId") ?: emptySet()) + channelKey
        store.putStringSet("blockedChannels:$eventId", next)
        if (pickedChannel(eventId) == channelKey) pickChannel(eventId, null)
    }

    fun unblockChannel(eventId: String, channelKey: String) {
        val next = blockedChannels(eventId) - channelKey
        if (next.isEmpty()) store.remove("blockedChannels:$eventId")
        else store.putStringSet("blockedChannels:$eventId", next)
    }
}

internal data class SportsReminder(
    val eventId: String,
    val title: String,
    val startMs: Long,
    val autoSwitch: Boolean? = null,
)

/** The channel regions offered in Sports settings, with the tags that mark them in channel names. */
internal val SportsChannelRegions: List<Pair<String, List<String>>> = listOf(
    "US" to listOf("us", "usa"),
    "UK" to listOf("uk", "gb"),
    "Canada" to listOf("ca", "canada"),
    "Australia" to listOf("au", "aus"),
    "Spanish" to listOf("es", "esp", "spain", "latino", "mx", "spanish"),
    "French" to listOf("fr", "france", "french"),
    "German" to listOf("de", "ger", "germany"),
    "Arabic" to listOf("ar", "arab", "arabic"),
    "Portuguese" to listOf("pt", "br", "portugal", "brazil"),
)

/**
 * Score delay (Sports settings): shows each live game as it stood
 * [SportsSettings.scoreDelayMinutes] ago, so a stream that runs behind isn't
 * spoiled. A game that ended within the delay still shows as live.
 */
internal object SportsScoreDelay {
    private data class Snapshot(val atMs: Long, val home: Int?, val away: Int?, val status: String?, val state: String?)

    private val history = java.util.concurrent.ConcurrentHashMap<String, MutableList<Snapshot>>()

    fun apply(events: List<SportsEvent>): List<SportsEvent> = events.map(::apply)

    fun applyOrNull(event: SportsEvent?): SportsEvent? = event?.let { apply(it) }

    fun apply(event: SportsEvent): SportsEvent {
        val delayMs = SportsSettings.scoreDelayMinutes() * 60_000L
        val now = System.currentTimeMillis()
        val live = event.state == "in" || (event.isLive && event.state != "post")
        if (live || event.state == "post") record(event, now)
        if (delayMs <= 0L) return event
        val snaps = history[event.id] ?: return event
        val target = now - delayMs
        val endedAt = synchronized(snaps) { snaps.firstOrNull { it.state == "post" }?.atMs }
        val inDelayWindow = live || (endedAt != null && endedAt > target)
        if (!inDelayWindow) return event
        val shown = synchronized(snaps) { snaps.lastOrNull { it.atMs <= target } }
        return if (shown == null || shown.state == "pre") {
            // Nothing old enough yet: show it as live without a score.
            event.copy(homeScore = null, awayScore = null, status = "Live", state = "in")
        } else {
            event.copy(homeScore = shown.home, awayScore = shown.away, status = shown.status, state = "in")
        }
    }

    private fun record(event: SportsEvent, now: Long) {
        val snaps = history.getOrPut(event.id) { mutableListOf() }
        synchronized(snaps) {
            val last = snaps.lastOrNull()
            if (last == null || last.home != event.homeScore || last.away != event.awayScore ||
                last.status != event.status || last.state != event.state
            ) {
                snaps += Snapshot(now, event.homeScore, event.awayScore, event.status, event.state)
                if (snaps.size > 400) snaps.removeAt(0)
            }
        }
    }
}

internal data class PinnedTeam(
    val id: String,
    val name: String,
    val badgeUrl: String? = null,
)
