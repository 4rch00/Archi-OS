package com.nuvio.app.music

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * The pure rules behind the Music section's several YouTube Music accounts: matching the accounts
 * the sign-in engine holds to stable local ids, choosing the active one, naming them, and deciding
 * who owns the on-device liked list. Nothing here touches Android, so it is unit tested.
 *
 * The engine keeps the sign-ins (tokens) and the list of accounts. Its own account ids are all
 * the same number, so they cannot tell accounts apart; this file gives each account an id of its
 * own ("a1", "a2", ...) that survives restarts, renames and a changed profile name.
 */

/** One account as the sign-in engine reports it right now. */
internal data class MusicEngineAccount(
    val name: String?,
    val email: String?,
    /** Set for brand accounts and channel profiles; null for the main Google account. */
    val pageId: String?,
    val channel: String?,
    val avatarUrl: String?,
    val selected: Boolean
)

/** What is remembered about one account between launches. Never holds a token or cookie. */
@Serializable
internal data class MusicAccountRecord(
    val id: String,
    /** The name the user gave it; null means "use the name YouTube reports". */
    val label: String? = null,
    val name: String? = null,
    val email: String? = null,
    val pageId: String? = null,
    val channel: String? = null,
    val avatarUrl: String? = null,
    val lastActiveAt: Long = 0L
)

@Serializable
internal data class MusicAccountRegistry(
    val records: List<MusicAccountRecord> = emptyList(),
    val nextSeq: Int = 1,
    /** Whose liked songs are in the on-device list right now. Null: nobody has claimed them. */
    val likesOwner: String? = null,
    /** The account that was active at the last look; used to pick a successor when none is. */
    val activeId: String? = null
)

/** An engine account paired with the record that stands for it. */
internal data class MusicAccountMatch(
    val record: MusicAccountRecord,
    val engine: MusicEngineAccount,
    val engineIndex: Int
)

internal data class MusicAccountReconciled(
    val registry: MusicAccountRegistry,
    /** In engine order. */
    val matches: List<MusicAccountMatch>,
    /** The record of the engine's selected account, or null when none is selected. */
    val activeId: String?
)

/** What a row in the switcher shows. */
internal data class MusicAccountInfo(
    val id: String,
    val label: String,
    val detail: String?,
    val avatarUrl: String?,
    val active: Boolean,
    val customLabel: Boolean
)

/** Moving the on-device liked list from one account to another. */
internal data class MusicLikesSwapPlan(
    /** Save the live list under this account first; null when it belongs to nobody. */
    val saveLiveTo: String?,
    val loadFrom: String,
    /** The live list was unclaimed, so it is folded into the loaded one rather than dropped. */
    val mergeLive: Boolean
)

internal object MusicAccountsLogic {
    const val MAX_LABEL_LENGTH = 40

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // ---------- storage ----------

    fun encode(registry: MusicAccountRegistry): String = json.encodeToString(registry)

    /** A damaged or missing value gives an empty registry, never an exception. */
    fun decode(raw: String?): MusicAccountRegistry {
        if (raw.isNullOrBlank()) return MusicAccountRegistry()
        val decoded = runCatching { json.decodeFromString<MusicAccountRegistry>(raw) }
            .getOrNull() ?: return MusicAccountRegistry()
        // Keep the counter ahead of every id in use, even if it was damaged.
        val highest = decoded.records.mapNotNull { seqOf(it.id) }.maxOrNull() ?: 0
        return if (decoded.nextSeq > highest) decoded else decoded.copy(nextSeq = highest + 1)
    }

    private fun seqOf(id: String): Int? =
        id.removePrefix("a").takeIf { id.startsWith("a") }?.toIntOrNull()

    // ---------- matching ----------

    /**
     * How sure we are that [record] and [engine] are the same account: 2 for a certain match
     * (same page id, or same e-mail), 1 for a name-only match when an e-mail is missing on one
     * side, 0 for different accounts. A brand account never matches a main account.
     */
    fun matchScore(record: MusicAccountRecord, engine: MusicEngineAccount): Int {
        val recordPage = record.pageId.clean()
        val enginePage = engine.pageId.clean()
        if (recordPage != null || enginePage != null) {
            return if (recordPage != null && recordPage == enginePage) 2 else 0
        }
        val recordMail = record.email.clean()?.lowercase()
        val engineMail = engine.email.clean()?.lowercase()
        if (recordMail != null && engineMail != null) {
            return if (recordMail == engineMail) 2 else 0
        }
        val recordName = record.name.clean()
        val engineName = engine.name.clean()
        if (recordName == null || engineName == null || recordName != engineName) return 0
        val recordChannel = record.channel.clean()
        val engineChannel = engine.channel.clean()
        return if (recordChannel == null || engineChannel == null || recordChannel == engineChannel) 1 else 0
    }

