package com.nuvio.app.features.games

import kotlin.random.Random

/** How the show's host talks. */
internal enum class QuizTone(val label: String) { NICE("Brav"), CHEEKY("Frech"), MERCILESS("Gnadenlos"), BRUTAL("Vernichtend"), SAVAGE("Asozial") }

/** What the host reacts to. PERSONAL goes to one phone only. */
internal enum class QuizMoment { JOIN, START, LAST_QUESTION, ALL_RIGHT, ALL_WRONG, ONLY_ONE_RIGHT, WRONG, SLOW, STREAK, PRAISE, PERSONAL, NEW_LEADER, LAST_PLACE, PAUSE, BACK, WINNER, LOSER }

internal enum class QuizExtraMoment { BOMB, BOOM, CASTLE, AWAKE, MIRROR, THEFT, FINALE, CAUGHT, BROKE, PERFECT, CLUELESS, POLL, SPRINT, UNLUCKY, DROPPED }

/**
 * The host's lines. He teases about answers, speed and places in the table, never about looks,
 * origin, faith, love life or anything else a person is.
 * "{a}" is the person it is about, "{b}" another one, "{r}" the right answer.
 */
internal class QuizMaster(private val random: Random = Random.Default, before: String = "", private val remember: (String) -> Unit = {}) {
    /** Fingerprints of what was said, the latest last. */
    private val lately = ArrayDeque(before.split(',').filter { it.isNotEmpty() })
    private fun mark(line: String) = Integer.toHexString(line.hashCode())

    /** Everything once before anything comes again, and then what was said longest ago. */
    private fun rested(lines: List<String>): List<String> =
        lines.filter { mark(it) !in lately }.ifEmpty { lines.sortedBy { lately.lastIndexOf(mark(it)) }.take((lines.size / 2).coerceAtLeast(1)) }

    /** His own lines, and those of the one a bit milder: twice as many before anything comes again. */
    private fun voices(tone: QuizTone): List<QuizTone> = if (tone == QuizTone.SAVAGE) listOf(tone) else listOfNotNull(tone, QuizTone.entries.getOrNull(tone.ordinal - 1)?.takeIf { it != QuizTone.NICE })

    private fun chosen(lines: List<String>): String = rested(lines).random(random).also {
        lately += mark(it)
        while (lately.size > 700) lately.removeFirst()
        remember(lately.joinToString(","))
    }

    fun line(moment: QuizMoment, tone: QuizTone, a: String = "", b: String = "", right: String = ""): String {
        return chosen(voices(tone).flatMap { Lines.getValue(it)[moment].orEmpty() + QuizLines.more(moment, it) }.ifEmpty { Lines.getValue(QuizTone.CHEEKY).getValue(moment) }).replace("{a}", a).replace("{b}", b).replace("{r}", right)
    }

    /**
     * What he says to single people, one after the other on the big screen: the two hardest tones to
     * everybody who was wrong, the others only when nobody knew it. Whoever had to listen least comes first.
     * [phones]: there is no big screen, so everybody reads it alone; then there is a compliment now and then too.
     */
    fun remarks(view: QuizView, tone: QuizTone, phones: Boolean = true): Map<String, String> {
        val all = about(view, tone)
        if (phones) return all
        if (view.nobodyKnew || tone >= QuizTone.BRUTAL) {
            val wrong = all.keys.filter { id -> view.players.any { it.id == id && it.choice != view.rightChoice } }.shuffled(random).sortedBy { heard[it] ?: 0 }.take(MOST)
            wrong.forEach { heard.merge(it, 1, Int::plus) }
            return wrong.associateWith(all::getValue)
        }
        return emptyMap()
    }

    /** How often everybody was spoken to. */
    private val heard = HashMap<String, Int>()

    private fun about(view: QuizView, tone: QuizTone): Map<String, String> {
        val people = view.players.filter { !it.out }
        if (tone >= QuizTone.BRUTAL && view.task == null && view.estimate == null && !view.voting) {
            val lost = people.filter { p -> !p.bot && (if (view.duel == null) p.choice != view.rightChoice && p.choice != QuizGame.PASS else view.duel.winner != null && p.id in view.duel && p.id != view.duel.winner) }
            if (lost.isNotEmpty()) return lost.associate { it.id to line(QuizMoment.PERSONAL, tone, it.name) }
        }
        if (view.nobodyKnew) return people.associate { it.id to line(QuizMoment.PERSONAL, tone, it.name) }
        return people.filter { it.choice == view.rightChoice && random.nextInt(3) == 0 }.associate { it.id to line(QuizMoment.PRAISE, tone, it.name) }
    }

    /** Just so, about somebody or nobody. */
    fun chat(view: QuizView, tone: QuizTone): String {
        val people = view.players.filter { !it.out && !it.bot }
        val name = people.randomOrNull(random)?.name
        val other = people.filter { it.name != name }.randomOrNull(random)?.name
        return chosen((if (tone == QuizTone.SAVAGE) QuizSavage.chat else QuizLines.chat(tone)).filter { (name != null || "{a}" !in it) && (other != null || "{b}" !in it) }).replace("{a}", name.orEmpty()).replace("{b}", other.orEmpty())
    }

    /** For the parts of the show that are no quiz. */
    fun extra(moment: QuizExtraMoment, tone: QuizTone, name: String = ""): String {
        val lines = ExtraLines.getValue(moment)
        val own = if (tone == QuizTone.SAVAGE) QuizSavage.extra[moment].orEmpty() else emptyList()
        return chosen(own.ifEmpty { voices(tone).flatMap { lines[it].orEmpty() }.ifEmpty { lines.getValue(QuizTone.MERCILESS) } }).replace("{a}", name)
    }

