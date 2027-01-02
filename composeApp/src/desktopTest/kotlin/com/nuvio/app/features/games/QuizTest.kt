package com.nuvio.app.features.games

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class QuizTest {
    private var time = 0L
    private val questions = (1..8).map { QuizQuestion("K", "Frage $it", "ja", listOf("a", "b", "c")) }
    private fun game() = QuizGame({ time }, Random(1), questions)
    /** The answer "ja", or where the odd one hides. */
    private fun QuizGame.rightNow() = view.choices.indexOf("ja").takeIf { it >= 0 } ?: view.choices.indexOfFirst { c -> view.choices.count { it == c } == 1 }

    @Test
    fun everyQuestionHasDifferentAnswersToChooseFrom() {
        assertTrue(QuizPack.questions.size > 800)
        val few = QuizPack.questions.map { it.text }.toSet()
        QuizQuestions.all.forEach { q ->
            assertEquals(if (q.text in few) 2 else 3, q.wrong.size, q.text)
            assertEquals(q.wrong.size + 1, (q.wrong + q.right).toSet().size, q.text)
        }
        assertTrue(QuizPack.questions.all { it.category in (QuizFacts.tables.map { t -> t.category } + "Allgemein") && it.level in 1..3 })
        assertEquals("Quizify", QuizInfo.source(QuizPack.questions.first { QuizPack.about(it.text) != null }.text))
        assertEquals(QuizQuestions.all.size, QuizQuestions.all.map { it.text }.toSet().size)
    }

    @Test
    fun fastAnswersBringMoreAndOnlyTheFirstCounts() {
        val game = game()
        val a = assertNotNull(game.join("Anna"))
        val b = assertNotNull(game.join(" Anna "))
        val c = assertNotNull(game.join("Ben"))
        assertEquals(listOf("Anna", "Anna 2", "Ben"), game.view.players.map { it.name })
        assertNull(game.join("   "))
        game.start()
        assertEquals(QuizPhase.READY, game.view.phase)
        assertFalse(game.answer(a, 0, game.rightNow()), "an answer before the question was open was taken")
        time += QuizGame.READY_MS
        game.tick()
        assertTrue(game.answer(a, 0, game.rightNow()))
        assertFalse(game.answer(a, 0, 0), "a second answer was taken")
        time += 10_000
        assertTrue(game.answer(b, 0, game.rightNow()))
        assertEquals(QuizPhase.QUESTION, game.view.phase)
        time += 10_001
        assertFalse(game.answer(c, 0, game.rightNow()), "an answer after the time was taken")
        game.tick()
        assertEquals(QuizPhase.REVEAL, game.view.phase)
        assertEquals(listOf(1000, 800, 0), game.view.players.map { it.score })
        time += game.view.revealMs
        game.tick()
        assertEquals(1, game.view.round)
    }

    @Test
    fun aGameEndsAndCanStartAgain() {
        val game = game()
        val id = assertNotNull(game.join("Anna"))
        game.change(QuizSettings(rounds = 5))
        game.start()
        repeat(5) {
            game.next()
            game.answer(id, it, game.rightNow())
            assertEquals(QuizPhase.REVEAL, game.view.phase)
            game.next()
        }
        assertEquals(QuizPhase.END, game.view.phase)
        // 1000 each, 50, 100 and 150 more for the row, and the last one twice.
        assertEquals(1000 + 1050 + 1100 + 1150 + 2 * 1150, game.view.players.single().score)
        game.start()
        assertEquals(0, game.view.players.single().score)
        assertEquals(QuizPhase.READY, game.view.phase)
    }

    @Test
    fun aPhoneCanPlayAndNeverSeesTheAnswerEarly() {
        val game = game()
        val server = QuizServer(game, now = { time }).start()
        try {
            val base = "http://127.0.0.1:${server.port}/${server.code}"
            val http = HttpClient.newHttpClient()
            fun get(url: String) = http.send(HttpRequest.newBuilder(URI(url)).build(), HttpResponse.BodyHandlers.ofString())
            fun post(path: String, body: String): JsonObject = Json.parseToJsonElement(
                http.send(HttpRequest.newBuilder(URI("$base/$path")).POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body(),
            ).jsonObject
            assertTrue("Archi’s Quiz Time" in get(base).body())
            assertTrue("\\/+\$/" in get(base).body(), "the page's script was changed by mistake")
            assertEquals(404, get("http://127.0.0.1:${server.port}/wrong").statusCode())
            val logo = http.send(HttpRequest.newBuilder(URI("$base/logo")).build(), HttpResponse.BodyHandlers.ofByteArray())
            assertEquals("image/webp", logo.headers().firstValue("Content-Type").get())
            assertTrue(logo.body().contentEquals(GameLogo.QUIZ.bytes))
            val id = post("join", "name=J%C3%B6rg+%3Cb%3E").getValue("id").jsonPrimitive.content
            assertEquals("Jörg <b>", game.view.players.single().name)
            game.start()
            game.next()
            val asked = Json.parseToJsonElement(get("$base/state?id=$id").body()).jsonObject
            assertEquals("QUESTION", asked.getValue("phase").jsonPrimitive.content)
            assertFalse("right" in asked)
            assertEquals("true", post("answer", "id=$id&round=0&choice=${game.rightNow()}").getValue("ok").jsonPrimitive.content)
            val over = Json.parseToJsonElement(get("$base/state?id=$id").body()).jsonObject
            assertEquals(game.rightNow(), over.getValue("right").jsonPrimitive.int)
            assertEquals(1000, over.getValue("score").jsonPrimitive.int)
        } finally {
            server.stop()
        }
    }

    @Test
    fun everyGameHasItsLogo() = GameLogo.entries.forEach { assertEquals(960, it.load()?.width, it.file) }

    @Test
    fun aPhoneKeepsItsPlace() {
        val game = game()
        val phone = "a".repeat(24)
        assertEquals(phone, game.join("Anna", phone, "🥔"))
        assertEquals("🥔", game.view.players.single().avatar)
        assertEquals(phone, game.join("Anna", phone))
        assertEquals(1, game.view.players.size)
        game.start()
        game.next()
        game.answer(phone, 0, game.rightNow())
        // Another phone with the same name is someone else, as long as the first one is there.
        val other = "b".repeat(24)
        game.join("Anna", other)
        assertEquals(listOf("Anna", "Anna 2"), game.view.players.map { it.name })
        game.remove(other)
        assertTrue(game.wasRemoved(other))
        // The first phone is gone and forgot who it was: the name brings the place and the points back.
        time += QuizGame.AWAY_MS + 1
        game.tick()
        assertTrue(game.view.players.single().away)
        val again = "c".repeat(24)
        assertEquals(again, game.join("anna", again))
        assertEquals(1000, game.view.players.single().score)
        assertFalse(game.view.players.single().away)
    }

    @Test
    fun nobodyWaitsForAPhoneThatIsGone() {
        val game = game()
        val gone = "a".repeat(24)
        val here = "b".repeat(24)
        game.join("Weg", gone)
        game.join("Da", here)
        time += QuizGame.AWAY_MS + 1
        game.seen(here)
        game.start()
        game.next()
        game.answer(here, 0, game.rightNow())
        assertEquals(QuizPhase.REVEAL, game.view.phase)
    }

    @Test
    fun aMissingPhoneStopsTheGameForEveryone() {
        val game = game()
        val anna = "a".repeat(24)
        val ben = "b".repeat(24)
        val mia = "c".repeat(24)
        listOf("Anna" to anna, "Ben" to ben, "Mia" to mia).forEach { (name, key) -> game.join(name, key) }
        assertEquals(anna, game.view.leader)
        game.start()
        game.next()
        time += QuizGame.AWAY_MS + 1
        game.seen(ben)
        game.seen(mia)
        game.tick()
        assertTrue(game.view.paused)
        assertEquals(ben, game.view.leader, "the next one leads meanwhile")
        assertFalse(game.answer(ben, 0, game.rightNow()))
        val left = game.view.left(time)
        time += 60_000
        listOf(anna, ben, mia).forEach { game.seen(it) }
        game.tick()
        assertTrue(game.view.paused, "everyone gets a moment to look up")
        assertEquals(3, game.view.countdown(time))
        assertFalse(game.answer(ben, 0, game.rightNow()))
        time += QuizGame.COUNTDOWN_MS
        game.tick()
        assertFalse(game.view.paused)
        assertEquals(left, game.view.left(time))
        assertEquals(anna, game.view.leader)
        // Without the one who does not come back.
        time += QuizGame.AWAY_MS + 1
        game.seen(anna)
        game.seen(ben)
        game.tick()
        assertTrue(game.view.paused)
        game.resume()
        game.resume()
        assertFalse(game.view.paused, "asked twice: at once")
        game.answer(anna, 0, 0)
        game.answer(ben, 0, 0)
        assertEquals(QuizPhase.REVEAL, game.view.phase)
    }

    @Test
    fun aClosedPageStopsTheGameAtOnceAndItsPlaceComesBack() {
        val game = game()
        val server = QuizServer(game, now = { time })
        try {
            val anna = "a".repeat(24)
            val ben = "b".repeat(24)
            game.join("Anna", anna)
            game.join("Ben", ben)
            game.start()
            game.next()
            game.away(ben)
            assertTrue(game.view.paused)
            assertEquals(listOf("Ben"), game.view.missing.map { it.name })
            // Another browser on the same phone: the name brings the place back.
            assertEquals("d".repeat(24), game.join("Ben", "d".repeat(24)))
            game.tick()
            assertEquals(3, game.view.countdown(time))
            // Gone again during the countdown: it waits again.
            game.away("d".repeat(24))
            assertEquals(null, game.view.goesOnAt)
            game.seen("d".repeat(24))
            game.tick()
            time += QuizGame.COUNTDOWN_MS
            game.seen(anna)
            game.seen("d".repeat(24))
            game.tick()
            assertFalse(game.view.paused)
            // Everyone may pause; the same person or the leader goes on.
            assertTrue(server.control("d".repeat(24), "pause", ""))
            assertEquals("d".repeat(24), game.view.pausedBy)
            time += QuizGame.COUNTDOWN_MS
            game.seen(anna)
            game.seen("d".repeat(24))
            game.tick()
            assertTrue(game.view.paused, "it does not go on by itself")
            assertTrue(server.control("d".repeat(24), "resume", ""))
            game.resume()
            // Whoever leaves does not hold up the others and keeps the points.
            game.answer(anna, 0, game.rightNow())
            assertTrue(server.control("d".repeat(24), "leave", ""))
            assertEquals(QuizPhase.REVEAL, game.view.phase)
            assertEquals(2, game.view.players.size)
            game.tick()
            assertFalse(game.view.paused)
        } finally {
            server.stop()
        }
    }

    @Test
    fun onlyTheLeaderSetsTheGameUp() {
        val game = game()
        val server = QuizServer(game, now = { time })
        try {
            val anna = "a".repeat(24)
            val ben = "b".repeat(24)
            game.join("Anna", anna)
            game.join("Ben", ben)
            assertFalse(server.control(ben, "rounds", "15"))
            assertEquals(10, game.view.settings.rounds)
            assertTrue(server.control(anna, "rounds", "15"))
            assertEquals(15, game.view.settings.rounds)
            assertTrue(server.control(anna, "lead", "Ben"))
            assertFalse(server.control(anna, "start", ""))
            assertTrue(server.control(ben, "start", ""))
            assertEquals(QuizPhase.READY, game.view.phase)
            assertFalse(server.control(anna, "finish", ""))
            assertTrue(server.control(ben, "finish", ""))
            assertEquals(QuizPhase.END, game.view.phase)
            assertFalse(ben in server.state(anna), "a phone was told someone else's id")
        } finally {
            server.stop()
        }
    }

    @Test
    fun theLevelIsKeptAndQuestionsDoNotComeBack() {
        QuizQuestions.categories.forEach { name -> (1..3).forEach { level -> assertTrue(QuizQuestions.all.any { it.category == name && it.level == level }) } }
        val seen = ArrayList<String>()
        fun evening(): List<String> {
            val asked = ArrayList<String>()
            val game = QuizGame({ time }, Random(3), QuizQuestions.all, seen.toList(), { seen.clear(); seen.addAll(it) })
            val id = game.join("Anna")!!
            game.change(QuizSettings(rounds = 20, level = 3))
            game.start()
            while (game.view.phase != QuizPhase.END) {
                if (game.view.phase == QuizPhase.QUESTION) {
                    asked += game.view.question
                    game.answer(id, game.view.round, 0)
                }
                game.next()
            }
            return asked
        }
        val first = evening()
        val second = evening()
        assertEquals(20, first.size)
        assertTrue((first + second).all { text -> QuizQuestions.all.first { it.text == text }.level == 3 })
        assertTrue(first.none { it in second })
    }

    @Test
    fun theMusicIsThereAndQuiet() {
        QuizMusic.entries.forEach { music ->
            val loudest = QuizTune(music, 0).samples.maxOf { kotlin.math.abs(it.toInt()) }
            assertTrue(loudest in 3_000..8_000)
        }
    }

    @Test
    fun theHostAlwaysHasSomethingToSay() {
        val master = QuizMaster(Random(5))
        QuizTone.entries.forEach { tone ->
            QuizMoment.entries.forEach { moment ->
                val master = QuizMaster(Random(5))
                val lines = QuizMaster.Lines.getValue(tone).getValue(moment)
                assertEquals(lines.size, lines.toSet().size)
                val said = (1..lines.size).map { master.line(moment, tone, "Anna", "Ben", "42") }
                assertEquals(lines.size, said.toSet().size)
                assertTrue(said.none { '{' in it || it.length > 130 })
            }
        }
        val people = listOf(QuizPlayer("1", "Anna", 0, 1000, 1000, 1, 1, 1), QuizPlayer("2", "Ben", 1, 0, 0, 2), QuizPlayer("3", "Mia", 0, 0, 0, null))
        val over = QuizView(QuizPhase.REVEAL, players = people, choices = listOf("a", "b", "c", "d"), rightChoice = 1, question = "?")
        assertTrue("Anna" in master.afterQuestion(over.withoutNewPoints(), over, QuizTone.CHEEKY)!!)
        // Everyone wrong: each phone gets a line of its own.
        val none = over.copy(players = people.map { it.copy(choice = 2) })
        QuizTone.entries.forEach { tone -> assertEquals(3, master.remarks(none, tone).values.toSet().size) }
        assertTrue(none.nobodyKnew && !over.nobodyKnew)
        // Nobody is left to talk about.
        assertNull(master.afterQuestion(null, over.copy(players = emptyList()), QuizTone.NICE))
    }

    @Test
    fun aRoundIsVariedAndTheStockIsLarge() {
        assertTrue(QuizQuestions.all.size > 1_000)
        val game = QuizGame({ time }, Random(9), QuizQuestions.all)
        val id = game.join("Anna")!!
        game.change(QuizSettings(rounds = 20))
        game.start()
        val families = ArrayList<String>()
        while (game.view.phase != QuizPhase.END) {
            if (game.view.phase == QuizPhase.QUESTION) QuizQuestions.all.first { it.text == game.view.question }.let { if (it.family.isNotEmpty()) families += it.category + it.family }
            game.answer(id, game.view.round, 0)
            game.next()
        }
        assertEquals(families.size, families.toSet().size)
    }

    @Test
    fun byTimeTheRoundEndsWithOneLastQuestionAndPausesDoNotCount() {
        val game = game()
        val id = assertNotNull(game.join("Anna"))
        game.change(QuizSettings(minutes = 10))
        game.start()
        assertEquals(0, game.rounds)
        game.next()
        game.pause()
        time += 11 * 60_000L
        game.resume()
        game.resume()
        game.answer(id, 0, game.rightNow())
        game.next()
        assertFalse(game.view.double, "the pause was counted")
        time += 11 * 60_000L
        game.next()
        game.next()
        game.next()
        assertTrue(game.view.double)
        game.next()
        game.next()
        game.next()
        assertEquals(QuizPhase.END, game.view.phase)
        assertTrue(game.view.complete)
    }

    @Test
    fun theClosestGuessGetsTheMost() {
        val numbers = listOf(QuizEstimate("Wie viele?", 100, "Stück"))
        val game = QuizGame({ time }, Random(1), questions, estimates = numbers)
        val (a, b, c) = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
        game.change(QuizSettings(rounds = 8, estimates = true))
        game.start()
        while (game.view.estimate == null) game.next()
        game.next()
        val at = game.view.round
        assertFalse(game.answer(a, at, 0))
        assertTrue(game.guess(a, at, 100))
        assertFalse(game.guess(a, at, 90), "a second guess was taken")
        assertTrue(game.guess(b, at, 120))
        assertTrue(game.guess(c, at, 80))
        assertEquals(QuizPhase.REVEAL, game.view.phase)
        assertEquals(listOf(1300, 700, 700), game.view.players.map { it.lastPoints })
        assertEquals(listOf(1, 0, 0), game.view.players.map { it.right })
        assertEquals("12.756 km", QuizEstimate("", 12_756, "km").written(12_756))
        assertEquals("1912", QuizEstimate("", 1912, "").written(1912))
        assertEquals(QuizEstimates.all.size, QuizEstimates.all.map { it.text }.toSet().size)
    }

    @Test
    fun specialRoundsComeByThemselvesInAnOrdinaryGame() {
        val met = HashSet<String>()
        for (seed in 1..160) {
            val game = QuizGame({ time }, Random(seed), questions)
            val ids = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
            game.change(QuizSettings(rounds = 8, surprises = true))
            game.start()
            assertEquals(null, game.view.special, "the first question is an ordinary one")
            while (game.view.phase != QuizPhase.END) {
                val view = game.view
                if (view.phase == QuizPhase.BOMB || view.phase == QuizPhase.SPRINT || view.phase == QuizPhase.SIDE) {
                    met += if (view.phase == QuizPhase.SIDE) view.showdown!!.kind.name else view.phase.name
                    game.next()
                    continue
                }
                view.special?.let { met += it.name }
                if (view.estimate != null) met += "ESTIMATE"
                if (view.special == QuizSpecial.FAST) assertEquals(view.settings.seconds * 500L, view.millis)
                if (view.double) assertEquals(null, view.special)
                game.next()
                if (view.special == QuizSpecial.DOUBLE) {
                    game.answer(ids[0], game.view.round, game.rightNow())
                    assertTrue(game.view.players.first { it.id == ids[0] }.lastPoints >= 1_000)
                }
                game.next()
                game.next()
            }
        }
        assertEquals(QuizSpecial.entries.map { it.name }.toSet(), met)
    }

    @Test
    fun theBombIsThrownAroundUntilItBlowsUp() {
        val game = game()
        val ids = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
        game.change(QuizSettings(rounds = 8, bomb = true))
        game.start()
        var booms = 0
        while (game.view.phase != QuizPhase.END) {
            if (game.view.phase != QuizPhase.BOMB) {
                if (game.view.phase == QuizPhase.QUESTION) ids.forEach { game.answer(it, game.view.round, game.rightNow()) } else game.next()
                continue
            }
            game.next()
            val first = assertNotNull(game.view.hot)
            assertEquals(HotStage.RUN, first.stage)
            assertFalse(game.hot(ids.first { it != first.holder }, first.turn, first.task.right), "only the holder may do something")
            // Wrong: a new task after a moment.
            assertTrue(game.hot(first.holder, first.turn, (first.task.right + 1) % 3))
            val again = game.view.hot!!
            assertEquals(first.holder, again.holder)
            assertFalse(game.hot(first.holder, again.turn, again.task.right), "a wrong answer costs a moment")
            time += QuizGame.LOCKED_MS
            assertTrue(game.hot(first.holder, again.turn, again.task.right))
            val thrown = game.view.hot!!
            assertTrue(thrown.holder != first.holder, "it flies off at once, to somebody else")
            assertTrue(thrown.targets(game.view.players).none { it.id == first.holder }, "it does not go straight back")
            val before = game.view.players.associate { it.id to it.score }
            game.next()
            assertEquals(HotStage.BOOM, game.view.hot!!.stage)
            game.view.players.forEach { p ->
                val old = before.getValue(p.id)
                assertEquals(if (p.id == thrown.holder) old - minOf(old, QuizGame.BOMB * thrown.mood.cost) else old + QuizGame.SURVIVED, p.score)
            }
            booms++
            // The other bombs of the round follow at once, then the questions go on.
            repeat(QuizGame.HOT_LAPS - 1) { lap ->
                game.next()
                assertEquals(HotStage.RUN, game.view.hot!!.stage)
                assertEquals(lap + 2, game.view.hot!!.lap)
                game.next()
                assertEquals(HotStage.BOOM, game.view.hot!!.stage)
            }
            game.next()
            assertEquals(QuizPhase.READY, game.view.phase)
        }
        assertEquals(1, booms, "one round of its own")
    }

    @Test
    fun aNewGameWaitsForEverybodysOkay() {
        val game = QuizGame(now = { time }, random = kotlin.random.Random(5), explains = true)
        val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
        game.change(QuizSettings(rounds = 10, bomb = true, surprises = true, forms = true))
        game.start()
        val seen = mutableListOf<String>()
        var announced = 0
        while (game.view.phase != QuizPhase.END) {
            val explain = game.view.explain
            if (explain == null) { game.next(); continue }
            if (explain.brief) {
                // A known game is only announced, and nobody has to say anything.
                assertFalse(game.okay(ids[0]))
                game.tick()
                assertEquals(explain, game.view.explain)
                time += QuizGame.ANNOUNCE_MS
                game.tick()
                assertNull(game.view.explain)
                announced++
                continue
            }
            assertEquals(QuizPhase.EXPLAIN, game.view.phase)
            assertTrue(explain.title.isNotBlank() && explain.lines.isNotEmpty() && explain.lines.none { it.isBlank() }, explain.title)
            if (!explain.pause) seen += explain.title
            assertTrue(game.okay(ids[0]))
            assertTrue(game.okay(ids[1]))
            game.tick()
            assertEquals(QuizPhase.EXPLAIN, game.view.phase, "one is still reading")
            assertEquals(listOf("Cem"), game.view.unclear.map { it.name })
            assertTrue(game.okay(ids[2]))
            // After a break another new game may follow at once.
            if (explain.pause) continue
            assertTrue(game.view.phase != QuizPhase.EXPLAIN && game.view.explain == null)
            assertFalse(game.okay(ids[2]))
        }
        assertEquals(seen.toSet().size, seen.size, "nothing is explained twice")
        assertTrue(announced >= 2, "$announced")
        assertTrue(seen.any { "Bombenrunde" in it } && seen.any { "Finale" in it }, seen.toString())
    }

    @Test
    fun whoeverBuzzesFirstAnswersAloneAndAWrongAnswerLocksOut() {
        val game = game()
        val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
        game.change(QuizSettings(rounds = 8, buzzer = true))
        game.start()
        var guard = 0
        while (game.view.phase != QuizPhase.BUZZ) {
            assertTrue(guard++ < 99)
            if (game.view.phase == QuizPhase.QUESTION) ids.forEach { game.answer(it, game.view.round, game.rightNow()) } else game.next()
        }
        repeat(QuizGame.BUZZ_QUESTIONS) { question ->
            // Whoever was wrong sits out the next one, so it is somebody else every time.
            val wrong = ids[question % 3]
            val next = ids[(question + 1) % 3]
            if (question > 0) assertFalse(game.buzz(ids[(question - 1) % 3], question + 1))
            val before = game.view.players.associate { it.id to it.score }
            assertEquals(question + 1, game.view.buzz!!.step)
            // First everybody reads, then whoever had the word more often waits a moment.
            assertEquals(BuzzStage.READ, game.view.buzz!!.stage)
            game.next()
            assertEquals(BuzzStage.OPEN, game.view.buzz!!.stage)
            game.view.buzz!!.waits[wrong]?.let { assertFalse(game.buzz(wrong, question + 1)) }
            time += 5_000
            assertFalse(game.buzzed(wrong, 0, 0))
            assertTrue(game.buzz(wrong, question + 1))
            assertFalse(game.buzz(next, question + 1))
            val first = game.view.buzz!!
            assertFalse(game.buzzed(next, first.turn, first.right))
            assertTrue(game.buzzed(wrong, first.turn, (first.right + 1) % 4))
            assertEquals(BuzzStage.OPEN, game.view.buzz!!.stage)
            assertFalse(game.buzz(wrong, question + 1))
            assertTrue(game.buzz(next, question + 1))
            assertTrue(game.buzzed(next, game.view.buzz!!.turn, first.right))
            assertEquals(BuzzStage.SHOW, game.view.buzz!!.stage)
            val after = game.view.players.associate { it.id to it.score }
            assertEquals(before.getValue(wrong) - minOf(QuizGame.BUZZ_LOST, before.getValue(wrong)), after.getValue(wrong))
            assertEquals(before.getValue(next) + QuizGame.BUZZ_WON, after.getValue(next))
            game.next()
        }
        assertEquals(QuizPhase.READY, game.view.phase)
        assertNull(game.view.buzz)
    }

    @Test
    fun everyJokerDoesWhatItSays() {
        val game = game()
        val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
        game.change(QuizSettings(rounds = 10, jokers = true))
        val tried = mutableSetOf<QuizJoker>()
        var games = 0
        while (tried.size < QuizJoker.helpers.size) {
            assertTrue(games++ < 40)
            game.start()
            game.view.players.forEach { assertEquals(3, it.jokers.toSet().size); assertEquals(1, it.jokers.count { j -> j.prank }) }
            while (game.view.phase != QuizPhase.END) {
                if (game.view.phase != QuizPhase.QUESTION) { game.next(); continue }
                val v = game.view
                val round = v.round
                val me = v.players.first { it.id == ids[0] }
                val right = game.rightNow()
                val joker = me.jokers.firstOrNull { !it.prank && it !in tried && v.takesJokers && me.id !in v.played }
                if (joker == null || me.choice != null) { ids.forEach { game.answer(it, round, right) }; if (game.view.phase == QuizPhase.QUESTION) game.next(); continue }
                if (joker.needsTarget) assertFalse(game.joker(ids[0], round, joker, "Anna"))
                assertTrue(game.joker(ids[0], round, joker, "Ben"))
                assertFalse(game.joker(ids[0], round, joker, "Ben"))
                assertTrue(joker !in game.view.players.first { it.id == ids[0] }.jokers)
                tried += joker
                val wrong = (right + 1) % 4
                when (joker) {
                    QuizJoker.HALF -> { val gone = game.view.played.getValue(ids[0]).hidden; assertEquals(2, gone.size); assertFalse(right in gone); assertFalse(game.answer(ids[0], round, gone.first())) }
                    QuizJoker.KICK -> { assertFalse(game.answer(ids[1], round, right)); assertTrue(game.answer(ids[0], round, wrong)) }
                    QuizJoker.CHANCE -> { assertTrue(game.answer(ids[0], round, wrong)); assertNull(game.view.players.first { it.id == ids[0] }.choice); assertTrue(game.answer(ids[0], round, right)) }
                    QuizJoker.DOUBLE -> { assertTrue(game.answer(ids[0], round, right)); assertTrue(game.view.players.first { it.id == ids[0] }.lastPoints >= 2_000) }
                    QuizJoker.THIEF -> {
                        assertTrue(game.answer(ids[1], round, right))
                        val won = game.view.players.first { it.id == ids[1] }.lastPoints
                        assertTrue(game.answer(ids[0], round, wrong)); assertTrue(game.answer(ids[2], round, wrong))
                        assertEquals(won / 2, game.view.players.first { it.id == ids[0] }.lastPoints)
                    }
                    else -> Unit
                }
                if (joker == QuizJoker.KICK) {
                    game.answer(ids[2], round, right)
                    while (game.view.phase != QuizPhase.END && !(game.view.phase == QuizPhase.QUESTION && game.view.takesJokers)) game.next()
                    if (game.view.phase == QuizPhase.QUESTION) assertEquals(QuizGame.SAT_OUT, game.view.players.first { it.id == ids[0] }.choice)
                }
            }
        }
    }

    @Test
    fun everyTaskHasOneRightAnswer() {
        val random = Random(5)
        repeat(500) {
            val task = HotTasks.next(random)
            assertEquals(3, task.choices.toSet().size, task.toString())
            assertTrue(task.right in 0..2)
        }
    }

    @Test
    fun theCastleTurnsEverythingUpsideDown() {
        val met = HashSet<CastleFind>()
        for (seed in 1..60) {
            val game = QuizGame({ time }, Random(seed), questions)
            val ids = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
            game.change(QuizSettings(rounds = 3))
            game.nextFinale = FinaleKind.CASTLE
            game.start()
            while (game.view.phase != QuizPhase.FINALE) {
                if (game.view.phase == QuizPhase.QUESTION) {
                    game.answer(ids[0], game.view.round, game.rightNow())
                    ids.drop(1).forEach { game.answer(it, game.view.round, (game.rightNow() + 1) % 4) }
                } else game.next()
            }
            val before = game.view.players.associate { it.id to it.score }
            game.next()
            assertEquals(CastleFind.TREASURE, game.view.castle!!.found.single(), "the first room is safe")
            while (game.view.phase == QuizPhase.FINALE) {
                val castle = game.view.castle!!
                if (castle.stage == CastleStage.CHOOSE) {
                    // Anna leaves at once, the others go on until the end.
                    castle.inside.toList().forEach { assertTrue(game.castle(it, castle.room, deeper = it != ids[0])) }
                    assertFalse(game.castle(ids[1], castle.room, true), "too late")
                } else game.next()
                assertTrue(game.view.players.all { it.score >= 0 })
                game.view.castle?.let { met += it.found }
            }
            assertEquals(QuizPhase.END, game.view.phase)
            assertTrue(game.view.complete)
            assertEquals(before, game.view.players.associate { it.id to it.before })
        }
        assertEquals(CastleFind.entries.toSet(), met)
    }

    @Test
    fun matchingAndSortingAlwaysHaveOneSolution() {
        QuizTasks.lists.forEach { assertEquals(it.size, it.toSet().size, it.toString()) }
        QuizForm.entries.forEach { form ->
            val used = HashSet<String>()
            val random = Random(4)
            repeat(400) {
                val task = assertNotNull(QuizTasks.next(form, emptySet(), used, random))
                assertEquals(task.items.size, task.items.toSet().size, task.toString())
                assertTrue(task.valid(task.solution), task.toString())
                assertEquals(1.0, task.share(task.solution), task.toString())
                assertEquals(task.need, task.solved.size)
                assertTrue(task.items.all { it.length <= 40 }, task.toString())
                val wrong = if (form == QuizForm.SORT) task.solution.reversed() else task.items.indices.filter { it !in task.solution }.take(task.need).takeIf { it.size == task.need } ?: (task.solution.drop(1) + task.solution.first())
                assertEquals(0.0, task.share(wrong), task.toString())
            }
        }
        assertNull(QuizTasks.next(QuizForm.SORT, setOf("Kultserien"), HashSet(), Random(1)))
    }

    @Test
    fun matchingHasNoClockUntilSomebodyHasFinished() {
        val game = game()
        val (a, b) = listOf("Anna", "Ben").map { assertNotNull(game.join(it)) }
        val server = QuizServer(game, now = { time })
        try {
            game.change(QuizSettings(rounds = 8, forms = true, finale = false))
            game.start()
            var met = 0
            while (game.view.phase != QuizPhase.END) {
                val task = game.view.task
                if (game.view.phase == QuizPhase.QUESTION && task != null) {
                    met++
                    val round = game.view.round
                    assertTrue(game.view.relaxed)
                    val asked = Json.parseToJsonElement(server.state(a)).jsonObject
                    assertFalse("solved" in asked || "right" in asked, "the solution was sent too early")
                    time += 60_000
                    game.tick()
                    assertEquals(QuizPhase.QUESTION, game.view.phase, "nobody is hurried")
                    assertFalse(game.solve(a, round, task.solution.drop(1)), "not finished")
                    assertTrue(game.solve(a, round, task.solution))
                    assertFalse(game.solve(a, round, task.solution), "a second answer was taken")
                    assertEquals(QuizGame.LATE_MS, game.view.left(time))
                    time += QuizGame.LATE_MS
                    game.tick()
                    assertEquals(QuizPhase.REVEAL, game.view.phase)
                    assertEquals(listOf(1250, 0), game.view.players.map { it.lastPoints })
                    assertTrue("solved" in Json.parseToJsonElement(server.state(b)).jsonObject)
                } else assertNull(task.takeIf { game.view.double })
                game.next()
            }
            assertTrue(met in 2..4, "$met")
        } finally {
            server.stop()
        }
    }

    @Test
    fun upToFourTeamsAsBigAsEachOther() {
        val game = game()
        val ids = (1..8).map { game.join("P$it")!! }
        game.change(QuizSettings(teams = true, teamCount = 4))
        assertEquals(listOf(2, 2, 2, 2), (0..3).map { t -> game.view.players.count { it.team == t } })
        game.mixTeams()
        assertEquals(listOf(2, 2, 2, 2), (0..3).map { t -> game.view.players.count { it.team == t } })
        repeat(4) { game.changeTeam(ids[0]) }
        assertEquals(listOf(2, 2, 2, 2), (0..3).map { t -> game.view.players.count { it.team == t } })
        game.change(game.view.settings.copy(teamCount = 2))
        assertTrue(game.view.players.all { it.team < 2 })
    }

    @Test
    fun theFastestRightAnswerStealsFromSomebody() {
        var thefts = 0
        for (seed in 1..60) {
            val game = QuizGame({ time }, Random(seed), questions)
            val ids = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
            game.change(QuizSettings(rounds = 8, surprises = true, finale = false))
            game.start()
            while (game.view.phase != QuizPhase.END) {
                val view = game.view
                if (view.phase == QuizPhase.QUESTION && view.estimate == null && view.special != QuizSpecial.POLL) {
                    time += 100
                    ids.reversed().forEach { game.answer(it, view.round, game.rightNow()); time += 100 }
                } else if (view.phase == QuizPhase.STEAL && view.theft!!.victim == null) {
                    thefts++
                    assertEquals(ids[2], view.theft.thief, "the fastest one")
                    assertFalse(game.steal(ids[0], view.round, 0), "only the thief steals")
                    val victim = view.victims[0]
                    assertTrue(game.steal(ids[2], view.round, 0))
                    assertEquals(victim.score - minOf(victim.score, QuizGame.STOLEN), game.view.players.first { it.id == victim.id }.score)
                    assertEquals(view.players.sumOf { it.score }, game.view.players.sumOf { it.score }, "points only change hands")
                    assertFalse(game.steal(ids[2], view.round, 0), "once is enough")
                } else game.next()
            }
        }
        assertTrue(thefts > 5)
    }

    /** Plays with surprises until [kind] comes up, right where the question is open. */
    private fun until(kind: QuizSpecial): Pair<QuizGame, List<String>> {
        for (seed in 1..200) {
            val game = QuizGame({ time }, Random(seed), questions)
            val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
            game.change(QuizSettings(rounds = 8, surprises = true, finale = false))
            game.start()
            while (game.view.phase != QuizPhase.END) {
                if (game.view.phase == QuizPhase.QUESTION && game.view.special == kind) return game to ids
                if (game.view.phase == QuizPhase.QUESTION && game.view.estimate == null && game.view.special != QuizSpecial.POLL) ids.forEach { game.answer(it, game.view.round, game.rightNow()) }
                else game.next()
            }
        }
        error("$kind never came")
    }

    @Test
    fun theOtherRoundsHaveTheirOwnRules() {
        val (risk, r) = until(QuizSpecial.RISK)
        val had = risk.view.players.map { it.score }
        assertTrue(risk.answer(r[0], risk.view.round, risk.rightNow()))
        assertTrue(risk.answer(r[1], risk.view.round, (risk.rightNow() + 1) % 4))
        assertTrue(risk.answer(r[2], risk.view.round, QuizGame.PASS))
        assertEquals(QuizPhase.REVEAL, risk.view.phase, "nobody waits for whoever does not want to")
        assertEquals(listOf(1_000, -minOf(500, had[1]), 0), risk.view.players.map { it.lastPoints })
        val (first, f) = until(QuizSpecial.FIRST)
        assertFalse(first.answer(f[0], first.view.round, QuizGame.PASS), "only where it costs something")
        first.answer(f[1], first.view.round, first.rightNow())
        time += 500
        first.answer(f[0], first.view.round, first.rightNow())
        first.answer(f[2], first.view.round, (first.rightNow() + 1) % 4)
        assertEquals(listOf(0, QuizGame.FIRST_POINTS, 0), first.view.players.map { it.lastPoints })
        val (poll, p) = until(QuizSpecial.POLL)
        assertEquals(3, poll.view.choices.size)
        assertTrue(poll.view.question in QuizPolls.all)
        poll.answer(p[0], poll.view.round, 2)
        poll.answer(p[1], poll.view.round, 0)
        poll.answer(p[2], poll.view.round, 2)
        assertEquals(2, poll.view.rightChoice)
        assertEquals(listOf(QuizGame.VOTED, 0, QuizGame.VOTED), poll.view.players.map { it.lastPoints })
        assertEquals(QuizPolls.all.size, QuizPolls.all.toSet().size)
        val text = "Welcher See ist das?"
        assertEquals(text, foggy(text, 1f))
        assertEquals(text.length, foggy(text, 0.4f).length)
        assertTrue(foggy(text, 0f).all { it == '•' || it == ' ' })
    }

    @Test
    fun theRaceCountsEveryTapOnce() {
        val claims = QuizClaims.next(60, emptySet(), Random(3))
        assertEquals(60, claims.map { it.text.substringBefore(" → ") + it.topic }.toSet().size)
        assertTrue(claims.count { it.holds } in 15..45)
        for (seed in 1..200) {
            val game = QuizGame({ time }, Random(seed), questions)
            val (a, b) = listOf("Anna", "Ben").map { game.join(it)!! }
            game.change(QuizSettings(rounds = 8, surprises = true, finale = false))
            game.start()
            while (game.view.phase != QuizPhase.END && game.view.phase != QuizPhase.SPRINT) game.next()
            if (game.view.phase == QuizPhase.END) continue
            assertFalse(game.sprint(a, 0, true), "not before the start")
            game.next()
            val race = game.view.sprint!!
            val before = game.view.players.map { it.score }
            repeat(5) { assertTrue(game.sprint(a, it, race.claims[it].holds)) }
            assertFalse(game.sprint(a, 4, race.claims[4].holds), "the same tap twice")
            assertTrue(game.sprint(b, 0, !race.claims[0].holds))
            time += QuizGame.SPRINT_MS
            game.tick()
            assertEquals(listOf(before[0] + 500 + QuizGame.SPRINT_BEST, before[1]), game.view.players.map { it.score })
            game.next()
            assertEquals(QuizPhase.READY, game.view.phase)
            return
        }
        error("the race never came")
    }

    /** Until [kind] stands on the stage. */
    private fun sideShow(kind: FinaleKind): Pair<QuizGame, List<String>> {
        for (seed in 1..300) {
            val game = QuizGame({ time }, Random(seed), questions)
            val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
            game.change(QuizSettings(rounds = 8, surprises = true, finale = false))
            game.start()
            while (game.view.phase != QuizPhase.END) {
                if (game.view.phase == QuizPhase.SIDE && game.view.showdown!!.kind == kind) return game to ids
                game.next()
            }
        }
        error("$kind never came")
    }

    @Test
    fun higherOrLowerThrowsOutWhoeverIsWrong() {
        QuizScales.all.forEach { scale -> assertEquals(scale.items.size, scale.items.map { it.second }.toSet().size, scale.text) }
        val (game, ids) = sideShow(FinaleKind.HIGHER)
        game.next()
        val first = game.view.showdown!!
        assertEquals(ShowStage.PLAY, first.stage)
        val before = game.view.players.map { it.score }
        assertTrue(game.show(ids[0], first.step, first.right))
        assertTrue(game.show(ids[1], first.step, first.right))
        assertTrue(game.show(ids[2], first.step, 1 - first.right))
        assertEquals(ShowStage.SHOW, game.view.showdown!!.stage)
        assertEquals(before[0] + ShowdownRules.HIGHER_STEP, game.view.players[0].score)
        assertEquals(before[2], game.view.players[2].score)
        game.next()
        val second = game.view.showdown!!
        assertFalse(game.show(ids[2], second.step, second.right), "out is out")
        assertTrue(game.show(ids[0], second.step, second.right))
        assertTrue(game.show(ids[1], second.step, 1 - second.right))
        // Only one is left: that is the end, with something on top.
        assertEquals(before[0] + 3 * ShowdownRules.HIGHER_STEP + ShowdownRules.LAST_ONE, game.view.players[0].score)
        game.next()
        assertEquals(QuizPhase.READY, game.view.phase)
    }

    @Test
    fun whoeverKnowsItFirstOpensABox() {
        val (game, ids) = sideShow(FinaleKind.BOXES)
        val server = QuizServer(game, now = { time })
        repeat(ShowdownRules.BOX_STEPS) { step ->
            game.next()
            val ask = game.view.showdown!!
            assertEquals(ShowStage.BET, ask.stage)
            assertTrue(game.show(ids[0], ask.step, (ask.right + 1) % 4))
            assertTrue(game.show(ids[1], ask.step, ask.right))
            val open = game.view.showdown!!
            assertEquals(ShowStage.PLAY, open.stage, "the others need not go on thinking")
            assertEquals(ids[1], open.holder)
            assertEquals(6, open.options.size)
            assertFalse("Pech" in server.state(ids[1]), "what is inside was sent too early")
            assertFalse(game.show(ids[0], open.step, 2), "only the first one may choose")
            assertTrue(game.show(ids[1], open.step, step))
            assertEquals(6, game.view.showdown!!.inside.size)
            assertTrue(game.view.players.all { it.score >= 0 })
        }
        game.next()
        assertEquals(QuizPhase.READY, game.view.phase)
    }

    @Test
    fun aListFromTheInternetIsOnlyTakenWhenItIsSound() {
        val good = "Geografie\t2\tHauptstadt\tWas ist die Hauptstadt von %?\t\tTschad=N'Djamena; Togo=Lomé; Benin=Porto-Novo; Mali=Bamako"
        val read = QuizOnline.read("# Kopf\n$good\nUnsinn\t2\tx\t%?\t\ta=b\nGeografie\t9\tx\t%?\t\ta=b;c=d;e=f;g=h\nGeografie\t1\tx\tohne Platz\t\ta=b;c=d;e=f;g=h\nGeografie\t1\tx\t%?\t\ta=b;c=b")
        assertEquals(1, read.size)
        val questions = QuizFacts.questions(read)
        assertEquals(listOf("N'Djamena", "Lomé", "Porto-Novo", "Bamako"), questions.map { it.right })
        assertTrue(questions.all { it.wrong.toSet().size == 3 && it.right !in it.wrong })
        val years = QuizFacts.questions(QuizOnline.read("Geschichte\t2\tJahr\tWann war %?\t\t" + (1..60).joinToString(";") { "Ereignis $it=${1500 + it * 8}" }))
        assertTrue(years.all { q -> q.wrong.size == 3 && q.wrong.all { kotlin.math.abs(it.toInt() - q.right.toInt()) <= 25 } || q.right.toInt() !in 1530..1950 })
    }

    @Test
    fun anEveningHasManyKindsOfRounds() {
        val many = (1..30).map { seed ->
            val game = QuizGame({ time }, Random(seed), QuizQuestions.all)
            listOf("Anna", "Ben", "Cem").forEach { game.join(it) }
            game.change(QuizSettings(rounds = 10, surprises = true, forms = true, finale = false))
            game.start()
            val kinds = ArrayList<String>()
            while (game.view.phase != QuizPhase.END) {
                val v = game.view
                if (v.phase == QuizPhase.SIDE && kinds.lastOrNull() != v.showdown!!.kind.name) kinds += v.showdown.kind.name
                if (v.phase == QuizPhase.READY) kinds += v.task?.form?.name ?: v.special?.name ?: if (v.estimate != null) "ESTIMATE" else "plain"
                if ((v.phase == QuizPhase.BOMB || v.phase == QuizPhase.SPRINT) && kinds.lastOrNull() != v.phase.name) kinds += v.phase.name
                game.next()
            }
            val special = kinds.filter { it != "plain" && it != "STEAL" && it != "POT" }
            // A game stays for two rounds, but does not come back again and again.
            assertTrue(special.groupingBy { it }.eachCount().values.all { it <= 3 }, kinds.toString())
            assertEquals("plain", kinds.first())
            kinds.filter { it != "plain" }.toSet().size
        }
        assertTrue(many.average() > 2.5, many.toString())
    }

    @Test
    fun theTournamentTakesEverybodyAlong() {
        for (people in 2..7) for (seed in 1..12) {
            val game = QuizGame({ time }, Random(seed), QuizQuestions.all)
            val server = QuizServer(game, now = { time })
            val names = listOf("Anna", "Ben", "Cem", "Dora", "Emil", "Fee", "Gus").take(people)
            val ids = names.map { assertNotNull(game.join(it)) }
            game.change(QuizSettings(rounds = 1))
            val rules = ShowdownRules(Random(seed)) { QuizQuestions.all.random(Random(seed + people)) }
            var view = rules.start(game.view, FinaleKind.CUP, time)
            val random = Random(seed * 7)
            var bets = 0
            var steps = 0
            while (view.showdown != null) {
                assertTrue(steps++ < 60, "it goes on for ever")
                val show = view.showdown!!
                val cup = show.cup!!
                if (show.stage == ShowStage.BET) {
                    bets++
                    assertEquals(2, cup.finalists.size)
                    assertEquals(null, rules.pick(view, cup.finalists[0], show.step, 0, time), "nobody bets on a final of their own")
                }
                if (show.stage == ShowStage.BET || show.stage == ShowStage.PLAY) {
                    ids.forEach { id -> time += 50; rules.pick(view, id, show.step, if (show.stage == ShowStage.BET) 0 else if (random.nextBoolean()) show.right else (show.right + 1) % show.answers.size.coerceAtLeast(1), time)?.let { view = it } }
                    assertTrue(rules.complete(view), "everybody has tapped")
                }
                if (show.stage == ShowStage.SHOW && cup.winner != null) {
                    assertTrue(cup.winner in cup.finalists)
                    assertTrue(view.showdown!!.marks.getValue(cup.winner!!) >= ShowdownRules.CUP_WON)
                }
                view = rules.step(view, time)
                assertTrue(view.players.all { it.score >= 0 })
            }
            assertEquals(if (people > 3) 1 else 0, bets)
            server.stop()
        }
    }

    @Test
    fun thePinOnTheMapKnowsHowFarItIs() {
        QuizMap.entries.forEach { map ->
            assertTrue(map.spots.size > 25, map.name)
            map.spots.forEach { spot ->
                val (x, y) = map.place(spot)
                assertTrue(x in 0.0..1.0 && y in 0.0..1.0, "${spot.name} is not on ${map.name}")
                assertTrue(map.kilometres(QuizMap.pin(x, y), spot) <= 6, "${spot.name}: the way there and back is not the same")
            }
            assertTrue(map.land.size > 20)
        }
        val wien = QuizMap.EUROPE.spots.first { it.name == "Wien" }
        val rom = QuizMap.EUROPE.spots.first { it.name == "Rom" }
        assertTrue(QuizMap.EUROPE.place(rom).let { (x, y) -> QuizMap.EUROPE.kilometres(QuizMap.pin(x, y), wien) } in 740..790)
        val game = game()
        val ids = listOf("Anna", "Ben").map { assertNotNull(game.join(it)) }
        val rules = ShowdownRules(Random(4)) { null }
        var view = rules.step(rules.start(game.view, FinaleKind.MAP, time), time)
        var rounds = 0
        while (view.showdown != null) {
            val show = view.showdown!!
            val (x, y) = show.map!!.place(show.spot!!)
            view = assertNotNull(rules.pick(view, ids[0], show.step, QuizMap.pin(x, y), time))
            view = assertNotNull(rules.pick(view, ids[1], show.step, QuizMap.pin(0.01, 0.01), time))
            view = rules.step(view, time)
            assertEquals(1_000 + ShowdownRules.NEAREST, view.showdown!!.marks.getValue(ids[0]) / 100 * 100 + if (view.showdown!!.marks.getValue(ids[0]) % 100 > 0) 100 else 0)
            assertTrue(view.showdown!!.marks.getValue(ids[1]) < view.showdown!!.marks.getValue(ids[0]))
            view = rules.step(view, time)
            rounds++
        }
        assertEquals(ShowdownRules.MAP_STEPS, rounds)
    }

    @Test
    fun heRemembersWhatEverybodyDidAllEvening() {
        val game = game()
        val ids = listOf("Anna", "Ben", "Cem").map { assertNotNull(game.join(it)) }
        game.change(QuizSettings(rounds = 10, finale = false, tone = QuizTone.SAVAGE))
        game.start()
        while (game.view.phase != QuizPhase.END) {
            if (game.view.phase == QuizPhase.QUESTION) {
                val right = game.view.choices.indexOf(game.learn!!.second)
                time += 900
                game.answer(ids[0], game.view.round, right)
                time += 3_000
                game.answer(ids[1], game.view.round, (right + 1) % 4)
            }
            game.next()
        }
        val stats = game.view.stats
        val all = stats.getValue(ids[0]).asked
        assertTrue(all >= 6)
        assertEquals(all, stats.getValue(ids[0]).right)
        assertEquals(all, stats.getValue(ids[0]).run)
        assertEquals(900L, stats.getValue(ids[0]).fastest)
        assertEquals(all, stats.getValue(ids[1]).cold)
        assertEquals(all, stats.getValue(ids[2]).silent)
        assertTrue(QuizRecord.awards(game.view).any { "Anna" in it })
        QuizTone.entries.forEach { tone ->
            val line = assertNotNull(QuizRecord.remark(game.view.copy(rightChoice = 0, players = game.view.players.map { it.copy(choice = 1, took = 900) }), tone, Random(1), ids[1]))
            assertTrue("Ben" in line && '{' !in line, line)
        }
        assertTrue("$all von $all" in QuizRecord.line(game.view, ids[0]))
    }

    @Test
    fun onlyWhatBelongsToTheQuestionIsWorthKnowing() {
        val words = QuizInfo.stems("Welches ist die Hauptstadt von Australien?", "Canberra")
        val text = "Canberra [ˈkænb(ə)ɹə] ist die Hauptstadt und achtgrößte Stadt Australiens (Stand 2023). Sie liegt zwischen Sydney und Melbourne."
        assertEquals("Canberra ist die Hauptstadt und achtgrößte Stadt Australiens. Sie liegt zwischen Sydney und Melbourne.", QuizInfo.checked("Canberra", text, "Canberra", words))
        assertEquals(null, QuizInfo.checked("Canberra (Schiff)", "Canberra war ein Kreuzer der Marine und sank im Jahr 1942 vor einer Insel im Pazifik nach einem langen Gefecht.", "Canberra", QuizInfo.stems("Welche Stadt ist Sitz der Regierung?", "Canberra")))
        assertEquals(null, QuizInfo.checked("Sydney", text, "Canberra", words))
        assertEquals("Merkur \"hier\" ä", QuizInfo.field("""{"title":"Merkur \"hier\" \u00e4"}""", "title"))
    }

    @Test
    fun everyFinaleComesToAnEnd() {
        for (kind in FinaleKind.finales - FinaleKind.CASTLE) for (seed in 1..25) {
            val random = Random(seed)
            val game = QuizGame({ time }, Random(seed), QuizQuestions.all)
            val server = QuizServer(game, now = { time })
            val ids = listOf("Anna", "Ben", "Cem").take(2 + seed % 2).map { assertNotNull(game.join(it)) }
            game.change(QuizSettings(rounds = if (seed % 3 == 0) 0 else 1, bot = seed % 5 == 0))
            game.nextFinale = kind
            game.start()
            while (game.view.phase != QuizPhase.FINALE) game.next()
            assertEquals(kind, game.view.showdown!!.kind)
            var steps = 0
            while (game.view.phase == QuizPhase.FINALE) {
                assertTrue(steps++ < 5_000, "$kind goes on for ever")
                val show = game.view.showdown!!
                val state = server.state(ids[0])
                if (show.kind == FinaleKind.BET && show.stage == ShowStage.BET) assertFalse(show.question in state, "the question was sent before the bets")
                if (show.stage == ShowStage.BET || show.stage == ShowStage.PLAY) ids.forEach { id ->
                    if (id in (game.view.showdown?.picks ?: emptyMap()) || random.nextInt(12) != 0) return@forEach
                    game.show(id, show.step, random.nextInt(3))
                }
                if (seed == 7 && steps == 60) {
                    game.pause()
                    time += 30_000
                    game.resume()
                    game.resume()
                }
                time += 100
                game.tick()
                assertTrue(game.view.players.all { it.score >= 0 })
            }
            assertEquals(QuizPhase.END, game.view.phase)
            assertTrue(game.view.complete)
            server.stop()
        }
    }

    @Test
    fun whoeverLeadsHasAHeadStartButNoSafePlace() {
        fun into(kind: FinaleKind): Pair<QuizGame, List<String>> {
            val game = game()
            val ids = listOf("Anna", "Ben", "Cem").map { game.join(it)!! }
            game.change(QuizSettings(rounds = 1))
            game.nextFinale = kind
            game.start()
            game.next()
            game.answer(ids[1], 0, game.rightNow())
            while (game.view.phase != QuizPhase.FINALE) game.next()
            return game to ids
        }
        val (hide, h) = into(FinaleKind.HIDE)
        assertEquals(mapOf(h[0] to 3, h[1] to 4, h[2] to 3), hide.view.showdown!!.lives, "everybody plays along, the leader has one more")
        assertTrue(hide.view.showdown!!.rules.last().contains("Ben"))
        val (crown, k) = into(FinaleKind.CROWN)
        crown.next()
        val ask = crown.view.showdown!!
        assertEquals(k[1], ask.holder, "the leader wears it first")
        val had = crown.view.players.map { it.score }
        assertTrue(crown.show(k[0], 1, ask.right))
        assertTrue(crown.show(k[1], 1, ask.right))
        assertTrue(crown.show(k[2], 1, (ask.right + 1) % 4))
        val after = crown.view
        assertEquals(k[0], after.showdown!!.holder, "whoever is first takes it")
        assertEquals(2 * (after.players[0].score - had[0]), after.players[1].score - had[1], "with the crown it counts twice")
        val (castle, c) = into(FinaleKind.CASTLE)
        assertEquals(c[1], castle.view.castle!!.shield)
    }

    @Test
    fun theSameFinaleDoesNotComeTwiceInARow() {
        val game = game()
        listOf("Anna", "Ben").forEach { game.join(it) }
        game.change(QuizSettings(rounds = 0))
        val met = (1..30).map {
            game.start()
            assertEquals(QuizPhase.FINALE, game.view.phase)
            assertTrue(game.view.players.all { it.score == QuizGame.ONLY_FINALE })
            game.view.finale!!.also { game.finish() }
        }
        assertTrue(met.zipWithNext().all { (a, b) -> a != b })
        assertEquals(FinaleKind.drawn.toSet(), met.toSet())
        assertEquals(FinaleKind.drawn.size, met.take(FinaleKind.drawn.size).toSet().size)
    }

    @Test
    fun aloneThereIsNoFinale() {
        val game = game()
        assertNotNull(game.join("Anna"))
        game.change(QuizSettings(rounds = 1, bomb = true))
        game.start()
        repeat(3) { game.next() }
        assertEquals(QuizPhase.END, game.view.phase)
    }

    @Test
    fun theBoardKeepsTheBestTenOfFairRounds() {
        val memory = object : QuizMemory {
            val kept = HashMap<String, String>()
            override fun get(key: String) = kept[key]
            override fun put(key: String, value: String) { kept[key] = value }
        }
        val board = QuizBoard(memory)
        fun played(points: Int, settings: QuizSettings = QuizSettings(minutes = 10), complete: Boolean = true) = QuizView(
            phase = QuizPhase.END, settings = settings, round = 19, complete = complete,
            players = listOf(QuizPlayer("x", "Anna|B", 0, score = points, right = 15, avatar = "🧛")),
        )
        repeat(12) { board.add(played((it + 1) * 100), "26.12.2026") }
        assertEquals(10, board.top(10).size)
        assertEquals(1200, board.top(10).first().points)
        assertEquals("Anna|B", board.top(10).first().name)
        assertEquals(75, board.top(10).first().rate)
        assertTrue(board.add(played(50)).isEmpty())
        assertTrue(board.add(played(9_000, complete = false)).isEmpty())
        assertTrue(board.add(played(9_000, QuizSettings(minutes = 10, level = 1))).isEmpty())
        assertTrue(board.top(20).isEmpty())
    }

    @Test
    fun aloneYouPlayAgainstAlucard() {
        val game = game()
        game.change(game.view.settings.copy(bot = null, estimates = true, finale = false))
        val me = assertNotNull(game.join("Archi"))
        assertEquals(listOf(false, true), game.view.players.map { it.bot })
        assertEquals(me, game.view.leader)
        // Company: he goes, unless he is asked to stay.
        val other = assertNotNull(game.join("Maria"))
        assertTrue(game.view.players.none { it.bot })
        game.remove(other)
        assertTrue(game.view.players.any { it.bot })
        game.start()
        var answered = 0
        while (game.view.phase != QuizPhase.END) {
            time += 50
            game.tick()
            val v = game.view
            if (v.phase == QuizPhase.QUESTION && v.players.first { it.id == me }.choice == null) {
                if (v.estimate != null) game.guess(me, v.round, v.estimate.number) else game.answer(me, v.round, game.rightNow())
                // He answers soon after, nobody has to wait for the clock.
                repeat(14) { time += 50; game.tick() }
                if (game.view.phase == QuizPhase.REVEAL) answered++
            }
        }
        assertEquals(8, answered)
        assertTrue(game.view.complete)
        assertEquals(me, game.view.ranking.first().id)
        game.remove("alucard")
        game.lobby()
        game.remove("alucard")
        assertTrue(game.view.players.none { it.bot })
    }

    @Test
    fun aSlowNetworkCostsNoPoints() {
        val game = QuizGame({ time }, Random(1), questions, grace = 400)
        val near = assertNotNull(game.join("Nah"))
        val far = assertNotNull(game.join("Fern"))
        val late = assertNotNull(game.join("Spät"))
        game.start()
        time += QuizGame.READY_MS
        game.tick()
        time += 5_000
        assertTrue(game.answer(near, 0, game.rightNow(), took = 5_000))
        // Tapped at the same moment, but 700 ms on the way.
        time += 700
        assertTrue(game.answer(far, 0, game.rightNow(), took = 5_000))
        val points = game.view.players.associate { it.id to it.score }
        assertEquals(points[near], points[far])
        // Nobody gains by claiming to have been much faster.
        time += 14_400
        game.tick()
        assertEquals(QuizPhase.QUESTION, game.view.phase, "an answer may still be on its way")
        assertTrue(game.answer(late, 0, game.rightNow(), took = 0))
        assertTrue(game.view.players.first { it.id == late }.score <= 650)
    }

    @Test
    fun everyPhoneHasTheQuestionAtOnce() {
        val game = QuizGame(random = Random(1), questions = questions)
        val server = QuizServer(game).start()
        try {
            val client = HttpClient.newHttpClient()
            val room = "http://127.0.0.1:${server.port}/${server.code}"
            fun state(id: String, v: String) = Json.parseToJsonElement(
                client.send(HttpRequest.newBuilder(URI("$room/state?id=$id&v=$v")).build(), HttpResponse.BodyHandlers.ofString()).body(),
            ).jsonObject
            val ids = (1..16).map { assertNotNull(game.join("Spieler $it")) }
            val arrived = java.util.concurrent.ConcurrentLinkedQueue<Long>()
            val phones = ids.map { id ->
                kotlin.concurrent.thread {
                    var v = ""
                    while (true) {
                        val s = state(id, v)
                        v = s.getValue("v").jsonPrimitive.content
                        if (s.getValue("phase").jsonPrimitive.content == "READY") break
                    }
                    arrived += System.nanoTime()
                }
            }
            Thread.sleep(1_500)
            val sent = System.nanoTime()
            game.start()
            phones.forEach { it.join(5_000) }
            assertEquals(16, arrived.size)
            val slowest = arrived.maxOf { (it - sent) / 1_000_000 }
            assertTrue(slowest < 400, "the last phone had the question after $slowest ms")
        } finally {
            server.stop()
        }
    }

    @Test
    fun pressingBeforeTheLightIsGreenCosts() {
        val game = game()
        val ids = listOf("Anna", "Ben").map { game.join(it)!! }
        game.change(QuizSettings(rounds = 8, buzzer = true))
        game.start()
        while (game.view.phase != QuizPhase.BUZZ) if (game.view.phase == QuizPhase.QUESTION) ids.forEach { game.answer(it, game.view.round, game.rightNow()) } else game.next()
        val before = game.view.players.first { it.id == ids[0] }.score
        assertTrue(game.buzz(ids[0], 1))
        assertEquals(before - QuizGame.BUZZ_EARLY, game.view.players.first { it.id == ids[0] }.score)
        game.next()
        assertFalse(game.buzz(ids[0], 1))
        assertTrue(game.buzz(ids[1], 1))
    }

    @Test
    fun theThemesTakeTurns() {
        val open = QuizQuestions.all
        val asked = QuizWheel(Random(5)).deal(open.shuffled(Random(5)), 60, QuizWheel::of)
        assertEquals(60, asked.distinct().size)
        assertTrue(asked.zipWithNext().none { (a, b) -> QuizWheel.of(a) == QuizWheel.of(b) })
        assertTrue(asked.count { QuizWheel.of(it) == "Geografie" } <= 3, "${asked.count { QuizWheel.of(it) == "Geografie" }}")
    }

    @Test
    fun onlyKnownSongsUnderTheirProperNames() {
        fun song(title: String, artist: String, album: String = "A") = QuizSong("s", title + artist + album, title, artist, album, 1990, 200)
        val known = QuizHits.known(listOf(
            song("01 - Queen - Bohemian Rhapsody.mp3", ""), song("sweet child o’ mine (Remastered 2011)", "Guns N’ Roses"), song("99 Luftballons", "Nena"), song("07. Billie_Jean", "Michael Jackson"),
            song("Track 03", "ABBA"), song("Ganz seltenes Lied", "Queen"), song("Irgendwas", "Niemand"), song("Hells Bells (Live)", "AC/DC"), song("www.musik.to - Thriller", "Michael Jackson"),
            song("Innuendo", "Queen", "A"), song("Innuendo", "Queen", "B"), song("Innuendo", "Queen", "C"),
        ))
        assertEquals(listOf("Bohemian Rhapsody", "Sweet Child O' Mine", "99 Luftballons", "Billie Jean", "Hells Bells", "Innuendo"), known.map { it.title })
        assertEquals("Queen", known[0].artist)
    }

    @Test
    fun onlyTheBigHitsOfASingerAndOnlyTheOriginals() {
        fun song(id: Int, title: String, rank: Int, full: String = title) = kotlinx.serialization.json.Json.parseToJsonElement("""{"id":$id,"title":"$full","title_short":"$title","rank":$rank,"preview":"https://x"}""") as kotlinx.serialization.json.JsonObject
        val found = QuizCharts.pick("Falco", listOf(
            song(1, "Rock Me Amadeus", 482_649), song(2, "Rock Me Amadeus", 523_291, "Rock Me Amadeus (Full Length Gold Mix)"), song(3, "Der Kommissar", 401_266), song(4, "Out Of The Dark", 300_476, "Out Of The Dark (DJ Olde Remix)"),
            song(5, "Out Of The Dark", 563_126), song(6, "Kaum bekannt", 241_591), song(7, "Tricks (2022 Remaster)", 37_372),
        ))
        assertEquals(listOf("5", "1", "3"), found.map { it.id })
        assertEquals("Falco", found.first().artist)
        assertTrue(QuizCharts.artists.size > 300 && "Frank Sinatra" in QuizCharts.artists)
        QuizSongs.ask((1..40).map { QuizSong(QuizCharts.DEEZER, "$it", "Lied $it", "Band ${it % 9}", "", null, 30) }, Random(1)).also { assertEquals(40, it.size) }
            .forEach { q -> assertTrue(q.clip!!.from == 0 && q.clip!!.seconds * q.clip!!.speed <= 30f, q.toString()) }
    }

    @Test
    fun hePicksOnPeopleInFrontOfEverybody() {
        val view = QuizView(phase = QuizPhase.REVEAL, settings = QuizSettings(tone = QuizTone.SAVAGE), rightChoice = 0, choices = listOf("a", "b", "c", "d"), players = (1..7).map { QuizPlayer("p$it", "P$it", 0, choice = if (it == 1) 0 else 1) })
        val master = QuizMaster(Random(2))
        val heard = (1..3).flatMap { master.remarks(view, QuizTone.SAVAGE, phones = false).keys }
        assertEquals(12, heard.size)
        assertEquals((2..7).map { "p$it" }.toSet(), heard.toSet())
        assertTrue(master.remarks(view, QuizTone.CHEEKY, phones = false).isEmpty())
        QuizMoment.entries.forEach { assertTrue("{" !in master.line(it, QuizTone.SAVAGE, "A", "B", "C")) }
        QuizExtraMoment.entries.forEach { assertTrue("{" !in master.extra(it, QuizTone.SAVAGE, "A")) }
        repeat(60) { master.chat(view, QuizTone.SAVAGE) }
    }

    @Test
    fun ownSongsComeByThemselvesAndStayOffThePhones() {
        val songs = (1..40).map { QuizSong("s", "id$it", "Lied $it (Remastered 2011)", "Band ${it % 9}", "Album ${it % 7}", 1970 + it, 200) }
        assertTrue(QuizSongs.ask(songs.take(10), Random(1)).isEmpty())
        val asked = QuizSongs.ask(songs, Random(1))
        assertEquals(40, asked.size)
        asked.forEach { q ->
            assertEquals(4, (q.wrong + q.right).distinct().size, q.toString())
            assertFalse("Remaster" in q.right)
            assertTrue(q.clip!!.from + 24 < 200)
        }
        val game = QuizGame({ time }, Random(3), QuizQuestions.all + asked)
        game.join("Anna")
        game.change(QuizSettings(rounds = 20))
        game.start()
        val heard = ArrayList<SongClip>()
        while (game.view.phase != QuizPhase.END) {
            if (game.view.phase == QuizPhase.QUESTION) game.view.clip?.let(heard::add)
            time = maxOf(time + 1, game.view.endsAt)
            game.tick()
        }
        assertTrue(heard.distinct().size in 5..16, "${heard.size}")
        assertEquals(heard.size, heard.distinct().size)
        // A song that does not come is replaced at once.
        game.lobby()
        game.start()
        var broken = 0
        while (game.view.phase != QuizPhase.END) {
            game.view.clip?.takeIf { game.view.phase == QuizPhase.READY }?.let { broken++; game.broken(it); assertTrue(game.view.clip != it) }
            time = maxOf(time + 1, game.view.endsAt)
            game.tick()
        }
        assertTrue(broken > 2)
        // What is not here yet is never asked; the next one that is takes its place.
        val slow = QuizGame({ time }, Random(3), QuizQuestions.all + asked, ready = { it.id.last() in "05" })
        slow.join("Anna")
        slow.change(QuizSettings(rounds = 20))
        slow.start()
        while (slow.view.phase != QuizPhase.END) {
            slow.view.clip?.let { assertTrue(it.id.last() in "05") }
            time = maxOf(time + 1, slow.view.endsAt)
            slow.tick()
        }
        val films = (1..40).map { QuizFilm("s", "f$it", "Film $it", 1980 + it, it % 3 == 0, (0..5).map { n -> QuizActor("Star ${(it * 3 + n) % 50}", "Rolle $it-$n", "p$n".takeIf { n % 2 == 0 }) }, listOf("Regie ${it % 9}"), "Eine lange Geschichte über Film $it und seine Freunde, die in einer kleinen Stadt ein großes Abenteuer erleben.") }
        QuizSongs.askFilms(films, Random(2), 2026).also { assertTrue(it.size > 30) }.forEach { q ->
            assertEquals(4, (q.wrong + q.right).distinct().size)
            assertTrue(q.clip?.picture != false)
        }
        assertTrue(QuizSongs.askFilms(films, Random(2), 2026).map { it.family }.distinct().size >= 11)
        QuizSongs.mixed(QuizSongs.askFilms(films, Random(2), 2026)).take(20).map { it.family }.zipWithNext().forEach { (a, b) -> assertTrue(a != b) }
        // German names instead of the server's.
        val table = "?i\t?title\t?places\n\"tt0111161\"\t\"Die Verurteilten\"\t\"Maine|Portland\"\n\"tt1375666\"\t\"Inception\"\t\"\"\n"
        assertEquals(listOf("Die Verurteilten", "Inception"), QuizTitles.read(table).values.map { it.title })
        assertEquals(listOf("Maine", "Portland"), QuizTitles.read(table).getValue("tt0111161").places)
        QuizSongs.askFilms(films.map { it.copy(english = "Movie ${it.title}", places = listOf("Ort ${it.title.length}", "Stadt ${it.year!! % 7}")) }, Random(3), 2026).map { it.family }.let { assertTrue("english" in it && "place" in it, it.toString()) }
        assertTrue(QuizSongs.askFilms(films, Random(2), 2026).none { it.family == "story" && it.right in it.text })
        // Only songs, also when nothing else is chosen.
        game.lobby()
        game.change(QuizSettings(rounds = 10, categories = setOf(QuizSongs.TITLE)))
        game.start()
        assertTrue(game.view.clip != null)
    }

    @Test
    fun theTwoHostsSayTheSameLineInTheirOwnWayAndJokesAreNotRepeated() {
        val line = "{a}, das war falsch.".replace("{a}", "Anna")
        val said = Showmaster.entries.associateWith { who -> (0 until 300).map { who.alive(line, sounds = true, dice = kotlin.random.Random(it)) }.toSet() }
        said.values.forEach { lines -> assertTrue(lines.size > 10); assertTrue(lines.all { line in it }) }
        assertTrue(Showmaster.entries.all { who -> (0 until 300).none { '<' in who.alive(line, sounds = false, dice = kotlin.random.Random(it)) } })
        assertEquals(listOf("Was ist grün und klopft an die Tür?", "Ein Klopfsalat. Na gut, das war Niveau."), ShowVoice.sentences("Was ist grün und klopft an die Tür? Ein Klopfsalat. Na gut, das war Niveau."))
        assertEquals("Anna, 300 Punkte!", ShowVoice.clean("🎉 „Anna“, 300  Punkte!"))
        assertEquals(QuizJokes.all.size, QuizJokes.all.toSet().size)
    }

    @Test
    fun theHostsSeeWhatHappensAndTheEveningHasItsNumbers() {
        HostTalk.Moment.entries.forEach { m -> QuizTone.entries.forEach { t -> assertTrue(HostTalk.lines(m, t).isNotEmpty(), "$m $t") } }
        val master = QuizMaster(Random(3))
        val people = listOf("Ada", "Bo", "Cy").mapIndexed { i, n -> QuizPlayer("$i", n, 0, score = 3_000 - i * 100, choice = if (i < 2) 1 else null) }
        val asking = QuizView(phase = QuizPhase.QUESTION, players = people, choices = listOf("a", "b", "c", "d"))
        assertEquals(HostTalk.Moment.WAITING to "Cy", HostTalk.during(asking, 10_000, Random(1))!!.let { it.first to it.second["a"] })
        assertEquals(null, HostTalk.during(asking.copy(players = people.map { it.copy(choice = 1) }), 10_000, Random(1)))
        assertEquals(HostTalk.Moment.TIGHT, HostTalk.standing(asking.copy(round = 3), 10)?.first)
        repeat(60) { val line = master.live(HostTalk.during(asking, 10_000, Random(it)), QuizTone.BRUTAL)!!; assertTrue('{' !in line, line) }
        val record = QuizRecord(asked = 4, right = 3, time = 8_000, timed = 4, fastest = 1_250, run = 2, themes = mapOf("Musik" to (2 to 2), "Sport" to (1 to 2)))
        assertEquals(listOf("3000", "3 von 4 · 75 %", "2,00 s", "1,25 s", "2", "Musik 2/2", "Sport 1/2"), QuizRecord.cells(asking.copy(stats = mapOf("0" to record)), "0"))
        assertEquals(QuizRecord.columns.size - 1, QuizRecord.cells(asking, "1").size)
        assertTrue(HostTalk.afterwards(asking.copy(stats = mapOf("0" to record))).none { it.second["a"] != "Ada" })
    }

    @Test
    fun goingOnTakesMoreThanHalf() {
        var time = 1_000L
        val game = QuizGame({ time }, Random(4), QuizQuestions.all)
        val ids = listOf("Ada", "Bo", "Cy").map { game.join(it)!! }
        game.change(QuizSettings(rounds = 5, surprises = false, forms = false, estimates = false))
        game.start()
        repeat(6) { if (game.view.phase != QuizPhase.REVEAL) game.next() }
        assertEquals(QuizPhase.REVEAL, game.view.phase)
        val round = game.view.round
        repeat(5) { assertTrue(game.skip(ids[0])) }
        assertEquals(QuizPhase.REVEAL to round, game.view.phase to game.view.round, "one alone stays one alone")
        game.screenNext(null)
        assertEquals(QuizPhase.REVEAL, game.view.phase, "and so does the remote")
        assertEquals(1, game.view.skipsNow.size)
        assertTrue(game.skip(ids[1]))
        assertTrue(game.view.phase != QuizPhase.REVEAL || game.view.round != round)
        assertEquals(0, game.view.skipsNow.size)
        // Whoever plays alone does not have to ask anybody.
        val alone = QuizGame({ time }, Random(4), QuizQuestions.all)
        val me = alone.join("Ada")!!
        alone.start()
        repeat(6) { if (alone.view.phase != QuizPhase.REVEAL) alone.next() }
        assertTrue(alone.skip(me))
        assertTrue(alone.view.phase != QuizPhase.REVEAL || alone.view.round > 0)
    }

    @Test
    fun chanceSetsPeopleAgainstEachOtherAndNobodyFallsBelowNothing() {
        fun p(n: Int, score: Int, choice: Int?, took: Long, points: Int) = QuizPlayer("p$n", "N$n", team = 0, avatar = QuizFaces.all[n], score = score, choice = choice, took = took, lastPoints = points)
        val view = QuizView(phase = QuizPhase.REVEAL, rightChoice = 1, players = listOf(p(0, 900, 1, 2_000, 900), p(1, 700, 1, 4_000, 700), p(2, 100, 0, 1_000, 0), p(3, 0, null, 0, 0)))
        fun after(fate: Fate) = fate.settle(view).players.map { it.score }
        assertEquals(listOf(1200, 400, 100, 0), after(Fate(FateKind.DUEL, listOf("p1"), listOf("p0"))))
        assertEquals(listOf(1000, 700, 0, 0), after(Fate(FateKind.REVENGE, listOf("p2"), listOf("p0"))))
        assertEquals(listOf(0, 700, 100, 900), after(Fate(FateKind.SWAP, listOf("p0"), listOf("p3"))))
        assertEquals(listOf(1100, 900, 100, 0), after(Fate(FateKind.SIDES, listOf("p0", "p1"), listOf("p2", "p3"))))
        assertEquals(listOf(1800, 700, 100, 0), after(Fate(FateKind.LUCKY, listOf("p0"))))
        assertEquals(listOf(450, 700, 100, 0), after(Fate(FateKind.UNLUCKY, listOf("p0"))))
        val kinds = (0 until 200).mapNotNull { Fate.next(view, Random(it), null) }
        assertEquals(FateKind.entries.toSet(), kinds.map { it.kind }.toSet())
        kinds.forEach { assertTrue(it.text(view).length > 15 && it.one.none { id -> id in it.other }) }
    }
}
