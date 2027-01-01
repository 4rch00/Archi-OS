package com.nuvio.app.features.games

import kotlin.random.Random

// The two parts of the show that are no quiz: the bomb that is thrown around, and the finale in Alucard's castle.

internal enum class HotStage { INTRO, RUN, BOOM }

/** A quick little task; only whoever solves it may throw the bomb on. */
internal data class HotTask(val text: String, val choices: List<String>, val right: Int)

/** No two bombs of a round are the same. */
internal enum class HotMood(val title: String, val text: String, /** So many times what a bomb costs. */ val cost: Int = 1) {
    PLAIN("Die Klassische", "Tickt, qualmt, hat schlechte Laune."),
    FAT("Die Fette", "Sie kostet das Doppelte!", 2),
    NERVOUS("Die Nervöse", "Sie geht viel früher hoch als sonst."),
    GOLD("Die Goldene", "Jeder Wurf bringt 150 Punkte.");

    companion object { const val TIP = 150 }
}

internal data class HotBomb(
    val stage: HotStage = HotStage.INTRO,
    val holder: String,
    /** Who threw it last; it does not go straight back when there are others. */
    val from: String? = null,
    val task: HotTask,
    /** Counts every step, so a tap that comes too late does nothing. */
    val turn: Int = 0,
    /** A wrong answer costs a moment. */
    val lockedUntil: Long = 0L,
    val passes: Int = 0,
    val lost: Int = 0,
    /** Which bomb of the round this is, from 1 on. */
    val lap: Int = 1,
    val mood: HotMood = HotMood.PLAIN,
) {
    fun targets(players: List<QuizPlayer>): List<QuizPlayer> {
        val others = players.filter { it.id != holder && !it.out }
        return others.filter { it.id != from }.ifEmpty { others }
    }
}

internal object HotTasks {
    /** What belongs together, and what only looks as if it did. */
    private val groups = listOf(
        "Welche Stadt ist keine Hauptstadt?" to ("Wien,Rom,Madrid,Oslo,Bern,Ankara,Canberra,Ottawa,Prag,Lissabon,Warschau,Budapest" to "Istanbul,Sydney,Zürich,Mailand,Barcelona,New York,Toronto,Rio de Janeiro,Hamburg,Krakau"),
        "Was ist kein Säugetier?" to ("Delfin,Fledermaus,Wal,Igel,Robbe,Schnabeltier,Biber,Känguru" to "Hai,Pinguin,Krokodil,Schildkröte,Rochen,Strauß,Frosch,Seepferdchen"),
        "Was ist kein Planet?" to ("Merkur,Venus,Mars,Jupiter,Saturn,Uranus,Neptun" to "Pluto,Titan,Europa,Ganymed,Sirius,Io,Ceres"),
        "Welches Land liegt nicht in Europa?" to ("Island,Malta,Albanien,Estland,Slowenien,Moldau,Portugal,Lettland" to "Marokko,Israel,Tunesien,Jordanien,Libanon,Usbekistan,Uruguay,Nepal"),
        "Was ist kein Saiteninstrument?" to ("Geige,Harfe,Cello,Banjo,Laute,Gitarre,Zither,Mandoline" to "Oboe,Fagott,Triangel,Posaune,Klarinette,Xylofon,Tuba"),
        "Was ist kein Metall?" to ("Eisen,Gold,Zink,Kupfer,Quecksilber,Nickel,Titan,Blei" to "Schwefel,Kohlenstoff,Helium,Jod,Phosphor,Neon"),
        "Welche Zahl ist keine Primzahl?" to ("11,13,17,19,23,29,31,37,41,43,47,53" to "21,27,33,39,49,51,57,63,69,87,91"),
        "Was ist kein Obst?" to ("Apfel,Birne,Marille,Kirsche,Mango,Traube,Pfirsich" to "Karotte,Radieschen,Kohlrabi,Spinat,Sellerie,Brokkoli"),
        "Was ist keine Farbe?" to ("Türkis,Magenta,Ocker,Purpur,Beige,Violett,Azur" to "Tacker,Morse,Kobold,Saturn,Lasur,Fresko"),
        "Was gehört nicht in die Küche?" to ("Schneebesen,Kochlöffel,Reibe,Nudelholz,Pfanne,Sieb" to "Schraubenzieher,Wasserwaage,Rechen,Bohrer,Lötkolben"),
        "Wer ist kein Musiker?" to ("Falco,Elton John,Freddie Mercury,Udo Jürgens,David Bowie,Adele" to "Albert Einstein,Pablo Picasso,Niki Lauda,Roger Federer,Neil Armstrong"),
        "Was ist kein Kartenspiel?" to ("Poker,Schnapsen,Tarock,Bridge,Rommé,Skat,Uno" to "Schach,Mikado,Dame,Roulette,Domino,Kegeln"),
        "Was kann nicht fliegen?" to ("Schwalbe,Biene,Hubschrauber,Drache,Adler,Libelle" to "Strauß,Pinguin,Igel,Traktor,Maulwurf"),
        "Was ist kein Käse?" to ("Gouda,Brie,Emmentaler,Feta,Parmesan,Camembert" to "Salami,Baguette,Focaccia,Pesto,Hummus"),
        "Was ist kein Fluss?" to ("Donau,Rhein,Elbe,Themse,Nil,Wolga,Mur" to "Bodensee,Ortler,Sahara,Adria,Kreta"),
        "Was liegt nicht am Meer?" to ("Lissabon,Kopenhagen,Athen,Neapel,Marseille,Barcelona,Helsinki" to "Madrid,Paris,Prag,Mailand,München,Budapest,Zürich"),
    ).map { (text, both) -> Triple(text, both.first.split(','), both.second.split(',')) }

