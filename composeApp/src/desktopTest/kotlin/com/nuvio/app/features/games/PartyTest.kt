package com.nuvio.app.features.games

import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Test

/** Plays the small games by pressing whatever a phone offers. */
internal class PartyDemo(private val kind: PartyKind, private val seed: Int, people: Int) {
    var time = 1_000_000L
    private val r = Random(seed)
    val game = PartyGame(kind, { time }, Random(seed), { words -> words.filter { it.word.length % 2 == 0 }.associateWith { WordFound(WordState.entries[it.word.length % 4], it.word) } })
    val ids = (0 until people).map { game.join(NAMES[it], "abcdefghijklmnop$it")!! }

    fun step() {
        time += 200
        ids.forEach(game::seen)
        game.tick()
        ids.filter { r.nextInt(6) == 0 }.forEach { id ->
            val offers = game.hand(id).flatMap { b ->
                when (b) {
                    is Block.Choices -> b.options.filter { it.enabled }.map { b.act to it.value }
                    is Block.Tiles -> b.tiles.filter { it.enabled && b.act.isNotEmpty() }.map { b.act to it.value }
                    is Block.Dice -> b.dice.indices.filter { b.dice[it].enabled }.map { b.act to "$it" }
                    is Block.Ask -> listOf(b.act to listOf("Vampir", "Sarg", "Schnitzel", "Mond", "Käse").random(r))
                    is Block.Form -> listOf(b.act to b.fields.joinToString("\n") { "${('A'..'Z').random(r)}${listOf("ab", "nna", "ist", "ora").random(r)}" })
                    is Block.Drawing -> if (b.strokes == null) listOf("stroke" to "${r.nextInt(5)};14;" + (0..7).joinToString(",") { "${r.nextInt(1000)}" }) else emptyList()
                    else -> emptyList()
                }
            }
            offers.randomOrNull(r)?.let { (what, value) -> game.act(id, what, value) }
            // Nothing a phone sends may break the game.
            if (r.nextInt(20) == 0) listOf("play" to "h99", "shot" to "NaN,5", "die" to "-1", "vote" to "x", "pick" to "").random(r).let { (what, value) -> game.act(id, what, value) }
        }
    }

    companion object {
        val NAMES = listOf("Anna", "Benedikt", "Mia", "Lukas", "Sophie", "Maximilian", "Eva", "Jakob")

        /** Some moments of one game, and its end. */
        fun views(kind: PartyKind): List<PartyView> {
            val demo = PartyDemo(kind, 7, kind.min.coerceAtLeast(4))
            demo.game.start()
            val seen = LinkedHashMap<String, PartyView>()
            repeat(30_000) {
                if (demo.game.view.phase == PartyPhase.PLAY) {
                    demo.step()
                    seen.putIfAbsent(demo.game.view.stage.joinToString("-") { it::class.simpleName.orEmpty() }, demo.game.view)
                }
            }
            return seen.values.filter { it.phase == PartyPhase.PLAY }.take(3) + demo.game.view
        }
    }
}

class PartyTest {
    @Test
    fun forTwoAlucardDrawsAndTheFasterOneGetsMore() {
        val demo = PartyDemo(PartySketch.kind, 3, 2)
        val game = demo.game
        game.start()
        fun drawing() = game.view.stage.filterIsInstance<Block.Drawing>().single().strokes!!
        fun wait(ms: Int) = repeat(ms / 200) { demo.time += 200; demo.ids.forEach(game::seen); game.tick() }
        wait(6_000)
        val picture = PartyPictures.all.first { it.strokes.take(drawing().size) == drawing() }
        assertTrue(drawing().isNotEmpty() && demo.ids.none { id -> game.hand(id).any { it is Block.Drawing } }, "nobody but Alucard draws")
        game.act(demo.ids[0], "guess", picture.words.first())
        wait(20_000)
        game.act(demo.ids[1], "guess", picture.words.last())
        val points = game.view.points
        assertTrue(points.getValue(demo.ids[0]) > points.getValue(demo.ids[1]) && points.getValue(demo.ids[1]) >= 100, "$points")
    }

