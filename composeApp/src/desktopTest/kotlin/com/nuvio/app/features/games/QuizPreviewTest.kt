package com.nuvio.app.features.games

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import java.io.File
import kotlin.test.Test
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Draws the quiz's moments with made-up people, so a change can be looked at without a game. */
class QuizPreviewTest {
    private fun save(image: Image, name: String) =
        File("build/previews/$name.jpg").also { it.parentFile.mkdirs() }.writeBytes(image.encodeToData(EncodedImageFormat.JPEG, 55)!!.bytes)

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun theStageCanBeDrawn() {
    val people = listOf("Anna","Ben","Cem","Dora").mapIndexed { i, n -> QuizPlayer("$i", n, 0, avatar = QuizFaces.all[i], score = 1000 * i) }
    val now = System.currentTimeMillis()
    val q = QuizQuestions.all.first { it.text.length > 60 }
    val base = QuizView(players = people, round = 3, question = q.text, category = q.category, choices = q.wrong + q.right, settings = QuizSettings(tone = QuizTone.SAVAGE))
    val b = Buzz(q, q.wrong + q.right, 1, BuzzStage.READ)
    val views = mapOf(
      "brief" to base.copy(phase = QuizPhase.EXPLAIN, explain = QuizExplain("🎬 Filme in Emojis", listOf("Ein Film, nur mit kleinen Bildern erzählt. Welcher ist es?"), brief = true), endsAt = now + 2_500_000),
      "explain" to base.copy(phase = QuizPhase.EXPLAIN, explain = QuizExplain("💣 Bombenrunde", listOf("Eins.", "Zwei ist etwas länger als eins.")), endsAt = now + 90000),
      "ready" to base.copy(phase = QuizPhase.READY, part = 2 to 5, endsAt = now + 4000),
      "question" to base.copy(phase = QuizPhase.QUESTION, endsAt = now + 15000),
      "reveal" to base.copy(phase = QuizPhase.REVEAL, rightChoice = 3, endsAt = now + 15000),
      "read" to base.copy(phase = QuizPhase.BUZZ, buzz = b, endsAt = now + 3000),
      "open" to base.copy(phase = QuizPhase.BUZZ, buzz = b.copy(stage = BuzzStage.OPEN), endsAt = now + 15000),
      "pause" to base.copy(phase = QuizPhase.QUESTION, pausedAt = now, players = people.map { it.copy(away = it.id == "1") }))
    for ((name, v) in views) {
      val scene = ImageComposeScene(1920, 1080, Density(1f)) { QuizStage(view = v, rounds = 20, address = "http://192.168.0.12:8787/abcde", sound = false, onSound = {}, music = false, onMusic = {}, onPause = {}, onSettings = {}, onStart = {}, onNext = {}, onLobby = {}, onTeam = {}, onRemove = {}, onClose = {}, said = if (name == "reveal") "Ben! " + QuizSavage.lines.getValue(QuizMoment.PERSONAL)[24] else null) }
            // Every picture is eight megabytes outside of Java's memory, so each one is given back at once.
            for (k in 0..90) scene.render(k * 45_000_000L).use { img ->
                if (k == 18) save(img, "quiz-$name-curtain")
                if (k == 90) save(img, "quiz-$name")
                if (k % 10 == 0) Thread.sleep(30)
            }
                  scene.close()
        }
    }
}
