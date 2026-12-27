package com.nuvio.app.features.games

import kotlin.random.Random

/** How the show's host talks. */
internal enum class QuizTone(val label: String) { NICE("Brav"), CHEEKY("Frech"), MERCILESS("Gnadenlos") }

/** What the host reacts to. PERSONAL goes to one phone only. */
internal enum class QuizMoment { JOIN, START, LAST_QUESTION, ALL_RIGHT, ALL_WRONG, ONLY_ONE_RIGHT, WRONG, SLOW, STREAK, PRAISE, PERSONAL, NEW_LEADER, LAST_PLACE, PAUSE, BACK, WINNER, LOSER }

internal enum class QuizExtraMoment { BOMB, BOOM, CASTLE, AWAKE, MIRROR }

/**
 * The host's lines. He teases about answers, speed and places in the table, never about looks,
 * origin, faith, love life or anything else a person is.
 * "{a}" is the person it is about, "{b}" another one, "{r}" the right answer.
 */
internal class QuizMaster(private val random: Random = Random.Default) {
    private val lately = ArrayDeque<String>()

    fun line(moment: QuizMoment, tone: QuizTone, a: String = "", b: String = "", right: String = ""): String {
        val own = Lines.getValue(tone)[moment].orEmpty().ifEmpty { Lines.getValue(QuizTone.CHEEKY).getValue(moment) }
        val fresh = own.filter { it !in lately }.ifEmpty { own }
        val chosen = fresh[random.nextInt(fresh.size)]
        lately += chosen
        while (lately.size > 40) lately.removeFirst()
        return chosen.replace("{a}", a).replace("{b}", b).replace("{r}", right)
    }

    /**
     * What single phones get to read: when everyone was wrong, each one something of their own;
     * otherwise now and then a dubious compliment for a right answer.
     */
    fun remarks(view: QuizView, tone: QuizTone): Map<String, String> {
        val people = view.players.filter { !it.out }
        if (view.nobodyKnew) return people.associate { it.id to line(QuizMoment.PERSONAL, tone, it.name) }
        return people.filter { it.choice == view.rightChoice && random.nextInt(3) == 0 }.associate { it.id to line(QuizMoment.PRAISE, tone, it.name) }
    }

    /** For the parts of the show that are no quiz. */
    fun extra(moment: QuizExtraMoment, tone: QuizTone, name: String = ""): String {
        val lines = ExtraLines.getValue(moment).getValue(tone)
        return lines[random.nextInt(lines.size)].replace("{a}", name)
    }

