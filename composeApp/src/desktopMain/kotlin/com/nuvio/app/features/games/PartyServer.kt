package com.nuvio.app.features.games

/** What every small game answers its phones. */
internal class PartyServer(
    private val game: PartyGame,
    code: String = GameHttp.newCode(),
    private val book: PlayerBook = PlayerBook(),
    private val now: () -> Long = System::currentTimeMillis,
) : GameHttp(code) {
    /** The last move of every phone. */
    private val sent = java.util.concurrent.ConcurrentHashMap<String, String>()
    override val page: String by lazy { PartyPage.of(game.kind) }
    override val logo get() = game.kind.logo
    override val stamp: String get() = game.view.let { "${System.identityHashCode(it)}.${it.countdown(now()) ?: 0}" }

    override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? {
        val id = fields["id"].orEmpty()
        return when {
            post && what == "join" -> joined(book.enter(fields) { name, key, avatar -> game.join(name, key, avatar) })
            post && what == "pass" -> json(book.passJson(id))
            // Sent twice because the answer got lost: it still only counts once.
            post && what == "act" -> done(fields["n"].orEmpty().let { n -> n.isNotEmpty() && sent.put(id, n) == n } || game.act(id, fields["do"].orEmpty(), fields["value"].orEmpty()))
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

    internal fun control(id: String, what: String, value: String): Boolean {
        val v = game.view
        if (v.seats.none { it.id == id && !it.bot }) return false
        when {
            what == "pause" -> return true.also { game.pause(id) }
            what == "leave" -> return true.also { game.leave(id) }
            what == "resume" && v.pausedBy == id -> return true.also { game.resume() }
        }
        if (v.leader != id) return false
        fun person() = v.seats.firstOrNull { it.name == value && !it.bot }?.id
        when {
            what == "start" -> game.start()
            what == "lobby" -> game.lobby()
            what == "finish" -> game.finish()
            what == "resume" -> game.resume()
            what == "bot" -> game.bot(value == "1")
            what == "talk" -> game.talk(value == "1")
            what == "lead" -> person()?.let(game::lead)
            what == "remove" -> person()?.takeIf { it != id }?.let(game::remove)
            what.startsWith("set-") -> value.toIntOrNull()?.let { game.option(what.removePrefix("set-"), it) }
            else -> return false
        }
        return true
    }

    /** What one phone may know: its own hand, and on phones only also what the big screen would show. */
    internal fun state(id: String): String {
        val mark = stamp
        val v = game.view
        val me = v.seats.firstOrNull { it.id == id && !it.bot }
        val all = LinkedHashMap<String, Any?>()
        all["game"] = game.kind.title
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
        all["total"] = v.total
        all["moves"] = v.moves
        if (me == null) {
            all["profiles"] = book.open(v.seats.map { it.id }.toSet()).map { listOf(it.id, it.name, it.avatar) }
            return GameJson.write(all)
        }
        all["name"] = me.name
        all["avatar"] = me.avatar
        all["title"] = QuizFaces.title(me.avatar)
        all["record"] = book.record(id, game.kind.key)
        all["points"] = v.points[id] ?: 0
        all["watching"] = me.out
        val leads = v.leader == id
        all["leader"] = leads
        when (v.phase) {
            PartyPhase.LOBBY -> {
                all["rules"] = game.kind.rules
                all["faces"] = QuizFaces.all.map { f -> listOf(f, QuizFaces.title(f), if (v.seats.any { it.avatar == f && it.id != id }) "1" else "") }
                all["needed"] = game.needed
                if (leads) {
                    all["people"] = v.seats.filter { !it.bot }.map { listOf(it.name, it.avatar, "", if (it.away) "1" else "", if (it.id == id) "1" else "") }
                    all["options"] = game.kind.options.filter { o -> o.onlyWhen?.let { v.options[it.first] == it.second } != false }
                        .map { o -> listOf(o.key, o.title, v.options[o.key] ?: o.standard, o.choices.map { listOf(it.first, it.second) }, o.multi) }
                    all["canBot"] = game.kind.bot
                    all["bot"] = v.withBot
                    all["talk"] = v.talk
                }
            }
            PartyPhase.PLAY -> if (!v.paused) {
                all["hand"] = game.hand(id).map(::block)
                // The little golf balls are only worth watching where there is no other screen.
                if (handheld || me.out) {
                    all["stage"] = v.stage.map(::block)
                    all["said"] = v.said
                }
            }
            PartyPhase.END -> {
                all["won"] = id in v.winners
                all["ending"] = v.ending
                all["said"] = v.said
                all["table"] = v.ranking.map { listOf(it.avatar + " " + it.name, v.points[it.id] ?: 0, 0, it.id == id) }
            }
        }
        return GameJson.write(all)
    }

    private fun Float.short() = toInt()

    private fun block(b: Block): List<Any?> = when (b) {
        is Block.Title -> listOf("title", b.text)
        is Block.Line -> listOf("line", b.text, b.tone.name)
        is Block.Big -> listOf("big", b.text)
        is Block.Choices -> listOf("choices", b.act, b.columns, b.options.map { listOf(it.value, it.label, it.on, it.enabled, it.color) })
        is Block.Ask -> listOf("ask", b.act, b.hint, b.button, b.max, b.round)
        is Block.Form -> listOf("form", b.act, b.fields, b.button, b.max, b.round)
        is Block.Tiles -> listOf("tiles", b.act, b.title, b.tiles.map { listOf(it.value, it.label, it.small, it.color, it.enabled, it.on) })
        is Block.Dice -> listOf("dice", b.act, b.dice.map { listOf(it.value, it.held, it.enabled) })
        is Block.Drawing -> listOf("drawing", b.round, b.strokes)
        is Block.People -> listOf("people", b.rows.map { listOf(it.name, it.text, it.on, it.out) })
        is Block.Secret -> listOf("secret", b.title, b.text)
        is Block.Golf -> b.course.let { c ->
            fun all(shapes: List<FloatArray>) = shapes.map { s -> s.map { it.short() } }
            listOf(
                "golf", b.hole, listOf(all(c.walls), all(c.bumpers), all(c.sand), all(c.blood), listOf(c.holeX.short(), c.holeY.short())),
                b.balls.map { listOf(it.x.short(), it.y.short(), it.color, it.turn, it.done) }, b.shot?.let { s -> listOf(s.ball, s.id, s.path.map { it.short() }) }, b.aiming,
            )
        }
    }
}
