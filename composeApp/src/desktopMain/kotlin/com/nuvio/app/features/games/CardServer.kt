package com.nuvio.app.features.games

/** What "Die Arch-i-Karte" answers its phones. */
internal class CardServer(
    private val game: CardGame,
    code: String = GameHttp.newCode(),
    private val book: PlayerBook = PlayerBook(),
    private val now: () -> Long = System::currentTimeMillis,
) : GameHttp(code) {
    override val page: String get() = CardPage.html
    override fun leads(id: String) = game.view.leader == id
    override val logo get() = GameLogo.CARDS
    override val stamp: String get() = game.view.let { "${System.identityHashCode(it)}.${it.countdown(now()) ?: 0}" }

    override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? {
        val id = fields["id"].orEmpty()
        return when {
            post && what == "join" -> joined(book.enter(fields, game.view.seats.filter { !it.away }.map { it.id }.toSet()) { name, key, avatar -> game.join(name, key, avatar) })
            post && what == "pass" -> json(book.passJson(id))
            post && what == "play" -> done(game.play(id, fields["card"]?.toIntOrNull() ?: -1, fields["wish"]?.toIntOrNull()?.let { CardColor.entries.getOrNull(it) }, fields["target"]?.let { name -> game.view.seats.firstOrNull { it.name == name }?.id }))
            post && what == "draw" -> done(game.draw(id))
            post && what == "keep" -> done(game.pass(id))
            post && what == "call" -> done(game.call(id))
            post && what == "catch" -> done(game.catchOut(id))
            post && what == "control" -> done(control(id, fields["do"].orEmpty(), fields["value"].orEmpty()))
            post && what == "bye" -> Reply("text/plain", "").also { game.away(id) }
            what == "state" -> {
                game.seen(id)
                await(fields["v"])
                json(state(id))
            }
            else -> null
        }
    }

    /** The leader's phone sets the game up; everyone else may stop it for a moment and leave. */
    internal fun control(id: String, what: String, value: String): Boolean {
        val v = game.view
        if (v.seats.none { it.id == id && !it.bot }) return false
        when {
            what == "game" -> return v.leader == id && v.phase == CardPhase.LOBBY && GameWish.ask(value, id)
            what == "pause" -> return true.also { game.pause(id) }
            what == "leave" -> return true.also { game.leave(id) }
            what == "resume" && v.pausedBy == id -> return true.also { game.resume() }
        }
        if (v.leader != id) return false
        val s = v.settings
        fun person() = v.seats.firstOrNull { it.name == value && !it.bot }?.id
        when (what) {
            "start" -> game.start()
            "next" -> game.next()
            "lobby" -> game.lobby()
            "finish" -> game.finish()
            "resume" -> game.resume()
            "wins" -> value.toIntOrNull()?.takeIf { it in WINS }?.let { game.change(s.copy(wins = it)) }
            "seconds" -> value.toIntOrNull()?.takeIf { it in SECONDS }?.let { game.change(s.copy(seconds = it)) }
            "stack" -> game.change(s.copy(stack = value == "1"))
            "swap" -> game.change(s.copy(swap = value == "1"))
            "jump" -> game.change(s.copy(jump = value == "1"))
            "pull" -> game.change(s.copy(pull = value == "1"))
            "bot" -> game.change(s.copy(bot = value == "1"))
            "talk" -> game.change(s.copy(talk = value == "1"))
            "lead" -> person()?.let(game::lead)
            "remove" -> person()?.takeIf { it != id }?.let(game::remove)
            else -> return false
        }
        return true
    }

    /** What one phone may know: its own cards, of everyone else's only how many. */
    internal fun state(id: String): String {
        val mark = stamp
        val v = game.view
        val me = v.seats.firstOrNull { it.id == id && !it.bot }
        fun card(c: PlayCard) = listOf(c.kind.name, c.color?.ordinal ?: -1, c.number)
        val all = LinkedHashMap<String, Any?>()
        all["game"] = CardPage.TITLE
        all["v"] = mark
        all["handy"] = handheld
        all["phase"] = v.phase.name
        all["known"] = me != null
        all["removed"] = game.wasRemoved(id)
        all["paused"] = v.paused
        all["goesOn"] = v.countdown(now()) ?: 0
        all["pausedBy"] = v.name(v.pausedBy)
        all["mine"] = v.pausedBy != null && v.pausedBy == id
        all["missing"] = v.missing.map { it.name }
        all["leadName"] = v.seats.firstOrNull { it.id == v.leader }?.let { it.avatar + " " + it.name }.orEmpty()
        all["left"] = v.left(now())
        all["total"] = v.settings.seconds * 1000L
        all["round"] = v.round
        all["moves"] = v.moves
        all["news"] = v.news
        if (me == null) {
            all["profiles"] = book.open(v.seats.map { it.id }.toSet()).map { listOf(it.id, it.name, it.avatar, if (it.pin.isEmpty()) "" else "1") }
            return GameJson.write(all)
        }
        all["name"] = me.name
        all["avatar"] = me.avatar
        all["title"] = QuizFaces.title(me.avatar)
        all["record"] = book.record(id, PlayerBook.CARDS)
        all["wins"] = v.wins[id] ?: 0
        all["target"] = v.settings.wins
        all["watching"] = me.out
        val leads = v.leader == id
        all["leader"] = leads
        if (v.phase == CardPhase.LOBBY) {
            all["rules"] = game.rules
            all["faces"] = QuizFaces.all.map { f -> listOf(f, QuizFaces.title(f), if (v.seats.any { it.avatar == f && it.id != id }) "1" else "") }
            all["seated"] = v.seats.size
            if (leads) {
                all["people"] = v.seats.filter { !it.bot }.map { listOf(it.name, it.avatar, "", if (it.away) "1" else "", if (it.id == id) "1" else "") }
                all["seconds"] = v.settings.seconds
                all["stack"] = v.settings.stack
                all["swap"] = v.settings.swap
                all["jump"] = v.settings.jump
                all["pull"] = v.settings.pull
                all["bot"] = v.settings.bot
                all["talk"] = v.settings.talk
            }
        }
        if (v.phase == CardPhase.PLAY && !v.paused) {
            all["hand"] = game.hand(id).map { listOf(it.id) + card(it) + (if (game.fits(id, it)) 1 else 0) + (if (game.swaps(it)) 1 else 0) }
            all["top"] = v.top?.let(::card)
            all["color"] = v.color.ordinal
            all["turn"] = v.turn == id
            all["turnName"] = v.name(v.turn)
            all["pending"] = v.pending
            all["drawn"] = game.hasDrawn(id)
            all["call"] = game.shouldCall(id)
            all["called"] = id in v.called
            all["catch"] = game.catchable(id).map(v::name)
            all["rivals"] = v.seats.filter { it.id != id && it.id in v.counts && !it.out }.map { it.name }
            all["others"] = v.seats.filter { it.id != id && it.id in v.counts }.map { listOf(it.avatar + " " + it.name, v.counts[it.id] ?: 0, if (it.id == v.turn) 1 else 0) }
        }
        if (v.phase == CardPhase.ROUND || v.phase == CardPhase.END) {
            all["won"] = v.winner == id
            all["winner"] = v.name(v.winner)
            all["loser"] = v.loser == id
            all["table"] = v.ranking.map { listOf(it.avatar + " " + it.name, v.wins[it.id] ?: 0) }
        }
        return GameJson.write(all)
    }

    companion object {
        val WINS = listOf(1, 2, 3, 5)
        val SECONDS = listOf(20, 30, 60)
    }
}

/** Writes maps, lists, texts, numbers and yes or no as JSON. */
internal object GameJson {
    fun write(value: Any?): String = StringBuilder().also { put(it, value) }.toString()

    private fun put(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is Boolean, is Int, is Long -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { i, (key, item) ->
                    if (i > 0) out.append(',')
                    text(out, key.toString())
                    out.append(':')
                    put(out, item)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) out.append(',')
                    put(out, item)
                }
                out.append(']')
            }
            else -> text(out, value.toString())
        }
    }

    private fun text(out: StringBuilder, value: String) {
        out.append('"')
        value.forEach { c ->
            when {
                c == '"' || c == '\\' -> out.append('\\').append(c)
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}
