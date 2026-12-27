package com.nuvio.app.features.games

import kotlin.random.Random

/** Rounds in which nobody just taps one of four answers. They come without a clock: thinking counts, not speed. */
internal enum class QuizForm(val title: String, val verb: String, val how: String) {
    MATCH("Was gehört zusammen?", "Zuordnen", "Vier Paare, aber durcheinander. Bring sie zusammen."),
    SORT("Bring Ordnung hinein!", "Sortieren", "Tipp alles in der richtigen Reihenfolge an."),
    PICK("Die große Liste", "Heraussuchen", "Nur ein Teil davon stimmt. Such alle Richtigen heraus."),
    OUT("Raus damit!", "Aussortieren", "Zwei haben sich eingeschlichen. Wirf sie raus."),
}

/**
 * One such round. An answer is a list of places in [items]:
 * MATCH: for every one of [left] the item that belongs to it; SORT: the items in their order;
 * PICK and OUT: the chosen items in any order.
 */
internal data class QuizTask(
    val form: QuizForm,
    val category: String,
    val text: String,
    val items: List<String>,
    val solution: List<Int>,
    val left: List<String> = emptyList(),
) {
    /** So many taps make an answer. */
    val need: Int get() = solution.size

    fun valid(answer: List<Int>): Boolean = answer.size == need && answer.toSet().size == need && answer.all { it in items.indices }

    /** From 0 to 1. */
    fun share(answer: List<Int>): Double = when (form) {
        QuizForm.MATCH -> answer.indices.count { answer[it] == solution[it] } / need.toDouble()
        // Every pair that stands the right way round counts.
        QuizForm.SORT -> {
            val place = solution.withIndex().associate { it.value to it.index }
            var good = 0
            for (a in answer.indices) for (b in a + 1 until answer.size) if (place.getValue(answer[a]) < place.getValue(answer[b])) good++
            // Half of the pairs fit by chance.
            ((good / (need * (need - 1) / 2.0)) * 2 - 1).coerceAtLeast(0.0)
        }
        QuizForm.PICK, QuizForm.OUT -> answer.count { it in solution } / need.toDouble()
    }

    /** The answer in words, one line for each part. */
    val solved: List<String> get() = when (form) {
        QuizForm.MATCH -> left.mapIndexed { i, l -> "$l → ${items[solution[i]]}" }
        QuizForm.SORT -> solution.mapIndexed { i, item -> "${i + 1}. ${items[item]}" }
        QuizForm.PICK, QuizForm.OUT -> solution.map { items[it] }
    }
}

/** Where these rounds come from: long lists, so the same round hardly ever comes twice. */
internal object QuizTasks {
    private class Order(val category: String, val text: String, items: String) {
        val items = items.split(';').map { it.trim() }
    }

    /** [name]: what the [right] ones have in common. */
    private class Group(val category: String, val name: String, right: String, wrong: String) {
        val right = right.split(';').map { it.trim() }
        val wrong = wrong.split(';').map { it.trim() }
    }

    /** One round of [form] from [categories] (empty: all), or null when there is nothing. [used] remembers what was there. */
    fun next(form: QuizForm, categories: Set<String>, used: MutableSet<String>, random: Random): QuizTask? {
        fun <T> choose(all: List<T>, category: (T) -> String, name: (T) -> String): T? {
            val fitting = all.filter { categories.isEmpty() || category(it) in categories }
            if (fitting.isEmpty()) return null
            fun mark(it: T) = Integer.toHexString((form.name + name(it)).hashCode())
            if (fitting.all { mark(it) in used }) used.removeAll(fitting.map(::mark).toSet())
            return fitting.filter { mark(it) !in used }.random(random).also { used += mark(it) }
        }
        return when (form) {
            QuizForm.MATCH -> choose(tables, { it.category }, { it.ask + it.level })?.let { table ->
                val pairs = table.pairs.shuffled(random).distinctBy { it.second }.take(4)
                val items = pairs.map { it.second }.shuffled(random)
                QuizTask(form, table.category, table.ask.replace("%", "…"), items, pairs.map { items.indexOf(it.second) }, pairs.map { it.first })
            }
            QuizForm.SORT -> choose(orders, { it.category }, { it.text })?.let { order ->
                val right = order.items.withIndex().shuffled(random).take(5).sortedBy { it.index }.map { it.value }
                val items = right.shuffled(random).let { if (it == right) it.reversed() else it }
                QuizTask(form, order.category, order.text, items, right.map { items.indexOf(it) })
            }
            QuizForm.PICK -> choose(groups, { it.category }, { it.name })?.let { group ->
                val right = group.right.shuffled(random).take(4 + random.nextInt(2))
                val items = (right + group.wrong.shuffled(random).take(10 - right.size)).shuffled(random)
                QuizTask(form, group.category, "Such alle ${right.size} heraus: ${group.name}", items, right.map { items.indexOf(it) })
            }
            QuizForm.OUT -> choose(groups, { it.category }, { it.name })?.let { group ->
                val wrong = group.wrong.shuffled(random).take(2)
                val items = (wrong + group.right.shuffled(random).take(4)).shuffled(random)
                QuizTask(form, group.category, "Zwei gehören nicht dazu, wirf sie raus: ${group.name}", items, wrong.map { items.indexOf(it) })
            }
        }
    }

