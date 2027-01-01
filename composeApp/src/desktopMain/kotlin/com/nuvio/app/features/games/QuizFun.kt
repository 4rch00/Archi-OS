package com.nuvio.app.features.games

import kotlin.random.Random

private fun mark(text: String) = Integer.toHexString(text.hashCode())

/** One that has not been there yet; when all have, it starts again. */
private fun <T> fresh(all: List<T>, used: MutableSet<String>, random: Random, text: (T) -> String): T {
    if (all.all { mark(text(it)) in used }) used.removeAll(all.map { mark(text(it)) }.toSet())
    return all.filter { mark(text(it)) !in used }.random(random).also { used += mark(text(it)) }
}

/** Puzzles instead of knowledge. */
internal object QuizRiddles {
    private const val TITLE = "Rätselspaß"

    private fun table(ask: String, facts: String): List<QuizQuestion> {
        val pairs = facts.trim().split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        val random = Random(ask.hashCode())
        return pairs.map { (key, value) -> QuizQuestion(TITLE, ask.replace("%", key), value, pairs.map { it.second }.filter { it != value }.distinct().shuffled(random).take(3), 2) }
    }

    private const val WORDS = "Feuerwehr,Schnitzel,Vollmond,Badewanne,Kühlschrank,Fernseher,Regenschirm,Lederhose,Zahnbürste,Tischtennis,Marmelade,Schokolade,Bratwurst,Knoblauch,Fledermaus,Trampolin,Pinguin,Krokodil,Schmetterling,Handtuch," +
        "Flughafen,Taschenlampe,Schneemann,Luftballon,Eichhörnchen,Dudelsack,Geburtstag,Wassermelone,Achterbahn,Hängematte,Kartoffel,Saxophon,Vampir,Mitternacht,Silvester,Feuerwerk,Bleigießen,Sektglas"

    /** Letters mixed up, or the word from behind; the wrong ones are about as long. */
    private fun words(random: Random): QuizQuestion {
        val all = WORDS.split(',')
        val word = all.random(random)
        val wrong = all.filter { it != word }.shuffled(random).sortedBy { kotlin.math.abs(it.length - word.length) }.take(3)
        if (random.nextInt(3) == 0) return QuizQuestion(TITLE, "Rückwärts gelesen: ${word.lowercase().reversed().uppercase()}", word, wrong, 1)
        var mixed = word.uppercase().toList().shuffled(random)
        while (mixed.joinToString("") == word.uppercase()) mixed = mixed.shuffled(random)
        return QuizQuestion(TITLE, "Buchstabensalat: ${mixed.joinToString(" ")}", word, wrong, 2)
    }

    /** Quick sums; the wrong ones are close by. */
    private fun sums(random: Random): QuizQuestion {
        val a = 6 + random.nextInt(14)
        val b = 3 + random.nextInt(7)
        val c = 5 + random.nextInt(40)
        val right = a * b - c
        return QuizQuestion(TITLE, "Schnell im Kopf: $a × $b − $c", "$right", listOf(right + 10, right - 2, right + b).distinct().filter { it != right }.let { it + (right + 1) }.distinct().take(3).map(Int::toString), 2)
    }

