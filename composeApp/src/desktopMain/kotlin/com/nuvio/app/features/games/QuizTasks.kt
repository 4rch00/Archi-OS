package com.nuvio.app.features.games

import kotlin.random.Random

/** Rounds in which nobody just taps one of four answers. They come without a clock: thinking counts, not speed. */
internal enum class QuizForm(val title: String, val verb: String, val how: String) {
    MATCH("Was gehört zusammen?", "Zuordnen", "Vier Paare, aber eine Antwort bleibt übrig. Bring zusammen, was zusammengehört."),
    SORT("Bring Ordnung hinein!", "Sortieren", "Tipp alles in der richtigen Reihenfolge an."),
    PICK("Die große Liste", "Heraussuchen", "Nur ein Teil davon stimmt. Such alle Richtigen heraus."),
    OUT("Raus damit!", "Aussortieren", "Drei haben sich eingeschlichen. Wirf sie raus."),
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
            return QuizWheel.any(fitting.filter { mark(it) !in used }, random, category).also { used += mark(it) }
        }
        return when (form) {
            QuizForm.MATCH -> choose(tables, { it.category }, { it.ask + it.level })?.let { table ->
                val mixed = table.pairs.shuffled(random).distinctBy { it.second }
                val pairs = mixed.take(4)
                // One answer too many, and it fits none of the four.
                val none = mixed.drop(4).firstOrNull { more -> table.pairs.none { it.second == more.second && pairs.any { p -> p.first == it.first } } }
                val items = (pairs + listOfNotNull(none)).map { it.second }.shuffled(random)
                QuizTask(form, table.category, table.ask.replace("%", "…"), items, pairs.map { items.indexOf(it.second) }, pairs.map { it.first })
            }
            QuizForm.SORT -> choose(orders, { it.category }, { it.text })?.let { order ->
                // Neighbours, mostly: what lies far apart is no riddle.
                val from = random.nextInt((order.items.size - SORTED - 1).coerceAtLeast(1))
                val right = order.items.withIndex().drop(from).take(SORTED + 2).shuffled(random).take(SORTED).sortedBy { it.index }.map { it.value }
                val items = right.shuffled(random).let { if (it == right) it.reversed() else it }
                QuizTask(form, order.category, order.text, items, right.map { items.indexOf(it) })
            }
            QuizForm.PICK -> choose(groups, { it.category }, { it.name })?.let { group ->
                val right = group.right.shuffled(random).take(4 + random.nextInt(2))
                val items = (right + group.wrong.shuffled(random).take(10 - right.size)).shuffled(random)
                QuizTask(form, group.category, "Such alle ${right.size} heraus: ${group.name}", items, right.map { items.indexOf(it) })
            }
            QuizForm.OUT -> choose(groups, { it.category }, { it.name })?.let { group ->
                val wrong = group.wrong.shuffled(random).take(3)
                val items = (wrong + group.right.shuffled(random).take(5)).shuffled(random)
                QuizTask(form, group.category, "Drei gehören nicht dazu, wirf sie raus: ${group.name}", items, wrong.map { items.indexOf(it) })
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

    private const val SORTED = 6

    private val orders = listOf(
        Order("Film & Serien", "Der älteste große Kinohit zuerst", "Krieg der Sterne; Das Imperium schlägt zurück; Harry Potter und der Stein der Weisen; Spider-Man mit Tobey Maguire; Iron Man; The Avengers; Guardians of the Galaxy; Black Panther; Avengers: Endgame"),
        Order("Film & Serien", "Der älteste Disney-Film zuerst", "Schneewittchen; Bambi; Cinderella; Das Dschungelbuch; Arielle; Der König der Löwen; Mulan; Lilo & Stitch; Küss den Frosch; Die Eiskönigin; Vaiana; Encanto"),
        Order("Film & Serien", "Welcher James-Bond-Darsteller kam zuerst?", "Sean Connery; George Lazenby; Roger Moore; Timothy Dalton; Pierce Brosnan; Daniel Craig"),
        Order("Film & Serien", "Welche Serie lief zuerst?", "Die Simpsons; Friends; South Park; Die Sopranos; Lost; Breaking Bad; Game of Thrones; Stranger Things; Squid Game"),
        Order("Technik & Games", "Das älteste Spiel zuerst", "Pong; Pac-Man; Tetris; Super Mario Bros.; Sonic the Hedgehog; Tomb Raider; Die Sims; World of Warcraft; Minecraft; Fortnite; Elden Ring"),
        Order("Technik & Games", "Das kleinste Speichermaß zuerst", "Bit; Byte; Kilobyte; Megabyte; Gigabyte; Terabyte; Petabyte"),
        Order("Musik", "Der älteste Hit zuerst", "Satisfaction; Bohemian Rhapsody; Dancing Queen; Last Christmas; Smells Like Teen Spirit; Wonderwall; Lose Yourself; Umbrella; Poker Face; Gangnam Style; Shape of You; Blinding Lights"),
        Order("Musik", "Die älteste Band zuerst (Gründung)", "The Rolling Stones; Pink Floyd; Queen; ABBA; AC/DC; Metallica; Nirvana; Backstreet Boys; Linkin Park"),
        Order("Sport", "Die Fußball-Weltmeister der Männer, der früheste Titel zuerst", "Frankreich 1998; Brasilien 2002; Italien 2006; Spanien 2010; Deutschland 2014; Argentinien 2022"),
        Order("Sport", "Die kürzeste Strecke zuerst", "Stadionrunde; 800-Meter-Lauf; 1.500-Meter-Lauf; 5.000-Meter-Lauf; Halbmarathon; Marathon; Radstrecke beim Ironman"),
        Order("Allgemein", "Beim Poker: das schwächste Blatt zuerst", "Höchste Karte; Ein Paar; Zwei Paare; Drilling; Straße; Flush; Full House; Vierling; Straight Flush"),
        Order("Allgemein", "Die älteste Marke zuerst", "Nintendo; Ford; BMW; Disney; Ferrari; Microsoft; Red Bull; Amazon; Netflix; Spotify"),
        Order("Tiere", "Das Tier mit der kürzesten Tragzeit zuerst", "Hamster; Kaninchen; Hund; Löwe; Schaf; Kuh; Pferd; Giraffe; Elefant"),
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
        Group("Film & Serien", "Filme von Quentin Tarantino", "Pulp Fiction; Kill Bill; Django Unchained; Reservoir Dogs; Jackie Brown; Inglourious Basterds; The Hateful Eight", "Fight Club; Sin City; Snatch; Goodfellas; Drive; Scarface; Casino; Heat"),
        Group("Film & Serien", "Filme mit Leonardo DiCaprio", "Titanic; Inception; The Revenant; Shutter Island; The Wolf of Wall Street; Catch Me If You Can; Blood Diamond; Django Unchained", "Interstellar; Fight Club; Gladiator; The Dark Knight; Forrest Gump; Ocean’s Eleven; The Prestige; Cast Away"),
        Group("Film & Serien", "Filme von Christopher Nolan", "Inception; Interstellar; Memento; Tenet; Dunkirk; Oppenheimer; The Dark Knight; The Prestige", "Gravity; Matrix; Shutter Island; Der Marsianer; Blade Runner; Arrival; Fight Club; Avatar"),
        Group("Film & Serien", "Figuren aus Game of Thrones", "Jon Snow; Arya Stark; Tyrion Lannister; Daenerys Targaryen; Cersei Lannister; Brienne von Tarth; Samwell Tarly", "Aragorn; Geralt von Riva; Legolas; Ragnar Lothbrok; Saruman; Ciri; Boromir; Yennefer"),
        Group("Film & Serien", "Figuren aus Die Simpsons", "Ned Flanders; Moe Szyslak; Krusty; Mr. Burns; Ralph Wiggum; Apu; Milhouse", "Stewie Griffin; Eric Cartman; Bender; Roger; Kenny McCormick; Glenn Quagmire; Philip J. Fry"),
        Group("Musik", "Lieder von Michael Jackson", "Thriller; Billie Jean; Beat It; Bad; Smooth Criminal; Earth Song; Black or White; Man in the Mirror", "Purple Rain; Careless Whisper; Kiss; Like a Prayer; Uptown Funk; Yeah!; Let’s Dance; Faith"),
        Group("Musik", "Lieder von Eminem", "Lose Yourself; Stan; Without Me; Mockingbird; The Real Slim Shady; Rap God; Not Afraid", "In da Club; Still D.R.E.; Hot in Herre; Empire State of Mind; Gold Digger; Candy Shop; Gangsta’s Paradise"),
        Group("Musik", "Lieder von Rammstein", "Du hast; Sonne; Engel; Mein Herz brennt; Amerika; Ich will; Deutschland; Ohne dich", "Haus am See; Schrei nach Liebe; Tage wie diese; Durch den Monsun; Major Tom; Leuchtturm; Schwarz zu Blau"),
        Group("Musik", "Frauen mit Welthits aus den 2000ern", "Rihanna; Lady Gaga; Shakira; Beyoncé; Britney Spears; Nelly Furtado; Avril Lavigne; Kylie Minogue", "Dua Lipa; Billie Eilish; Cyndi Lauper; Olivia Rodrigo; Bonnie Tyler; Sabrina Carpenter; Donna Summer"),
        Group("Technik & Games", "Spiele von Rockstar Games", "Red Dead Redemption; GTA: Vice City; Bully; L.A. Noire; Max Payne 3; GTA: San Andreas; Manhunt", "Watch Dogs; Mafia; Saints Row; Just Cause; Far Cry; Driver; Sleeping Dogs; True Crime"),
        Group("Technik & Games", "Pokémon der ersten Generation", "Pikachu; Glurak; Relaxo; Mewtu; Enton; Karpador; Gengar; Evoli", "Lucario; Togepi; Feurigel; Plinfa; Quajutsu; Lugia; Bauz; Celebi"),
        Group("Sport", "Spieler, die schon für Real Madrid gespielt haben", "Zinédine Zidane; David Beckham; David Alaba; Luka Modrić; Toni Kroos; Luís Figo; Raúl; Ronaldo Nazário", "Lionel Messi; Andrés Iniesta; Francesco Totti; Steven Gerrard; Thierry Henry; Neymar; Carles Puyol; Paolo Maldini"),
        Group("Sport", "Mannschaften aus der NBA", "Lakers; Celtics; Bulls; Heat; Warriors; Knicks; Spurs; Raptors", "Patriots; Yankees; Cowboys; Red Sox; Packers; Rangers; Bruins; Steelers"),
        Group("Allgemein", "Gott oder Göttin aus Griechenland", "Zeus; Athene; Poseidon; Hermes; Artemis; Hades; Dionysos; Ares", "Jupiter; Mars; Odin; Venus; Anubis; Neptun; Loki; Merkur"),
        Group("Allgemein", "Nudelsorten", "Penne; Farfalle; Linguine; Rigatoni; Orecchiette; Fusilli; Tagliatelle; Conchiglie", "Risotto; Polenta; Bruschetta; Burrata; Focaccia; Caprese; Tiramisu; Antipasti"),
        Group("Allgemein", "Automarken aus Italien", "Ferrari; Lancia; Maserati; Alfa Romeo; Lamborghini; Fiat; Pagani", "Bugatti; Seat; McLaren; Koenigsegg; Škoda; Lotus; Dacia; Aston Martin"),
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