    /** Tables with enough different and short answers. */
    private var known: Pair<List<QuizFacts.Table>, List<QuizFacts.Table>>? = null
    private val tables: List<QuizFacts.Table>
        @Synchronized get() {
            val online = QuizOnline.tables
            known?.let { (from, found) -> if (from === online) return found }
            return QuizFacts.tables.filter { t -> t.pairs.map { it.second }.distinct().size >= 6 && t.pairs.all { it.first.length <= 34 && it.second.length <= 26 } }.also { known = online to it }
        }

    private val orders = listOf(
        Order("Geografie", "Größtes Land zuerst (Fläche)", "Russland; Kanada; Brasilien; Australien; Indien; Argentinien; Algerien; Mexiko; Ägypten; Frankreich; Deutschland; Österreich; Luxemburg"),
        Order("Geografie", "Meiste Einwohner zuerst", "Indien; USA; Indonesien; Brasilien; Japan; Deutschland; Italien; Polen; Österreich; Malta"),
        Order("Geografie", "Höchster Berg zuerst", "Mount Everest; K2; Aconcagua; Kilimandscharo; Elbrus; Mont Blanc; Großglockner; Zugspitze; Vesuv"),
        Order("Geografie", "Längster Fluss zuerst", "Nil; Wolga; Donau; Rhein; Elbe; Seine; Themse"),
        Order("Geografie", "Von Wien aus: das Nächste zuerst", "Bratislava; Graz; Prag; Berlin; Paris; Madrid; New York; Sydney"),
        Order("Österreich", "Größtes Bundesland zuerst (Fläche)", "Niederösterreich; Steiermark; Tirol; Oberösterreich; Kärnten; Salzburg; Burgenland; Vorarlberg; Wien"),
        Order("Österreich", "Meiste Einwohner zuerst", "Wien; Graz; Linz; Salzburg; Innsbruck; Klagenfurt; St. Pölten; Eisenstadt"),
        Order("Wissenschaft", "Vom Planeten nahe der Sonne bis ganz nach außen", "Merkur; Venus; Erde; Mars; Jupiter; Saturn; Uranus; Neptun"),
        Order("Wissenschaft", "Das Kälteste zuerst", "Flüssiger Stickstoff; Trockeneis; Schmelzendes Eis; Menschlicher Körper; Kochendes Wasser; Schmelzendes Blei; Schmelzendes Gold; Oberfläche der Sonne"),
        Order("Wissenschaft", "Das Kürzeste zuerst", "Millimeter; Zoll; Fuß; Meter; Kilometer; Englische Meile; Seemeile; Lichtjahr"),
        Order("Wissenschaft", "Das älteste Erdzeitalter zuerst", "Kambrium; Devon; Karbon; Perm; Trias; Jura; Kreide"),
        Order("Tiere", "Das schnellste Tier zuerst", "Wanderfalke im Sturzflug; Gepard; Strauß; Elefant; Riesenschildkröte; Weinbergschnecke"),
        Order("Tiere", "Das schwerste Tier zuerst", "Blauwal; Afrikanischer Elefant; Breitmaulnashorn; Giraffe; Löwe; Dackel; Igel; Hausmaus"),
        Order("Geschichte", "Das Älteste zuerst", "Bau der Cheops-Pyramide; Ermordung Cäsars; Krönung Karls des Großen; Kolumbus erreicht Amerika; Thesen von Martin Luther; Französische Revolution; Untergang der Titanic; Mondlandung; Fall der Berliner Mauer; Euro als Bargeld"),
        Order("Geschichte", "Die deutschen Bundeskanzler, der erste zuerst", "Konrad Adenauer; Ludwig Erhard; Willy Brandt; Helmut Schmidt; Helmut Kohl; Gerhard Schröder; Angela Merkel; Olaf Scholz"),
        Order("Technik & Games", "Die älteste Erfindung zuerst", "Rad; Buchdruck mit beweglichen Lettern; Dampfmaschine von James Watt; Telefon; Auto von Carl Benz; Motorflugzeug; Computer Z3 von Konrad Zuse; World Wide Web; iPhone"),
        Order("Technik & Games", "Die älteste Konsole zuerst", "Atari 2600; NES; Game Boy; PlayStation 1; Xbox; Wii; PlayStation 4; Nintendo Switch; PlayStation 5"),
        Order("Technik & Games", "Was gab es zuerst?", "Google; Wikipedia; Facebook; YouTube; WhatsApp; Instagram; ChatGPT"),
        Order("Film & Serien", "Der älteste Film zuerst", "Casablanca; Psycho; Der Pate; E.T. – Der Außerirdische; Jurassic Park; Titanic; Shrek; Avatar; Die Eiskönigin; Barbie"),
        Order("Allgemein", "Harry Potter, der erste Band zuerst", "Der Stein der Weisen; Die Kammer des Schreckens; Der Gefangene von Askaban; Der Feuerkelch; Der Orden des Phönix; Der Halbblutprinz; Die Heiligtümer des Todes"),
        Order("Allgemein", "Das Wenigste zuerst", "Ein Dutzend; Ein Schock; Ein Gros; Tausend; Eine Million; Eine Milliarde; Eine Billion"),
        Order("Musik", "Der längste Notenwert zuerst", "Ganze Note; Halbe Note; Viertelnote; Achtelnote; Sechzehntelnote"),
    )