    /** What is worth saying about a question that was just answered; the rarest thing wins. */
    fun afterQuestion(before: QuizView?, view: QuizView, tone: QuizTone): String? {
        val people = view.players.filter { !it.out }
        if (people.isEmpty()) return null
        fun pick(lines: List<String>, name: String) = chosen(lines).replace("{a}", name)
        if (view.special == QuizSpecial.STAGE || view.special == QuizSpecial.MINORITY) return null
        if (view.special == QuizSpecial.POLL) return view.choices.getOrNull(view.rightChoice ?: -1)?.let { extra(QuizExtraMoment.POLL, tone, it.substringAfter(' ')) }
        view.duel?.let { d ->
            val winner = people.firstOrNull { it.id == d.winner } ?: return null
            val loser = people.firstOrNull { it.id in d && it.id != d.winner } ?: return null
            return pick(DuelLines[tone] ?: DuelLines.getValue(if (tone == QuizTone.SAVAGE) QuizTone.BRUTAL else QuizTone.MERCILESS), loser.name).replace("{b}", winner.name)
        }
        view.trap?.let { trap -> people.filter { it.choice == trap }.randomOrNull(random)?.let { return pick(TrapLines[tone] ?: TrapLines.getValue(if (tone == QuizTone.SAVAGE) QuizTone.BRUTAL else QuizTone.MERCILESS), it.name) } }
        if (view.task != null) return people.firstOrNull { it.choice == view.rightChoice }?.let { extra(QuizExtraMoment.PERFECT, tone, it.name) }
            ?: people.filter { !it.bot }.minByOrNull { it.lastPoints }?.let { extra(QuizExtraMoment.CLUELESS, tone, it.name) }
        if (view.estimate != null) return people.firstOrNull { it.choice == view.rightChoice }?.let { pick(GuessLines[tone] ?: GuessLines.getValue(QuizTone.MERCILESS), it.name) }
        val right = view.rightChoice?.let { view.choices.getOrNull(it) }.orEmpty()
        val hit = people.filter { it.choice == view.rightChoice }
        val missed = people.filter { it.choice != null && it.choice != QuizGame.PASS && it.choice != view.rightChoice }
        val slow = people.filter { it.choice == null }
        fun one(from: List<QuizPlayer>) = from[random.nextInt(from.size)].name
        val leader = view.ranking.firstOrNull()?.takeIf { it.score > 0 }
        val ledBefore = before?.ranking?.firstOrNull()?.takeIf { it.score > 0 }
        val hot = hit.filter { it.streak >= 3 }
        val last = view.ranking.last()
        val options = buildList {
            if (hit.size == people.size && people.size > 1) add(QuizMoment.ALL_RIGHT to "")
            if (hit.isEmpty() && people.size > 1) add(QuizMoment.ALL_WRONG to "")
            if (hit.size == 1 && people.size > 2) add(QuizMoment.ONLY_ONE_RIGHT to hit[0].name)
            if (leader != null && ledBefore != null && leader.id != ledBefore.id) add(QuizMoment.NEW_LEADER to leader.name)
            if (hot.isNotEmpty()) add(QuizMoment.STREAK to one(hot))
        }
        val (moment, name) = when {
            options.isNotEmpty() -> options[random.nextInt(options.size)]
            // Now and then a kind word, or what he takes for one.
            hit.isNotEmpty() && random.nextInt(3) == 0 -> QuizMoment.PRAISE to one(hit)
            // Now and then he thinks of something else.
            random.nextInt(4) == 0 -> return chat(view, tone)
            slow.isNotEmpty() && random.nextBoolean() -> QuizMoment.SLOW to one(slow)
            missed.isNotEmpty() && (last !in missed || random.nextInt(3) > 0) -> QuizMoment.WRONG to one(missed)
            people.size > 2 && view.round >= 2 -> QuizMoment.LAST_PLACE to last.name
            missed.isNotEmpty() -> QuizMoment.WRONG to one(missed)
            slow.isNotEmpty() -> QuizMoment.SLOW to one(slow)
            else -> return null
        }
        return line(moment, tone, name, leader?.name.orEmpty(), right)
    }

