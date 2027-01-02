package com.nuvio.app.features.games

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class CardTest {
    private var time = 1_000_000L
    private fun game(seed: Int = 1) = CardGame({ time }, Random(seed))
    private fun CardGame.seat(count: Int): List<String> {
        change(view.settings.copy(bot = false))
        return (1..count).map { assertNotNull(join("P$it")) }
    }

    @Test
    fun theDeckIsCompleteAndEveryoneGetsSevenCards() {
        val deck = CardGame.fullDeck()
        assertEquals(106, deck.size)
        assertEquals(106, deck.map { it.id }.toSet().size)
        val game = game()
        val ids = game.seat(3)
        game.start()
        assertEquals(CardPhase.PLAY, game.view.phase)
        ids.forEach { assertEquals(CardGame.HAND, game.hand(it).size) }
        assertEquals(CardKind.NUMBER, game.view.top?.kind)
    }

    /** Many whole games by simple rules: they always end, and never lose or double a card on the way. */
    @Test
    fun manyGamesRunToTheirEnd() {
        for (seed in 1..60) {
            val game = game(seed)
            val random = Random(seed)
            val ids = game.seat(2 + seed % 5)
            game.change(game.view.settings.copy(wins = 1, stack = seed % 2 == 0, talk = seed % 3 == 0, swap = seed % 4 == 1, pull = seed % 5 == 2))
            game.start()
            var moves = 0
            while (game.view.phase == CardPhase.PLAY && moves < 6_000) {
                moves++
                val turn = assertNotNull(game.view.turn)
                assertTrue(turn in ids)
                val open = game.hand(turn).filter { game.fits(turn, it) }
                val others = ids.filter { it != turn }
                assertTrue(others.none { id -> game.hand(id).any { game.fits(id, it) } }, "somebody may play out of turn")
                if (open.isNotEmpty()) {
                    val card = open[random.nextInt(open.size)]
                    if (random.nextBoolean()) game.call(turn)
                    if (card.asksForColor && game.hand(turn).size > 1) assertFalse(game.play(turn, card.id), "a colour has to be chosen")
                    assertTrue(game.play(turn, card.id, CardColor.entries[random.nextInt(4)]))
                } else if (game.hasDrawn(turn)) {
                    assertTrue(game.pass(turn))
                } else {
                    assertTrue(game.draw(turn))
                }
                time += 2_000
                if (random.nextInt(3) == 0) game.catchOut(others.first())
                val all = ids.flatMap { game.hand(it) }.map { it.id }
                assertEquals(all.size, all.toSet().size, "a card exists twice")
                assertTrue(all.size < 106)
            }
            assertEquals(CardPhase.END, game.view.phase, "seed $seed did not end")
            assertNotNull(game.view.winner)
            assertTrue(game.view.loser != game.view.winner)
        }
    }

    @Test
    fun theSameCardMayBeThrownInByAnybody() {
        var thrown = 0
        for (seed in 1..80) {
            val game = game(seed)
            val ids = game.seat(5)
            game.change(game.view.settings.copy(wins = 1, jump = true))
            game.start()
            var moves = 0
            while (game.view.phase == CardPhase.PLAY && moves++ < 400) {
                val turn = assertNotNull(game.view.turn)
                val quick = ids.firstNotNullOfOrNull { id -> if (id == turn) null else game.hand(id).firstOrNull { game.fits(id, it) }?.let { id to it } }
                if (quick != null) {
                    val (id, card) = quick
                    val top = game.view.top!!
                    assertTrue(card.color == top.color && card.kind == top.kind && card.number == top.number)
                    val before = game.hand(id).size
                    assertTrue(game.play(id, card.id))
                    assertEquals(before - 1, game.hand(id).size)
                    thrown++
                    continue
                }
                val card = game.hand(turn).firstOrNull { game.fits(turn, it) }
                if (card != null) game.play(turn, card.id, CardColor.RED) else if (game.hasDrawn(turn)) game.pass(turn) else game.draw(turn)
            }
        }
        assertTrue(thrown > 20, "only $thrown")
    }

    @Test
    fun aSevenSwapsAllCardsWithWhoeverIsChosen() {
        for (seed in 1..400) {
            val game = game(seed)
            val ids = game.seat(3)
            game.change(game.view.settings.copy(swap = true))
            game.start()
            val turn = game.view.turn!!
            val seven = game.hand(turn).firstOrNull { game.swaps(it) && game.fits(turn, it) } ?: continue
            val other = ids.last { it != turn }
            val theirs = game.hand(other).map { it.id }.toSet()
            val mine = game.hand(turn).map { it.id }.toSet() - seven.id
            assertTrue(game.play(turn, seven.id, target = other))
            assertEquals(theirs, game.hand(turn).map { it.id }.toSet())
            assertEquals(mine, game.hand(other).map { it.id }.toSet())
            return
        }
        error("no seven in four hundred games")
    }

    @Test
    fun alucardPlaysAloneAgainstOnePerson() {
        val game = game(4)
        val me = assertNotNull(game.join("Anna"))
        game.start()
        var steps = 0
        while (game.view.phase == CardPhase.PLAY && steps++ < 20_000) {
            time += 500
            // Anna only ever waits: her time runs out, and the round goes on without her doing anything.
            game.tick()
        }
        assertEquals(CardPhase.ROUND, game.view.phase)
        assertEquals(CardGame.BOT.id, game.view.winner)
        assertEquals(me, game.view.loser)
        time += CardGame.ROUND_MS
        game.tick()
        assertEquals(CardPhase.PLAY, game.view.phase)
        assertEquals(2, game.view.round)
    }

    @Test
    fun aPhoneThatIsGoneStopsTheGameAndNobodyElseSeesItsCards() {
        val game = game(7)
        val server = CardServer(game, now = { time })
        try {
            val key = "a".repeat(20)
            val anna = assertNotNull(game.join("Anna", key))
            val ben = assertNotNull(game.join("Ben", "b".repeat(20)))
            assertEquals(anna, game.view.leader)
            assertFalse(server.control(ben, "wins", "5"))
            assertTrue(server.control(anna, "bot", "0"))
            assertTrue(server.control(anna, "start", ""))
            val state = Json.parseToJsonElement(server.state(anna)).jsonObject
            assertEquals(CardGame.HAND, state.getValue("hand").jsonArray.size)
            assertEquals("Ben", state.getValue("others").jsonArray[0].jsonArray[0].jsonPrimitive.content.substringAfter(' '))
            assertFalse(ben in server.state(anna), "another player's id got out")
            assertFalse("hand" in Json.parseToJsonElement(server.state("nobody")).jsonObject)
            val cards = game.hand(ben)
            time += 1_000
            game.seen(anna)
            game.away(ben)
            assertTrue(game.view.paused)
            assertFalse(game.draw(anna), "the game went on without Ben")
            game.seen(ben)
            game.tick()
            time += QuizGame.COUNTDOWN_MS
            game.seen(anna)
            game.seen(ben)
            game.tick()
            assertFalse(game.view.paused)
            assertEquals(cards, game.hand(ben))
            game.leave(ben)
            assertEquals(CardPhase.END, game.view.phase)
        } finally {
            server.stop()
        }
    }

    @Test
    fun whoForgetsToSayItTakesTwo() {
        // Looks for a game in which somebody is down to one card without a word.
        for (seed in 1..40) {
            val game = game(seed)
            val (a, b) = game.seat(2)
            game.start()
            var moves = 0
            while (game.view.phase == CardPhase.PLAY && moves++ < 2_000) {
                val turn = game.view.turn ?: break
                val card = game.hand(turn).firstOrNull { game.fits(turn, it) }
                if (card != null) game.play(turn, card.id, CardColor.RED) else if (game.hasDrawn(turn)) game.pass(turn) else game.draw(turn)
                val silent = listOf(a, b).firstOrNull { game.hand(it).size == 1 } ?: continue
                val other = if (silent == a) b else a
                assertFalse(game.catchOut(other), "nobody had time to say it")
                time += CardGame.CATCH_AFTER_MS
                assertTrue(game.catchOut(other))
                assertEquals(3, game.hand(silent).size)
                return
            }
        }
        error("no such game was found")
    }

    @Test
    fun aProfileComesBackOnAnotherPhoneAndAnotherDevice() {
        var saved = ""
        val tv = PlayerBook(device = "tv", now = { time }, onSave = { saved = it })
        val pc = PlayerBook(device = "pc", now = { time })
        val old = "a".repeat(20)
        val new = "c".repeat(20)
        val join = { _: String, key: String, _: String -> key }
        tv.enter(mapOf("name" to "Anna", "key" to old, "avatar" to QuizFaces.all[1]), join = join)
        tv.played(old, PlayerBook.CARDS, won = true)
        tv.played(old, PlayerBook.CARDS, won = false)
        assertEquals("1 Sieg in 2 Spielen", tv.record(old, PlayerBook.CARDS))
        assertEquals("", tv.record(old, PlayerBook.QUIZ))

        // Another device of the same account learns her, plays, and both end up with the same.
        assertTrue(pc.learn(saved))
        pc.played(old, PlayerBook.CARDS, won = true)
        assertTrue(tv.learn(pc.text()))
        assertFalse(tv.learn(pc.text()), "the same book was counted twice")
        assertEquals("2 Siege in 3 Spielen", tv.record(old, PlayerBook.CARDS))

        // A phone nobody knows: she picks herself from the list.
        val anna = tv.open(emptySet()).single()
        assertEquals("Anna", anna.name)
        assertTrue(tv.open(setOf(old)).isEmpty(), "somebody who is playing was offered to others")
        tv.enter(mapOf("profile" to anna.id, "key" to new), join = join)
        assertEquals("2 Siege in 3 Spielen", tv.record(new, PlayerBook.CARDS))

        // At a friend's place: the pass brings name, face and record along, and coming home counts nothing twice.
        val friend = PlayerBook(device = "friend", now = { time })
        val pass = Json.parseToJsonElement(tv.passJson(new)).jsonObject.getValue("pass").jsonPrimitive.content
        friend.enter(mapOf("pass" to pass, "key" to new), join = join)
        assertEquals("2 Siege in 3 Spielen", friend.record(new, PlayerBook.CARDS))
        friend.played(new, PlayerBook.CARDS, won = false)
        val back = Json.parseToJsonElement(friend.passJson(new)).jsonObject.getValue("pass").jsonPrimitive.content
        tv.enter(mapOf("pass" to back, "key" to new), join = join)
        assertEquals("2 Siege in 4 Spielen", tv.record(new, PlayerBook.CARDS))
        // Nonsense changes nothing.
        assertFalse(tv.learn("P\tx\nS\t\t\t\t\t\nHallo"))
    }

    @Test
    fun alucardAlwaysHasSomethingToSayWhenItMatters() {
        val talk = CardTalk(Random(1))
        CardMoment.entries.forEach { assertTrue(CardTalk.Lines.getValue(it).size >= 3, it.name) }
        repeat(20) { assertTrue('{' !in assertNotNull(talk.line(CardMoment.ARCHI, "Anna", "Ben", 4))) }
    }

    @Test
    fun jsonSurvivesStrangeNames() {
        val text = GameJson.write(mapOf("a" to "x\"\\\n<b>", "b" to listOf(1, true, null)))
        val back = Json.parseToJsonElement(text).jsonObject
        assertEquals("x\"\\\n<b>", back.getValue("a").jsonPrimitive.content)
        assertEquals(3, back.getValue("b").jsonArray.size)
    }
}

