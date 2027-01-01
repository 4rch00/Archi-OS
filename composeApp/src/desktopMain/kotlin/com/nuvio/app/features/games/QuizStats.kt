package com.nuvio.app.features.games

import kotlin.random.Random

/** What one player has done tonight, question by question: for the numbers on the screen, and for the host, who forgets nothing. */
internal data class QuizRecord(
    val asked: Int = 0,
    val right: Int = 0,
    /** Without any answer. */
    val silent: Int = 0,
    /** Taken together, for the questions that were answered. */
    val time: Long = 0,
    val timed: Int = 0,
    /** The quickest right answer. */
    val fastest: Long? = null,
    /** Right ones in a row, the best there was. */
    val run: Int = 0,
    /** Wrong ones in a row, now. */
    val cold: Int = 0,
    /** By topic: right, and how many there were. */
    val themes: Map<String, Pair<Int, Int>> = emptyMap(),
    val place: Int = 0,
    val placeBefore: Int = 0,
) {
    val percent: Int get() = if (asked == 0) 0 else right * 100 / asked
    val average: Long get() = if (timed == 0) 0 else time / timed

    companion object {
        /** Everybody's record after this question; only real questions count, no votes and no guesses. */
        fun after(view: QuizView): Map<String, QuizRecord> {
            val places = view.ranking.withIndex().associate { (i, p) -> p.id to i + 1 }
            val counts = view.task == null && view.estimate == null && !view.voting && view.rightChoice != null
            return view.players.associate { p ->
                val r = (view.stats[p.id] ?: QuizRecord()).let { it.copy(placeBefore = it.place, place = places.getValue(p.id)) }
                if (!counts || p.out || p.choice == QuizGame.PASS || p.choice == QuizGame.SAT_OUT) return@associate p.id to r
                val hit = p.choice == view.rightChoice
                val theme = r.themes[view.category] ?: (0 to 0)
                p.id to r.copy(
                    asked = r.asked + 1, right = r.right + if (hit) 1 else 0, silent = r.silent + if (p.choice == null) 1 else 0,
                    time = r.time + if (p.choice == null) 0 else p.took, timed = r.timed + if (p.choice == null) 0 else 1,
                    fastest = if (hit) minOf(r.fastest ?: Long.MAX_VALUE, p.took) else r.fastest,
                    run = maxOf(r.run, if (hit) p.streak else 0), cold = if (hit) 0 else r.cold + 1,
                    themes = r.themes + (view.category to (theme.first + (if (hit) 1 else 0) to theme.second + 1)),
                )
            }
        }

        fun seconds(ms: Long): String = "${ms / 1000},${(ms % 1000 / 10).toString().padStart(2, '0')} s"

        /** What is worth a little prize, each for somebody else as far as it goes. */
        fun awards(view: QuizView): List<String> {
            val people = view.players.filter { !it.out && (view.stats[it.id]?.asked ?: 0) >= 3 }
            if (people.size < 2) return emptyList()
            fun r(p: QuizPlayer) = view.stats.getValue(p.id)
            return listOfNotNull(
                people.filter { r(it).fastest != null }.minByOrNull { r(it).fastest!! }?.let { "⚡ Schnellster Finger: ${it.name} mit ${seconds(r(it).fastest!!)}" },
                people.maxBy { r(it).percent }.let { "🧠 Die beste Quote: ${it.name}, ${r(it).right} von ${r(it).asked} richtig (${r(it).percent} %)" },
                people.maxBy { r(it).run }.takeIf { r(it).run >= 3 }?.let { "🔥 Längste Serie: ${it.name} mit ${r(it).run} richtigen hintereinander" },
                people.maxBy { r(it).average }.let { "🐌 Der große Denker: ${it.name} braucht im Schnitt ${seconds(r(it).average)}" },
                people.flatMap { p -> r(p).themes.filter { it.value.second >= 2 && it.value.first == it.value.second }.map { p to it } }.maxByOrNull { it.second.value.second }?.let { (p, t) -> "🎓 Professor für ${t.key}: ${p.name}, ${t.value.first} von ${t.value.second}" },
                people.flatMap { p -> r(p).themes.filter { it.value.second >= 2 && it.value.first == 0 }.map { p to it } }.maxByOrNull { it.second.value.second }?.let { (p, t) -> "🕳️ Noch viel zu entdecken: ${p.name} und ${t.key}, 0 von ${t.value.second}" },
                people.maxBy { r(it).silent }.takeIf { r(it).silent >= 2 }?.let { "😴 Hat oft geschwiegen: ${it.name}, ${r(it).silent}-mal keine Antwort" },
            )
        }

        /** The table of the evening: what stands in it, and how wide it is. */
        val columns = listOf("Spieler" to 2.3f, "Punkte" to 0.9f, "Richtig" to 1.5f, "Im Schnitt" to 1.1f, "Schnellste" to 1.1f, "Serie" to 0.7f, "Stark in" to 1.8f, "Schwach in" to 1.8f)

        /** One row of it, without the name. */
        fun cells(view: QuizView, id: String): List<String> {
            val r = view.stats[id] ?: QuizRecord()
            val topics = r.themes.entries.filter { it.value.second > 0 }
            val best = topics.filter { it.value.first > 0 }.maxWithOrNull(compareBy({ it.value.first.toFloat() / it.value.second }, { it.value.first }))
            val worst = topics.filter { it.value.first < it.value.second && it.key != best?.key }.minWithOrNull(compareBy({ it.value.first.toFloat() / it.value.second }, { -it.value.second }))
            fun told(t: Map.Entry<String, Pair<Int, Int>>?) = t?.let { "${it.key} ${it.value.first}/${it.value.second}" } ?: "–"
            return listOf(
                "${view.players.firstOrNull { it.id == id }?.score ?: 0}", if (r.asked == 0) "–" else "${r.right} von ${r.asked} · ${r.percent} %",
                if (r.timed == 0) "–" else seconds(r.average), r.fastest?.let(::seconds) ?: "–", if (r.run == 0) "–" else "${r.run}", told(best), told(worst),
            )
        }

        /** The own numbers in one line, for the phone. */
        fun line(view: QuizView, id: String): String {
            val r = view.stats[id] ?: return ""
            val place = view.ranking.indexOfFirst { it.id == id } + 1
            return "Platz $place von ${view.players.size}" + if (r.asked == 0) "" else " · ${r.right} von ${r.asked} richtig" + if (r.timed == 0) "" else " · im Schnitt ${seconds(r.average)}"
        }

        /**
         * What he has noticed about somebody. Nobody hears such things about looks or origin, only about the
         * game: {a} the name, {n} a number, {t} a topic, {b} who is next to them in the table.
         */
        fun remark(view: QuizView, tone: QuizTone, random: Random, only: String? = null): String? {
            val people = view.players.filter { !it.out && !it.bot && (only == null || it.id == only) }
            val found = people.flatMap { p ->
                val r = view.stats[p.id] ?: return@flatMap emptyList()
                val hit = p.choice == view.rightChoice
                val theme = r.themes[view.category] ?: (0 to 0)
                val next = view.ranking.getOrNull(r.place - 2)
                fun say(key: String, n: Any = "") = listOf(Triple(p, key, n.toString()))
                buildList {
                    if (!hit && r.cold >= 3) addAll(say("cold", r.cold))
                    if (!hit && theme.second >= 2 && theme.first == 0) addAll(say("weak", theme.second))
                    if (hit && theme.second >= 2 && theme.first == theme.second) addAll(say("strong", theme.second))
                    if (!hit && p.choice != null && p.took in 1..1_800) addAll(say("hasty", seconds(p.took)))
                    if (hit && p.took in 1..1_500) addAll(say("quick", seconds(p.took)))
                    if (hit && p.took > view.millis * 3 / 4) addAll(say("late", seconds(p.took)))
                    if (r.placeBefore - r.place >= 2) addAll(say("up", r.placeBefore - r.place))
                    if (r.placeBefore in 1 until r.place - 1) addAll(say("down", r.place - r.placeBefore))
                    if (r.asked >= 6 && r.percent <= 25 && !hit) addAll(say("low", r.percent))
                    if (r.asked >= 6 && r.percent >= 80 && hit) addAll(say("high", r.percent))
                    if (hit && next != null && next.score - p.score in 1..250) addAll(say("close", next.score - p.score))
                }
            }
            val (p, key, n) = found.ifEmpty { return null }.random(random)
            val lines = Lines.getValue(key)[when (tone) { QuizTone.NICE -> 0; QuizTone.CHEEKY -> 1; QuizTone.MERCILESS -> 2; else -> 3 }]
            val above = view.ranking.getOrNull((view.stats[p.id]?.place ?: 1) - 2)?.name.orEmpty()
            return lines.random(random).replace("{a}", p.name).replace("{n}", n).replace("{t}", view.category).replace("{b}", above)
        }

        /** From kind to without any shame. */
        private val Lines: Map<String, List<List<String>>> = mapOf(
            "cold" to listOf(
                listOf("{a}, {n}-mal daneben, aber die nächste gehört dir!", "Kopf hoch, {a}. Nach {n} falschen muss eine richtige kommen."),
                listOf("{a}, das war die {n}. falsche am Stück. Auch eine Serie!", "{n} daneben hintereinander, {a}. So treffsicher vorbei schießt sonst keiner.", "{a}, seit {n} Fragen warte ich auf dich. Lass dir Zeit, ich bin unsterblich."),
                listOf("{a}: {n} falsche in Folge. Ein Würfel hätte längst Mitleid gehabt.", "{n}-mal hintereinander falsch, {a}. Das ist kein Pech mehr, das ist ein System.", "{a}, {n} Nieten am Stück. Der Kaugummiautomat hat eine bessere Quote."),
                listOf("{n} falsche am Stück, {a}. Wenn du jetzt das Gegenteil von dem tippst, was du denkst, gewinnst du noch.", "{a}, {n}-mal daneben. Dein Gehirn hat nicht Pause, es hat gekündigt und die Schlüssel abgegeben.", "{a}, {n} in Folge falsch. Ich habe Zimmerpflanzen moderiert, die gefährlicher waren.", "Leute, {a} hat {n} am Stück versaut. Bitte alle einmal langsam klatschen."),
            ),
            "weak" to listOf(
                listOf("{t} ist heute nicht dein Freund, {a}. Dafür kommt gleich etwas anderes.", "{a}, {t} üben wir noch!"),
                listOf("{a} und {t}: {n} Fragen, null Treffer. Das wird keine Liebesgeschichte.", "{t}, {a}? Lass es. Einfach lassen.", "{a}, in {t} steht es jetzt {n} zu null. Für {t}."),
                listOf("{t}: {a} hat von {n} Fragen keine gewusst. Ich glaube, {t} hat Hausverbot erteilt.", "{a}, {t} ist für dich kein Thema, das ist ein Tatort.", "{n}-mal {t}, {n}-mal nichts. {a} macht keine halben Sachen."),
                listOf("{a} und {t}, das ist wie ein Fisch und ein Fahrrad. Nur dass der Fisch {n} Fragen geschafft hätte.", "{n}-mal {t}, {n}-mal Blödsinn, {a}. In der Schule hast du da aus dem Fenster geschaut, oder? Und zwar von außen.", "{a}, wenn {t} dich anruft: nicht abheben. Es will sein Geld zurück."),
            ),
            "strong" to listOf(
                listOf("{t} kann {a} richtig gut: {n} von {n}!", "{a}, in {t} macht dir keiner etwas vor."),
                listOf("{t}: {a} hat alle {n} gewusst. Wer hat dir das Buch geliehen?", "{a} und {t}, {n} von {n}. Streber, aber ein sympathischer.", "Achtung bei {t}: {a} kennt sich aus. Mehr Fragen dazu gibt es jetzt nicht."),
                listOf("{a} weiß bei {t} alles. Dafür sonst halt nichts.", "{n} von {n} in {t}, {a}. Endlich wissen wir, wofür der Platz in deinem Kopf verbraucht wurde."),
                listOf("{n} von {n} in {t}, {a}. Das erklärt, warum für alles andere kein Platz mehr war.", "{a} hat in {t} alles richtig. Irgendein Hobby braucht man, wenn sonst keiner anruft."),
            ),
            "hasty" to listOf(
                listOf("In {n} getippt, {a}! Ein bisschen langsamer, dann stimmt es auch.", "{a}, so schnell! Nur die Richtung war falsch."),
                listOf("{n}, {a}! Und falsch. Du bist der Schnellste auf dem falschen Weg.", "{a} hat nach {n} gedrückt. Die Frage war da noch gar nicht fertig mit dir.", "Falsch in {n}, {a}. Rekord, leider der andere."),
                listOf("{a} braucht {n} für eine falsche Antwort. Andere müssen dafür nachdenken.", "{n}, {a}. So schnell war noch niemand ahnungslos."),
                listOf("{n}, {a}. So schnell falsch liegt sonst nur der Wetterbericht für nächstes Jahr.", "{a} hat {n} gebraucht, um sich zu blamieren. Effizient, das muss man dir lassen.", "{a}, lesen kommt VOR drücken. Ich sage es dir nur, weil es offensichtlich noch keiner getan hat."),
            ),
            "quick" to listOf(
                listOf("{n}! {a}, das war blitzschnell.", "{a} in {n}. Wahnsinn!"),
                listOf("{a} in {n}. Hast du die Frage überhaupt gelesen?", "{n}, {a}! Der Daumen glüht. Bitte einmal pusten.", "{a} drückt nach {n}. Die anderen suchen noch die Brille."),
                listOf("{a} in {n}. Der Rest war da noch beim ersten Wort.", "{n}, {a}. Entweder du bist gut, oder das Handy kann Gedanken lesen. Ich tippe aufs Handy."),
                listOf("{a} in {n}. Und ihr anderen? Habt ihr die Buchstaben einzeln begrüßt?", "{n}, {a}. Ich verlange einen Dopingtest und die Herausgabe des Spickzettels."),
            ),
            "late" to listOf(
                listOf("Nach {n} noch richtig, {a}. Ruhe bewahrt!", "{a} lässt sich Zeit, und es lohnt sich."),
                listOf("{a} hat {n} überlegt, und es stimmt. Man hat es rattern gehört.", "{n}, {a}. Wie guter Wein, nur ohne Geschmack."),
                listOf("Richtig nach {n}, {a}. Die Punkte sind in der Zwischenzeit verdunstet.", "{a} hat es gewusst. Das Wissen musste nur erst aus dem Keller kommen, {n} lang."),
                listOf("{n} für eine richtige Antwort, {a}. Da hatte jemand Ladebalken im Gesicht.", "{a}, {n}. In der Zeit habe ich zwei Leute ausgetrunken und die Gläser abgewaschen."),
            ),
            "up" to listOf(
                listOf("{a} klettert {n} Plätze nach oben. Weiter so!", "{n} Plätze gewonnen, {a}!"),
                listOf("{a} macht {n} Plätze gut. Jemand sollte die Leiter wegziehen.", "{n} Plätze nach oben, {a}. Nicht nach unten schauen!"),
                listOf("{a} steigt um {n} Plätze. Oben ist es auch nicht klüger, nur höher.", "{n} Plätze rauf, {a}. Die Überholten sollten sich schämen, und zwar jetzt."),
                listOf("{a} überholt gleich {n} von euch. Überholt! Von {a}! Denkt da bitte heute Nacht darüber nach.", "{n} Plätze gewonnen, {a}. Gegen Leute, die bremsen, ist das auch keine Kunst."),
            ),
            "down" to listOf(
                listOf("{a} verliert {n} Plätze. Die holst du dir wieder!", "Kleiner Rutscher, {a}. Es ist noch lange nicht vorbei."),
                listOf("{a} rutscht {n} Plätze ab. Da unten ist wenigstens mehr Platz.", "{n} Plätze nach unten, {a}. War der Ausblick dort oben so schlecht?"),
                listOf("{a} fällt {n} Plätze. Ich habe den Aufprall bis hierher gehört.", "{n} Plätze verloren, {a}. Die Schwerkraft ist heute treuer als dein Wissen."),
                listOf("{a} stürzt um {n} Plätze ab. Bitte nicht helfen, es ist gerade so schön anzusehen.", "{n} Plätze im freien Fall, {a}. Fallschirm gab es keinen, den hättest du dir erspielen müssen."),
            ),
            "low" to listOf(
                listOf("{a}, {n} Prozent bisher. Da ist noch richtig viel Luft nach oben!", "{a}, jede Frage ist eine neue Chance."),
                listOf("{a} steht bei {n} Prozent richtig. Raten bringt fünfundzwanzig. Nur so als Idee.", "{n} Prozent, {a}. Der Akku deines Handys wäre beleidigt."),
                listOf("{n} Prozent richtig, {a}. Mit geschlossenen Augen kämst du auf fünfundzwanzig.", "{a}, {n} Prozent. Das ist keine Quote, das ist ein Hilferuf."),
                listOf("{n} Prozent, {a}. Eine Taube, die auf das Handy kackt, trifft öfter die richtige Antwort.", "{a}, bei {n} Prozent schalten andere Geräte ab, um sich selbst zu schützen.", "{a} hat {n} Prozent richtig. Wir könnten dich gegen einen Würfel tauschen, aber der Würfel hat abgelehnt."),
            ),
            "high" to listOf(
                listOf("{a} hat {n} Prozent richtig. Beeindruckend!", "{n} Prozent, {a}. Ganz stark."),
                listOf("{a} steht bei {n} Prozent. Kann jemand bitte das WLAN dort abdrehen?", "{n} Prozent richtig, {a}. Langsam wird es unheimlich."),
                listOf("{a}: {n} Prozent richtig. Und was macht ihr anderen beruflich?", "{n} Prozent, {a}. Gegen diese Runde ist das allerdings wie ein Sieg gegen Möbel."),
                listOf("{n} Prozent, {a}. Der Rest von euch drückt zusammengerechnet den Notrufknopf.", "{a} hat {n} Prozent. Ihr anderen seid heute hauptsächlich Publikum. Und nicht einmal gutes."),
            ),
            "close" to listOf(
                listOf("{a} fehlen nur noch {n} Punkte auf {b}. Spannend!", "{a} ist {b} dicht auf den Fersen."),
                listOf("{b}, dreh dich um: {a} ist nur noch {n} Punkte hinter dir.", "{n} Punkte trennen {a} von {b}. Ellbogen raus!"),
                listOf("Nur {n} Punkte zwischen {a} und {b}. {b}, jetzt wäre ein guter Moment für Panik.", "{a} riecht schon das Parfüm von {b}: noch {n} Punkte."),
                listOf("{b}, {a} ist {n} Punkte hinter dir. Ausgerechnet {a}! Das wird dir in der Familie ewig nachhängen.", "{n} Punkte noch, dann ist {a} an {b} vorbei. {b}, tu etwas. Irgendetwas. Etwas Kluges wäre neu."),
            ),
        )
    }
}