    companion object {
        /** So many people he takes on after one question; more would hold up the game. */
        private const val MOST = 4

        private val ExtraLines: Map<QuizExtraMoment, Map<QuizTone, List<String>>> = mapOf(
            QuizExtraMoment.BOOM to mapOf(
                QuizTone.NICE to listOf("Peng! {a}, das hätte jeden treffen können.", "Schade, {a}! Einmal tief durchatmen, dann geht es weiter.", "Bumm! Zum Glück war es nur Konfetti, {a}. Und ein paar Punkte.", "{a}, du warst ganz nah dran, sie loszuwerden!", "Oh je, {a}. Beim nächsten Mal wirfst du schneller!", "Bumm! Kopf hoch, {a}, das holst du wieder auf.", "Oje, {a}, die Bombe war schneller."),
                QuizTone.CHEEKY to listOf("{a}, man soll die heiße Kartoffel weitergeben, nicht adoptieren.", "Bumm! {a} hat sie liebevoll bis zum Schluss festgehalten.", "Das war {a}. Rauchmelder funktioniert, Kopfrechnen weniger.", "{a}, die Bombe hatte einen Countdown. Du offenbar nicht.", "Und wieder ein Fall für die Putzkolonne. Danke, {a}.", "{a} geht in die Luft. So hoch war die Leistung heute noch nie.", "Knapp daneben ist auch explodiert, {a}.", "Bumm! {a}, die Frisur sitzt jetzt anders.", "{a}, das war kein Weckerticken.", "Und da geht sie hoch. {a} riecht ein bisschen verbrannt."),
                QuizTone.MERCILESS to listOf("{a} wollte nachdenken. Die Bombe wollte nicht warten.", "Bumm! Das hellste, was heute von {a} kam.", "{a}, selbst der Zünder war schneller im Kopf.", "Schweigeminute für die Punkte von {a}. So, reicht.", "{a} hat etwas losgelassen. Leider nicht die Bombe.", "Die Bombe hat Karriere gemacht, {a} eher nicht.", "Bumm! Endlich strahlt {a} auch einmal.", "Von {a} ist noch ein Schuh da. Der wusste mehr."),
            ),
            QuizExtraMoment.BOMB to mapOf(
                QuizTone.NICE to listOf("Vorsicht, heiß! {a} darf als Erstes ran.", "Alle bereit? Aufgabe lösen, weiterwerfen, aufatmen. {a} beginnt.", "Jetzt zählt Tempo! {a}, du schaffst das.", "Es tickt! Ganz ruhig, {a}, du hast die Bombe zuerst.", "Achtung, die Bombe! Schnell rechnen und weiter damit, {a} fängt an.", "Keine Angst, sie tickt nur. {a}, du beginnst!"),
                QuizTone.CHEEKY to listOf("Wer hat Angst vor ein bisschen Ticken? {a} gleich.", "{a}, ich habe ein Geschenk für dich. Es tickt.", "Heiße Kartoffel, nur mit Zünder. {a} fängt an!", "Lose haben entschieden: {a} bekommt das Ding zuerst. Viel Spaß!", "Bitte nicht schütteln! {a}, du hast das Wort. Und die Bombe.", "Kopfrechnen unter Druck, das mögen wir alle. Stimmt's, {a}?", "Zeit für etwas Bewegung: {a}, fang!", "Die Bombe ist da. {a}, du siehst aus, als könntest du sie gebrauchen."),
                QuizTone.MERCILESS to listOf("{a}, rechne schnell. Oder rechne mit dem Schlimmsten.", "Eine Bombe, viele Ahnungslose. {a} fängt an.", "Ich zähle auf dich, {a}. Der Zünder zählt auch.", "Jemand wird gleich 1000 Punkte ärmer. {a}, du siehst schon so aus.", "Hier, {a}. Wenn es laut wird, warst du zu langsam.", "Genug gefragt, jetzt wird gesprengt. {a} hält kurz.", "{a}, halt das mal. Lang wird es nicht dauern."),
            ),
            QuizExtraMoment.CASTLE to mapOf(
                QuizTone.NICE to listOf("Willkommen im Schloss! Hier kann noch jeder gewinnen.", "Das große Finale! Bleibt zusammen, und passt gut auf euch auf."),
                QuizTone.CHEEKY to listOf("Willkommen im Schloss. Die Führung? Vergesst sie gleich wieder.", "Ab ins Schloss! Wer zu gierig wird, lernt den Hausherrn kennen."),
                QuizTone.MERCILESS to listOf("Willkommen im Schloss. Der Letzte könnte noch gewinnen, der Erste noch weinen.", "Hinein mit euch! Der Hausherr hat Durst, und ihr habt genug Punkte."),
            ),
            QuizExtraMoment.AWAKE to mapOf(
                QuizTone.NICE to listOf("Oje, er ist wach! Kopf hoch, das war mutig.", "Da war jemand zu laut. Schade um das schöne Gold!"),
                QuizTone.CHEEKY to listOf("Guten Abend, Alucard! Und Gute Nacht, liebe Punkte.", "Einmal zu gierig. Der Hausherr sagt danke."),
                QuizTone.MERCILESS to listOf("Er ist wach. Und satt.", "Gier frisst Hirn. Alucard frisst den Rest."),
            ),
            QuizExtraMoment.MIRROR to mapOf(
                QuizTone.NICE to listOf("Der Spiegel! Jetzt ist alles anders, wie aufregend.", "Na so etwas, da tauschen zwei die Plätze!"),
                QuizTone.CHEEKY to listOf("Der Spiegel hat gesprochen: Fleiß lohnt sich nicht.", "So schnell geht das. Schön war es an der Spitze, oder?"),
                QuizTone.MERCILESS to listOf("Der Spiegel lügt nicht. Er stiehlt nur.", "Alles umsonst gewusst. Ich liebe diesen Spiegel."),
            ),
            QuizExtraMoment.THEFT to mapOf(
                QuizTone.NICE to listOf("Oje, {a}! Das holst du dir zurück.", "Kopf hoch, {a}, es sind nur Punkte."),
                QuizTone.CHEEKY to listOf("{a}, schau nicht so. Du hättest die Punkte eh nur verloren.", "{a} wurde ausgeraubt. Zeugen gibt es genug, geholfen hat keiner.", "Anzeige ist zwecklos, {a}. Ich fand es lustig."),
                QuizTone.MERCILESS to listOf("{a}, wärst du beliebter, hätte es jemand anderen getroffen.", "{a} ist arm. Jetzt auch an Punkten.", "Bei {a} war nicht viel zu holen. Bei den Punkten schon.", "{a}, merk dir diesen Moment. So denken deine Freunde über dich."),
            ),
            QuizExtraMoment.FINALE to mapOf(
                QuizTone.NICE to listOf("Das Finale! Hier kann noch jeder gewinnen.", "Jetzt wird es spannend. Ich drücke euch allen die Daumen!"),
                QuizTone.CHEEKY to listOf("Das Finale. Alles bisher war nur zum Aufwärmen, für manche auch zum Fremdschämen.", "Finale! Die Führung ist jetzt so sicher wie das Passwort 1234."),
                QuizTone.MERCILESS to listOf("Das Finale. Einer geht als Sieger, der Rest als warnendes Beispiel.", "Finale! Wer jetzt noch verliert, hat es sich redlich verdient."),
            ),
            QuizExtraMoment.CAUGHT to mapOf(
                QuizTone.NICE to listOf("Erwischt, {a}! Beim nächsten Mal leiser atmen.", "Oje, {a}. Das Versteck war eigentlich gut."),
                QuizTone.CHEEKY to listOf("{a}, sich die Augen zuhalten zählt nicht als Verstecken.", "{a} wurde gefunden. Das Kichern war schuld."),
                QuizTone.MERCILESS to listOf("{a}, sogar der Besen stand unauffälliger herum.", "Gefunden, {a}. Zum ersten Mal hat dich jemand gesucht.", "{a}, Alucard hat gekostet und gleich wieder ausgespuckt."),
            ),
            QuizExtraMoment.BROKE to mapOf(
                QuizTone.NICE to listOf("Schade, {a}! Mutig war es trotzdem.", "Das war Pech, {a}."),
                QuizTone.CHEEKY to listOf("{a}, die Bank dankt.", "{a} hat auf das eigene Wissen gesetzt. Riskantes Papier."),
                QuizTone.MERCILESS to listOf("{a} hat auf {a} gesetzt. Das hätte ich niemandem geraten.", "{a}, dein Selbstvertrauen lebt weit über seine Verhältnisse.", "Weg sind sie, {a}. Wie damals deine Allgemeinbildung."),
            ),
            QuizExtraMoment.UNLUCKY to mapOf(
                QuizTone.NICE to listOf("Pech im Spiel, {a}. Du weißt ja, was man dann hat.", "Oje, {a}! Es war wirklich nur Zufall."),
                QuizTone.CHEEKY to listOf("{a}, sogar beim Raten von Kisten. Respekt.", "Sechs Kisten, und {a} findet zielsicher das Pech."),
                QuizTone.MERCILESS to listOf("{a}, dafür braucht man kein Wissen. Und trotzdem.", "Das Glück hat {a} gesehen und die Straßenseite gewechselt.", "{a}, sogar der Zufall mag dich nicht."),
            ),
            QuizExtraMoment.DROPPED to mapOf(
                QuizTone.NICE to listOf("Schade, {a}, das war knapp!", "Für {a} ist hier Schluss. Gut gekämpft!"),
                QuizTone.CHEEKY to listOf("{a} ist raus. Es gab nur zwei Möglichkeiten.", "Tschüss, {a}. Die Tür ist links. Oder rechts, du nimmst eh die falsche."),
                QuizTone.MERCILESS to listOf("{a} fliegt. Zwei Antworten, und eine war zu viel.", "{a} ist raus. Im Raum ist es gleich heller geworden."),
            ),
            QuizExtraMoment.POLL to mapOf(
                QuizTone.NICE to listOf("{a}, sie meinen es sicher lieb!", "Das Publikum hat entschieden: {a}."),
                QuizTone.CHEEKY to listOf("{a}, das Volk hat gesprochen. Einspruch zwecklos.", "{a}. Überrascht ist hier niemand, nur {a}.", "Demokratie kann wehtun, {a}."),
                QuizTone.MERCILESS to listOf("{a}, so sehen dich deine Freunde. Denk an die Feinde.", "{a}. Ich hätte auch ohne Abstimmung gewusst, wer es wird.", "Eindeutig {a}. Es war nicht einmal ein Gerücht."),
            ),
            QuizExtraMoment.SPRINT to mapOf(
                QuizTone.NICE to listOf("Auf die Plätze! Wahr oder falsch, so schnell ihr könnt.", "Dreißig Sekunden. Ihr schafft das!"),
                QuizTone.CHEEKY to listOf("Wahr oder falsch. Statistisch liegt sogar ein Würfel zur Hälfte richtig.", "Jetzt schnell sein. Nachdenken hat bisher ja auch nicht geholfen."),
                QuizTone.MERCILESS to listOf("Zwei Knöpfe. Selbst für euch sollte das machbar sein.", "Wahr oder falsch. Eine Münze schafft fünfzig Prozent. Schauen wir, wer schlechter ist."),
            ),
            QuizExtraMoment.PERFECT to mapOf(
                QuizTone.NICE to listOf("Alles richtig, {a}. Wunderbar!", "{a} hat den Durchblick. Bravo!"),
                QuizTone.CHEEKY to listOf("{a} hat alles richtig. Im Kopf aufgeräumt, zu Hause sicher nicht.", "Alles richtig, {a}. Wer hat dir vorgesagt?"),
                QuizTone.MERCILESS to listOf("{a} hat alles richtig. Der Rest hat bunte Knöpfe gedrückt.", "Alles richtig, {a}. Die anderen kleben noch an der Anleitung."),
            ),
            QuizExtraMoment.CLUELESS to mapOf(
                QuizTone.NICE to listOf("Das war knifflig. Gut gekämpft, {a}!", "Niemand hatte alles. Die nächste wird leichter!"),
                QuizTone.CHEEKY to listOf("Niemand hatte alles richtig. {a} hatte nicht einmal alles falsch gemeint.", "{a}, das war weniger Sortieren und mehr Ausleeren."),
                QuizTone.MERCILESS to listOf("Ohne Zeitdruck, und trotzdem so etwas. {a}, sag einfach, dass du müde bist.", "{a}, du hattest alle Zeit der Welt. Sie hat nicht gereicht.", "{a} hat Ordnung gemacht. So sieht es jetzt auch aus."),
            ),
        )
        private val DuelLines = mapOf(
            QuizTone.NICE to listOf("{b} gewinnt das Duell. Gut gekämpft, {a}!", "Knappe Sache! {b} war einen Hauch schneller."),
            QuizTone.CHEEKY to listOf("{b} gewinnt. {a}, du warst auch da, das zählt.", "Duell vorbei. {a} sucht noch die Waffe."),
            QuizTone.MERCILESS to listOf("{b} hat nicht gewonnen. {a} hat verloren.", "Das war kein Duell, {a}. Das war Müllabfuhr.", "{a} gegen {b}. Eine Schnecke gegen die Autobahn."),
            QuizTone.BRUTAL to listOf("{a}, du hast ein Duell verloren, bei dem die Antworten dranstanden.", "{b} hat {a} zerlegt. Die Einzelteile liegen beim Fundbüro, abholen will sie keiner.", "{a}, gegen dich gewinnt auch eine Drehtür.", "Ruft wen an für {a}. Nicht die Rettung. Den Tierarzt."),
        )
        private val TrapLines = mapOf(
            QuizTone.NICE to listOf("Oje, {a}, das war die Falle!", "Die Falle war gut versteckt, {a}."),
            QuizTone.CHEEKY to listOf("{a} ist in die Falle getappt. Mit Anlauf.", "{a}, da stand quasi ein Schild davor."),
            QuizTone.MERCILESS to listOf("Mäuse fallen auf so etwas nicht herein, {a}.", "{a} in der Falle. Der Käse war klüger."),
            QuizTone.BRUTAL to listOf("{a} hat die Falle gefunden. Zum ersten Mal hat {a} überhaupt etwas gefunden.", "{a}, die Falle war für Tiere mit Hirn gedacht. Wie hast du das geschafft?", "Vier Antworten, eine Falle, und {a} rennt hinein wie ein Vogel gegen die Scheibe."),
        )
        private val GuessLines = mapOf(
            QuizTone.NICE to listOf("Gut geschätzt, {a}!", "{a} hat ein feines Gefühl für Zahlen."),
            QuizTone.CHEEKY to listOf("{a} war am nächsten dran. Der Rest hat gewürfelt.", "{a}, gib zu, das war Glück!", "Bei {a} sitzt sogar das Bauchgefühl."),
            QuizTone.MERCILESS to listOf("{a} war am nächsten dran. Bei den anderen hoffe ich, dass sie keine Rechnungen schreiben.", "Nur {a} hat geschätzt. Der Rest hat Telefonnummern getippt.", "{a} gewinnt. Auch ein kaputter Taschenrechner hat gute Tage."),
        )

        /** The hardest one also knows everything the merciless one says. */
        val Lines: Map<QuizTone, Map<QuizMoment, List<String>>> by lazy {
            Own + (QuizTone.BRUTAL to QuizMoment.entries.associateWith { Own.getValue(QuizTone.BRUTAL)[it].orEmpty() + Own.getValue(QuizTone.MERCILESS)[it].orEmpty() }) +
                // His own words only, and those of the one below where he has none.
                (QuizTone.SAVAGE to QuizMoment.entries.associateWith { QuizSavage.lines[it] ?: (Own.getValue(QuizTone.BRUTAL)[it].orEmpty() + Own.getValue(QuizTone.MERCILESS)[it].orEmpty()) })
        }

        private val Own: Map<QuizTone, Map<QuizMoment, List<String>>> = mapOf(
            QuizTone.BRUTAL to mapOf(
                QuizMoment.JOIN to listOf("{a} ist da. Die Putzfrau hatte gerade erst durchgewischt.", "{a} spielt mit. Wir haben den Schwierigkeitsgrad auf Zoo gestellt.", "Willkommen, {a}. Die Tür, durch die du gekommen bist, geht auch in die andere Richtung."),
                QuizMoment.START to listOf("So viele Leute, und trotzdem ist es hier oben ganz still.", "Ich habe schon Quizrunden mit Obst moderiert. Das Obst war vorbereitet.", "Los geht's. Wer nichts weiß, muss nichts sagen. Also wird es ruhig."),
                QuizMoment.ALL_WRONG to listOf("So viele Leute im Raum, und die klügste Antwort kam vom Kühlschrank.", "Alle falsch. Ihr seid der Grund, warum auf Shampoo eine Anleitung steht.", "Zusammen habt ihr den IQ von Zimmertemperatur. Im Keller.", "Alle falsch. Ich lösche den Abend aus meinem Lebenslauf.", "Richtig war {r}. Sogar der Teppich hat es geflüstert."),
                QuizMoment.ONLY_ONE_RIGHT to listOf("Nur {a} hat es gewusst. Der Rest atmet nur mit.", "{a} richtig. Die anderen hat man offenbar beim Umzug fallen lassen.", "{a}, du bist nicht klug. Die anderen sind nur so."),
                QuizMoment.WRONG to listOf(
                    "{a}, du hast nicht falsch geraten. Du hast falsch gelebt.", "{a}, irgendwo da draußen produziert ein Baum Sauerstoff für dich. Geh dich entschuldigen.",
                    "{a}, dein Handy ist smart. Einer von euch muss es ja sein.", "{a}, selbst raten kannst du nicht. Das kann eine Münze.", "{a}, dein Gehirn ist wie das WLAN im Zug. Theoretisch vorhanden.",
                    "{a}, wenn du nachdenkst, hört man das Meer.", "{a}, du bist der lebende Beweis, dass man ohne Betriebssystem starten kann.", "{a} hat geantwortet. Bitte nicht füttern, sonst macht es {a} wieder.",
                    "{a}, gegen dich wirkt Knäckebrot spannend und gebildet.", "{a}, dein Schulabschluss war eine Teilnahmebestätigung, oder?",
                ),
                QuizMoment.SLOW to listOf("{a}, Gletscher ziehen gerade an dir vorbei.", "{a}, sogar dein Bildschirmschoner war aktiver.", "{a} überlegt noch. Archäologen übernehmen dann.", "Wir warten noch auf {a}. Wie die Eltern, seit der ersten Klasse."),
                QuizMoment.PRAISE to listOf("{a} richtig. Ich verlange einen Dopingtest.", "Richtig, {a}. Wer sitzt neben dir und hat geholfen?", "{a} hat es gewusst. Irgendwo ist gerade ein Schwein vorbeigeflogen."),
                QuizMoment.PERSONAL to listOf(
                    "Du bist nicht Letzter. Du bist die Warnung für die anderen.", "Leg das Handy weg. Es schämt sich.", "Schlafend hättest du genauso viele Punkte. Aber mit Würde.",
                    "Dein Handy hat mehr Akku als du Hoffnung.", "Deine Antwort war so falsch, der Server hat kurz geweint.", "Dich hat man nicht überschätzt. Dich hat man übersehen.",
                    "Ich habe dich gegoogelt. Google fragt: Meinten Sie jemand anderen?", "Wenn du die Antwort bist, will keiner mehr die Frage wissen.", "Dein Beitrag heute: Körperwärme.",
                    "Du spielst, als hättest du gegen dich gewettet. Kluge Wette.", "Du hast das Gedächtnis eines Goldfischs. Der Goldfisch hat angerufen, er will nicht verglichen werden.",
                    "Sogar deine Ausreden wären falsch gewesen.", "Dein Hirn läuft im Energiesparmodus. Seit immer.", "Tu uns einen Gefallen und halte das Handy verkehrt herum. Schlechter wird es nicht.",
                    "Zieh die Jacke an. Das Niveau ist gerade im Keller, und du hast es hingebracht.", "Einer in dieser Runde weiß nichts. Kleiner Tipp: Er liest das gerade.",
                    "Du hattest eine Aufgabe. Eine. Mit vier Knöpfen.", "Wäre Pech ansteckend, stündest du unter Quarantäne.", "Dein Daumen hat mehr Talent als du, und der ist nur zum Halten da.", "Diese Antwort hängen wir gerahmt auf. Als Abschreckung.",
                ),
                QuizMoment.NEW_LEADER to listOf("{a} führt. Das sagt weniger über {a} als über euch.", "{a} vorne. Der höchste Maulwurfshügel im flachen Land."),
                QuizMoment.LAST_PLACE to listOf("{a}, dein Punktestand hat gerade Schutzstatus beantragt. Vom Aussterben bedroht.", "{a} ist so weit hinten, dort läuft noch das alte Jahr.", "{a}, wenn du Punkte wärst, wärst du Komma.", "{a} hält den letzten Platz warm. Es will ihn ja keiner nehmen."),
                QuizMoment.WINNER to listOf("{a} gewinnt! Gegen diese Truppe ist das wie Schach gegen Tauben.", "Gratuliere, {a}. Du bist der Schnellste unter den Geparkten."),
                QuizMoment.LOSER to listOf("Und {a}? Wir reden nicht darüber. Aber lachen werden wir noch lang.", "{a}, du hast heute allen gezeigt, wie es nicht geht. Danke dafür."),
            ),
            QuizTone.NICE to mapOf(
                QuizMoment.JOIN to listOf("Willkommen, {a}!", "Schön, dass du da bist, {a}.", "{a} ist dabei. Jetzt wird es spannend!"),
                QuizMoment.START to listOf("Viel Glück euch allen!", "Los geht's. Möge der Klügste gewinnen!", "Handys bereit? Dann starten wir!"),
                QuizMoment.LAST_QUESTION to listOf("Letzte Frage, und sie zählt doppelt!", "Jetzt noch einmal alles geben, es gibt doppelte Punkte."),
                QuizMoment.ALL_RIGHT to listOf("Alle richtig, großartig!", "Eine Runde Applaus für alle!", "Ihr seid ja richtig gut heute."),
                QuizMoment.ALL_WRONG to listOf("Die war wirklich schwer.", "Kein Problem, die nächste wird besser.", "{r} hätte ich auch nicht gewusst."),
                QuizMoment.ONLY_ONE_RIGHT to listOf("Nur {a} wusste es. Bravo!", "{a} ganz allein, stark!"),
                QuizMoment.WRONG to listOf("Knapp daneben, {a}!", "Kopf hoch, {a}, das wird noch.", "Guter Versuch, {a}."),
                QuizMoment.SLOW to listOf("{a}, beim nächsten Mal einfach trauen!", "Die Zeit war zu kurz, {a}."),
                QuizMoment.PRAISE to listOf(
                    "{a}, das war stark!",
                    "Bravo, {a}! Genau so.",
                    "{a} weiß Bescheid. Respekt!",
                    "Sehr schön, {a}, weiter so!",
                ),
                QuizMoment.PERSONAL to listOf(
                    "Beim nächsten Mal klappt es bestimmt!",
                    "Mutig geantwortet, das zählt auch.",
                    "Niemand weiß alles. Heute gilt das für alle hier.",
                    "Kopf hoch, die Punkte laufen nicht weg.",
                    "Fast! Also fast fast.",
                    "Aus Fehlern lernt man. Du bist auf einem guten Weg.",
                    "Das war eine gemeine Frage, ehrlich.",
                    "Du hast sehr elegant danebengetippt.",
                ),
                QuizMoment.STREAK to listOf("{a} hat einen richtigen Lauf!", "{a} ist nicht zu stoppen!"),
                QuizMoment.NEW_LEADER to listOf("{a} übernimmt die Führung!", "Wechsel an der Spitze: {a}!"),
                QuizMoment.LAST_PLACE to listOf("{a}, noch ist alles drin!", "{a} holt gleich auf, das spüre ich."),
                QuizMoment.PAUSE to listOf("Kurze Pause, wir warten auf {a}.", "Ohne {a} machen wir nicht weiter."),
                QuizMoment.BACK to listOf("Alle wieder da, weiter geht's!", "Schön, dass du zurück bist, {a}."),
                QuizMoment.WINNER to listOf("Herzlichen Glückwunsch, {a}!", "{a} gewinnt. Verdient!"),
                QuizMoment.LOSER to listOf("Danke fürs Mitspielen, {a}!"),
            ),
            QuizTone.CHEEKY to mapOf(
                QuizMoment.JOIN to listOf(
                    "{a} ist da. Das Niveau übrigens gerade gegangen.", "Ah, {a}. Mutig.", "{a} spielt mit. Wir haben vorsorglich leichte Fragen eingepackt.",
                    "{a} hat den eigenen Namen richtig geschrieben. Ein starker Anfang.", "Willkommen, {a}. Verlierer sitzen links.",
                ),
                QuizMoment.START to listOf(
                    "Handys raus, Hirn an. Zumindest eines davon.", "Los geht's. Die Fragen sind fertig, ihr gleich auch.", "Bereit? Egal, wir fangen an.",
                    "Es gibt keine dummen Fragen. Bei den Antworten bin ich mir nicht so sicher.",
                ),
                QuizMoment.LAST_QUESTION to listOf(
                    "Letzte Frage, doppelte Punkte. Also doppelt so peinlich.", "Jetzt zählt es doppelt. Panik ist erlaubt.", "Letzte Chance, den Abend noch zu retten.",
                ),
                QuizMoment.ALL_RIGHT to listOf(
                    "Alle richtig. Wer hat da gegoogelt?", "Alle richtig? Dann war die Frage zu leicht.", "Ich bin beeindruckt. Kurz.", "Alle richtig. Merkt euch das Gefühl, es kommt selten.",
                ),
                QuizMoment.ALL_WRONG to listOf(
                    "Niemand. Wirklich niemand.", "Geschlossen falsch. Immerhin seid ihr ein Team.", "Das war so falsch, dass sogar die Uhr weggeschaut hat.",
                    "Richtig war {r}. Für das nächste Leben.", "Ein Würfel hätte öfter gewonnen.",
                ),
                QuizMoment.ONLY_ONE_RIGHT to listOf(
                    "Nur {a} wusste es. Der Rest war dekorativ.", "{a} trägt heute den ganzen Raum.", "Einer von euch hat aufgepasst, und es war {a}. Verrückt.",
                    "{a} richtig, alle anderen kreativ.",
                ),
                QuizMoment.WRONG to listOf(
                    "{a}, das war so falsch, das Gegenteil wäre auch noch falsch.", "{a}, dein Bauchgefühl war wohl nur Hunger.",
                    "{a}, die Frage war leicht. Du offenbar auch.", "{a} hat geantwortet. Leider.", "Interessanter Ansatz, {a}. Falsch, aber interessant.",
                    "{a}, das war geraten, oder? Sag bitte ja.", "Mit so viel Überzeugung falsch liegen, {a}, das muss man können.", "{a} war nah dran. Also am Handy.",
                    "Danke, {a}. Jetzt fühlen sich alle anderen klüger.",
                ),
                QuizMoment.SLOW to listOf(
                    "{a} wartet noch auf ein Zeichen von oben. Oben winkt ab.",
                    "{a} denkt noch. Wir schicken dann eine Karte.", "{a}, das Handy war das Ding in deiner Hand.", "Zeit um. {a} auch.",
                    "{a} hat sicherheitshalber gar nichts gesagt. Klug.",
                ),
                QuizMoment.PRAISE to listOf(
                    "{a} richtig. Auch ein blindes Huhn trinkt mal einen Korn.",
                    "Gut gemacht, {a}. Schreib es auf, sonst glaubt es dir keiner.",
                    "{a} wusste es wirklich. Ich muss mich kurz setzen.",
                    "Respekt, {a}. Ganz kleiner, aber immerhin.",
                    "Richtig, {a}. Und jetzt nicht übermütig werden, wir kennen dich.",
                    "{a}, das war klug. Ist alles in Ordnung bei dir?",
                    "Schau an, {a}. Unter der Frisur wohnt ja doch jemand.",
                ),
                QuizMoment.PERSONAL to listOf(
                    "Du hast Potenzial. Es versteckt sich nur sehr gut.", "Dein Hirn braucht ein Update. Und vorher eine Installation.",
                    "Dein Bauchgefühl hat Hausverbot.",
                    "Du hast nicht geraten, du hast gewürfelt. Und verloren.",
                    "Wenn Raten ein Sport wäre, wärst du verletzt.",
                    "Dein Wissen ist im Flugmodus.",
                    "Das WLAN ist stark. Die Verbindung nach oben eher nicht.",
                    "Du bist der Grund, warum es Antwortmöglichkeiten gibt.",
                    "Vier Antworten, und du findest zielsicher den Müll.",
                    "Dein Joker wäre auch falsch gelegen.",
                    "Google kennt dich schon mit Vornamen, oder?",
                    "Für diese Antwort gibt es einen Pokal. Aus Pappe.",
                    "Ich hätte dir helfen können. War mir aber zu lustig.",
                    "Dein Daumen war schnell. Der Rest kommt nach.",
                    "Du verwechselst Selbstbewusstsein mit Wissen. Passiert.",
                    "Schule war bei dir eher so ein Treffpunkt, gell?",
                    "Falsch, aber mit Haltung. Fast schon Kunst.",
                    "Nicht weinen. Das Display ist teuer.",
                ),
                QuizMoment.STREAK to listOf(
                    "{a} hat einen Lauf. Jemand sollte das Licht ausschalten.", "Schon wieder {a}. Langsam wird es unsympathisch.", "{a} hört einfach nicht auf. Hat {a} kein Zuhause?",
                ),
                QuizMoment.NEW_LEADER to listOf(
                    "{a} führt. Die anderen sind heute für die Deko zuständig.", "Neue Spitze: {a}. Genieß die Aussicht, sie hält nicht lang.", "{a} vorn. Damit hat niemand gerechnet, am wenigsten {a}.",
                ),
                QuizMoment.LAST_PLACE to listOf(
                    "{a}, von da unten sieht man alle anderen so schön.",
                    "{a}, dein letzter Platz ist wenigstens krisensicher.", "{a} hält die Tabelle von unten zusammen.", "{a} spielt auf Sicht. Man sieht nur nichts.",
                    "Einer muss Letzter sein, {a}. Danke, dass du das übernimmst.",
                ),
                QuizMoment.PAUSE to listOf("{a} ist weg. Flucht oder Akku?", "Pause. {a} wurde vermutlich vom eigenen Handy verlassen.", "Wir warten auf {a}. Wie immer."),
                QuizMoment.BACK to listOf("{a} ist zurück. Schade um die Punkte der anderen.", "Da ist {a} wieder. Hat gegoogelt, sagt aber nichts.", "Weiter geht's, {a} hat das WLAN gefunden."),
                QuizMoment.WINNER to listOf(
                    "{a} gewinnt! Bei dieser Konkurrenz auch kein Wunder.", "Applaus für {a}. Der Preis ist, das jetzt ein Jahr lang zu erzählen.", "{a} ist heute am wenigsten falsch gelegen. Gratuliere!",
                ),
                QuizMoment.LOSER to listOf("{a}, dabei sein ist alles. Mehr war es auch nicht.", "{a} zahlt die nächste Runde.", "Und {a}? War auch da."),
            ),
            QuizTone.MERCILESS to mapOf(
                QuizMoment.JOIN to listOf(
                    "{a} ist da. Ab jetzt sinkt der Schnitt.", "{a} spielt mit. Die Fragen haben sich vorsichtshalber krankgemeldet.",
                    "{a} macht mit. Mein Beileid an das Team.", "Oh nein. {a}.", "{a} ist beigetreten. Die Hoffnung hat den Raum verlassen.",
                    "{a}, hier ist dein Platz. Ganz unten, du kennst ihn.", "Willkommen, {a}. Wir brauchen immer jemanden für die Statistik.",
                ),
                QuizMoment.START to listOf(
                    "Los geht's. Ich habe schon Mitleid, aber es hält nicht lang.", "Schaut euch noch einmal an. So viel Respekt voreinander habt ihr heute nie wieder.",
                    "Ich habe die Fragen gesehen. Und euch. Das wird ein Begräbnis.", "Los geht's. Wer weint, ist raus.", "Heute sterben hier ein paar Gehirnzellen. Die letzten.",
                    "Möge der Klügste gewinnen. Falls noch einer kommt.",
                ),
                QuizMoment.LAST_QUESTION to listOf(
                    "Letzte Frage, doppelte Punkte. Zweimal null bleibt null, nur zur Info.", "Letzte Frage. Danach dürft ihr heimgehen und nachdenken, was schiefgelaufen ist.",
                    "Doppelte Punkte. Die letzte Rettung, bevor ich das Testament verlese.",
                ),
                QuizMoment.ALL_RIGHT to listOf(
                    "Alle richtig. Wer hat euch die Lösung gesteckt?", "Alle richtig. Ich lasse das nachzählen.", "Alle richtig? Dann war die Frage zu billig.", "Alle richtig. Rahmt euch das ein, es kommt nicht wieder.", "Alle richtig. Jetzt bitte aufhören, solange es gut läuft.", "Alle richtig. Ich rufe die Presse an, so etwas erlebe ich nie wieder.", "Gut, die Frage war offenbar für Topfpflanzen.",
                ),
                QuizMoment.ALL_WRONG to listOf(
                    "Ihr habt zusammen ein ganzes Hirn. Leider hat es heute frei.", "Alle falsch. Ich würde ja lachen, aber ich werde dafür bezahlt, euch zuzuschauen.",
                    "Schweigeminute für die Allgemeinbildung.", "Alle falsch. Die Evolution hätte gern ein Wort mit euch.", "Richtig war {r}. Aber lasst euch von Fakten nicht stören.",
                    "Zusammen habt ihr gerade weniger gewusst als mein Drehbuch, und das ist leer.", "Das war kein Ratespiel, das war ein Unfall.", "Ich habe Zimmerpflanzen gesehen, die öfter richtig lagen. Und die waren vertrocknet.",
                ),
                QuizMoment.ONLY_ONE_RIGHT to listOf(
                    "{a} wusste es. Beim Rest war oben Tag der offenen Tür.", "Nur {a}. Die anderen haben mit dem Ellbogen getippt, hoffe ich.",
                    "Nur {a} hat überlebt. Der Rest wird gerade zugedeckt.", "{a} richtig. Bei den anderen brennt nicht einmal mehr Notlicht.", "{a}, such dir neue Freunde. Diese hier bremsen dich.",
                ),
                QuizMoment.WRONG to listOf(
                    "{a}, wenn Dummheit klein wäre, könntest du unter dem Teppich Fahrrad fahren.", "{a}, dich hat man nicht hinters Licht geführt. Du wohnst dort.", "{a}, dein Hirn ist wie neu. Kaum benutzt.", "{a}, für dich schreiben sie auf Shampoo eine Anleitung.", "{a}, du bist nicht der hellste Stern. Du bist die Nacht.",
                    "{a}, irgendwo sucht ein Dorf nach dir.", "{a}, dein Gehirn hat angerufen. Es kündigt.", "Ruhe in Frieden, {a}s Chancen. Sie wurden nur {b}s Vorsprung alt.",
                    "{a}, selbst mein Grabstein wird mehr wissen.", "Diese Antwort, {a}, war eine Beleidigung für alle, die lesen können.", "{a}, Raten ist erlaubt. Aber doch nicht so schlecht.",
                    "{a} liegt daneben. So wie früher oder später wir alle, nur eben sofort.", "Das war falsch, {a}. Aber mit Anlauf.", "{a}, hast du die Frage gelesen oder nur beweint?",
                ),
                QuizMoment.SLOW to listOf(
                    "{a}, in der Zeit haben andere studiert. Du hast nur geschaut.", "{a} lädt noch. Seit der Geburt.",
                    "{a}, wir haben den Puls gefühlt. Nichts.", "{a} antwortet nicht. Todeszeitpunkt notiert.", "{a} wollte noch etwas sagen. Das wollten viele.", "Langsamer als {a} ist nur die Post aus dem Jenseits.",
                ),
                QuizMoment.PRAISE to listOf(
                    "{a} richtig. Der Leichenbeschauer spricht von einem Wunder.",
                    "Richtig, {a}. Ich habe es auch nicht kommen sehen.",
                    "Richtig, {a}. Der Zufall lässt grüßen.",
                    "{a}, sehr gut. Damit hast du dein Wissen für dieses Jahr verbraucht.",
                    "Applaus für {a}. Leise bitte, wir wollen niemanden ermutigen.",
                    "{a} lag richtig. Ich nehme eine Beleidigung zurück. Eine.",
                    "Stark, {a}. Das kommt in die Grabrede, da ist noch viel Platz.",
                    "{a} glänzt. Bei dieser Dunkelheit reicht dafür ein Streichholz.",
                ),
                QuizMoment.PERSONAL to listOf(
                    "Du bist wie eine Wolke. Wenn du dich verziehst, wird es ein schöner Tag.", "Dein Hirn hat ein Einzelzimmer und langweilt sich trotzdem.", "Wenn Wissen Macht ist, bist du ein Stromausfall.", "Du bringst alle zum Strahlen. Spätestens, wenn du gehst.", "Es gibt keine falschen Antworten, sagt man. Man kennt dich halt nicht.",
                    "Dein Wissen ruht in Frieden. Es war ein kurzes Leben.",
                    "Ich habe Grabsteine gesehen, die mehr zu sagen hatten.",
                    "Deine Gehirnzellen haben Fahrgemeinschaft. Zu zweit.",
                    "Wäre Ahnungslosigkeit eine Religion, du wärst der Papst.",
                    "Du hast 25 Prozent Chance und machst null daraus. Das ist Talent.",
                    "Dein letzter kluger Gedanke wird übrigens vermisst gemeldet.",
                    "Selbst die Autokorrektur hat bei dir aufgegeben.",
                    "Man sagt, jeder kann irgendetwas. Wir suchen bei dir weiter.",
                    "Diese Antwort wird obduziert.",
                    "Deine Lehrer hatten recht. Alle.",
                    "Das Licht brennt, aber der Vermieter hat schon gekündigt.",
                    "Du bist nicht dumm. Du hast nur Pech beim Denken.",
                    "Schweigen wäre Gold gewesen. Das hier ist Sondermüll.",
                    "Mit dir im Team verliert man sogar gegen sich selbst.",
                    "Die gute Nachricht: Tiefer geht es nicht. Die schlechte: Du hast einen Spaten.",
                    "Für diese Antwort entschuldigt sich sogar dein Handy.",
                ),
                QuizMoment.STREAK to listOf(
                    "{a} trifft schon wieder. Kein Freundeskreis, aber viel Wissen.", "{a} räumt ab. Die anderen werden später abgeholt.", "Noch eine richtige für {a}. So klingt ein einsames Hobby.",
                ),
                QuizMoment.NEW_LEADER to listOf(
                    "{a} führt. Unter Blinden ist auch der Einäugige verwirrt.", "{a} übernimmt. {b} sagt Danke, die anderen sagen nichts mehr.", "{a} ganz oben. Von dort fällt man am schönsten.",
                ),
                QuizMoment.LAST_PLACE to listOf(
                    "{a}, sogar der QR-Code hat mehr Inhalt als deine Punkte.", "{a} ist Letzter. Bitte jemand aufschreiben, am besten mit Bildern.",
                    "{a} ist nicht auf dem letzten Platz. {a} ist der letzte Platz.", "{a}, unter dir ist nur noch der Friedhof.", "{a} gräbt schon. Tiefer geht es in dieser Tabelle nicht.",
                    "Für {a} zünden wir nachher ein Kerzerl an.", "{a}, deine Punkte passen auf einen Grabstein. Mit Platz für ein Gedicht.",
                ),
                QuizMoment.PAUSE to listOf("{a} ist von uns gegangen. Vorübergehend, leider.", "Verbindung zu {a} verloren. So wie {a} zur Realität.", "Pause. Wir warten auf {a} oder auf den Bestatter, wer eben schneller ist."),
                QuizMoment.BACK to listOf("{a} ist auferstanden. Punkte bringt das trotzdem keine.", "{a} ist zurück. Das Schweigen war schöner."),
                QuizMoment.WINNER to listOf(
                    "{a} gewinnt. Gegen diese Truppe hätte auch ein Toaster eine Medaille.",
                    "{a} gewinnt. Der klügste Mensch in einem sehr kleinen Raum.", "Sieg für {a}. Die Konkurrenz wird eingeäschert.", "{a} hat gewonnen. Das kommt auf den Grabstein, sonst steht ja nicht viel drauf.",
                ),
                QuizMoment.LOSER to listOf(
                    "{a}, du warst nicht schlecht. Du warst deutlich darunter.", "{a}, zum Glück gibt es hier nichts zu vererben.",
                    "{a}, wir behalten dich so in Erinnerung, wie du warst: falsch.", "Und {a}? Bitte keine Blumenspenden.", "{a}, geh heim. Und lies unterwegs die Straßenschilder, das ist ein Anfang.",
                ),
            ),
        )
    }
}
