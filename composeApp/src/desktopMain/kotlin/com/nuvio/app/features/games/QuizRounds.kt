package com.nuvio.app.features.games

import kotlin.random.Random

/* What is asked in the rounds that are no ordinary questions. */

internal enum class SprintStage { INTRO, RUN, SHOW }

internal data class Claim(val topic: String, val text: String, val holds: Boolean)

/** The race: true or false, one claim after the other, as many as somebody gets through. */
internal data class Sprint(
    val claims: List<Claim>,
    val stage: SprintStage = SprintStage.INTRO,
    /** Everybody's answers so far: right or wrong. */
    val done: Map<String, List<Boolean>> = emptyMap(),
) {
    fun right(id: String): Int = done[id].orEmpty().count { it }
    fun wrong(id: String): Int = done[id].orEmpty().count { !it }

    /** A wrong one costs as much as a right one brings, so tapping blindly leads nowhere. */
    fun points(id: String): Int = ((right(id) - wrong(id)) * EACH).coerceAtLeast(0)

    companion object {
        const val EACH = 100
    }
}

internal object QuizClaims {
    /** Half of them are true. No fact comes twice. */
    fun next(count: Int, categories: Set<String>, random: Random): List<Claim> {
        val fitting = QuizFacts.tables.filter { (categories.isEmpty() || it.category in categories) && it.pairs.map { p -> p.second }.distinct().size > 3 }
        val facts = fitting.ifEmpty { QuizFacts.tables }.flatMap { table -> table.pairs.filter { it.first.length + it.second.length < 48 }.map { table to it } }
        return QuizWheel(random).deal(facts.shuffled(random), count) { QuizWheel.of(it.first) }.map { (table, pair) ->
            val holds = random.nextBoolean()
            // Never something that is true after all.
            val known = QuizFacts.tables.filter { it.family == table.family }.flatMap { it.pairs }.filter { it.first == pair.first }.map { it.second }
            val value = if (holds) pair.second else table.pairs.map { it.second }.distinct().filter { it !in known }.random(random)
            Claim(table.family, "${pair.first} → $value", holds)
        }
    }
}

/** About the people in the room. Nothing here is meant to hurt anybody. */
internal object QuizPolls {
    val all = listOf(
        "Wer von euch würde bei einem Zombie-Angriff als Erster stolpern?", "Wer von euch hat sicher schon einmal einem Tier zu Weihnachten gratuliert?",
        "Wer von euch schaut beim Kochen nur zu und gibt trotzdem Tipps?", "Wer von euch würde sich im eigenen Supermarkt verlaufen?",
        "Wer von euch hat die meisten ungelesenen Nachrichten?", "Wer von euch antwortet „Bin gleich da“ und steht noch unter der Dusche?",
        "Wer von euch würde ein Geheimnis keine zehn Minuten behalten?", "Wer von euch schläft beim Film als Erster ein?",
        "Wer von euch hätte im Mittelalter keine Woche überlebt?", "Wer von euch würde mit dem Navi diskutieren?",
        "Wer von euch isst heimlich das letzte Stück und sagt nichts?", "Wer von euch könnte einen Bären streicheln wollen?",
        "Wer von euch hat zu Hause eine Lade voller Kabel, die keiner braucht?", "Wer von euch würde im Horrorfilm in den Keller gehen?",
        "Wer von euch singt im Auto am lautesten?", "Wer von euch verliert beim Spielen am schlechtesten?",
        "Wer von euch würde für ein gutes Schnitzel durch die ganze Stadt fahren?", "Wer von euch hat am ehesten ein geheimes Talent?",
        "Wer von euch redet mit Pflanzen?", "Wer von euch kommt sogar zur eigenen Feier zu spät?",
        "Wer von euch würde beim Verstecken vergessen werden?", "Wer von euch schaut sich selbst beim Videoanruf an?",
        "Wer von euch hat den Hausverstand am seltensten dabei?", "Wer von euch würde im Lotto gewinnen und den Schein verlieren?",
        "Wer von euch liest nie eine Anleitung und hat am Ende Schrauben übrig?", "Wer von euch wäre der beste Schurke in einem Film?",
        "Wer von euch googelt nach dem Spiel heimlich alle Antworten?", "Wer von euch würde mit Alucard ein Bier trinken gehen?",
        "Wer von euch lacht über die eigenen Witze am meisten?", "Wer von euch könnte einen Tag ohne Handy nicht überstehen?",
        "Wer von euch würde einen Streit mit einer Tür verlieren?", "Wer von euch bestellt nichts und isst dann bei den anderen mit?",
        "Wer von euch würde als Geist einfach weiter auf dem Sofa sitzen?", "Wer von euch hat das ordentlichste Zuhause, aber nur, wenn Besuch kommt?",
        "Wer von euch winkt zurück, obwohl jemand anderer gemeint war?", "Wer von euch sagt „nur eine Folge“ und schaut die ganze Staffel?",
        "Wer von euch würde im Weltall als Erster fragen, wann es Essen gibt?", "Wer von euch hätte gern einen Butler, wäre aber zu höflich für ihn?",
        "Wer von euch würde bei einer Schatzsuche die Karte verkehrt halten?", "Wer von euch ist heute hier nur wegen der Snacks?",
    )