/** An iPhone forgets who it is; the same name is the same person, as long as that one is not playing. */
class NamesTest {
    @Test
    fun theSameNameKeepsItsProfile() {
        val book = PlayerBook()
        val join = { _: String, key: String, _: String -> key }
        fun key(c: Char) = c.toString().repeat(24)
        book.enter(mapOf("name" to "Larisa", "key" to key('a')), join = join)
        book.enter(mapOf("name" to "larisa ", "key" to key('b')), join = join)
        kotlin.test.assertEquals(1, book.open(emptySet()).size)
        // Two of the same name at one table stay two.
        book.enter(mapOf("name" to "Larisa", "key" to key('c')), setOf(key('b')), join)
        kotlin.test.assertEquals(emptyList(), book.open(setOf(key('b'), key('c'))))
    }
}

class PinTest {
    @Test
    fun fourDigitsOpenAProfileOnAnotherPhone() {
        val book = PlayerBook()
        val join = { _: String, key: String, _: String -> key }
        fun key(c: Char) = c.toString().repeat(24)
        kotlin.test.assertEquals(key('a'), book.enter(mapOf("name" to "Larisa", "key" to key('a'), "pin" to "1234"), join = join))
        val id = book.open(emptySet()).single().id
        // Another phone: by name or from the list, the digits are needed.
        kotlin.test.assertEquals("?$id", book.enter(mapOf("name" to "Larisa", "key" to key('b')), join = join))
        kotlin.test.assertEquals("!$id", book.enter(mapOf("profile" to id, "key" to key('b'), "pin" to "9999"), join = join))
        kotlin.test.assertEquals(key('b'), book.enter(mapOf("profile" to id, "key" to key('b'), "pin" to "1234"), join = join))
        // From now on this phone is known, and the digits survive the way to another device.
        kotlin.test.assertEquals(key('b'), book.enter(mapOf("name" to "Larisa", "key" to key('b')), join = join))
        val other = PlayerBook(book.text())
        kotlin.test.assertEquals("?$id", other.enter(mapOf("profile" to id, "key" to key('c')), join = join))
        repeat(5) { other.enter(mapOf("profile" to id, "key" to key('c'), "pin" to "0000"), join = join) }
        kotlin.test.assertEquals("!$id", other.enter(mapOf("profile" to id, "key" to key('c'), "pin" to "1234"), join = join), "too many tries")
    }
}

