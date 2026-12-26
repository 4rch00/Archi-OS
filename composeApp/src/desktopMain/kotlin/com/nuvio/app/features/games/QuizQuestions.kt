package com.nuvio.app.features.games

/** One question; the right answer is [right], the others are [wrong]. */
internal data class QuizQuestion(val category: String, val text: String, val right: String, val wrong: List<String>)

/** Archi OS' own questions: category | question | right answer | three wrong ones. */
internal object QuizQuestions {
    val all: List<QuizQuestion> by lazy {
        Text.trim().lines().map { line ->
            val p = line.trim().split('|')
            QuizQuestion(p[0], p[1], p[2], p.drop(3))
        }
    }

    val categories: List<String> by lazy { all.map { it.category }.distinct() }

    private const val Text = """
Allgemein|Wie viele Minuten hat ein Tag?|1440|1240|1640|2400
Allgemein|Welche Farbe entsteht, wenn man Blau und Gelb mischt?|Grün|Orange|Violett|Braun
Allgemein|Wie viele Felder hat ein Schachbrett?|64|48|72|81
Allgemein|Wie viele Karten hat ein Pokerblatt ohne Joker?|52|48|54|32
Allgemein|Welcher Tag folgt auf den 28. Februar in einem Schaltjahr?|29. Februar|1. März|30. Februar|2. März
Allgemein|Wie viele Augen hat ein normaler Würfel insgesamt?|21|18|24|20
Allgemein|Wofür steht die Abkürzung „LED“?|Leuchtdiode|Laserdruck|Ladegerät|Lichtdecke
Allgemein|Wie viele Saiten hat eine klassische Gitarre?|6|4|5|8
Allgemein|Welche römische Zahl steht für 50?|L|C|D|X
Allgemein|Wie viele Zentimeter hat ein Zoll ungefähr?|2,54|1,54|3,54|4,54
Allgemein|Welches Tier ist auf dem Porsche-Logo zu sehen?|Pferd|Löwe|Stier|Adler
Allgemein|Wie nennt man ein Wort, das man vorwärts und rückwärts gleich liest?|Palindrom|Anagramm|Synonym|Akronym
Allgemein|Aus welchem Land kommt der Gouda ursprünglich?|Niederlande|Frankreich|Schweiz|Dänemark
Allgemein|Was ist die Hauptzutat von Hummus?|Kichererbsen|Linsen|Bohnen|Erbsen
Allgemein|Aus welcher Frucht wird klassischer Cidre gemacht?|Apfel|Traube|Pfirsich|Kirsche
Allgemein|Wie viele Stunden Zeitunterschied entsprechen etwa 15 Längengraden?|1 Stunde|2 Stunden|30 Minuten|4 Stunden
Geografie|Was ist die Hauptstadt von Australien?|Canberra|Sydney|Melbourne|Perth
Geografie|Was ist die Hauptstadt von Kanada?|Ottawa|Toronto|Vancouver|Montreal
Geografie|Welches ist der flächenmäßig größte Staat der Erde?|Russland|Kanada|China|USA
Geografie|Welcher Ozean ist der größte?|Pazifik|Atlantik|Indischer Ozean|Arktischer Ozean
Geografie|Was ist die Hauptstadt der Türkei?|Ankara|Istanbul|Izmir|Antalya
Geografie|Was ist die Hauptstadt von Brasilien?|Brasília|Rio de Janeiro|São Paulo|Salvador
Geografie|Durch welche Stadt fließt die Themse?|London|Dublin|Paris|Edinburgh
Geografie|Auf welchem Kontinent liegt Ägypten zum größten Teil?|Afrika|Asien|Europa|Südamerika
Geografie|Welches Land hat die Form eines Stiefels?|Italien|Griechenland|Portugal|Norwegen
Geografie|Wie heißt der höchste Berg der Erde über dem Meeresspiegel?|Mount Everest|K2|Kilimandscharo|Mont Blanc
Geografie|Welcher Staat liegt vollständig innerhalb von Südafrika?|Lesotho|Namibia|Botswana|Simbabwe
Geografie|Was ist die Hauptstadt der Schweiz (Bundesstadt)?|Bern|Zürich|Genf|Basel
Geografie|Zu welchem Land gehört Grönland politisch?|Dänemark|Norwegen|Kanada|Island
Geografie|Welche Stadt liegt auf zwei Kontinenten?|Istanbul|Kairo|Moskau|Athen
Geografie|Was ist die Hauptstadt von Marokko?|Rabat|Casablanca|Marrakesch|Tanger
Geografie|Welche große Wüste liegt in Nordafrika?|Sahara|Gobi|Atacama|Kalahari
Österreich|Wie viele Bundesländer hat Österreich?|9|8|10|16
Österreich|Wie heißt der höchste Berg Österreichs?|Großglockner|Wildspitze|Dachstein|Großvenediger
Österreich|Was ist die Landeshauptstadt der Steiermark?|Graz|Leoben|Bruck an der Mur|Kapfenberg
Österreich|In welcher Stadt wurde Mozart geboren?|Salzburg|Wien|Linz|Innsbruck
Österreich|Welcher Fluss fließt durch Wien?|Donau|Inn|Mur|Salzach
Österreich|Wie heißt der große Vergnügungspark mit Riesenrad in Wien?|Prater|Schönbrunn|Naschmarkt|Augarten
Österreich|Was ist die Landeshauptstadt von Vorarlberg?|Bregenz|Dornbirn|Feldkirch|Bludenz
Österreich|Welches Bundesland ist flächenmäßig das größte?|Niederösterreich|Steiermark|Tirol|Oberösterreich
Österreich|Womit wird ein echtes Wiener Schnitzel gemacht?|Kalb|Schwein|Huhn|Pute
Österreich|Welcher See teilt sich auf Österreich und Ungarn auf?|Neusiedler See|Wörthersee|Attersee|Bodensee
Österreich|Was ist am 26. Oktober in Österreich?|Nationalfeiertag|Staatsvertragstag|Leopolditag|Tag der Arbeit
Österreich|Was ist ein „Paradeiser“?|Tomate|Kartoffel|Pfirsich|Marille
Österreich|Was ist ein „Erdapfel“?|Kartoffel|Apfel|Rübe|Kürbis
Österreich|Wie heißt die Hauptstadt des Burgenlands?|Eisenstadt|Neusiedl|Oberwart|Mattersburg
Wissenschaft|Welches chemische Zeichen hat Gold?|Au|Go|Ag|Gd
Wissenschaft|Welches chemische Zeichen hat Eisen?|Fe|Ei|Ir|In
Wissenschaft|Welcher Planet ist der Sonne am nächsten?|Merkur|Venus|Mars|Erde
Wissenschaft|Welcher Planet ist der größte im Sonnensystem?|Jupiter|Saturn|Neptun|Uranus
Wissenschaft|Wie viele Planeten hat unser Sonnensystem?|8|7|9|10
Wissenschaft|Bei wie viel Grad Celsius gefriert Wasser unter normalem Druck?|0|−4|4|−10
Wissenschaft|In welcher Einheit misst man den elektrischen Widerstand?|Ohm|Volt|Ampere|Watt
Wissenschaft|In welcher Einheit misst man die elektrische Spannung?|Volt|Ohm|Watt|Hertz
Wissenschaft|Was ist das häufigste Gas in der Luft?|Stickstoff|Sauerstoff|Kohlendioxid|Argon
Wissenschaft|Wie viele Bits hat ein Byte?|8|4|16|10
Wissenschaft|Welches Organ pumpt das Blut durch den Körper?|Herz|Lunge|Leber|Niere
Wissenschaft|Wie viele Knochen hat ein erwachsener Mensch ungefähr?|206|106|306|406
Wissenschaft|Was ist das größte Organ des Menschen?|Haut|Leber|Lunge|Gehirn
Wissenschaft|Wer entwickelte die Relativitätstheorie?|Albert Einstein|Isaac Newton|Nikola Tesla|Max Planck
Wissenschaft|Was ist das härteste natürliche Mineral?|Diamant|Quarz|Topas|Saphir
Wissenschaft|Wie lange braucht das Licht von der Sonne zur Erde ungefähr?|8 Minuten|8 Sekunden|8 Stunden|80 Minuten
Tiere|Wie viele Beine hat eine Spinne?|8|6|10|12
Tiere|Welches ist das schnellste Landtier?|Gepard|Löwe|Antilope|Pferd
Tiere|Welches ist das größte Tier der Erde?|Blauwal|Afrikanischer Elefant|Walhai|Pottwal
Tiere|Wie viele Herzen hat ein Oktopus?|3|1|2|8
Tiere|Welcher Vogel ist der größte der Welt?|Strauß|Emu|Kondor|Albatros
Tiere|Wie heißt ein weibliches Wildschwein?|Bache|Keiler|Ricke|Fähe
Tiere|Wie nennt man ein junges Reh?|Kitz|Kalb|Frischling|Welpe
Tiere|Was fressen Große Pandas fast ausschließlich?|Bambus|Eukalyptus|Fisch|Nüsse
Tiere|Welches Säugetier kann aktiv fliegen?|Fledermaus|Flughörnchen|Gleitbeutler|Kein Säugetier
Tiere|Wo leben Eisbären in freier Wildbahn?|Arktis|Antarktis|Beide Pole|Patagonien
Tiere|Zu welcher Gruppe gehört der Delfin?|Säugetiere|Fische|Reptilien|Amphibien
Tiere|Was trägt ein Dromedar auf dem Rücken?|1 Höcker|2 Höcker|Keinen Höcker|3 Höcker
Sport|Wie viele Spieler stehen pro Fußballmannschaft beim Anpfiff am Feld?|11|10|12|9
Sport|Wie lange dauert ein Fußballspiel ohne Nachspielzeit?|90 Minuten|80 Minuten|100 Minuten|60 Minuten
Sport|Wie lang ist ein Marathon ungefähr?|42,2 km|40 km|45,5 km|38,4 km
Sport|Wie viele Punkte bringt ein Wurf von hinter der Dreierlinie im Basketball?|3|2|1|4
Sport|Wie viele Ringe hat das olympische Symbol?|5|4|6|7
Sport|In welcher Sportart gibt es einen „Hole-in-one“?|Golf|Billard|Bowling|Darts
Sport|Wie viele Kegel („Pins“) stehen beim Bowling?|10|9|12|8
Sport|Was ist die höchste Punktzahl mit drei Darts?|180|150|200|170
Sport|Welche Farbe hat das Trikot des Gesamtführenden bei der Tour de France?|Gelb|Grün|Rosa|Rot
Sport|Wie viele Spieler einer Volleyballmannschaft stehen am Feld (Halle)?|6|5|7|11
Sport|In welcher Sportart wird der Stanley Cup vergeben?|Eishockey|Football|Baseball|Golf
Sport|Welches Land gewann die Fußball-WM 2014?|Deutschland|Argentinien|Brasilien|Spanien
Sport|Wo findet das berühmte Hahnenkamm-Rennen statt?|Kitzbühel|Schladming|Wengen|Garmisch
Sport|Welcher Verein spielt im Santiago Bernabéu?|Real Madrid|FC Barcelona|Atlético Madrid|FC Sevilla
Musik|Welche Band sang „Bohemian Rhapsody“?|Queen|The Beatles|Pink Floyd|Led Zeppelin
Musik|Aus welchem Land kommt ABBA?|Schweden|Norwegen|Dänemark|Finnland
Musik|Wer ist als „King of Pop“ bekannt?|Michael Jackson|Elvis Presley|Prince|Freddie Mercury
Musik|Wie viele Tasten hat ein normales Klavier?|88|76|92|100
Musik|Welcher Österreicher sang „Rock Me Amadeus“?|Falco|Udo Jürgens|Rainhard Fendrich|Wolfgang Ambros
Musik|Aus welcher Stadt kommen die Beatles?|Liverpool|London|Manchester|Birmingham
Musik|Wer komponierte „Die Zauberflöte“?|Mozart|Beethoven|Haydn|Schubert
Musik|Welches Instrument spielt man mit einem Bogen?|Geige|Harfe|Klarinette|Trompete
Musik|Wer schrieb den „Donauwalzer“?|Johann Strauss (Sohn)|Joseph Haydn|Franz Schubert|Gustav Mahler
Musik|Welcher Komponist war gegen Ende seines Lebens fast taub?|Beethoven|Bach|Mozart|Vivaldi
Film & Serien|Wie heißt der Zauberschüler mit der Blitznarbe?|Harry Potter|Frodo Beutlin|Percy Jackson|Eragon
Film & Serien|Welches Schiff sinkt in dem Film von James Cameron aus 1997?|Titanic|Britannic|Lusitania|Poseidon
Film & Serien|Welche Farbe hat die Pille, die Neo in „Matrix“ nimmt?|Rot|Blau|Grün|Gelb
Film & Serien|Wie heißt der Chemielehrer in „Breaking Bad“?|Walter White|Jesse Pinkman|Saul Goodman|Hank Schrader
Film & Serien|In welcher Stadt spielt die Serie „Friends“?|New York|Los Angeles|Chicago|Boston
Film & Serien|Wer spielte den Terminator?|Arnold Schwarzenegger|Sylvester Stallone|Bruce Willis|Jean-Claude Van Damme
Film & Serien|Auf welcher Insel liegt der „Jurassic Park“ im ersten Film?|Isla Nublar|Skull Island|Isla Muerta|Shutter Island
Film & Serien|Wie heißt das Haustier von SpongeBob?|Gary|Larry|Barry|Harry
Film & Serien|Welche Familie wohnt in der Evergreen Terrace?|Die Simpsons|Die Griffins|Die Smiths|Die Flodders
Film & Serien|Wie heißt Han Solos Raumschiff?|Millennium Falke|Enterprise|Serenity|Nostromo
Film & Serien|Aus welchem Land stammt die Serie „Haus des Geldes“?|Spanien|Mexiko|Italien|Argentinien
Film & Serien|Welche Farbe haben die Schlümpfe?|Blau|Grün|Rot|Gelb
Technik & Games|Wofür steht „WWW“ im Internet?|World Wide Web|World Web Works|Wide World Web|Web World Wide
Technik & Games|Welche Firma entwickelt das iPhone?|Apple|Samsung|Google|Sony
Technik & Games|Welche Firma baut die PlayStation?|Sony|Microsoft|Nintendo|Sega
Technik & Games|Welche Figur sammelt Münzen und rettet Prinzessin Peach?|Mario|Sonic|Link|Kirby
Technik & Games|Aus wie vielen Quadraten besteht jeder Tetris-Stein?|4|3|5|6
Technik & Games|Womit baut man in „Minecraft“?|Blöcke|Karten|Zahnräder|Kugeln
Technik & Games|Wofür steht „USB“?|Universal Serial Bus|United System Board|Ultra Speed Bus|Universal System Backup
Technik & Games|Was misst man bei einem Prozessor in Gigahertz?|Taktfrequenz|Speicherplatz|Stromverbrauch|Temperatur
Technik & Games|Welche Firma entwickelte „Fortnite“?|Epic Games|Valve|Blizzard|Ubisoft
Technik & Games|Wie viele Bytes sind ein Kilobyte im Dezimalsystem?|1000|100|1240|10000
Technik & Games|Welches Betriebssystem hat einen Pinguin als Maskottchen?|Linux|Windows|macOS|Android
Technik & Games|Wie heißt das gelbe Maskottchen von Pokémon?|Pikachu|Glumanda|Evoli|Mauzi
Geschichte|In welchem Jahr fiel die Berliner Mauer?|1989|1990|1987|1991
Geschichte|In welchem Jahr betrat zum ersten Mal ein Mensch den Mond?|1969|1959|1972|1965
Geschichte|Wer war der erste Mensch auf dem Mond?|Neil Armstrong|Buzz Aldrin|Juri Gagarin|John Glenn
Geschichte|In welchem Jahr begann der Erste Weltkrieg?|1914|1912|1918|1939
Geschichte|In welchem Jahr endete der Zweite Weltkrieg?|1945|1944|1946|1948
Geschichte|In welchem Land steht die antike Stadt Pompeji?|Italien|Griechenland|Türkei|Tunesien
Geschichte|Wer malte die „Mona Lisa“?|Leonardo da Vinci|Michelangelo|Raffael|Rembrandt
Geschichte|Wie hieß die Ehefrau von Kaiser Franz Joseph, bekannt als „Sisi“?|Elisabeth|Maria Theresia|Sophie|Charlotte
Geschichte|Welches Volk baute Machu Picchu?|Inka|Maya|Azteken|Olmeken
Geschichte|In welchem Jahr kam Kolumbus zum ersten Mal in Amerika an?|1492|1392|1592|1502
Geschichte|In welchem Jahr wurden die ersten Euro-Scheine und -Münzen ausgegeben?|2002|1999|2000|2004
Geschichte|Wer erfand den modernen Buchdruck mit beweglichen Lettern in Europa?|Johannes Gutenberg|Martin Luther|Leonardo da Vinci|Galileo Galilei
"""
}