    fun next(used: MutableSet<String>, random: Random): String {
        fun mark(text: String) = Integer.toHexString(text.hashCode())
        if (all.all { mark(it) in used }) used.removeAll(all.map(::mark).toSet())
        return all.filter { mark(it) !in used }.random(random).also { used += mark(it) }
    }
}

/** The question as it looks through the fog: [part] of its letters are there already. The phones do the same. */
internal fun foggy(text: String, part: Float): String =
    text.mapIndexed { i, c -> if (c == ' ' || (i * 37 + 11) % 100 < part * 100) c else '•' }.joinToString("")

/** The fog is gone after this part of the time. */
internal const val FOG_CLEARS = 0.7f

/** Things of one kind with a number each, for larger or smaller. */
internal class QuizScale(val text: String, val more: String, val less: String, private val unit: String, values: String) {
    val items: List<Pair<String, Double>> = values.split(';').map { it.substringBefore('=').trim() to it.substringAfter('=').trim().toDouble() }

    fun written(value: Double): String {
        // A year stands as it is, everything else with points and commas.
        if (unit.isEmpty()) return value.toLong().toString()
        val number = if (value % 1.0 == 0.0) String.format(java.util.Locale.GERMANY, "%,d", value.toLong()) else String.format(java.util.Locale.GERMANY, "%,.1f", value)
        return "$number $unit"
    }
}