    /** Right first. */
    private val spelling = listOf(
        "Rhythmus,Rythmus,Rhytmus", "Standard,Standart,Standartt", "Terrasse,Terasse,Terrase", "Karussell,Karusell,Karrussell", "Akquise,Aquise,Akkquise", "Reflexion,Reflektion,Reflecktion",
        "Satellit,Sattelit,Satelit", "nämlich,nähmlich,nemlich", "Voraussetzung,Vorraussetzung,Vorausetzung", "Dilettant,Dilletant,Diletant", "Portemonnaie,Portmonaie,Portemonaie", "seit gestern,seid gestern,seitt gestern",
        "Gelatine,Gellatine,Gelantine", "Galerie,Gallerie,Galleri", "Ingenieur,Ingeneur,Ingenör", "Libyen,Lybien,Libien",
    ).map { it.split(',') }

    private val words = "REGAL,LAMPE,WINTER,BUTTER,KERZE,SCHLOSS,VAMPIR,MONSTER,GITARRE,PINGUIN,KAFFEE,TOMATE,RAKETE,BANANE,FLASCHE,KNOCHEN".split(',')

    /** Short ones from the big tables: a thing, and three answers. */
    private val tables by lazy { QuizFacts.tables.filter { t -> t.level < 3 && t.ask.length < 48 && t.pairs.map { it.second }.distinct().size > 4 && t.pairs.all { it.first.length < 22 && it.second.length < 20 } } }

    /** One sum in ten is enough; the rest is about knowing and seeing. */
    fun next(random: Random): HotTask = when (if (random.nextInt(10) == 0) random.nextInt(4) else 4 + random.nextInt(6)) {
        8, 9 -> {
            val table = QuizWheel.any(tables, random, QuizWheel::of)
            val (thing, right) = table.pairs.random(random)
            // Something that belongs to the same thing would be right as well.
            val also = table.pairs.filter { it.first == thing }.map { it.second }.toSet()
            val shown = (table.pairs.map { it.second }.distinct().filter { it !in also }.shuffled(random).take(2) + right).shuffled(random)
            HotTask(table.ask.replace("%", thing), shown, shown.indexOf(right))
        }
        0 -> {
            val a = 6 + random.nextInt(8)
            val b = 6 + random.nextInt(4)
            number("$a × $b = ?", a * b, listOf(-a, a, -b, b, -10, 10), random)
        }
        1 -> {
            val a = 26 + random.nextInt(64)
            val b = 17 + random.nextInt(60)
            number("$a + $b = ?", a + b, listOf(-10, 10, -1, 1, -11, 9), random)
        }
        2 -> {
            val b = 17 + random.nextInt(50)
            val rest = 14 + random.nextInt(50)
            number("${b + rest} − $b = ?", rest, listOf(-10, 10, -2, 2, -1, 1), random)
        }
        3 -> {
            // Three little sums whose results lie close together.
            val base = 24 + random.nextInt(40)
            val three = listOf(base, base + 1 + random.nextInt(3), base - 1 - random.nextInt(3)).map { sum -> (7 + random.nextInt(12)).let { "$it + ${sum - it}" to sum } }.shuffled(random)
            HotTask("Was ist am meisten?", three.map { it.first }, three.indices.maxBy { three[it].second })
        }
        4 -> spelling.random(random).let { all -> all.shuffled(random).let { HotTask("Was ist richtig geschrieben?", it, it.indexOf(all[0])) } }
        5 -> {
            val word = words.random(random)
            val back = word.reversed()
            // The same letters, two neighbours in the middle exchanged.
            val wrong = (1 until word.length - 2).filter { back[it] != back[it + 1] }.shuffled(random).take(2).map { i -> back.toCharArray().also { c -> c[i] = back[i + 1]; c[i + 1] = back[i] }.concatToString() }
            val shown = (wrong + back).shuffled(random)
            HotTask("$word rückwärts?", shown, shown.indexOf(back))
        }
        else -> {
            val (text, belongs, odd) = groups.random(random)
            val one = odd.random(random)
            val shown = (belongs.shuffled(random).take(2) + one).shuffled(random)
            HotTask(text, shown, shown.indexOf(one))
        }
    }

    private fun number(text: String, right: Int, off: List<Int>, random: Random): HotTask {
        val shown = (off.distinct().shuffled(random).map { right + it }.filter { it >= 0 }.take(2) + right).shuffled(random)
        return HotTask(text, shown.map { "$it" }, shown.indexOf(right))
    }
}

