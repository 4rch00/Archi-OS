package com.nuvio.app.features.games

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the quiz answers its phones. */
internal class QuizServer(
    private val game: QuizGame,
    code: String = GameHttp.newCode(),
    private val book: PlayerBook = PlayerBook(),
    private val now: () -> Long = System::currentTimeMillis,
) : GameHttp(code) {
    override val page: String get() = QuizPage.html
    override fun leads(id: String) = game.view.leader == id
    override val logo get() = GameLogo.QUIZ
    override val stamp: String get() = game.view.let { "${System.identityHashCode(it)}.${it.countdown(now()) ?: 0}.${QuizSongs.onAir?.no ?: 0}.${voicePerson()}.${voiceStyle()}.${VoiceStyles.size}" }

    override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? {
        val id = fields["id"].orEmpty()
        return when {
            post && what == "join" -> joined(book.enter(fields, game.view.players.filter { !it.away }.map { it.id }.toSet()) { name, key, avatar -> game.join(name, key, avatar) })
            post && what == "pass" -> json(book.passJson(id))
            post && what == "answer" -> done(game.answer(id, fields["round"]?.toIntOrNull() ?: -1, fields["choice"]?.toIntOrNull() ?: -1, fields["took"]?.toLongOrNull()))
            post && what == "guess" -> done(game.guess(id, fields["round"]?.toIntOrNull() ?: -1, fields["number"]?.toLongOrNull() ?: -1, fields["took"]?.toLongOrNull()))
            post && what == "solve" -> done(game.solve(id, fields["round"]?.toIntOrNull() ?: -1, fields["list"].orEmpty().split(',').mapNotNull { it.toIntOrNull() }))
            post && what == "steal" -> done(game.steal(id, fields["round"]?.toIntOrNull() ?: -1, fields["choice"]?.toIntOrNull() ?: -1))
            post && what == "sprint" -> done(game.sprint(id, fields["turn"]?.toIntOrNull() ?: -1, fields["value"] == "1"))
            post && what == "show" -> done(game.show(id, fields["step"]?.toIntOrNull() ?: -1, fields["value"]?.toIntOrNull() ?: -9))
            post && what == "buzz" -> done(game.buzz(id, fields["step"]?.toIntOrNull() ?: -1))
            post && what == "buzzed" -> done(game.buzzed(id, fields["turn"]?.toIntOrNull() ?: -1, fields["choice"]?.toIntOrNull() ?: -1))
            post && what == "joker" -> done(QuizJoker.entries.firstOrNull { it.name == fields["joker"] }?.let { game.joker(id, fields["round"]?.toIntOrNull() ?: -1, it, fields["target"]) } == true)
            post && what == "okay" -> done(game.okay(id))
            post && what == "hot" -> done(game.hot(id, fields["turn"]?.toIntOrNull() ?: -1, fields["choice"]?.toIntOrNull() ?: -1))
            post && what == "castle" -> done(game.castle(id, fields["room"]?.toIntOrNull() ?: -1, fields["go"] == "1"))
            post && what == "control" -> done(control(id, fields["do"].orEmpty(), fields["value"].orEmpty()))
            // The page was closed or put away; it says so itself, so the game stops at once.
            post && what == "bye" -> Reply("text/plain", "").also { game.away(id) }
            what == "state" -> {
                if (game.view.players.any { it.id == id && !it.bot }) game.seen(id)
                await(fields["v"])
                json(state(id))
            }
            else -> null
        }
    }

    /** The leader's phone sets the game up; everyone else may stop it for a moment and leave. */
    internal fun control(id: String, what: String, value: String): Boolean {
        val v = game.view
        if (v.players.none { it.id == id && !it.bot }) return false
        when {
            what == "game" -> return v.leader == id && v.phase == QuizPhase.LOBBY && GameWish.ask(value, id)
            what == "pause" -> return true.also { game.pause(id) }
            what == "next" -> return game.skip(id)
            what == "leave" -> return true.also { game.leave(id) }
            what == "resume" && v.pausedBy == id -> return true.also { game.resume() }
        }
        if (v.leader != id) return false
        val s = v.settings
        // Other people are named, their ids stay secret.
        fun person() = v.players.firstOrNull { it.name == value }?.id
        when (what) {
            "start" -> game.start()
            "lobby" -> game.lobby()
            "finish" -> game.finish()
            "resume" -> game.resume()
            "rounds" -> value.toIntOrNull()?.takeIf { it in ROUNDS }?.let { game.change(s.copy(rounds = it, minutes = 0)) }
            "minutes" -> value.toIntOrNull()?.takeIf { it in QuizBoard.MINUTES }?.let { game.change(s.copy(minutes = it)) }
            "estimates" -> game.change(s.copy(estimates = value == "1"))
            "bot" -> game.change(s.copy(bot = value == "1"))
            "surprises" -> game.change(s.copy(surprises = value == "1"))
            "forms" -> game.change(s.copy(forms = value == "1"))
            "jokers" -> game.change(s.copy(jokers = value == "1"))
            "buzzer" -> game.change(s.copy(buzzer = value == "1"))
            "bomb" -> game.change(s.copy(bomb = value == "1"))
            "seconds" -> value.toIntOrNull()?.takeIf { it in SECONDS }?.let { game.change(s.copy(seconds = it)) }
            "level" -> value.toIntOrNull()?.takeIf { it in 0..3 }?.let { game.change(s.copy(level = it)) }
            "tone" -> value.toIntOrNull()?.takeIf { it in 0..QuizTone.entries.size }?.let { game.change(s.copy(tone = QuizTone.entries.getOrNull(it))) }
            "host" -> value.toIntOrNull()?.takeIf { it in VoicePeople.indices }?.let(::chooseVoicePerson)
            "voice" -> value.toIntOrNull()?.takeIf { it in VoiceStyles.indices }?.let(::chooseVoiceStyle)
            "teams" -> value.toIntOrNull()?.takeIf { it in 0..4 }?.let { game.change(s.copy(teams = it > 0, teamCount = it.coerceAtLeast(2))) }
            "mix" -> game.mixTeams()
            "only" -> if (value in QuizSongs.modes) game.change(s.copy(categories = setOf(value)))
            "category" -> if (value.isEmpty()) game.change(s.copy(categories = emptySet())) else if (value in QuizSongs.categories) {
                game.change(s.copy(categories = if (value in s.categories) s.categories - value else s.categories + value))
            }
            "team" -> person()?.let(game::changeTeam)
            "lead" -> person()?.let(game::lead)
            "remove" -> person()?.takeIf { it != id }?.let(game::remove)
            else -> return false
        }
        return true
    }

    /** What one phone may know: the right answer only once the question is over, nobody else's id. */
    internal fun state(id: String): String {
        val mark = stamp
        val v = game.view
        val me = v.players.firstOrNull { it.id == id && !it.bot }
        return buildJsonObject {
            put("game", QuizPage.TITLE)
            put("v", mark)
            put("handy", handheld)
            if (handheld) {
                if (!v.paused && (v.phase == QuizPhase.QUESTION || v.phase == QuizPhase.REVEAL)) put("question", v.question)
            }
            // Everybody has the points of all on the phone, so they take no room on the big screen.
            if (v.phase != QuizPhase.LOBBY) {
                put("table", JsonArray(v.ranking.map { p -> JsonArray(listOf(p.avatar + " " + p.name, "${p.score}", if (v.phase == QuizPhase.END) "" else "${p.lastPoints}", if (p.id == id) "1" else "").map(::JsonPrimitive)) }))
            }
            QuizSongs.onAir.let { air ->
                put("air", air?.no ?: 0)
                if (air != null) { put("airSpeed", air.speed); put("airSeconds", air.seconds) }
            }
            put("phase", v.phase.name)
            put("known", me != null)
            // Whoever is not here yet can pick up the own profile.
            if (me == null) put("profiles", JsonArray(book.open(v.players.map { it.id }.toSet()).map { p -> JsonArray(listOf(p.id, p.name, p.avatar, if (p.pin.isEmpty()) "" else "1").map(::JsonPrimitive)) }))
            put("removed", game.wasRemoved(id))
            put("round", v.round)
            put("rounds", game.rounds)
            put("teams", if (v.settings.teams) v.settings.teamCount else 0)
            put("teamName", if (v.settings.teams && me != null) QuizTeams.title(me.team) else "")
            put("players", v.players.size)
            // How long the fuse still burns stays a secret.
            put("left", if (v.phase == QuizPhase.BOMB || v.phase == QuizPhase.EXPLAIN && v.explain?.brief != true || v.relaxed) 0L else v.left(now()))
            put("paused", v.paused)
            put("goesOn", v.countdown(now()) ?: 0)
            put("pausedBy", v.players.firstOrNull { it.id == v.pausedBy }?.name.orEmpty())
            put("stopped", v.pausedBy != null && v.pausedBy == id)
            put("missing", JsonArray(v.missing.map { JsonPrimitive(it.name) }))
            put("leadName", v.players.firstOrNull { it.id == v.leader }?.let { it.avatar + " " + it.name }.orEmpty())
            put("relaxed", v.relaxed)
            put("total", if (v.phase == QuizPhase.READY) QuizGame.READY_MS else if (v.phase == QuizPhase.BUZZ) (if (v.buzz?.stage == BuzzStage.ANSWER) QuizGame.BUZZ_ANSWER_MS else QuizGame.BUZZ_OPEN_MS) else if (v.phase == QuizPhase.STEAL) QuizGame.STEAL_MS else if (v.phase == QuizPhase.SPRINT) QuizGame.SPRINT_MS else if (v.showdown != null) (if (v.showdown.stage == ShowStage.PLAY && v.showdown.kind == FinaleKind.BET) ShowdownRules.ANSWER_MS else ShowdownRules.HIDE_MS) else if (v.phase == QuizPhase.FINALE) QuizGame.CHOOSE_MS else v.millis)
            // Nobody gets more time to think while the game stands still.
            if (!v.paused && (v.phase == QuizPhase.QUESTION || v.phase == QuizPhase.REVEAL)) {
                put("choices", JsonArray(v.choices.map(::JsonPrimitive)))
            }
            put("estimate", v.estimate != null)
            v.estimate?.let { put("unit", it.unit.ifEmpty { "Jahr" }) }
            put("light", v.look.accent)
            put("floor", v.look.css)
            put("minutesLeft", if (v.settings.minutes > 0) (v.playLeft(now()) + 59_999) / 60_000 else -1L)
            v.buzz?.let { b ->
                val mine = b.holder == id
                put("stage", b.stage.name)
                put("turn", b.turn)
                put("step", b.step)
                put("steps", QuizGame.BUZZ_QUESTIONS)
                put("mine", mine)
                put("locked", id in b.locked)
                put("early", id in b.early)
                put("wait", if (b.stage == BuzzStage.OPEN) (b.openedAt + (b.waits[id] ?: 0) - now()).coerceAtLeast(0) else 0L)
                put("holder", v.players.firstOrNull { it.id == b.holder }?.let { it.avatar + " " + it.name }.orEmpty())
                put("hit", b.gained)
                if (!v.paused) put("question", b.question.text)
                // Only whoever was first sees what there is to choose from.
                if (mine && b.stage == BuzzStage.ANSWER && !v.paused) put("buttons", JsonArray(b.answers.map(::JsonPrimitive)))
                if (b.stage == BuzzStage.SHOW) put("solution", b.question.right)
            }
            v.explain?.let { e ->
                put("title", e.title)
                put("pause", e.pause)
                put("brief", e.brief)
                put("rules", JsonArray(e.lines.map(::JsonPrimitive)))
                put("okay", id in e.ready)
                put("unclear", JsonArray(v.unclear.map { JsonPrimitive(it.name) }))
            }
            v.hot?.let { hot ->
                val mine = hot.holder == id
                put("stage", hot.stage.name)
                put("turn", hot.turn)
                put("mine", mine)
                put("mood", hot.mood.title)
                put("moodText", hot.mood.text)
                put("passes", hot.passes)
                put("holder", v.players.firstOrNull { it.id == hot.holder }?.let { it.avatar + " " + it.name }.orEmpty())
                if (mine && hot.stage == HotStage.RUN && !v.paused) {
                    put("task", hot.task.text)
                    put("wait", (hot.lockedUntil - now()).coerceAtLeast(0))
                    put("buttons", JsonArray(hot.task.choices.map(::JsonPrimitive)))
                }
            }
            v.task?.let { task ->
                put("form", task.form.name)
                put("formTitle", task.form.title)
                put("how", task.form.how)
                if (!v.paused && (v.phase == QuizPhase.QUESTION || v.phase == QuizPhase.REVEAL)) {
                    put("question", v.question)
                    put("items", JsonArray(task.items.map(::JsonPrimitive)))
                    put("side", JsonArray(task.left.map(::JsonPrimitive)))
                    put("need", task.need)
                    put("mine", JsonArray(me?.solved.orEmpty().map(::JsonPrimitive)))
                }
                if (v.phase == QuizPhase.REVEAL) put("solved", JsonArray(task.solved.map(::JsonPrimitive)))
            }
            v.sprint?.let { race ->
                val turn = race.done[id].orEmpty().size
                put("stage", race.stage.name)
                put("turn", turn)
                put("hits", race.right(id))
                put("misses", race.wrong(id))
                if (turn > 0) put("lastHit", race.done.getValue(id).last())
                if (race.stage == SprintStage.RUN && !v.paused) race.claims.getOrNull(turn)?.let { claim ->
                    put("topic", claim.topic)
                    put("claim", claim.text)
                }
            }
            v.theft?.let { theft ->
                val mine = theft.thief == id
                fun name(who: String?) = v.players.firstOrNull { it.id == who }?.let { it.avatar + " " + it.name }.orEmpty()
                put("stage", if (theft.victim == null) "CHOOSE" else "SHOW")
                put("mine", mine)
                put("robbed", theft.victim == id)
                put("holder", name(theft.thief))
                put("victim", name(theft.victim))
                put("taken", theft.taken)
                if (mine && theft.victim == null && !v.paused) put("buttons", JsonArray(v.victims.map { it.avatar + " " + it.name + " · " + it.score }.map(::JsonPrimitive)))
            }
            v.showdown?.let { show ->
                put("show", show.kind.name)
                put("finaleTitle", show.kind.icon + " " + show.kind.title)
                put("stage", show.stage.name)
                put("turn", show.step)
                put("unit", show.unit)
                put("candles", if (show.kind in FinaleKind.races) 0 else show.lives[id] ?: 0)
                put("alive", show.alive(id))
                put("pick", if (show.stage == ShowStage.SHOW) -9 else show.picks[id] ?: -9)
                put("bet", show.bets[id] ?: 0)
                put("steps", ShowdownRules.steps(show.kind))
                put("crown", show.holder == id)
                put("chooser", v.players.firstOrNull { it.id == show.holder }?.let { it.avatar + " " + it.name }.orEmpty())
                put("found", show.text)
                put("took", show.took[id] ?: 0L)
                show.cup?.let { cup ->
                    put("leg", cup.title + if (show.stage == ShowStage.BET) "" else " · Frage ${cup.question}" + if (cup.question > cup.questions) " (Verlängerung)" else " von ${cup.questions}")
                    put("plays", id in cup.playing)
                    put("rivals", cup.playing.filter { it != id }.mapNotNull { other -> v.players.firstOrNull { it.id == other }?.let { it.avatar + " " + it.name } }.joinToString(", "))
                    put("champion", cup.winner == id)
                }
                show.map?.let { map ->
                    put("map", map.file)
                    put("away", show.away[id] ?: -1)
                    if (show.stage == ShowStage.SHOW) {
                        val at = show.spot?.let { map.place(it) }
                        put("spotX", at?.first ?: 0.0)
                        put("spotY", at?.second ?: 0.0)
                        put("pin", show.picks[id] ?: -1)
                        put("spotName", show.spot?.name.orEmpty())
                        put("info", show.spot?.let { QuizInfo.of(show.question, it.name) }.orEmpty())
                        put("source", QuizInfo.source(show.question))
                    }
                }
                put("mark", show.marks[id] ?: 0)
                put("gain", show.gain[id] ?: 0)
                put("category", show.category)
                put("final", show.kind in FinaleKind.finales)
                show.inside.getOrNull(show.picks[id] ?: -1)?.let { put("box", it.text) }
                if (show.stage == ShowStage.INTRO) put("rules", JsonArray(show.rules.map(::JsonPrimitive)))
                if (!v.paused && (show.stage == ShowStage.BET || show.stage == ShowStage.PLAY)) {
                    put("buttons", JsonArray(show.options.map(::JsonPrimitive)))
                    // Before the bets only the topic is known.
                    if (show.stage == ShowStage.PLAY && show.kind != FinaleKind.HIDE && show.kind != FinaleKind.BOXES || show.stage == ShowStage.BET && show.kind == FinaleKind.BOXES) put("question", show.question)
                }
            }
            v.castle?.let { castle ->
                put("finaleTitle", "🏰 " + FinaleKind.CASTLE.title)
                put("stage", castle.stage.name)
                put("room", castle.room)
                put("inside", id in castle.inside)
                put("loot", castle.loot[id] ?: 0)
                put("deeper", if (castle.choice[id] == null) -1 else if (castle.choice[id] == true) 1 else 0)
                put("found", castle.text)
                put("icon", castle.found.lastOrNull()?.icon.orEmpty())
                put("worth", castle.worth(castle.room + 1))
                put("gain", castle.gain[id] ?: 0)
                if (castle.stage == CastleStage.INTRO) put("rules", JsonArray(game.castleRules.map(::JsonPrimitive)))
            }
            if (v.phase == QuizPhase.LOBBY) {
                put("faces", JsonArray(QuizFaces.all.map { f -> JsonArray(listOf(f, QuizFaces.title(f), if (v.players.any { it.avatar == f && it.id != id }) "1" else "").map(::JsonPrimitive)) }))
            }
            if (v.showdown == null) put("category", v.category)
            put("double", v.double)
            v.fate?.takeIf { v.phase == QuizPhase.READY || v.phase == QuizPhase.QUESTION || v.phase == QuizPhase.REVEAL }?.let { put("fate", if (v.phase == QuizPhase.REVEAL) it.result else it.text(v)) }
            if (me != null && !me.out) {
                put("skips", v.skipsNow.size)
                put("skipNeed", v.skipsNeeded)
                put("skipped", id in v.skipsNow)
            }
            put("special", v.specialText)
            put("kind", v.special?.name.orEmpty())
            if (v.phase == QuizPhase.LOBBY || v.phase == QuizPhase.READY && v.round == 0) put("rules", JsonArray(game.rules.map(::JsonPrimitive)))
            if (v.phase == QuizPhase.REVEAL) {
                put("next", game.upNext)
                v.estimate?.let { put("solution", it.written(it.number)) }
                v.rightChoice?.let { v.choices.getOrNull(it) }?.let { right -> put("info", QuizInfo.of(v.question, right).orEmpty()) }
                put("source", QuizInfo.source(v.question))
                v.players.filter { !it.out && it.choice == v.rightChoice && it.took > 0 }.minByOrNull { it.took }?.let { put("fastest", if (it.id == id) "du!" else it.name + " " + QuizRecord.seconds(it.took)) }
                put("stats", QuizRecord.line(v, id))
                // With a big screen he says it there, in front of everybody.
                put("remark", if (handheld) v.remarks[id].orEmpty() else "")
            }
            if (v.phase == QuizPhase.REVEAL) put("right", v.rightChoice ?: -1)
            if (me != null && v.leader == id) {
                put("leader", true)
                if (v.phase == QuizPhase.LOBBY) {
                    put("people", JsonArray(v.players.filter { !it.bot }.map { p -> JsonArray(listOf(p.name, p.avatar, "${p.team}", if (p.away) "1" else "", if (p.id == id) "1" else "").map(::JsonPrimitive)) }))
                    put("roundsSet", v.settings.rounds)
                    put("seconds", v.settings.seconds)
                    put("minutes", v.settings.minutes)
                    put("estimates", v.settings.estimates)
                    put("bombs", v.settings.bomb)
                    put("buzzer", v.settings.buzzer)
                    put("jokersOn", v.settings.jokers)
                    put("forms", v.settings.forms)
                    put("surprises", v.settings.surprises)
                    put("bot", v.players.any { it.bot })
                    put("level", v.settings.level)
                    put("tone", v.settings.tone?.ordinal ?: QuizTone.entries.size)
                    put("host", voicePerson())
                    put("hosts", JsonArray(VoicePeople.map(::JsonPrimitive)))
                    put("voice", voiceStyle())
                    put("voices", JsonArray(VoiceStyles.map(::JsonPrimitive)))
                    put("categories", JsonArray(QuizSongs.categories.map(::JsonPrimitive)))
                    put("chosen", JsonArray(v.settings.categories.map(::JsonPrimitive)))
                }
            }
            if (me != null) {
                put("record", book.record(id, PlayerBook.quiz(v.settings.categories)))
                put("name", me.name)
                put("avatar", me.avatar)
                put("streak", if (v.phase == QuizPhase.QUESTION) 0 else me.streak)
                put("team", me.team)
                put("jokers", JsonArray(me.jokers.map { j -> JsonArray(listOf(j.name, j.icon + " " + j.title, j.text, if (j.needsTarget) "1" else "").map(::JsonPrimitive)) }))
                if (v.phase == QuizPhase.QUESTION && !v.paused) {
                    val own = v.played[id]
                    put("joking", v.takesJokers && own == null)
                    put("joked", own?.let { it.joker.icon + " " + it.joker.title }.orEmpty())
                    put("hidden", JsonArray(own?.hidden.orEmpty().sorted().map(::JsonPrimitive)))
                    // Who is getting on this one's nerves, and how.
                    v.played.entries.lastOrNull { it.value.joker.prank && it.value.target == id }?.let { (from, p) ->
                        put("prank", p.joker.name)
                        put("prankBy", v.players.firstOrNull { it.id == from }?.name.orEmpty() + ": " + p.joker.icon + " " + p.joker.title)
                    }
                    v.fate?.takeIf { it.pest != null && id in it.one && v.played.none { p -> p.value.joker.prank && p.value.target == id } }?.let { fate ->
                        put("prank", fate.pest!!.name)
                        put("prankBy", "Das Schicksal: ${fate.pest.icon} ${fate.pest.title}")
                    }
                    put("others", JsonArray(v.players.filter { it.id != id && !it.out }.map { JsonPrimitive(it.name) }))
                    // Only the spy learns what the others think.
                    if (own?.joker == QuizJoker.SPY) put("spied", JsonArray(v.choices.indices.map { n -> v.players.filter { it.id != id && it.choice == n }.joinToString(", ") { it.name } }.map(::JsonPrimitive)))
                }
                put("took", if (v.showdown == null) me.took else v.showdown.took[id] ?: 0L)
                put("choice", me.choice ?: -1)
                // Whether it was right shows only together with everyone else's.
                put("gained", if (v.phase == QuizPhase.QUESTION) 0 else me.lastPoints + me.lost)
                put("lost", me.lost)
                put("faceTitle", QuizFaces.title(me.avatar))
                v.estimate?.let { e -> me.guess?.let { put("guess", e.written(it)) } }
                put("score", if (v.phase == QuizPhase.QUESTION) me.score - me.lastPoints else me.score)
                put("rank", v.ranking.indexOfFirst { it.id == id } + 1)
            }
        }.toString()
    }

    companion object {
        /** 0: only the finale. */
        val ROUNDS = listOf(10, 15, 20, 30, 0)
        val SECONDS = listOf(10, 20, 30)
    }
}