internal object QuizScales {
    val all = listOf(
        QuizScale("Wie hoch ist der Berg?", "höher", "niedriger", "m", "Mount Everest=8849; K2=8611; Aconcagua=6961; Denali=6190; Kilimandscharo=5895; Elbrus=5642; Mont Blanc=4806; Großglockner=3798; Fuji=3776; Teide=3715; Zugspitze=2962; Olymp=2918; Triglav=2864; Vesuv=1281"),
        QuizScale("Wie hoch ist das Bauwerk?", "höher", "niedriger", "m", "Burj Khalifa=828; Eiffelturm=330; Empire State Building=443; Kölner Dom=157; Stephansdom=136; Berliner Fernsehturm=368; Donauturm=252; Freiheitsstatue mit Sockel=93; Big Ben=96; Cheops-Pyramide heute=139; Schiefer Turm von Pisa=57; Wiener Riesenrad=65"),
        QuizScale("Wie groß ist das Land?", "größer", "kleiner", "km²", "Russland=17098246; Kanada=9984670; Brasilien=8515767; Australien=7692024; Indien=3287263; Argentinien=2780400; Mexiko=1964375; Ägypten=1002450; Frankreich ohne Übersee=543940; Spanien=505990; Schweden=447425; Deutschland=357588; Italien=302073; Österreich=83879; Schweiz=41285; Slowenien=20273; Luxemburg=2586; Malta=316"),
        QuizScale("Wann kam der Film ins Kino?", "später", "früher", "", "Casablanca=1942; Psycho=1960; Der Pate=1972; Der weiße Hai=1975; Krieg der Sterne=1977; Alien=1979; E.T.=1982; Zurück in die Zukunft=1985; Dirty Dancing=1987; Pretty Woman=1990; Jurassic Park=1993; Pulp Fiction=1994; Titanic=1997; Matrix=1999; Shrek=2001; Findet Nemo=2003; Avatar=2009; Inception=2010; The Avengers=2012; Die Eiskönigin=2013; Joker=2019; Barbie=2023"),
        QuizScale("Seit wann gibt es das?", "später", "früher", "", "Telefon von Bell=1876; Auto von Carl Benz=1885; Coca-Cola=1886; Motorflug der Brüder Wright=1903; Computer Zuse Z3=1941; LEGO-Stein mit Noppen von heute=1958; Compact Disc=1982; Game Boy=1989; World Wide Web für alle=1993; Google=1998; Wikipedia=2001; Facebook=2004; YouTube=2005; iPhone=2007; WhatsApp=2009; Instagram=2010; ChatGPT=2022"),
        QuizScale("Wie schnell wird das Tier höchstens?", "schneller", "langsamer", "km/h", "Wanderfalke im Sturzflug=320; Gepard=110; Löwe=80; Strauß=70; Feldhase=75; Fuchs=55; Elefant=40; Hauskatze=48; Usain Bolt=44.7; Eichhörnchen=20; Hausmaus=12"),
        QuizScale("Wie weit ist es von Wien, Luftlinie?", "weiter", "näher", "km", "Bratislava=55; Graz=145; Salzburg=251; Prag=252; Budapest=214; München=355; Zagreb=268; Berlin=524; Rom=765; Paris=1034; London=1236; Madrid=1810; Kairo=2360; New York=6810; Tokio=9130; Sydney=15960"),
        QuizScale("Wie lang ist der Fluss?", "länger", "kürzer", "km", "Nil=6650; Jangtse=6300; Mississippi=3766; Wolga=3530; Donau=2850; Rhein=1233; Elbe=1094; Mur=464; Themse=346; Inn=517; Salzach=225; Wienfluss=34"),
        QuizScale("Wie weit ist der Planet von der Sonne weg?", "weiter", "näher", "Mio. km", "Merkur=58; Venus=108; Erde=150; Mars=228; Jupiter=778; Saturn=1430; Uranus=2870; Neptun=4500"),
        QuizScale("Wann kam das Spiel heraus?", "später", "früher", "", "Pong=1972; Space Invaders=1978; Pac-Man=1980; Super Mario Bros.=1985; Sonic the Hedgehog=1991; Doom=1993; Tomb Raider=1996; Half-Life=1998; Die Sims=2000; World of Warcraft=2004; Minecraft=2011; GTA V=2013; Fortnite=2017; Elden Ring=2022"),
        QuizScale("Aus welchem Jahr ist der Song?", "später", "früher", "", "Satisfaction von den Rolling Stones=1965; Imagine von John Lennon=1971; Bohemian Rhapsody=1975; Dancing Queen=1976; Last Christmas=1984; Rock Me Amadeus=1985; Smells Like Teen Spirit=1991; Wonderwall=1995; Lose Yourself=2002; Umbrella=2007; Poker Face=2008; Rolling in the Deep=2010; Gangnam Style=2012; Shape of You=2017; Blinding Lights=2019"),
        QuizScale("Wie lange ist das Tier ungefähr trächtig?", "länger", "kürzer", "Tage", "Hamster=16; Maus=20; Kaninchen=31; Hund=63; Katze=65; Löwe=110; Schwein=114; Schaf=150; Kuh=283; Pferd=336; Giraffe=450; Elefant=660"),
        QuizScale("Seit wann gibt es die Marke?", "später", "früher", "", "Nintendo=1889; Ford=1903; BMW=1916; Disney=1923; Ferrari=1947; adidas=1949; Microsoft=1975; Apple=1976; Red Bull=1984; Amazon=1994; Netflix=1997; Tesla=2003; Spotify=2006"),
    )
}