/** Two of these are dealt to everybody at the start; each works once, on an ordinary question, before the own answer. */
internal enum class QuizJoker(val icon: String, val title: String, val text: String, val needsTarget: Boolean = false, /** Only there to get on somebody's nerves: what it does, it does to the phone of the victim, and only for a few seconds. */ val prank: Boolean = false) {
    HALF("⚖️", "50:50", "Zwei falsche Antworten verschwinden bei dir."),
    KICK("🚫", "Rauswurf", "Ein Gegner darf diese Frage nicht beantworten. Aber liegst du selbst falsch, setzt du die nächste aus.", true),
    DOUBLE("✌️", "Verdoppeln", "Liegst du richtig, zählen deine Punkte doppelt."),
    CHANCE("🍀", "Zweite Chance", "Ist deine erste Antwort falsch, darfst du noch einmal."),
    SPY("👀", "Spion", "Du siehst, was die anderen antippen."),
    THIEF("🦝", "Taschendieb", "Hat dein Opfer recht, gehört die Hälfte seiner Punkte dir.", true),
    FOG("🌫️", "Nebel", "Beim Opfer verschwinden die Antworten im Nebel. Er lichtet sich nur langsam.", true, true),
    FLIP("🙃", "Kopfstand", "Das Handy vom Opfer steht plötzlich auf dem Kopf.", true, true),
    MIX("🌀", "Kuddelmuddel", "Beim Opfer tauschen die Antworten ständig die Plätze.", true, true),
    GUM("🍬", "Kaugummi", "Beim Opfer kleben die Knöpfe: Vier Sekunden lang geht gar nichts.", true, true),
    ANTS("🐜", "Ameisen", "Beim Opfer werden die Antworten winzig und krabbeln davon.", true, true),
    BABBLE("🗣️", "Dazwischenquatscher", "Dem Opfer quatscht dauernd jemand dazwischen, mitten ins Bild.", true, true);

    companion object {
        val helpers = entries.filter { !it.prank }
        val pranks = entries.filter { it.prank }
    }
}

/** A joker that was played on this question. [hidden]: answers that are gone for this player. */
internal data class PlayedJoker(val joker: QuizJoker, val target: String? = null, val hidden: Set<Int> = emptySet())

/** READ: the question stands there, but nobody may press yet. */
internal enum class BuzzStage { READ, OPEN, ANSWER, SHOW }

/** The real buzzer: whoever presses first answers alone. Wrong costs points, and the others may press again. */
internal data class Buzz(
    val question: QuizQuestion,
    val answers: List<String>,
    /** Which question of the round, from 1 on. */
    val step: Int = 1,
    val stage: BuzzStage = BuzzStage.OPEN,
    val holder: String? = null,
    /** Everybody who guessed wrong at this question: they sit out the next one too. */
    val wrong: Set<String> = emptySet(),
    /** Not allowed to press now. */
    val locked: Set<String> = emptySet(),
    val picked: Int = -1,
    val gained: Int = 0,
    /** Counts every change, so a tap that comes too late does nothing. */
    val turn: Int = 0,
    /** Since when it may be pressed, and who has to wait a moment longer. */
    val openedAt: Long = 0L,
    val waits: Map<String, Long> = emptyMap(),
    /** Pressed before they were allowed to. */
    val early: Set<String> = emptySet(),
) {
    val right: Int get() = answers.indexOf(question.right)
}

internal enum class CastleStage { INTRO, SHOW, CHOOSE, DONE }

internal enum class CastleFind(val icon: String) { TREASURE("💰"), MOON("🌙"), MIRROR("🪞"), ALUCARD("🧛"), CHAMBER("👑") }

/**
 * The finale. Everybody walks through the castle together and decides in secret after every room: out with the
 * loot, or deeper in, where there is more, and where Alucard wakes up sooner or later.
 */
internal data class Castle(
    val stage: CastleStage = CastleStage.INTRO,
    /** From 1 on. */
    val room: Int = 0,
    /** What the first room is worth; the others are worth more and more. */
    val unit: Int,
    val inside: Set<String>,
    val loot: Map<String, Int> = emptyMap(),
    /** true: deeper in. Nobody sees it before all have chosen. */
    val choice: Map<String, Boolean> = emptyMap(),
    /** What was behind the doors so far. */
    val found: List<CastleFind> = emptyList(),
    /** What just happened, in one sentence. */
    val text: String = "",
    /** Who got out before this room. */
    val left: Set<String> = emptySet(),
    /** Won or lost in here all in all. */
    val gain: Map<String, Int> = emptyMap(),
    /** Whoever led into the castle gets away with a black eye once. */
    val shield: String? = null,
) {
    fun worth(room: Int): Int = if (room >= ROOMS) unit * 10 else unit * room

    companion object {
        const val ROOMS = 7
        /** How likely Alucard waits behind the door, in percent; the first room is safe. */
        val DANGER = listOf(0, 0, 15, 25, 35, 45, 55, 60)
    }
}
