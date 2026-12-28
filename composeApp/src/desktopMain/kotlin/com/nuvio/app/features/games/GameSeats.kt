package com.nuvio.app.features.games

internal data class Seat(
    val id: String,
    val name: String,
    val avatar: String,
    /** The phone has not been heard of for a while; the place stays. */
    val away: Boolean = false,
    /** The others play on without waiting. */
    val out: Boolean = false,
    /** Played by the app itself. */
    val bot: Boolean = false,
)

/** Who sits at the table and whose phone is still there. The game it belongs to takes care of the lock. */
internal class GameSeats(private val now: () -> Long, private val max: Int) {
    var all: List<Seat> = emptyList()
        private set
    private var chosenLeader: String? = null
    private val lastSeen = HashMap<String, Long>()
    private val removed = HashSet<String>()

    /** Whoever came first or was given it; while that phone is gone, the next one. */
    val leader: String?
        get() {
            val people = all.filter { !it.bot }
            return (people.firstOrNull { it.id == chosenLeader && !it.away } ?: people.firstOrNull { !it.away } ?: people.firstOrNull())?.id
        }
    val missing: List<Seat> get() = all.filter { it.away && !it.out }

    /** Enough others are there, and they have waited since [pausedAt] long enough for a missing phone. */
    fun waitedEnough(pausedAt: Long?): Boolean =
        pausedAt != null && now() - pausedAt >= QuizGame.PATIENCE_MS && all.count { !it.bot && !it.away } >= QuizGame.PATIENT_UNTIL

    operator fun get(id: String?): Seat? = all.firstOrNull { it.id == id }

    /** Null when the name is empty or the table is full. The same phone always gets its own place back. */
    fun join(name: String, key: String, avatar: String): String? {
        val clean = name.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(QuizGame.MAX_NAME)
        if (clean.isEmpty()) return null
        val id = key.takeIf { Key.matches(it) } ?: (1..20).map { ID_CHARS[java.security.SecureRandom().nextInt(ID_CHARS.length)] }.joinToString("")
        removed -= id
        val others = all.filter { it.id != id }
        var unique = clean
        var n = 2
        while (others.any { it.name.equals(unique, ignoreCase = true) }) unique = "${clean.take(QuizGame.MAX_NAME - 2)} ${n++}"
        val free = QuizFaces.all.filter { face -> others.none { it.avatar == face } }
        val seat = get(id)
        if (seat != null) {
            change(id) { it.copy(name = unique, avatar = if (avatar in free) avatar else it.avatar) }
        } else {
            if (all.count { !it.bot } >= max) return null
            all = all + Seat(id, unique, avatar.takeIf { it in free } ?: free.firstOrNull() ?: QuizFaces.all[0])
            if (get(chosenLeader) == null) chosenLeader = id
        }
        if (Key.matches(key)) lastSeen[id] = now()
        return id
    }

    fun seat(bot: Seat?) {
        all = all.filter { !it.bot } + listOfNotNull(bot)
    }

    fun change(id: String, with: (Seat) -> Seat) {
        all = all.map { if (it.id == id) with(it) else it }
    }

    fun lead(id: String) {
        if (get(id)?.bot == false) chosenLeader = id
    }

    fun seen(id: String) {
        if (get(id)?.bot == false) lastSeen[id] = now()
    }

    /** The phone was put away: no need to wait until it has been silent for a while. */
    fun silence(id: String) {
        if (id in lastSeen) lastSeen[id] = now() - QuizGame.AWAY_MS - 1
    }

    fun gone(id: String): Boolean = lastSeen[id]?.let { now() - it > QuizGame.AWAY_MS } == true

    /** [byLeader]: that phone does not come back by itself. */
    fun remove(id: String, byLeader: Boolean) {
        if (byLeader) removed += id
        lastSeen -= id
        all = all.filterNot { it.id == id }
    }

    fun wasRemoved(id: String): Boolean = id in removed

    /** True when a phone went or came back. */
    fun refresh(): Boolean {
        if (all.none { it.away != gone(it.id) }) return false
        all = all.map { it.copy(away = gone(it.id)) }
        return true
    }

    private companion object {
        val Key = Regex("[a-z0-9]{16,40}")
        const val ID_CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
    }
}