    /**
     * Pairs every engine account with a record, creating records for accounts seen for the first
     * time. Records the engine no longer lists are kept (they may be a sign-in that has not
     * loaded yet, and a returning account then gets its name and likes back); they are simply
     * not part of [MusicAccountReconciled.matches].
     *
     * Migration: with nothing stored yet, the account the engine has selected becomes #1 (a1),
     * so the one sign-in the user already had is account #1 with no new login.
     */
    fun reconcile(
        registry: MusicAccountRegistry,
        engine: List<MusicEngineAccount>,
        now: Long
    ): MusicAccountReconciled {
        val records = registry.records.toMutableList()
        var seq = registry.nextSeq
        val claimed = HashSet<String>()
        val byEngineIndex = arrayOfNulls<MusicAccountRecord>(engine.size)
        val order = if (registry.records.isEmpty()) {
            // sortedByDescending is stable: the selected account first, the rest as listed.
            engine.indices.sortedByDescending { engine[it].selected }
        } else {
            engine.indices.toList()
        }
        for (i in order) {
            val account = engine[i]
            var bestIndex = -1
            var bestScore = 0
            records.forEachIndexed { index, record ->
                if (record.id in claimed) return@forEachIndexed
                val score = matchScore(record, account).let {
                    // a sign-in is listed without a name for its first moments: still the same account once it has one
                    if (it == 0 && account.selected && record.id == registry.activeId && record.isUnnamed()) 1 else it
                }
                if (score > bestScore) {
                    bestScore = score
                    bestIndex = index
                }
            }
            val record = if (bestIndex >= 0) {
                records[bestIndex].refreshedFrom(account).also { records[bestIndex] = it }
            } else {
                MusicAccountRecord(
                    id = "a$seq",
                    name = account.name.clean(),
                    email = account.email.clean(),
                    pageId = account.pageId.clean(),
                    channel = account.channel.clean(),
                    avatarUrl = account.avatarUrl.clean(),
                    lastActiveAt = if (account.selected) now else 0L
                ).also {
                    seq++
                    records += it
                }
            }
            claimed += record.id
            byEngineIndex[i] = record
        }
        val matches = engine.indices.map { i -> MusicAccountMatch(byEngineIndex[i]!!, engine[i], i) }
        val active = matches.firstOrNull { it.engine.selected }?.record?.id
        val stamped = if (active == null) records else records.map {
            if (it.id == active && it.lastActiveAt == 0L) it.copy(lastActiveAt = now) else it
        }
        return MusicAccountReconciled(
            registry = registry.copy(
                records = stamped,
                nextSeq = seq,
                activeId = active ?: registry.activeId
            ),
            matches = matches.map { m -> m.copy(record = stamped.first { it.id == m.record.id }) },
            activeId = active
        )
    }

    private fun MusicAccountRecord.isUnnamed(): Boolean =
        name.clean() == null && email.clean() == null && pageId.clean() == null && channel.clean() == null

    private fun MusicAccountRecord.refreshedFrom(engine: MusicEngineAccount) = copy(
        name = engine.name.clean() ?: name,
        email = engine.email.clean() ?: email,
        pageId = engine.pageId.clean() ?: pageId,
        channel = engine.channel.clean() ?: channel,
        avatarUrl = engine.avatarUrl.clean() ?: avatarUrl
    )

    /**
     * The account to switch to when the engine has accounts but none selected (for example after
     * the engine's own sign-out removed the active one): the one used most recently, else the
     * first listed. Null when there is no account.
     */
    fun pickSuccessor(matches: List<MusicAccountMatch>, excludeId: String? = null): MusicAccountMatch? {
        val candidates = matches.filter { it.record.id != excludeId }
        if (candidates.isEmpty()) return null
        // maxByOrNull keeps the first of equal times, which is the first listed.
        return candidates.maxByOrNull { it.record.lastActiveAt }
    }

    // ---------- naming ----------

    /** The name a row shows: the user's label, else YouTube's name, else the e-mail, else "Account N". */
    fun displayLabel(record: MusicAccountRecord, engine: MusicEngineAccount?, position: Int, fallback: String): String {
        record.label.clean()?.let { return it }
        engine?.name.clean()?.let { return it }
        record.name.clean()?.let { return it }
        engine?.email.clean()?.let { return it }
        record.email.clean()?.let { return it }
        return fallback.ifBlank { "Account $position" }
    }

    /** The second line of a row: the e-mail or channel, whichever differs from the label. */
    fun displayDetail(record: MusicAccountRecord, engine: MusicEngineAccount?, label: String): String? {
        val candidates = listOf(
            engine?.email.clean() ?: record.email.clean(),
            engine?.channel.clean() ?: record.channel.clean(),
            engine?.name.clean() ?: record.name.clean()
        )
        return candidates.firstOrNull { it != null && !it.equals(label, ignoreCase = true) }
    }