    @Test
    fun twoAgainstTwoOnlyThePartnerGuesses() {
        val demo = PartyDemo(PartySketch.kind, 5, 4)
        val game = demo.game
        game.start()
        val artist = demo.ids.single { id -> game.hand(id).any { it is Block.Choices } }
        val word = game.hand(artist).filterIsInstance<Block.Choices>().first { it.act == "word" }.options.first().value
        game.act(artist, "word", word)
        val asked = demo.ids.filter { id -> game.hand(id).any { it is Block.Ask } }
        assertEquals(1, asked.size)
        (demo.ids - artist - asked[0]).forEach { game.act(it, "guess", word) }
        assertEquals(0, game.view.points.values.sum())
        game.act(asked[0], "guess", word)
        assertEquals(setOf(artist, asked[0]), game.view.points.filter { it.value > 0 }.keys)
    }

    @Test
    fun stoppingEverybodyOnlyPaysWhenAllOfItIsRight() {
        for (right in listOf(true, false)) {
            val demo = PartyDemo(PartyTown.kind, 9, 3)
            val game = demo.game
            listOf("online" to 0, "special" to 0, "crown" to 0, "stop" to 0, "fields" to 3).forEach { (key, value) -> game.option(key, value) }
            game.start()
            fun wait(ms: Int) = repeat(ms / 200) { demo.time += 200; demo.ids.forEach(game::seen); game.tick() }
            wait(4_000)
            val letter = game.view.stage.filterIsInstance<Block.Big>().single().text
            game.act(demo.ids[1], "words", "${letter}aba\n\n")
            assertTrue(game.act(demo.ids[0], "words", listOf("${letter}xa", "${letter}yb", "${letter}zc").joinToString("\n")))
            assertTrue(game.view.stage.none { it is Block.Big }, "nobody writes any more")
            var steps = 0
            while (game.view.stage.none { it is Block.Line && "gestoppt" in it.text } && steps++ < 600) {
                // The others find the words of the first one good or not.
                demo.ids.drop(1).forEach { id -> if (game.hand(id).any { it is Block.Choices && it.act == "vote" }) game.act(id, "vote", if (right) "1" else "0") }
                wait(200)
            }
            assertTrue(game.view.stage.any { it is Block.Line && ("+${PartyTown.BRAVE}" in it.text) == right && "gestoppt" in it.text }, "$right ${game.view.stage}")
        }
    }

    @Test
    fun everyPictureOfAlucardFitsTheSheet() = PartyPictures.all.forEach { p -> p.strokes.forEach { assertTrue(PartySketch.Stroke.matches(it), p.words.first()) } }

    @Test
    fun everyGameComesToAnEnd() = PartyKinds.all.forEach { kind ->
        for (seed in 1..12) {
            val demo = PartyDemo(kind, seed, (kind.min + seed % 3).coerceAtMost(minOf(8, kind.max)))
            val game = demo.game
            game.start()
            assertEquals(PartyPhase.PLAY, game.view.phase, kind.key)
            var steps = 0
            while (game.view.phase == PartyPhase.PLAY && steps++ < 60_000) {
                demo.step()
                if (steps == 300 && seed % 4 == 0 && demo.ids.size > 2) game.leave(demo.ids.last())
                if (steps == 500 && seed % 3 == 0) game.pause(demo.ids[0]).also { game.resume() }
            }
            assertEquals(PartyPhase.END, game.view.phase, "${kind.key} $seed")
        }
    }

    @Test
    fun aPhoneThatIsGoneStopsTheGame() = PartyKinds.all.forEach { kind ->
        val demo = PartyDemo(kind, 1, kind.min.coerceAtLeast(2))
        demo.game.start()
        demo.game.away(demo.ids[0])
        assertTrue(demo.game.view.paused, kind.key)
        demo.game.seen(demo.ids[0])
        demo.game.tick()
        assertNotNull(demo.game.view.goesOnAt, kind.key)
        demo.time += QuizGame.COUNTDOWN_MS + 1
        demo.ids.forEach(demo.game::seen)
        demo.game.tick()
        assertFalse(demo.game.view.paused, kind.key)
    }