/** One name twice in a page's script and the phone stays blank: that happened to the cards. */
class PagesTest {
    @Test
    fun noPageHasANameTwice() {
        (PartyKinds.all.map { PartyPage.of(it) } + CardPage.html + QuizPage.html).forEach { page ->
            val names = page.substringAfter("<script>").substringBefore("</script>").lines()
                .mapNotNull { Regex("""^(?:const|let|(?:async )?function) ([A-Za-z_]\w*)""").find(it)?.groupValues?.get(1) } +
                Regex("""^const .*""", RegexOption.MULTILINE).findAll(page).flatMap { line -> Regex(""",([A-Z]{3,})=""").findAll(line.value).map { it.groupValues[1] } }
            val twice = names.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            kotlin.test.assertEquals(emptySet<String>(), twice)
        }
    }

    @Test
    fun theBestResultOfEveryGameIsKeptAndStandsOnItsList() {
        val tv = PlayerBook(device = "tv")
        val lea = tv.enter(mapOf("key" to "phonelea", "name" to "Lea")) { _, key, _ -> key }!!
        val ben = tv.enter(mapOf("key" to "phoneben", "name" to "Ben")) { _, key, _ -> key }!!
        tv.played(lea, "stack", won = false, points = 300)
        tv.played(ben, "stack", won = true, points = 500)
        tv.played(lea, "stack", won = true, points = 900)
        tv.played(lea, "stack", won = false, points = 100)
        assertEquals(listOf("Lea" to 900L, "Ben" to 500L), tv.top("stack", 5).map { it.first.name to it.second.best })
        assertTrue(tv.top("dice", 5).isEmpty())
        // Another device of the account knows the same, and nothing counts twice.
        val pc = PlayerBook(device = "pc")
        assertTrue(pc.learn(tv.text()))
        pc.learn(tv.text())
        assertEquals(3, pc.top("stack", 1).single().second.games)
        assertEquals(900L, pc.top("stack", 1).single().second.best)
        // A book from before single results were kept.
        val old = PlayerBook(tv.text().lines().joinToString("\n") { if (it.startsWith("S\t")) it.substringBeforeLast('\t') else it })
        assertEquals(500L, old.top("stack", 1).single().second.best)
    }
}