    /** What is worth saying about a question that was just answered; the rarest thing wins. */
    fun afterQuestion(before: QuizView?, view: QuizView, tone: QuizTone): String? {
        val people = view.players.filter { !it.out }
        if (people.isEmpty()) return null
        fun pick(lines: List<String>, name: String) = lines[random.nextInt(lines.size)].replace("{a}", name)
        if (view.estimate != null) return people.firstOrNull { it.choice == view.rightChoice }?.let { pick(GuessLines.getValue(tone), it.name) }
        val right = view.rightChoice?.let { view.choices.getOrNull(it) }.orEmpty()
        val hit = people.filter { it.choice == view.rightChoice }
        val missed = people.filter { it.choice != null && it.choice != view.rightChoice }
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
        private val ExtraLines: Map<QuizExtraMoment, Map<QuizTone, List<String>>> = mapOf(
            QuizExtraMoment.BOOM to mapOf(
                QuizTone.NICE to listOf("Bumm! Kopf hoch, {a}, das holst du wieder auf.", "Oje, {a}, die Bombe war schneller."),
                QuizTone.CHEEKY to listOf("Bumm! {a}, die Frisur sitzt jetzt anders.", "{a}, das war kein Weckerticken.", "Und da geht sie hoch. {a} riecht ein bisschen verbrannt."),
                QuizTone.MERCILESS to listOf("Bumm! Endlich strahlt {a} auch einmal.", "Von {a} ist noch ein Schuh da. Der wusste mehr."),
            ),
            QuizExtraMoment.BOMB to mapOf(
                QuizTone.NICE to listOf("Achtung, die Bombe! Schnell rechnen und weiter damit, {a} fängt an.", "Keine Angst, sie tickt nur. {a}, du beginnst!"),
                QuizTone.CHEEKY to listOf("Zeit für etwas Bewegung: {a}, fang!", "Die Bombe ist da. {a}, du siehst aus, als könntest du sie gebrauchen."),
                QuizTone.MERCILESS to listOf("Genug gefragt, jetzt wird gesprengt. {a} hält kurz.", "{a}, halt das mal. Lang wird es nicht dauern."),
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
        )
        private val GuessLines = mapOf(
            QuizTone.NICE to listOf("Gut geschätzt, {a}!", "{a} hat ein feines Gefühl für Zahlen."),
            QuizTone.CHEEKY to listOf("{a} war am nächsten dran. Der Rest hat gewürfelt.", "{a}, gib zu, das war Glück!", "Bei {a} sitzt sogar das Bauchgefühl."),
            QuizTone.MERCILESS to listOf("{a} war am nächsten dran. Bei den anderen hoffe ich, dass sie keine Rechnungen schreiben.", "Nur {a} hat geschätzt. Der Rest hat Telefonnummern getippt.", "{a} gewinnt. Auch ein kaputter Taschenrechner hat gute Tage."),
        )

        val Lines: Map<QuizTone, Map<QuizMoment, List<String>>> = mapOf(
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
                    "{a}, die Frage war leicht. Du offenbar auch.", "{a} hat geantwortet. Leider.", "Interessanter Ansatz, {a}. Falsch, aber interessant.",
                    "{a}, das war geraten, oder? Sag bitte ja.", "Mit so viel Überzeugung falsch liegen, {a}, das muss man können.", "{a} war nah dran. Also am Handy.",
                    "Danke, {a}. Jetzt fühlen sich alle anderen klüger.",
                ),
                QuizMoment.SLOW to listOf(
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
                    "{a} macht mit. Mein Beileid an das Team.", "Oh nein. {a}.", "{a} ist beigetreten. Die Hoffnung hat den Raum verlassen.",
                    "{a}, hier ist dein Platz. Ganz unten, du kennst ihn.", "Willkommen, {a}. Wir brauchen immer jemanden für die Statistik.",
                ),
                QuizMoment.START to listOf(
                    "Ich habe die Fragen gesehen. Und euch. Das wird ein Begräbnis.", "Los geht's. Wer weint, ist raus.", "Heute sterben hier ein paar Gehirnzellen. Die letzten.",
                    "Möge der Klügste gewinnen. Falls noch einer kommt.",
                ),
                QuizMoment.LAST_QUESTION to listOf(
                    "Letzte Frage, doppelte Punkte. Zweimal null bleibt null, nur zur Info.", "Letzte Frage. Danach dürft ihr heimgehen und nachdenken, was schiefgelaufen ist.",
                    "Doppelte Punkte. Die letzte Rettung, bevor ich das Testament verlese.",
                ),
                QuizMoment.ALL_RIGHT to listOf(
                    "Alle richtig. Auch eine kaputte Uhr geht zweimal am Tag richtig.", "Alle richtig. Ich rufe die Presse an, so etwas erlebe ich nie wieder.", "Gut, die Frage war offenbar für Topfpflanzen.",
                ),
                QuizMoment.ALL_WRONG to listOf(
                    "Schweigeminute für die Allgemeinbildung.", "Alle falsch. Die Evolution hätte gern ein Wort mit euch.", "Richtig war {r}. Aber lasst euch von Fakten nicht stören.",
                    "Zusammen habt ihr gerade weniger gewusst als mein Drehbuch, und das ist leer.", "Das war kein Ratespiel, das war ein Unfall.", "Ich habe Zimmerpflanzen gesehen, die öfter richtig lagen. Und die waren vertrocknet.",
                ),
                QuizMoment.ONLY_ONE_RIGHT to listOf(
                    "Nur {a} hat überlebt. Der Rest wird gerade zugedeckt.", "{a} richtig. Bei den anderen brennt nicht einmal mehr Notlicht.", "{a}, such dir neue Freunde. Diese hier bremsen dich.",
                ),
                QuizMoment.WRONG to listOf(
                    "{a}, irgendwo sucht ein Dorf nach dir.", "{a}, dein Gehirn hat angerufen. Es kündigt.", "Ruhe in Frieden, {a}s Chancen. Sie wurden nur {b}s Vorsprung alt.",
                    "{a}, selbst mein Grabstein wird mehr wissen.", "Diese Antwort, {a}, war eine Beleidigung für alle, die lesen können.", "{a}, Raten ist erlaubt. Aber doch nicht so schlecht.",
                    "{a} liegt daneben. So wie früher oder später wir alle, nur eben sofort.", "Das war falsch, {a}. Aber mit Anlauf.", "{a}, hast du die Frage gelesen oder nur beweint?",
                ),
                QuizMoment.SLOW to listOf(
                    "{a}, wir haben den Puls gefühlt. Nichts.", "{a} antwortet nicht. Todeszeitpunkt notiert.", "{a} wollte noch etwas sagen. Das wollten viele.", "Langsamer als {a} ist nur die Post aus dem Jenseits.",
                ),
                QuizMoment.PRAISE to listOf(
                    "{a} richtig. Der Leichenbeschauer spricht von einem Wunder.",
                    "Richtig, {a}. Auch eine kaputte Uhr hat ihre zwei Minuten.",
                    "{a}, sehr gut. Damit hast du dein Wissen für dieses Jahr verbraucht.",
                    "Applaus für {a}. Leise bitte, wir wollen niemanden ermutigen.",
                    "{a} lag richtig. Ich nehme eine Beleidigung zurück. Eine.",
                    "Stark, {a}. Das kommt in die Grabrede, da ist noch viel Platz.",
                    "{a} glänzt. Bei dieser Dunkelheit reicht dafür ein Streichholz.",
                ),
                QuizMoment.PERSONAL to listOf(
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
                    "{a} ist nicht auf dem letzten Platz. {a} ist der letzte Platz.", "{a}, unter dir ist nur noch der Friedhof.", "{a} gräbt schon. Tiefer geht es in dieser Tabelle nicht.",
                    "Für {a} zünden wir nachher ein Kerzerl an.", "{a}, deine Punkte passen auf einen Grabstein. Mit Platz für ein Gedicht.",
                ),
                QuizMoment.PAUSE to listOf("{a} ist von uns gegangen. Vorübergehend, leider.", "Verbindung zu {a} verloren. So wie {a} zur Realität.", "Pause. Wir warten auf {a} oder auf den Bestatter, wer eben schneller ist."),
                QuizMoment.BACK to listOf("{a} ist auferstanden. Punkte bringt das trotzdem keine.", "{a} ist zurück. Das Schweigen war schöner."),
                QuizMoment.WINNER to listOf(
                    "{a} gewinnt. Der klügste Mensch in einem sehr kleinen Raum.", "Sieg für {a}. Die Konkurrenz wird eingeäschert.", "{a} hat gewonnen. Das kommt auf den Grabstein, sonst steht ja nicht viel drauf.",
                ),
                QuizMoment.LOSER to listOf(
                    "{a}, wir behalten dich so in Erinnerung, wie du warst: falsch.", "Und {a}? Bitte keine Blumenspenden.", "{a}, geh heim. Und lies unterwegs die Straßenschilder, das ist ein Anfang.",
                ),
            ),
        )
    }
}