    private val groups = listOf(
        Group("Geografie", "Länder der EU", "Österreich; Kroatien; Irland; Malta; Estland; Rumänien; Zypern; Slowenien; Dänemark", "Schweiz; Norwegen; Serbien; Island; Großbritannien; Türkei; Albanien; Ukraine"),
        Group("Geografie", "Hauptstädte", "Canberra; Ottawa; Bern; Ankara; Brasília; Rabat; Wellington; Washington", "Sydney; Toronto; Zürich; Istanbul; Rio de Janeiro; Casablanca; Auckland; New York"),
        Group("Geografie", "Inselstaaten", "Island; Japan; Kuba; Madagaskar; Malta; Neuseeland; Sri Lanka; Philippinen", "Portugal; Thailand; Südkorea; Panama; Vietnam; Ghana; Norwegen; Chile"),
        Group("Österreich", "Nachbarländer von Österreich", "Deutschland; Tschechien; Slowakei; Ungarn; Slowenien; Italien; Schweiz; Liechtenstein", "Kroatien; Polen; Frankreich; Luxemburg; Serbien; Rumänien; Belgien"),
        Group("Österreich", "Bundeskanzler von Österreich", "Bruno Kreisky; Franz Vranitzky; Wolfgang Schüssel; Alfred Gusenbauer; Werner Faymann; Karl Nehammer", "Thomas Klestil; Heinz Fischer; Kurt Waldheim; Rudolf Kirchschläger; Franz Jonas; Helmut Zilk"),
        Group("Tiere", "Säugetiere", "Fledermaus; Delfin; Blauwal; Igel; Känguru; Schnabeltier; Seehund; Otter", "Pinguin; Hai; Krokodil; Frosch; Strauß; Schildkröte; Salamander; Thunfisch"),
        Group("Tiere", "Vögel, die nicht fliegen können", "Pinguin; Strauß; Emu; Kiwi; Nandu; Kakapo", "Flamingo; Storch; Pelikan; Papagei; Schwan; Möwe; Eule"),
        Group("Tiere", "Insekten", "Ameise; Biene; Marienkäfer; Libelle; Heuschrecke; Floh; Schmetterling; Mücke", "Spinne; Skorpion; Tausendfüßer; Zecke; Regenwurm; Schnecke; Assel; Krebs"),
        Group("Tiere", "Wiederkäuer", "Rind; Schaf; Ziege; Reh; Giraffe; Hirsch", "Pferd; Schwein; Hase; Elefant; Esel; Nashorn"),
        Group("Wissenschaft", "Metalle", "Eisen; Gold; Quecksilber; Zinn; Kalzium; Aluminium; Natrium; Titan", "Schwefel; Kohlenstoff; Phosphor; Jod; Chlor; Helium; Sauerstoff; Neon"),
        Group("Wissenschaft", "Primzahlen", "2; 7; 13; 17; 23; 29; 31; 37; 41; 43", "1; 9; 15; 21; 27; 33; 39; 49; 51"),
        Group("Wissenschaft", "Botanisch gesehen eine Beere", "Banane; Tomate; Gurke; Kürbis; Paprika; Weintraube; Kiwi; Melanzani", "Erdbeere; Himbeere; Brombeere; Apfel; Kirsche; Karotte; Pfirsich; Kartoffel"),
        Group("Wissenschaft", "Dafür gab es schon 1901 einen Nobelpreis", "Physik; Chemie; Medizin; Literatur; Frieden", "Mathematik; Musik; Biologie; Architektur; Geschichte; Wirtschaft; Philosophie"),
        Group("Musik", "Blasinstrumente", "Trompete; Klarinette; Oboe; Fagott; Tuba; Horn; Saxofon; Posaune", "Cello; Harfe; Pauke; Bratsche; Klavier; Xylofon; Zither"),
        Group("Musik", "Lieder von Queen", "Bohemian Rhapsody; We Are the Champions; Radio Ga Ga; Don't Stop Me Now; Another One Bites the Dust; Killer Queen", "Hey Jude; Hotel California; Smoke on the Water; Satisfaction; Imagine; Dancing Queen; Africa"),
        Group("Musik", "Lieder von Falco", "Rock Me Amadeus; Der Kommissar; Jeanny; Out of the Dark; Vienna Calling; Junge Roemer; Egoist", "Fürstenfeld; I Am from Austria; Schifoan; Major Tom; 99 Luftballons; Skandal im Sperrbezirk"),
        Group("Film & Serien", "Zeichentrick und Animation von Disney", "Der König der Löwen; Das Dschungelbuch; Bambi; Aladdin; Vaiana; Mulan; Pocahontas; Cap und Capper", "Shrek; Ice Age; Madagascar; Kung Fu Panda; Minions; In einem Land vor unserer Zeit; Das letzte Einhorn"),
        Group("Film & Serien", "Figuren von Marvel", "Iron Man; Hulk; Thor; Spider-Man; Wolverine; Black Panther; Deadpool; Ant-Man", "Batman; Superman; Wonder Woman; The Flash; Aquaman; Joker; Robin; Green Lantern"),
        Group("Technik & Games", "Figuren von Nintendo", "Mario; Link; Kirby; Yoshi; Samus; Donkey Kong; Luigi; Bowser", "Sonic; Lara Croft; Crash Bandicoot; Pac-Man; Rayman; Master Chief; Kratos; Mega Man"),
        Group("Technik & Games", "Programmiersprachen", "Python; Java; Kotlin; Rust; Ruby; Swift; Pascal; Go", "Photoshop; Linux; Chrome; Bluetooth; Excel; Firefox; Android; Outlook"),
        Group("Sport", "Bis 2022 schon Fußball-Weltmeister (Männer)", "Brasilien; Deutschland; Italien; Argentinien; Frankreich; Uruguay; England; Spanien", "Niederlande; Portugal; Kroatien; Belgien; Ungarn; Schweden; Mexiko; Österreich"),
        Group("Sport", "Hier spielt man mit einem Ball", "Handball; Tennis; Rugby; Volleyball; Golf; Hockey auf dem Rasen; Basketball; Wasserball", "Eishockey; Badminton; Curling; Eisstockschießen; Judo; Fechten; Rudern"),
        Group("Allgemein", "Stücke von Shakespeare", "Hamlet; Macbeth; Othello; König Lear; Romeo und Julia; Der Sturm; Ein Sommernachtstraum", "Faust; Nathan der Weise; Die Räuber; Warten auf Godot; Don Carlos; Woyzeck; Antigone"),
        Group("Allgemein", "Käsesorten", "Gouda; Emmentaler; Brie; Feta; Gorgonzola; Manchego; Camembert; Parmesan", "Salami; Chorizo; Prosciutto; Baguette; Hummus; Tofu; Focaccia; Pesto"),
    )

    /** For the tests: every list as it stands. */
    internal val lists: List<List<String>> get() = orders.map { it.items } + groups.map { it.right + it.wrong }
}
