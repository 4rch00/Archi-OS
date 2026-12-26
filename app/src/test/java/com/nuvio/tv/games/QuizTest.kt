package com.nuvio.tv.games

import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class QuizTest {
    private var time = 0L
    private val questions = (1..8).map { QuizQuestion("K", "Frage $it", "ja", listOf("a", "b", "c")) }
    private fun game() = QuizGame({ time }, Random(1), questions)
    private fun QuizGame.rightNow() = view.choices.indexOf("ja")

    @Test
    fun everyQuestionHasFourDifferentAnswers() {
        assertTrue(QuizQuestions.all.size > 100)
        QuizQuestions.all.forEach { q ->
            assertEquals(q.text, 3, q.wrong.size)
            assertEquals(q.text, 4, (q.wrong + q.right).toSet().size)
        }
        assertEquals(QuizQuestions.all.size, QuizQuestions.all.map { it.text }.toSet().size)
    }

    @Test
    fun fastAnswersBringMoreAndOnlyTheFirstCounts() {
        val game = game()
        val a = game.join("Anna")!!
        val b = game.join(" Anna ")!!
        val c = game.join("Ben")!!
        assertEquals(listOf("Anna", "Anna 2", "Ben"), game.view.players.map { it.name })
        assertNull(game.join("   "))
        game.start()
        assertEquals(QuizPhase.READY, game.view.phase)
        time += QuizGame.READY_MS
        game.tick()
        assertTrue(game.answer(a, 0, game.rightNow()))
        assertFalse("a second answer was taken", game.answer(a, 0, 0))
        time += 10_000
        assertTrue(game.answer(b, 0, game.rightNow()))
        assertEquals(QuizPhase.QUESTION, game.view.phase)
        time += 10_001
        assertFalse("an answer after the time was taken", game.answer(c, 0, game.rightNow()))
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
        val id = game.join("Anna")!!
        game.change(QuizSettings(rounds = 5))
        game.start()
        repeat(5) {
            game.next()
            game.answer(id, it, game.rightNow())
            assertEquals(QuizPhase.REVEAL, game.view.phase)
            game.next()
        }
        assertEquals(QuizPhase.END, game.view.phase)
        game.start()
        assertEquals(0, game.view.players.single().score)
        assertEquals(QuizPhase.READY, game.view.phase)
    }

    @Test
    fun aPhoneCanPlayAndNeverSeesTheAnswerEarly() {
        val game = game()
        val server = QuizServer(game) { time }.start()
        try {
            val base = "http://127.0.0.1:${server.port}/${server.code}"
            fun get(url: String) = java.net.URL(url).readText()
            fun post(path: String, body: String): org.json.JSONObject {
                val c = java.net.URL("$base/$path").openConnection() as java.net.HttpURLConnection
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
                return org.json.JSONObject(c.inputStream.bufferedReader().readText())
            }
            assertTrue("Quiz Time" in get(base))
            val id = post("join", "name=J%C3%B6rg").getString("id")
            assertEquals("Jörg", game.view.players.single().name)
            game.start()
            game.next()
            assertFalse(org.json.JSONObject(get("$base/state?id=$id")).has("right"))
            assertTrue(post("answer", "id=$id&round=0&choice=${game.rightNow()}").getBoolean("ok"))
            assertEquals(game.rightNow(), org.json.JSONObject(get("$base/state?id=$id")).getInt("right"))
        } finally {
            server.stop()
        }
    }
}
