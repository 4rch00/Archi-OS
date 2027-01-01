package com.nuvio.app.features.games
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
/** Draws the pages of the show as they stand on the big screen, to look at them; small, they travel in the log of the check. */
class QuizPictures {
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @kotlin.test.Test
    fun draw() {
    val folder = File("build/previews").also { it.mkdirs() }
    val people = listOf("Anna","Ben","Cem","Dora","Emil").mapIndexed { i, n -> QuizPlayer("$i", n, 0, avatar = QuizFaces.all[i], score = 1000 * i, right = i) }
    val now = System.currentTimeMillis()
    val q = QuizQuestions.all.first { it.text.length > 60 }
    val base = QuizView(players = people, round = 3, question = q.text, category = q.category, choices = q.wrong + q.right, settings = QuizSettings(tone = QuizTone.SAVAGE))
    val reveal = base.copy(phase = QuizPhase.REVEAL, rightChoice = 3, endsAt = now + 15000, fate = Fate(FateKind.DUEL, listOf("1"), listOf("2"), result = "⚔️ Ben gewinnt das Duell und nimmt Cem 300 Punkte ab!"), players = people.mapIndexed { i, p -> p.copy(choice = listOf(3, 3, 1, 0, null)[i], took = 3000, lastPoints = if (i < 2) 900 else 0) })
    val views = mapOf("reveal" to reveal to listOf(3000), "ready" to base.copy(phase = QuizPhase.READY, endsAt = now + 4000, fate = Fate(FateKind.DUEL, listOf("1"), listOf("2"))) to listOf(2500), "end" to base.copy(phase = QuizPhase.END, complete = true) to listOf(1200, 2900, 5500, 13500, 17000))
    for ((n, at) in views) { val (name, v) = n
      val scene = ImageComposeScene(1280, 720, Density(2f / 3f)) { com.nuvio.app.core.ui.NuvioTheme { QuizStage(view = v, rounds = 20, address = "http://192.168.0.12:8787/abcde", sound = false, onSound = {}, music = false, onMusic = {}, onPause = {}, onSettings = {}, onStart = {}, onNext = {}, onLobby = {}, onTeam = {}, onRemove = {}, onClose = {}, said = if (name == "reveal") "Ben! " + QuizSavage.lines.getValue(QuizMoment.PERSONAL)[24] else null) } }
      val start = System.currentTimeMillis(); var i = 0
      while (i < at.size) { val t = System.currentTimeMillis() - start; val img = scene.render(t * 1_000_000); if (t >= at[i]) { File(folder, "quiz-$name$i.jpg").writeBytes(img.encodeToData(EncodedImageFormat.JPEG, 72)!!.bytes); i++ }; Thread.sleep(8) }
      scene.close() }
    }
}
