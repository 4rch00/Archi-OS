package com.nuvio.app.features.games

import kotlin.random.Random

/**
 * What the hosts say about what is happening at this very moment: who pressed first, whom everybody is waiting for,
 * how close it is, what the evening looked like. And what the two have to say to each other.
 * {a} and {b}: people. {n}: a number. {t}: a topic.
 */
internal object HostTalk {
    enum class Moment { FIRST, WAITING, NOBODY_YET, TIME, TIGHT, FAR, HALF, ALONE, SECOND, FULL, PERCENT, FASTEST, THINKER, SILENT, SERIES, NUMBERS }

    /** Kind lines for the kind tone; all others get the cheeky ones, with the kind ones now and then in between. */
    fun lines(moment: Moment, tone: QuizTone): List<String> = when (tone) {
        QuizTone.NICE -> kind.getValue(moment)
        QuizTone.CHEEKY -> cheeky.getValue(moment) + kind.getValue(moment)
        else -> cheeky.getValue(moment) + hard[moment].orEmpty()
    }

    /** While they think: nothing about whether it is right, only who does what. */
    fun during(view: QuizView, left: Long, random: Random): Pair<Moment, Map<String, String>>? {
        if (view.phase != QuizPhase.QUESTION || view.task != null || view.voting) return null
        val people = view.players.filter { !it.out && !it.bot && !it.away }
        if (people.size < 2) return null
        val (done, open) = people.partition { it.choice != null || it.guess != null }
        return when {
            open.isEmpty() -> null
            done.isEmpty() -> if (left < view.millis / 2) Moment.NOBODY_YET to emptyMap() else null
            open.size == 1 && done.size > 1 -> Moment.WAITING to mapOf("a" to open.single().name, "n" to "${done.size}")
            left < 6_000 -> Moment.TIME to mapOf("a" to open.random(random).name, "n" to "${open.size}")
            done.size == 1 -> Moment.FIRST to mapOf("a" to done.single().name, "b" to open.random(random).name)
            else -> null
        }
    }

    /** How it stands, every few rounds. */
    fun standing(view: QuizView, rounds: Int): Pair<Moment, Map<String, String>>? {
        val (first, second) = view.ranking.filter { !it.out }.takeIf { it.size > 1 } ?: return null
        if (first.score <= 0) return null
        val gap = first.score - second.score
        val names = mapOf("a" to first.name, "b" to second.name, "n" to "$gap")
        return when {
            rounds > 5 && view.round == rounds / 2 -> Moment.HALF to names
            gap <= 200 -> Moment.TIGHT to names
            gap >= 1_500 -> Moment.FAR to names
            else -> null
        }
    }

    /** After the show: what was remarkable, each about somebody else. */
    fun afterwards(view: QuizView): List<Pair<Moment, Map<String, String>>> {
        val people = view.players.filter { !it.out && !it.bot && (view.stats[it.id]?.asked ?: 0) >= 3 }
        if (people.isEmpty()) return emptyList()
        fun r(p: QuizPlayer) = view.stats.getValue(p.id)
        return listOfNotNull(
            people.maxBy { r(it).percent }.let { Moment.PERCENT to mapOf("a" to it.name, "n" to "${r(it).percent}") },
            people.filter { r(it).fastest != null }.minByOrNull { r(it).fastest!! }?.let { Moment.FASTEST to mapOf("a" to it.name, "n" to spoken(r(it).fastest!!)) },
            people.maxBy { r(it).average }.takeIf { people.size > 1 && r(it).average > 4_000 }?.let { Moment.THINKER to mapOf("a" to it.name, "n" to spoken(r(it).average)) },
            people.maxBy { r(it).run }.takeIf { r(it).run >= 3 }?.let { Moment.SERIES to mapOf("a" to it.name, "n" to "${r(it).run}") },
            people.maxBy { r(it).silent }.takeIf { r(it).silent >= 2 }?.let { Moment.SILENT to mapOf("a" to it.name, "n" to "${r(it).silent}") },
        ).distinctBy { it.second["a"] }
    }

    private fun spoken(ms: Long): String = "${ms / 1000},${ms % 1000 / 100} Sekunden"