    private val tables: List<List<QuizQuestion>> = listOf(
        table(
            "Film, schlecht erklärt: %",
            "Ein großes Schiff fährt, bis es nicht mehr fährt=Titanic; Eltern zählen beim Packen schlecht, Einbrecher leiden=Kevin – Allein zu Haus; Kleiner Mann wandert drei Filme lang, um Schmuck wegzuwerfen=Der Herr der Ringe; " +
                "Ein Hai versaut allen den Strandurlaub=Der weiße Hai; Teurer Zoo eröffnet zu früh=Jurassic Park; Ein Vater sucht seinen Sohn und fragt dabei nur Fische=Findet Nemo; " +
                "Junge zieht in ein Internat und fast jedes Jahr will ihn derselbe Lehrkörper umbringen=Harry Potter; Mann im Anzug braucht vier Filme, weil jemand seinem Hund etwas getan hat=John Wick; " +
                "Ratte macht Karriere in der Gastronomie=Ratatouille; Mann läuft sehr viel und redet auf einer Parkbank=Forrest Gump; Roboter räumt auf und verliebt sich=WALL·E; " +
                "Jugendlicher bringt mit einem Auto fast seine Eltern auseinander=Zurück in die Zukunft; Eine Bombe im Bus und niemand darf bremsen=Speed; Junggesellenabschied, und keiner weiß mehr etwas=Hangover; " +
                "Alter Mann bindet Ballons an sein Haus, statt umzuziehen=Oben; Männer mit Staubsaugern jagen Gespenster=Ghostbusters; Diebe schlafen sich durch einen Auftrag=Inception",
        ),
        table(
            "Welcher Film steckt in den Bildern? %",
            "🚢🧊💔=Titanic; 🦁👑=Der König der Löwen; 🦖🏝️=Jurassic Park; 🐠🔍=Findet Nemo; 👻🚫=Ghostbusters; 🕷️🧑=Spider-Man; 🏠👦🎄=Kevin – Allein zu Haus; 💍🌋🧙=Der Herr der Ringe; 🎈🏠👴=Oben; " +
                "🦇🧑🌃=Batman; ❄️👭⛄=Die Eiskönigin; 🐼🥋=Kung Fu Panda; 🧟‍♂️🐶💊=I Am Legend; 🍫🏭=Charlie und die Schokoladenfabrik; 🚗⚡⏰=Zurück in die Zukunft; 👽🚲🌕=E.T.; 🏴‍☠️🌊=Fluch der Karibik; 🤖❤️🌱=WALL·E; 🧸🤠🚀=Toy Story; " +
                "🦈🏖️😱=Der weiße Hai; 🥊🇺🇸🏆=Rocky; 🤵🔫🍸=James Bond; 👨‍🚀🌽🕳️=Interstellar; 💊🔴🔵=Matrix; 🐷🐑🏆=Ein Schweinchen namens Babe; 🌪️👠🐕=Der Zauberer von Oz; 🧙‍♂️⚡🏰=Harry Potter; 🦍🏙️✈️=King Kong; 🚌💣=Speed; 🏃🍫🪑=Forrest Gump; " +
                "🐜🧑=Ant-Man; 🕺🪩=Saturday Night Fever; 🍉💃=Dirty Dancing; 🧜‍♀️🌊=Arielle; 🥀👹👸=Die Schöne und das Biest; 🧞🪔=Aladdin; 🐘👂🎪=Dumbo; 🐺💃🧛=Twilight; 👗💄💗=Barbie; ⚔️🏛️🦁=Gladiator; 🐕🐕🐕🧥=101 Dalmatiner; 🍌🟡👓=Minions; " +
                "🃏😢=Joker; 🏝️🏐=Cast Away; 🎭👻🎶=Das Phantom der Oper; 🐀👨‍🍳=Ratatouille; 👨‍👩‍👧‍👦🦸=Die Unglaublichen; 😀😢😡🧠=Alles steht Kopf",
        ),
        table(
            "Welches Wort steckt dahinter? %",
            "🔥+👨=Feuerwehrmann; 🌧️+☂️=Regenschirm; 🧊+🐻=Eisbär; 🌙+🚶=Schlafwandler; 🦷+🪥=Zahnbürste; ✋+👟=Handschuh; 🐢+🏃=Schneckentempo; 🌻+🛢️=Sonnenblumenöl; 💧+🍈=Wassermelone; 🐝+🏠=Bienenstock; 🍎+🥧=Apfelkuchen; 🎂+📅=Geburtstag; 🥔+🍟=Pommes; 🐦+🏠=Vogelhaus; 👂+💍=Ohrring",
        ),
        table(
            "Wie geht das Sprichwort weiter? %",
            "Wer im Glashaus sitzt …=soll nicht mit Steinen werfen; Viele Köche …=verderben den Brei; Der frühe Vogel …=fängt den Wurm; Wer anderen eine Grube gräbt …=fällt selbst hinein; Lügen haben …=kurze Beine; " +
                "Morgenstund …=hat Gold im Mund; Was du heute kannst besorgen …=das verschiebe nicht auf morgen; Einem geschenkten Gaul …=schaut man nicht ins Maul; Übung …=macht den Meister; Hunde, die bellen …=beißen nicht; " +
                "Der Apfel fällt …=nicht weit vom Stamm; Wer zuletzt lacht …=lacht am besten; Stille Wasser …=sind tief; In der Nacht …=sind alle Katzen grau; Kleinvieh …=macht auch Mist",
        ),
        table(
            "Sprichwort, kompliziert gesagt: %",
            "Das morgendliche Federvieh sichert sich das Kriechtier=Der frühe Vogel fängt den Wurm; Unwahrheiten verfügen über verkürzte Gliedmaßen=Lügen haben kurze Beine; Eine Überzahl an Küchenpersonal schadet der Mahlzeit=Viele Köche verderben den Brei; " +
                "Bei Dunkelheit verlieren Haustiere ihre Farbe=In der Nacht sind alle Katzen grau; Lautstarke Vierbeiner verzichten auf Zahneinsatz=Hunde, die bellen, beißen nicht; Kernobst landet in unmittelbarer Nähe seines Ursprungs=Der Apfel fällt nicht weit vom Stamm; " +
                "Bei Geschenken mit Hufen entfällt die Zahnkontrolle=Einem geschenkten Gaul schaut man nicht ins Maul; Wiederholung erzeugt Fachpersonal=Übung macht den Meister; Geräuscharme Gewässer reichen weit hinunter=Stille Wasser sind tief",
        ),
        table(
            "Österreichisch für Fortgeschrittene: Was ist %?",
            "ein Paradeiser=eine Tomate; ein Sackerl=eine Tüte; eine Fisole=eine grüne Bohne; ein Häferl=eine Tasse; der Karfiol=der Blumenkohl; ein Sessel=ein Stuhl; ein Beistrich=ein Komma; ein Schlagobers=Schlagsahne; ein Tixo=ein Klebeband; " +
                "eine Marille=eine Aprikose; ein Erdapfel=eine Kartoffel; ein Kasten=ein Schrank; ein Stiegenhaus=ein Treppenhaus; ein Polster=ein Kissen; ein Gspusi=eine Liebelei; ein Pickerl=ein Aufkleber; ein Packerl=ein Päckchen; ein Lulatsch=ein sehr großer Mensch; ein Schmäh=ein Witz oder Trick",
        ),
        table(
            "Welches Tier? %",
            "Es trägt Frack und watschelt=Pinguin; Es schläft bis zu 20 Stunden und frisst Eukalyptus=Koala; Es hat drei Herzen und acht Arme=Oktopus; Es hängt zum Schlafen kopfüber=Fledermaus; Es wechselt die Farbe und schielt in zwei Richtungen=Chamäleon; " +
                "Es legt Eier, hat einen Schnabel und trotzdem Fell=Schnabeltier; Es schläft im Stehen und hat Streifen=Zebra; Es ist das langsamste Säugetier=Faultier; Es hat Rüssel und vergisst angeblich nichts=Elefant; Es spuckt, wenn es beleidigt ist=Lama",
        ),
    )