    @Test
    fun diceAreCountedRight() {
        assertEquals(1_500, PartyDice.score(listOf(1, 2, 3, 4, 5, 6)))
        assertEquals(1_000, PartyDice.score(listOf(1, 1, 1)))
        assertEquals(1_200, PartyDice.score(listOf(6, 6, 6, 6)))
        assertEquals(150, PartyDice.score(listOf(1, 5)))
        assertEquals(0, PartyDice.score(listOf(1, 2)))
        assertEquals(1_000, PartyDice.score(listOf(2, 2, 3, 3, 4, 4)))
        assertEquals(0, PartyDice.best(listOf(2, 3, 4, 6)))
    }

    @Test
    fun smallSlipsAreForgiven() {
        assertTrue(alike("Donnau", "Donau"))
        assertTrue(alike("Salzbrug", "Salzburg"))
        assertTrue(alike("straße", "Strasse"))
        assertFalse(alike("Wal", "Wahl"))
        assertFalse(alike("Haus", "Maus"))
        assertTrue(PartyTown.fits("Brad Pitt", "P", person = true))
        assertFalse(PartyTown.fits("Neu Pitt", "P"))
        assertTrue(PartyTown.fits("Donau", "U", last = true))
    }

    @Test
    fun wordsAreLookedUp() {
        val pages = """<?xml version="1.0"?><api><query><normalized><n from="donau" to="Donau"/></normalized><redirects><r from="Pitt" to="Brad Pitt"/></redirects><pages>
            <page _idx="1" pageid="1" ns="0" title="Donau" description="Fluss in Europa"><categories><cl ns="14" title="Kategorie:Fluss in Europa"/></categories></page>
            <page _idx="2" pageid="2" ns="0" title="Brad Pitt" description="US-amerikanischer Schauspieler"/><page _idx="-1" ns="0" title="Dresdn" missing=""/></pages></query></api>"""
        val near = """<?xml version="1.0"?><api><query><prefixsearch><ps ns="0" title="Dresden" pageid="3"/></prefixsearch></query></api>"""
        val asks = listOf(WordAsk("donau", "fluss"), WordAsk("Pitt", "schauspieler"), WordAsk("Pitt", "fluss"), WordAsk("Dresdn", "stadt"))
        val found = WordCheck.ask(asks) { if ("prefixsearch" in it) near else pages }
        assertEquals(listOf(WordState.SURE, WordState.SURE, WordState.FOUND, WordState.CLOSE), asks.map { found[it]?.state })
        assertEquals("Dresden", found[asks[3]]?.title)
        assertTrue(WordCheck.ask(listOf(WordAsk("Nirgendwo", ""))) { error("kein Internet") }.isEmpty())
    }

    /** Only tells what Wikipedia really answers; a build does not depend on it. */
    @Test
    fun whatWikipediaSays() {
        val real = PartyTown.real.associateBy { it.name }
        val asks = listOf("Stadt" to "Wien", "Land" to "Österreich", "Fluss oder See" to "Donau", "Tier" to "Wal", "Vorname" to "Anna", "Beruf" to "Bäcker", "Schauspieler" to "Brad Pitt", "Stadt" to "Salzbrug", "Fluss oder See" to "Donnau", "Essen" to "Pizza", "Sportler" to "David Alaba", "Marke oder Firma" to "Porsche", "Vorname" to "Peter", "Stadt" to "Quxxelburgheim")
            .map { (topic, word) -> WordAsk(word, real.getValue(topic).fits) }
        val found = runCatching { WordCheck.ask(asks) }.getOrDefault(emptyMap())
        java.io.File("build/previews/wikipedia.txt").also { it.parentFile.mkdirs() }.writeText(asks.joinToString("\n", postfix = "\n") { "WIKIPEDIA ${it.word}: ${found[it]}" })
    }
}