    fun fill(line: String, words: Map<String, String>): String = words.entries.fold(line) { text, (key, word) -> text.replace("{$key}", word) }

    private val kind: Map<Moment, List<String>> = mapOf(
        Moment.FIRST to listOf("{a} hat schon getippt. Lasst euch nicht hetzen!", "{a} ist schon fertig. {b}, du hast noch Zeit."),
        Moment.WAITING to listOf("Wir warten noch auf {a}. Ganz in Ruhe.", "{a}, du bist die letzte Hoffnung!"),
        Moment.NOBODY_YET to listOf("Noch keiner? Vertraut eurem Bauch!", "Ihr dürft ruhig tippen."),
        Moment.TIME to listOf("Gleich ist die Zeit um, {a}!", "Nur noch ein paar Sekunden!"),
        Moment.TIGHT to listOf("{a} und {b} liegen nur {n} Punkte auseinander. Wie spannend!", "So knapp wie jetzt war es selten: {n} Punkte."),
        Moment.FAR to listOf("{a} führt mit {n} Punkten. Aber es ist noch alles drin!", "{b}, {n} Punkte kann man aufholen."),
        Moment.HALF to listOf("Halbzeit! {a} führt vor {b}. Ihr seid alle großartig.", "Die Hälfte ist geschafft, und {a} liegt vorn."),
        Moment.ALONE to listOf("Hallo {a}! Du bist die erste Person hier. Such dir den besten Platz aus."),
        Moment.SECOND to listOf("{b} ist da! {a}, jetzt bist du nicht mehr allein."),
        Moment.FULL to listOf("Schon {n} Leute! Das wird ein schöner Abend.", "{n} seid ihr jetzt. Wie gemütlich!"),
        Moment.PERCENT to listOf("{a} hatte {n} Prozent richtig. Großartig!"),
        Moment.FASTEST to listOf("Die schnellste richtige Antwort kam von {a}: {n}!"),
        Moment.THINKER to listOf("{a} hat gründlich nachgedacht, im Schnitt {n}. Gut so!"),
        Moment.SILENT to listOf("{a} hat {n}-mal geschwiegen. Beim nächsten Mal einfach raten!"),
        Moment.SERIES to listOf("{a} hatte {n} richtige am Stück. Bravo!"),
        Moment.NUMBERS to listOf("Alles über den Abend steht in der Statistik.", "Wer es genau wissen will: Die Statistik wartet."),
    )