    val all: List<QuizQuestion> = tables.flatten()

    /** One kind of riddle; a round stays with one, so everybody gets into it. */
    class Kind(val title: String, val how: String, val next: (MutableSet<String>, Random) -> QuizQuestion)

    private fun kind(title: String, how: String, table: Int) = Kind(title, how) { used, random -> fresh(tables[table], used, random) { it.text } }

    val kinds: List<Kind> = listOf(
        kind("🎬 Filme in Emojis", "Ein Film, nur mit kleinen Bildern erzählt. Welcher ist es?", 1),
        kind("🙈 Filme, schlecht erklärt", "Ein berühmter Film, ganz mies nacherzählt. Welcher ist es?", 0),
        kind("🧩 Wörter in Emojis", "Zwei Bilder ergeben zusammen ein Wort. Welches?", 2),
        kind("🗣️ Sprichwörter", "Der Anfang steht da. Wie geht es weiter?", 3),
        kind("🎓 Kompliziert gesagt", "Ein Sprichwort, unnötig schlau formuliert. Welches steckt dahinter?", 4),
        kind("🇦🇹 Österreichisch für Fortgeschrittene", "Ein Wort von hier. Was ist gemeint?", 5),
        kind("🐾 Welches Tier?", "Eine Beschreibung, ein Tier. Welches?", 6),
        Kind("🔤 Buchstabensalat", "Ein Wort, durcheinander oder rückwärts. Welches ist es?") { _, random -> words(random) },
        Kind("🧮 Schnell im Kopf", "Kleine Rechnungen, große Panik.") { _, random -> sums(random) },
    )

