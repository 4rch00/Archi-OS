package com.nuvio.app.features.games

import java.security.MessageDigest

/** Games played, won, and points made with one game on one device. */
internal data class PlayerScore(val games: Int = 0, val wins: Int = 0, val points: Long = 0) {
    operator fun plus(other: PlayerScore) = PlayerScore(games + other.games, wins + other.wins, points + other.points)
}

internal data class PlayerProfile(
    val id: String,
    val name: String,
    val avatar: String,
    /** When name or face were last chosen; the newest counts. */
    val changed: Long,
    /** The phones that belong to it, only as a fingerprint. */
    val phones: Set<String> = emptySet(),
    /** By device and game. Every device only ever counts its own up, so two books can be put together without counting twice. */
    val scores: Map<Pair<String, String>, PlayerScore> = emptyMap(),
) {
    fun score(game: String): PlayerScore = scores.filterKeys { it.second == game }.values.fold(PlayerScore(), PlayerScore::plus)
}

/**
 * Who has played here: name, face and how it went, so nobody starts from nothing. A phone is known by
 * an id of its own that only the games' page keeps; no serial number or anything else about the phone.
 */
internal class PlayerBook(
    saved: String? = null,
    private val device: String = "device",
    private val now: () -> Long = System::currentTimeMillis,
    private val onSave: (String) -> Unit = {},
) {
    private val people = LinkedHashMap<String, PlayerProfile>()

    init {
        read(saved.orEmpty()).forEach { people[it.id] = it }
    }

    private fun mark(key: String): String = MessageDigest.getInstance("SHA-256").digest("archi-$key".toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)

    /** Whoever plays on the screen the game runs on, by the id of today's seat. */
    private val here = HashMap<String, String>()

    private fun of(key: String): PlayerProfile? = here[key]?.let { people[it] } ?: mark(key).let { m -> people.values.firstOrNull { m in it.phones } }

    /** The seat [id] belongs to whoever this device itself belongs to. */
    @Synchronized
    fun adopt(id: String, key: String, name: String) {
        val clean = name.filter { !it.isISOControl() }.trim().take(QuizGame.MAX_NAME)
        val own = of(key) ?: mark(key).let { PlayerProfile(it, clean, "", now(), setOf(it)) }
        people[own.id] = own.copy(name = clean, changed = now())
        here[id] = own.id
        save()
    }

    /**
     * An iPhone opens the code in a window that forgets everything, so it comes with a new id every time.
     * The same name is the same person then, unless that one is playing right now.
     */
    private fun sameName(key: String, name: String, playing: Set<String>): PlayerProfile? {
        if (of(key) != null || name.isBlank()) return null
        val taken = playing.mapNotNull { of(it)?.id }.toSet()
        return people.values.filter { it.name.equals(name.trim(), ignoreCase = true) && it.id !in taken }.maxByOrNull { it.scores.values.sumOf(PlayerScore::games) }
    }

    /** Everyone whose place is free, the latest first. */
    @Synchronized
    fun open(playing: Set<String>): List<PlayerProfile> {
        val taken = playing.mapNotNull { of(it)?.id }.toSet()
        return people.values.filter { it.id !in taken }.sortedByDescending { it.changed }.distinctBy { it.name.lowercase() }.take(SHOWN)
    }

    /** "3 Siege in 7 Spielen", or nothing for someone new. */
    @Synchronized
    fun record(key: String, game: String): String {
        val score = of(key)?.score(game)?.takeIf { it.games > 0 } ?: return ""
        return "${score.wins} ${if (score.wins == 1) "Sieg" else "Siege"} in ${score.games} ${if (score.games == 1) "Spiel" else "Spielen"}"
    }

    /**
     * Someone comes in: with a profile chosen from the list, with a pass from elsewhere, or simply with
     * a name. [join] takes the place in the game and gives back its id.
     */
    fun enter(fields: Map<String, String>, playing: Set<String> = emptySet(), join: (name: String, key: String, avatar: String) -> String?): String? {
        val key = fields["key"].orEmpty()
        val chosen = synchronized(this) {
            val pass = fields["pass"]?.takeIf { it.isNotBlank() }?.let(::unpack)
            if (pass != null) merge(listOf(pass))
            (pass?.id ?: fields["profile"]?.takeIf { it.isNotBlank() })?.let { people[it] } ?: sameName(key, fields["name"].orEmpty(), playing)
        }
        val name = chosen?.name ?: fields["name"].orEmpty()
        val id = join(name, key, chosen?.avatar ?: fields["avatar"].orEmpty()) ?: return null
        synchronized(this) {
            val mark = mark(id)
            if (chosen != null) {
                // This phone now belongs to that profile and to no other.
                people.values.filter { mark in it.phones && it.id != chosen.id }.forEach { people[it.id] = it.copy(phones = it.phones - mark) }
                people[chosen.id] = people.getValue(chosen.id).let { it.copy(phones = it.phones + mark, changed = now()) }
            } else {
                val avatar = fields["avatar"].orEmpty()
                val old = of(id)
                val clean = name.filter { !it.isISOControl() }.trim().take(QuizGame.MAX_NAME)
                people[old?.id ?: mark] = (old ?: PlayerProfile(mark, clean, avatar, now(), setOf(mark)))
                    .copy(name = clean, avatar = avatar.ifEmpty { old?.avatar.orEmpty() }, changed = now())
            }
            save()
        }
        return id
    }

    /** A game was played to its end. */
    @Synchronized
    fun played(key: String, game: String, won: Boolean, points: Long = 0) {
        val who = of(key) ?: return
        val at = device to game
        val score = (who.scores[at] ?: PlayerScore()) + PlayerScore(1, if (won) 1 else 0, points.coerceAtLeast(0))
        people[who.id] = who.copy(scores = who.scores + (at to score))
        save()
    }

    /** Puts another device's book and this one together. True when this one learned something new. */
    @Synchronized
    fun learn(text: String): Boolean {
        val before = text()
        merge(read(text))
        if (text() == before) return false
        save()
        return true
    }

    private fun merge(others: List<PlayerProfile>) = others.forEach { other ->
        val own = people[other.id]
        if (own == null) people[other.id] = other else {
            val newest = if (other.changed > own.changed) other else own
            val scores = (own.scores.keys + other.scores.keys).associateWith { at ->
                val a = own.scores[at] ?: PlayerScore()
                val b = other.scores[at] ?: PlayerScore()
                PlayerScore(maxOf(a.games, b.games), maxOf(a.wins, b.wins), maxOf(a.points, b.points))
            }
            people[own.id] = newest.copy(phones = (own.phones + other.phones).toList().takeLast(12).toSet(), scores = scores)
        }
    }

    /** One line per profile and one per score; names never hold control characters. */
    @Synchronized
    fun text(): String = people.values.sortedByDescending { it.changed }.take(KEPT).sortedBy { it.id }.joinToString("\n", transform = ::write)

    private fun save() = onSave(text())

    private fun write(p: PlayerProfile): String =
        (listOf("P\t${p.id}\t${p.name}\t${p.avatar}\t${p.changed}\t${p.phones.sorted().joinToString(",")}") +
            p.scores.entries.sortedBy { it.key.first + it.key.second }.map { (at, s) -> "S\t${at.first}\t${at.second}\t${s.games}\t${s.wins}\t${s.points}" }).joinToString("\n")

    private fun read(text: String): List<PlayerProfile> {
        val all = ArrayList<PlayerProfile>()
        text.lineSequence().forEach { line ->
            val part = line.split('\t')
            if (part.size < 6) return@forEach
            if (part[0] == "P" && Id.matches(part[1]) && part[2].isNotBlank()) {
                all += PlayerProfile(
                    part[1], part[2].filter { !it.isISOControl() }.take(QuizGame.MAX_NAME), part[3].takeIf { it in QuizFaces.all }.orEmpty(),
                    // A clock that runs ahead must not win forever.
                    (part[4].toLongOrNull() ?: 0L).coerceIn(0L, now()), part[5].split(',').filter(Id::matches).toSet(),
                )
            } else if (part[0] == "S" && all.isNotEmpty() && Word.matches(part[1]) && Word.matches(part[2])) {
                val score = PlayerScore(part[3].toIntOrNull()?.coerceAtLeast(0) ?: 0, part[4].toIntOrNull()?.coerceAtLeast(0) ?: 0, part[5].toLongOrNull()?.coerceAtLeast(0) ?: 0)
                val last = all.last()
                all[all.lastIndex] = last.copy(scores = last.scores + ((part[1] to part[2]) to score))
            }
        }
        return all
    }

    /** The own profile to take along to someone else's screen. */
    @Synchronized
    fun passJson(key: String): String {
        val own = of(key) ?: return "{\"pass\":\"\"}"
        // The phones stay out of it: at the other place this phone gets known by itself.
        val text = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(write(own.copy(phones = emptySet())).toByteArray(Charsets.UTF_8))
        return "{\"pass\":\"$PASS$text\"}"
    }

    private fun unpack(pass: String): PlayerProfile? = runCatching {
        val packed = pass.trim().substringAfter(PASS, "").takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }
        read(String(java.util.Base64.getUrlDecoder().decode(packed), Charsets.UTF_8)).firstOrNull()
    }.getOrNull()

    companion object {
        const val QUIZ = "quiz"
        const val CARDS = "cards"
        private const val PASS = "ARCHI-"
        private const val SHOWN = 24
        private const val KEPT = 80
        private val Id = Regex("[a-f0-9]{16}")
        private val Word = Regex("[a-z0-9]{1,24}")
    }
}