    private val cheeky: Map<Moment, List<String>> = mapOf(
        Moment.FIRST to listOf(
            "{a} hat schon gedrückt. Mutig. Oder ungelesen.", "{a} ist fertig. Entweder klug oder in Eile.", "Ah, {a} war am schnellsten. Ich sage dazu jetzt noch nichts.", "{a} hat getippt. {b}, was machst du eigentlich beruflich?",
            "{a} legt vor. {b} legt die Stirn in Falten.", "Der Finger von {a} war schneller als der Kopf. Mal sehen, wer recht hatte.", "{a} hat es eilig. Ist der Herd noch an?", "Schon fertig, {a}? Die Frage hatte noch gar nicht ausgeatmet.",
        ),
        Moment.WAITING to listOf(
            "Alle sind fertig. Alle? Nein. {a} liest noch.", "{a}, {n} Leute schauen dich gerade an. Kein Druck.", "Wir warten auf {a}. Ich bestelle inzwischen ein neues Jahr.", "{a}, es sind vier Antworten, kein Mietvertrag.",
            "Ruhe bitte, {a} denkt. Das hört man übrigens.", "{a}, soll ich jemanden anrufen?", "Nur {a} fehlt noch. Wie im Bus, wenn einer das Kleingeld sucht.", "{a}, wir werden alle nicht jünger. Außer mir, ich bin zeitlos.",
        ),
        Moment.NOBODY_YET to listOf(
            "Niemand? Gar niemand? Ich höre den Kühlschrank.", "Diese Stille kenne ich sonst nur aus meinen Liebesbriefen.", "Ihr könnt auch gemeinsam falsch liegen. Das verbindet.", "Hat jemand das Internet abgedreht, oder ist das euer Gesicht beim Denken?",
            "Die Antwort kommt nicht von selbst. Ich habe es probiert.", "Ich zähle hier still mit. Null. Immer noch null.",
        ),
        Moment.TIME to listOf(
            "Noch {n} Leute ohne Antwort und fast keine Zeit. Ein Klassiker.", "{a}, die Uhr läuft schneller als du.", "Jetzt oder nie, {a}. Ich tippe auf nie.", "Letzte Sekunden! Panik ist auch eine Strategie.",
            "{a}, irgendetwas. Drück irgendetwas!", "Die Zeit rennt. {a} spaziert.",
        ),
        Moment.TIGHT to listOf(
            "{n} Punkte zwischen {a} und {b}. Da passt kein Blatt Papier dazwischen, und lesen könntet ihr es eh nicht.", "{a}, dreh dich nicht um. {b} ist {n} Punkte hinter dir.", "{a} führt mit {n} Punkten. Das ist kein Vorsprung, das ist ein Rundungsfehler.",
            "{b}, noch {n} Punkte. Das schaffst sogar du.", "{a} und {b} schenken sich nichts. Vor allem keine richtigen Antworten.",
        ),
        Moment.FAR to listOf(
            "{a} führt mit {n} Punkten. {b}, hast du das Spiel schon gestartet?", "{n} Punkte Vorsprung für {a}. Ich überlege, den anderen Liegestühle zu bringen.", "{a} ist {n} Punkte weg. Winkt noch einmal!", "{b}, {n} Punkte Rückstand. Mathematisch möglich, menschlich schwierig.",
        ),
        Moment.HALF to listOf(
            "Halbzeit. {a} führt, {b} hofft, und ich sehe dabei blendend aus.", "Die Hälfte ist vorbei. {a} vorn, {b} dahinter, der Rest dekorativ.", "Halbzeit! Zeit für Orangen und Ausreden. {b}, du fängst mit den Ausreden an.",
        ),
        Moment.ALONE to listOf("{a} ist da. Ganz allein. Das passt zu den Punkten von später.", "Willkommen, {a}. Du führst! Genieß es, das hält nicht.", "{a}, du bist zu früh oder die anderen sind klüger."),
        Moment.SECOND to listOf("{b} kommt dazu. {a}, jetzt gibt es jemanden, gegen den du verlieren kannst.", "{a} und {b}. Schon ist es ein Duell.", "{b} ist da. {a}, das war es mit dem ersten Platz."),
        Moment.FULL to listOf("{n} Leute. Und trotzdem wird es wieder an mir hängen.", "{n} Gäste, vier Antworten. Rechnet euch aus, wie das endet.", "{n}! Ich wusste nicht, dass ihr so viele Freunde habt. Ihr wahrscheinlich auch nicht."),
        Moment.PERCENT to listOf("{a} hatte {n} Prozent richtig. Der Rest war Publikum.", "{n} Prozent für {a}. Das ist fast so gut wie mein Aussehen.", "{a}, {n} Prozent. Ich verneige mich. Innerlich. Ein wenig."),
        Moment.FASTEST to listOf("{a} brauchte einmal nur {n}. In der Zeit habe ich nicht einmal Luft geholt.", "{n}, {a}. So schnell war heute keiner richtig.", "Der schnellste Daumen gehört {a}: {n}. Bitte versichern lassen."),
        Moment.THINKER to listOf("{a} dachte im Schnitt {n} nach. Man konnte zusehen, wie die Kerze herunterbrannte.", "{n} im Schnitt, {a}. Gut Ding will Weile haben. Sehr viel Weile.", "{a}, {n} pro Frage. Andere heiraten schneller."),
        Moment.SILENT to listOf("{a} hat {n}-mal gar nichts gesagt. Schweigen ist Gold, aber hier gab es Punkte.", "{n}-mal keine Antwort, {a}. Warst du kurz weg, oder immer?"),
        Moment.SERIES to listOf("{n} richtige hintereinander, {a}. Ich habe zwischendurch nachgesehen, ob du schummelst.", "{a} mit {n} am Stück. Das nennt man eine Serie, oder ein Versehen mit Ausdauer."),
        Moment.NUMBERS to listOf("Wer noch mehr Wahrheit verträgt: Unten gibt es die Statistik.", "In der Statistik steht, wer heute wirklich gedacht hat. Öffnen auf eigene Gefahr.", "Die Zahlen des Abends liegen bereit. Zahlen lügen nicht. Leider."),
    )