    fun next(kind: Int, used: MutableSet<String>, random: Random): QuizQuestion = kinds[kind].next(used, random)
}

/** What somebody has to do in front of everyone. Harmless, short, and done sitting or standing. */
internal object QuizStage {
    val verdicts = listOf("🏆 Oscarreif!", "👏 Gar nicht schlecht", "😬 Zum Fremdschämen", "🚪 Bitte nie wieder")

    private val all = listOf(
        "{a}, gackere zehn Sekunden lang wie ein beleidigtes Huhn!", "{a}, verkauf uns in 20 Sekunden ein benutztes Taschentuch!", "{a}, sag dreimal schnell: Fischers Fritz fischt frische Fische!",
        "{a}, sag dreimal schnell: Blaukraut bleibt Blaukraut und Brautkleid bleibt Brautkleid!", "{a}, mach einen Staubsauger nach, der sich verschluckt!", "{a}, lies den letzten Einkaufszettel vor wie eine Liebeserklärung!",
        "{a}, erklär mit ernstem Gesicht, warum Socken verschwinden!", "{a}, stell ohne Worte einen Pinguin dar, der seinen Schlüssel sucht!", "{a}, halte eine Dankesrede für den Preis „Bester Sesselsitzer des Jahres“!",
        "{a}, sag den Wetterbericht an, während du durch einen Sturm gehst!", "{a}, summ ein bekanntes Lied, und die anderen erraten es!", "{a}, lach wie ein Bösewicht, und zwar so richtig!",
        "{a}, mach ein Alltagsgeräusch nach, und die anderen erraten es!", "{a}, beschreib das Zimmer wie ein Immobilienmakler, der verzweifelt ist!", "{a}, tanz zehn Sekunden lang nur mit den Augenbrauen!",
        "{a}, entschuldige dich bei einem Möbelstück deiner Wahl!", "{a}, kommentiere wie beim Fußball, wie jemand hier gerade trinkt!", "{a}, erzähl einen Witz. Wenn keiner lacht, erklär ihn!",
        "{a}, mach zehn Sekunden Zeitlupe: Du hast gerade im Lotto gewonnen!", "{a}, sprich 20 Sekunden wie ein Navi, das beleidigt ist!", "{a}, ruf in Zeitlupe nach dem Kellner!", "{a}, spiel einen Vampir beim Zahnarzt!",
        "{a}, sag das Alphabet rückwärts, so weit du kommst!", "{a}, mach allen hier in 20 Sekunden ein ehrliches Kompliment!", "{a}, erkläre einem Außerirdischen, was Silvester ist!", "{a}, verrate deinen schlechtesten Vorsatz für das neue Jahr!",
    )

    fun next(used: MutableSet<String>, random: Random): String = fresh(all, used, random) { it }
}

/** Four things that are all fine; the rarest one wins. */
internal object QuizMinority {
    private val all = listOf(
        "Was isst du heute um Mitternacht?" to listOf("🍕 Pizza", "🍔 Burger", "🍜 Suppe", "🥗 Salat"), "Welches Tier wärst du gern für einen Tag?" to listOf("🦅 Adler", "🐬 Delfin", "🐈 Katze", "🦥 Faultier"),
        "Wohin geht die Reise?" to listOf("🏝️ Insel", "🏔️ Berge", "🌆 Großstadt", "🚀 Weltall"), "Welche Superkraft nimmst du?" to listOf("🕊️ Fliegen", "👻 Unsichtbar sein", "🧠 Gedanken lesen", "⏳ Zeit anhalten"),
        "Welche Zahl nimmst du?" to listOf("3", "7", "12", "42"), "Was nimmst du mit auf die einsame Insel?" to listOf("🔪 Messer", "📻 Radio", "🛌 Kissen", "🧴 Sonnencreme"),
        "Welche Farbe?" to listOf("🔴 Rot", "🔵 Blau", "🟢 Grün", "🟣 Violett"), "Womit fährst du nach Hause?" to listOf("🚕 Taxi", "🛴 Roller", "🚜 Traktor", "🐎 Pferd"),
        "Welchen Beruf hättest du im Mittelalter?" to listOf("⚔️ Ritter", "🍞 Bäcker", "🃏 Hofnarr", "👑 König"), "Was ist das Schlimmste am Aufstehen?" to listOf("⏰ Der Wecker", "🥶 Die Kälte", "🗣️ Andere Menschen", "📅 Der ganze Tag"),
        "Was macht Alucard in der Badewanne?" to listOf("🎶 Singen", "🦆 Mit der Ente reden", "😴 Schlafen", "🩸 Fragt lieber nicht"), "Welche Tür nimmst du?" to listOf("🚪 Die linke", "🚪 Die mittlere", "🚪 Die rechte", "🪟 Das Fenster"),
    )