    fun info(
        record: MusicAccountRecord,
        engine: MusicEngineAccount?,
        position: Int,
        active: Boolean,
        fallback: String
    ): MusicAccountInfo {
        val label = displayLabel(record, engine, position, fallback)
        return MusicAccountInfo(
            id = record.id,
            label = label,
            detail = displayDetail(record, engine, label),
            avatarUrl = engine?.avatarUrl.clean() ?: record.avatarUrl.clean(),
            active = active,
            customLabel = record.label.clean() != null
        )
    }

    /** The label as it is stored: trimmed, cut to length; blank clears it. */
    fun normalizeLabel(input: String): String? =
        input.trim().take(MAX_LABEL_LENGTH).trim().takeIf { it.isNotEmpty() }

    fun withLabel(registry: MusicAccountRegistry, id: String, input: String): MusicAccountRegistry? {
        val index = registry.records.indexOfFirst { it.id == id }
        if (index < 0) return null
        val label = normalizeLabel(input)
        if (registry.records[index].label == label) return registry
        return registry.copy(
            records = registry.records.toMutableList().also { it[index] = it[index].copy(label = label) }
        )
    }

    /** The letter shown in the round avatar. */
    fun initialOf(label: String): String {
        val first = label.trim().firstOrNull { it.isLetterOrDigit() } ?: return "?"
        return first.uppercaseChar().toString()
    }

    // ---------- keys ----------

    /**
     * A key for one account's cached data, e.g. "home:a2". The signed-out state has its own key,
     * so nothing is ever read from or written to another account's slot.
     */
    fun cacheKey(scope: String, accountId: String?): String = "$scope:${accountId ?: NO_ACCOUNT}"

    const val NO_ACCOUNT = "none"

    /**
     * A short, repeatable tag for a Google identity that is the same on every device (the hash of
     * the page id or e-mail, never the value itself). The library sync uses it to keep one
     * account's liked songs from landing in another's.
     */
    fun shareKey(record: MusicAccountRecord): String? {
        val basis = record.pageId.clean()?.let { "p:$it" }
            ?: record.email.clean()?.lowercase()?.let { "e:$it" }
            ?: record.name.clean()?.let { n -> "n:$n|${record.channel.clean().orEmpty()}" }
            ?: return null
        val digest = MessageDigest.getInstance("SHA-256").digest("nuvio-music|$basis".toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * Whether a synced Liked Songs list may be written here.
     *  - Tagged for another account than the active one: no, never.
     *  - Tagged for the active account: yes.
     *  - Untagged (an older build or another app): yes while there is at most one account, no
     *    once several are signed in, because nothing says whose list it is.
     */
    fun acceptSyncedLikes(tag: String?, activeKey: String?, accountCount: Int): Boolean {
        val incoming = tag.clean()
        if (incoming != null) return activeKey == null || incoming == activeKey
        return accountCount <= 1
    }

    // ---------- liked songs ----------

    /** Null when the live list already belongs to [active] (or nobody is signed in). */
    fun planLikesSwap(owner: String?, active: String?): MusicLikesSwapPlan? = when {
        active == null || owner == active -> null
        owner == null -> MusicLikesSwapPlan(saveLiveTo = null, loadFrom = active, mergeLive = true)
        else -> MusicLikesSwapPlan(saveLiveTo = owner, loadFrom = active, mergeLive = false)
    }

    /** The list to show after a swap: [stored] (the new owner's), plus [live] when it was unclaimed. */
    fun likesAfterSwap(plan: MusicLikesSwapPlan, live: List<StoredSong>, stored: List<StoredSong>?): List<StoredSong> {
        val base = stored.orEmpty()
        if (!plan.mergeLive) return base
        val have = base.mapTo(HashSet()) { it.videoId }
        return base + live.filter { have.add(it.videoId) }
    }

    /**
     * Who owns the liked list after [removedId] is removed, and what happens to it. When another
     * account takes over, the list is replaced by that account's own; when it was the last one,
     * the list stays its own, so signing back in finds it and a different account does not get it.
     * The record is kept either way: it is what leads a returning account to its playlists.
     */
    fun afterRemoval(registry: MusicAccountRegistry, removedId: String, successorId: String?): MusicAccountRegistry {
        val owner = when {
            registry.likesOwner != removedId -> registry.likesOwner
            else -> successorId ?: removedId
        }
        return registry.copy(
            likesOwner = owner,
            activeId = when {
                registry.activeId != removedId -> registry.activeId
                else -> successorId
            }
        )
    }

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}