    private val hard: Map<Moment, List<String>> = mapOf(
        Moment.FIRST to listOf("{a} hat gedrückt. Die Frage und {a} haben sich dabei nicht kennengelernt.", "{a} war am schnellsten. Das sagt man auch von Leuten, die gegen Glastüren laufen."),
        Moment.WAITING to listOf("{a}, sogar die Pflanze dort hat schon getippt.", "{n} Leute altern gerade, {a}. Deinetwegen.", "Alle warten auf {a}. Wie immer, nehme ich an."),
        Moment.NOBODY_YET to listOf("So viele Köpfe und kein einziger Gedanke. Ein Naturschauspiel.", "Ich habe Wachsfiguren moderiert, die waren spontaner."),
        Moment.TIME to listOf("{a}, falsch ist immer noch besser als gar nichts. Darin hast du ja Übung.", "Tick, tack, {a}. Das ist die Uhr, nicht dein Kopf."),
        Moment.TIGHT to listOf("{n} Punkte zwischen {a} und {b}. Ein Kampf auf Augenhöhe. Auf Kniehöhe, um genau zu sein."),
        Moment.FAR to listOf("{n} Punkte, {b}. Ich würde aufgeben, aber ich habe ja auch Stolz.", "{a} führt mit {n}. Der Rest von euch spielt offenbar ein anderes Spiel."),
        Moment.HALF to listOf("Halbzeit. {a} führt, {b} leidet, und die anderen haben hoffentlich nette Hobbys."),
        Moment.PERCENT to listOf("{a}: {n} Prozent. Unter Blinden, ihr wisst schon."),
        Moment.THINKER to listOf("{a}, {n} pro Frage. Gletscher haben mir Nachrichten geschrieben, ob alles in Ordnung ist."),
        Moment.SILENT to listOf("{a} hat {n}-mal geschwiegen. Ehrlich gesagt waren das die stärksten Momente."),
    )

    /** Only when both are in the show: one starts, the other has the last word. */
    val duets: List<Pair<String, String>> = listOf(
        "Victoria, du siehst heute beinahe so gut aus wie ich." to "Ego, mein Lieber, sogar der Vorhang sieht besser aus als du.",
        "Ich habe übrigens alle Antworten gewusst." to "Natürlich. Sie stehen ja vor dir auf der Karte.",
        "Wer von uns beiden ist eigentlich der Star?" to "Schätzchen, wer das fragen muss, ist es nicht.",
        "Ich finde, das Publikum ist heute besonders klug." to "Du schaust gerade in den Spiegel, Ego.",
        "Soll ich ihnen einen Tipp geben?" to "Gib ihnen lieber ein Taschentuch.",
        "Früher haben die Leute für meine Stimme bezahlt." to "Ja, damit du aufhörst.",
        "Wie lange machen wir das schon zusammen?" to "Lange genug, dass ich dafür Schmerzensgeld bekommen sollte.",
        "Ich habe heute extra meinen besten Anzug an." to "Dann möchte ich die anderen lieber nicht sehen.",
        "Glaubst du, jemand hier kann gewinnen?" to "Jemand muss. Das steht so in den Regeln.",
        "Ich könnte auch ohne Karten moderieren." to "Das hast du letzte Woche getan. Wir haben heute noch Beschwerden.",
        "Mir ist, als hätte jemand gelacht." to "Das war die Heizung, Ego.",
        "Ich bin der letzte Graf meiner Familie." to "Die anderen haben rechtzeitig den Namen geändert.",
        "Sie mögen mich, das spüre ich." to "Das ist die Zugluft.",
        "Wollen wir einmal tauschen, du sagst die klugen Sachen?" to "Ich dachte, das machen wir die ganze Zeit.",
        "Was machst du, wenn die Show vorbei ist?" to "Mich freuen.",
        "Ich habe einen Witz vorbereitet." to "Ego, nein. Hier sitzen Menschen.",
    )
}
