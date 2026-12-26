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
    private fun QuizGame.rightNow() = view.choices.indexOf("ja")

    @Test
    fun everyQuestionHasFourDifferentAnswers() {
        assertTrue(QuizQuestions.all.size > 100)
        QuizQuestions.all.forEach { q ->
            assertEquals(3, q.wrong.size, q.text)
            assertEquals(4, (q.wrong + q.right).toSet().size, q.text)
        }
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
        assertEquals(listOf(1000, 750, 0), game.view.players.map { it.score })
        time += QuizGame.REVEAL_MS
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
        // 1000 each, 100, 200 and 300 more for the row, and the last one twice.
        assertEquals(1000 + 1100 + 1200 + 1300 + 2 * 1300, game.view.players.single().score)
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
    fun aPhoneKeepsItsPlace() {
        val game = game()
        val phone = "a".repeat(24)
        assertEquals(phone, game.join("Anna", phone, "🐼"))
        assertEquals("🐼", game.view.players.single().avatar)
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
}
