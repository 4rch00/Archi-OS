package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class CardMoment { START, SKIP, TURN, TWO, WISH, ARCHI, BITE, MANY, CALL, CAUGHT, ROUND, WINNER }

/** What Alucard has to say. {a}: who did it, {b}: whom it hits, {n}: how many cards. */
internal class CardTalk(private val random: Random) {
    private val last = HashMap<CardMoment, Int>()

    /** Not every little thing is worth a word; what matters always is. */
    fun line(moment: CardMoment, a: String, b: String = "", number: Int = 0): String? {
        val seldom = moment == CardMoment.SKIP || moment == CardMoment.TURN || moment == CardMoment.TWO || moment == CardMoment.WISH
        if (seldom && random.nextInt(3) > 0) return null
        val lines = Lines.getValue(moment)
        var at = random.nextInt(lines.size)
        if (at == last[moment]) at = (at + 1) % lines.size
        last[moment] = at
        return lines[at].replace("{a}", a).replace("{b}", b).replace("{n}", "$number")
    }

    companion object {
        val Lines: Map<CardMoment, List<String>> = mapOf(
            CardMoment.START to listOf(
                "Willkommen am Tisch. {a} beginnt. Ich habe Zeit, ich bin schon tot.",
                "Karten auf den Tisch, Hälse frei. {a} fängt an.",
                "{a} beginnt. Möge der Bessere gewinnen. Also ich.",
            ),
            CardMoment.SKIP to listOf("{b}, setz dich. Ach so, du sitzt ja schon.", "{b} macht Pause. Fällt gar nicht auf.", "{b} setzt aus. Kenne ich von meinem Puls."),
            CardMoment.TURN to listOf("Alles retour! {a} findet den Ausgang nicht.", "Andersrum. Wie mein Name.", "Kehrtwende. {a} fährt sicher auch so Auto."),
            CardMoment.TWO to listOf("{b}, greif zu, es ist genug für alle da.", "Zwei für {b}. Man gönnt sich ja sonst nichts.", "{b} sammelt. Schönes Hobby."),
            CardMoment.WISH to listOf("{a} wünscht sich was. Ist denn schon Weihnachten?", "Wünschen darf man sich alles, {a}.", "{a} hat einen Plan. Oder einfach nichts anderes."),
            CardMoment.ARCHI to listOf(
                "{b}, du hast die Arch-i-Karte gezogen. {n} Stück, bitte sehr!",
                "Autsch! {b}, das war Absicht. Von {a}. Merk dir das.",
                "Die Arch-i-Karte! Freundschaft mit {a}: beendet.",
                "{n} Karten für {b}. Ich habe schon Särge gesehen, die leichter waren.",
            ),
            CardMoment.BITE to listOf(
                "Mahlzeit! Einmal beißen, alle zahlen.",
                "Ein kleiner Biss für mich, eine Karte für euch.",
                "Danke, {a}. Ich hatte schon Durst.",
            ),
            CardMoment.MANY to listOf("{a} zieht {n}. Brauchst du einen Rucksack?", "{n} Karten! {a} baut sich ein Haus.", "{a} hat jetzt mehr Karten als ich Jahrhunderte."),
            CardMoment.CALL to listOf("{a} hat nur noch eine. Tut doch was!", "Archi! Hört ihr das? {a} meint es ernst.", "Eine Karte noch. Ich rieche Angst, aber nicht bei {a}."),
            CardMoment.CAUGHT to listOf(
                "Erwischt! {a}, das kostet zwei.",
                "{a}, der Mund ist nicht nur zum Trinken da. Zwei Karten!",
                "{b} hat aufgepasst, {a} nicht. Zwei Karten, danke, der Nächste.",
            ),
            CardMoment.ROUND to listOf(
                "Runde für {a}. {b} sitzt noch da und sortiert.",
                "{a} ist fertig. {b} auch, aber anders.",
                "{a} gewinnt die Runde. {b}, du fängst wenigstens die nächste an.",
            ),
            CardMoment.WINNER to listOf(
                "{a} gewinnt! {b} hat heute wirklich die Arch-i-Karte gezogen.",
                "Verneigt euch vor {a}! Und {b}: Kopf hoch, sonst sieht man den Hals so.",
                "Sieg für {a}. Ich gehe jetzt wieder in den Sarg. {b} kann mitkommen.",
            ),
        )
    }
}