    fun next(random: Random): Pair<String, List<String>> = all.random(random)
}

/** Something to laugh about between two questions. It teases about the game only. */
internal object QuizBreaks {
    private val dares = listOf(
        "Alle gleichzeitig: Zeigt auf den, der als Nächster die Runde Getränke holt!", "Alle kurz aufstehen, einmal schütteln, hinsetzen. Das war euer Sport für heute.", "Wer jetzt als Letzter die Hand hebt, holt die Snacks!",
        "Stoßt an! Womit, ist Alucard egal, Hauptsache nicht mit ihm.", "Tauscht die Plätze. Vielleicht lag es ja am Sofa.", "Schaut euch zehn Sekunden ernst an. Wer lacht, sagt etwas Nettes über seinen linken Nachbarn.",
        "Alle machen gleichzeitig ihr Lieblingstier nach. Drei, zwei, eins, los!", "Klatscht für den Letzten. Er hat es sich nicht verdient, aber er braucht es.",
        "Alle summen gleichzeitig dasselbe Lied. Abgesprochen wird nichts.", "Jeder sagt schnell, was er als Letztes gegessen hat. Der Peinlichste holt Nachschub.", "Macht ein Gruppenfoto. Alle schauen so, als hätten sie die letzte Frage gewusst.",
        "Zwanzig Sekunden Stille. Wer zuerst redet, erzählt einen Witz.", "Zeigt alle gleichzeitig auf den, der heute am meisten schummelt.", "Schreibt mit dem Finger eine Zahl in die Luft. Der linke Nachbar muss sie erraten.",
        "Alle stehen auf einem Bein, bis es weitergeht. Ja, wirklich alle.", "Der Älteste darf jetzt dem Jüngsten eine Frage stellen. Punkte gibt es keine, nur Ehre.", "Trommelwirbel auf dem Tisch, bitte! Danke. Es passiert trotzdem nichts.",
        "Sagt gemeinsam: Alucard ist der beste Moderator der Welt. Lauter!", "Jeder macht sein bestes Siegergesicht. Man weiß ja nie, ob man es noch braucht.",
    )

    fun next(view: QuizView, people: List<QuizPlayer>, random: Random): Pair<String, List<String>> {
        val order = people.sortedByDescending { it.score }
        val first = order.first().name
        val last = order.last().name
        val some = people.random(random).name
        val best = people.maxBy { it.right }
        val awards = listOf(
            "🏅 Goldene Schlaftablette: $last. Augen auf, es wird noch etwas!", "🥇 $first führt und tut so, als wäre das Können.", "🔮 $some hat heute schon öfter geraten als gewusst. Behauptet Alucard.",
            "🧠 Hirn des Abends bisher: ${best.name} mit ${best.right} richtigen Antworten.", "📉 Zwischen $first und $last liegen ${order.first().score - order.last().score} Punkte und ein ganzes Weltbild.",
            "🕵️ $some schaut verdächtig oft zum Nachbarn. Wir sagen nichts.", "🎭 Bester Gesichtsausdruck bei einer falschen Antwort: $some.", "🍀 $last braucht jetzt Glück, einen Joker oder neue Freunde.",
        ).shuffled(random).take(2)
        val facts = QuizRecord.awards(view).shuffled(random).take(3)
        return listOf("🍿 Kurze Pause", "🥂 Durchschnaufen!", "🧛 Alucards Zwischenbericht", "📰 Eilmeldung aus dem Wohnzimmer").random(random) to (if (facts.size == 3) facts + awards.take(1) else facts + awards) + dares.random(random)
    }
}
