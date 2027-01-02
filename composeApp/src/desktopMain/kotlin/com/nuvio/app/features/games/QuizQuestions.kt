package com.nuvio.app.features.games

/** One question; the right answer is [right], the others are [wrong]. */
internal data class QuizQuestion(
    val category: String,
    val text: String,
    val right: String,
    val wrong: List<String>,
    /** 1 easy, 2 medium, 3 hard. */
    val level: Int = 1,
    /** Questions of one kind ("the capital of …"); a round does not ask the same kind again and again. */
    val family: String = "",
    /** A piece of a song that is played with it. */
    val clip: SongClip? = null,
)

/** Archi OS' own questions: category | level | question | right answer | three wrong ones. */
internal object QuizQuestions {
    private var known: Pair<List<QuizFacts.Table>, List<QuizQuestion>>? = null

    /** Worked out again only when new facts have arrived. The built-in ones come first, and no question is there twice. */
    val all: List<QuizQuestion>
        @Synchronized get() {
            val online = QuizOnline.tables
            known?.let { (from, questions) -> if (from === online) return questions }
            return (written + QuizPack.questions + QuizFacts.questions(QuizFacts.tables)).distinctBy { it.text }.also { known = online to it }
        }

    private val written: List<QuizQuestion> by lazy {
        Text.trim().lines().map { line ->
            val p = line.trim().split('|')
            QuizQuestion(p[0], p[2], p[3], p.drop(4), p[1].toInt())
        }
    }

    val categories: List<String> by lazy { all.map { it.category }.distinct() }

    private const val Text = """
Allgemein|2|Wie viele Minuten hat ein Tag?|1440|1240|1640|2400
Allgemein|1|Welche Farbe entsteht, wenn man Blau und Gelb mischt?|Grün|Orange|Violett|Braun
Allgemein|1|Wie viele Felder hat ein Schachbrett?|64|48|72|81
Allgemein|2|Wie viele Karten hat ein Pokerblatt ohne Joker?|52|48|54|32
Allgemein|1|Welcher Tag folgt auf den 28. Februar in einem Schaltjahr?|29. Februar|1. März|30. Februar|2. März
Allgemein|2|Wie viele Augen hat ein normaler Würfel insgesamt?|21|18|24|20
Allgemein|2|Wofür steht die Abkürzung „LED“?|Leuchtdiode|Laserdruck|Ladegerät|Lichtdecke
Allgemein|2|Wie viele Saiten hat eine klassische Gitarre?|6|4|5|8
Allgemein|1|Welche römische Zahl steht für 50?|L|C|D|X
Allgemein|2|Wie viele Zentimeter hat ein Zoll ungefähr?|2,54|1,54|3,54|4,54
Allgemein|2|Welches Tier ist auf dem Porsche-Logo zu sehen?|Pferd|Löwe|Stier|Adler
Allgemein|2|Wie nennt man ein Wort, das man vorwärts und rückwärts gleich liest?|Palindrom|Anagramm|Synonym|Akronym
Allgemein|2|Aus welchem Land kommt der Gouda ursprünglich?|Niederlande|Frankreich|Schweiz|Dänemark
Allgemein|2|Was ist die Hauptzutat von Hummus?|Kichererbsen|Linsen|Bohnen|Erbsen
Allgemein|2|Aus welcher Frucht wird klassischer Cidre gemacht?|Apfel|Traube|Pfirsich|Kirsche
Allgemein|3|Wie viele Stunden Zeitunterschied entsprechen etwa 15 Längengraden?|1 Stunde|2 Stunden|30 Minuten|4 Stunden
Allgemein|1|Wie viele Zwerge begleiten Schneewittchen?|7|5|6|9
Allgemein|1|Welche Farbe hat ein Smaragd?|Grün|Rot|Blau|Gelb
Allgemein|1|Wie viele Stück sind ein Dutzend?|12|10|6|24
Allgemein|2|Wie viele Stück sind ein Schock?|60|12|100|144
Allgemein|2|Welches Metall ist bei Raumtemperatur flüssig?|Quecksilber|Blei|Zinn|Zink
Allgemein|2|Wie heißt die japanische Kunst des Papierfaltens?|Origami|Ikebana|Bonsai|Kabuki
Allgemein|2|Welches Gewürz ist gemessen am Gewicht das teuerste?|Safran|Vanille|Kardamom|Zimt
Allgemein|2|Aus welchem Land kommt der Feta mit geschützter Herkunft?|Griechenland|Türkei|Bulgarien|Zypern
Allgemein|2|Wie viele Grad hat ein rechter Winkel?|90|45|60|180
Allgemein|3|Wie nennt man die Angst vor engen Räumen?|Klaustrophobie|Agoraphobie|Akrophobie|Arachnophobie
Allgemein|3|Wie viele Zähne hat ein vollständiges Gebiss eines Erwachsenen mit Weisheitszähnen?|32|28|30|36
Allgemein|2|Wie heißt das Fachwort für Sternkunde?|Astronomie|Astrologie|Gastronomie|Meteorologie
Allgemein|3|Welche Zahl steht für die römische Ziffer D?|500|50|100|1000
Allgemein|3|Wie viele Dominosteine hat ein klassisches Doppel-Sechs-Spiel?|28|24|32|36
Geografie|2|Was ist die Hauptstadt von Australien?|Canberra|Sydney|Melbourne|Perth
Geografie|2|Was ist die Hauptstadt von Kanada?|Ottawa|Toronto|Vancouver|Montreal
Geografie|1|Welches ist der flächenmäßig größte Staat der Erde?|Russland|Kanada|China|USA
Geografie|1|Welcher Ozean ist der größte?|Pazifik|Atlantik|Indischer Ozean|Arktischer Ozean
Geografie|2|Was ist die Hauptstadt der Türkei?|Ankara|Istanbul|Izmir|Antalya
Geografie|3|Was ist die Hauptstadt von Brasilien?|Brasília|Rio de Janeiro|São Paulo|Salvador
Geografie|2|Durch welche Stadt fließt die Themse?|London|Dublin|Paris|Edinburgh
Geografie|1|Auf welchem Kontinent liegt Ägypten zum größten Teil?|Afrika|Asien|Europa|Südamerika
Geografie|1|Welches Land hat die Form eines Stiefels?|Italien|Griechenland|Portugal|Norwegen
Geografie|1|Wie heißt der höchste Berg der Erde über dem Meeresspiegel?|Mount Everest|K2|Kilimandscharo|Mont Blanc
Geografie|3|Welcher Staat liegt vollständig innerhalb von Südafrika?|Lesotho|Namibia|Botswana|Simbabwe
Geografie|2|Was ist die Hauptstadt der Schweiz (Bundesstadt)?|Bern|Zürich|Genf|Basel
Geografie|2|Zu welchem Land gehört Grönland politisch?|Dänemark|Norwegen|Kanada|Island
Geografie|2|Welche Stadt liegt auf zwei Kontinenten?|Istanbul|Kairo|Moskau|Athen
Geografie|3|Was ist die Hauptstadt von Marokko?|Rabat|Casablanca|Marrakesch|Tanger
Geografie|1|Welche große Wüste liegt in Nordafrika?|Sahara|Gobi|Atacama|Kalahari
Geografie|1|In welchem Land steht der Eiffelturm?|Frankreich|Italien|Belgien|Spanien
Geografie|1|Was ist die Hauptstadt von Italien?|Rom|Mailand|Venedig|Neapel
Geografie|1|In welchem Land stehen die Pyramiden von Gizeh?|Ägypten|Mexiko|Marokko|Jordanien
Geografie|2|Welcher Fluss fließt durch Budapest, Belgrad und Bratislava?|Donau|Rhein|Elbe|Save
Geografie|2|Was ist die Hauptstadt von Neuseeland?|Wellington|Auckland|Christchurch|Hamilton
Geografie|2|Welches ist das kleinste Land der Welt?|Vatikanstadt|Monaco|San Marino|Liechtenstein
Geografie|2|Zu welchem Land gehört die Insel Sizilien?|Italien|Griechenland|Malta|Spanien
Geografie|2|Was ist die Hauptstadt von Portugal?|Lissabon|Porto|Faro|Braga
Geografie|3|Was ist die Hauptstadt von Kasachstan?|Astana|Almaty|Taschkent|Bischkek
Geografie|3|Welches Land hat die meisten Zeitzonen, wenn man Überseegebiete mitzählt?|Frankreich|Russland|USA|Großbritannien
Geografie|3|Was ist die Hauptstadt von Myanmar?|Naypyidaw|Yangon|Mandalay|Vientiane
Geografie|3|Welcher See ist der tiefste der Erde?|Baikalsee|Tanganjikasee|Kaspisches Meer|Oberer See
Geografie|3|Welche Meerenge trennt Europa von Afrika?|Straße von Gibraltar|Bosporus|Straße von Hormus|Ärmelkanal
Geografie|3|Was ist die Hauptstadt der Mongolei?|Ulaanbaatar|Astana|Lhasa|Irkutsk
Österreich|1|Wie viele Bundesländer hat Österreich?|9|8|10|16
Österreich|2|Wie heißt der höchste Berg Österreichs?|Großglockner|Wildspitze|Dachstein|Großvenediger
Österreich|2|Was ist die Landeshauptstadt der Steiermark?|Graz|Leoben|Bruck an der Mur|Kapfenberg
Österreich|1|In welcher Stadt wurde Mozart geboren?|Salzburg|Wien|Linz|Innsbruck
Österreich|1|Welcher Fluss fließt durch Wien?|Donau|Inn|Mur|Salzach
Österreich|1|Wie heißt der große Vergnügungspark mit Riesenrad in Wien?|Prater|Schönbrunn|Naschmarkt|Augarten
Österreich|2|Was ist die Landeshauptstadt von Vorarlberg?|Bregenz|Dornbirn|Feldkirch|Bludenz
Österreich|2|Welches Bundesland ist flächenmäßig das größte?|Niederösterreich|Steiermark|Tirol|Oberösterreich
Österreich|1|Womit wird ein echtes Wiener Schnitzel gemacht?|Kalb|Schwein|Huhn|Pute
Österreich|2|Welcher See teilt sich auf Österreich und Ungarn auf?|Neusiedler See|Wörthersee|Attersee|Bodensee
Österreich|2|Was ist am 26. Oktober in Österreich?|Nationalfeiertag|Staatsvertragstag|Leopolditag|Tag der Arbeit
Österreich|1|Was ist ein „Paradeiser“?|Tomate|Kartoffel|Pfirsich|Marille
Österreich|1|Was ist ein „Erdapfel“?|Kartoffel|Apfel|Rübe|Kürbis
Österreich|2|Wie heißt die Hauptstadt des Burgenlands?|Eisenstadt|Neusiedl|Oberwart|Mattersburg
Österreich|1|Was ist die Hauptstadt von Österreich?|Wien|Graz|Salzburg|Linz
Österreich|1|Welche Farben hat die österreichische Flagge?|Rot-Weiß-Rot|Rot-Weiß-Blau|Schwarz-Rot-Gold|Weiß-Rot-Weiß
Österreich|1|Welche Schokoladentorte ist nach ihrem Wiener Erfinder benannt?|Sachertorte|Linzer Torte|Esterházytorte|Malakofftorte
Österreich|2|In welchem Bundesland liegt der Wörthersee?|Kärnten|Steiermark|Salzburg|Tirol
Österreich|2|Was sind „Marillen“?|Aprikosen|Pflaumen|Kirschen|Pfirsiche
Österreich|2|Was bedeutet „Jause“?|Zwischenmahlzeit|Jacke|Lärm|Pause vom Sport
Österreich|2|Welches Bundesland ist flächenmäßig das kleinste?|Wien|Vorarlberg|Burgenland|Kärnten
Österreich|2|Was sind „Fisolen“?|Grüne Bohnen|Erbsen|Linsen|Karotten
Österreich|3|In welchem Jahr wurde der Österreichische Staatsvertrag unterzeichnet?|1955|1945|1950|1961
Österreich|2|Welcher Fluss fließt durch Graz?|Mur|Enns|Drau|Raab
Österreich|3|Welcher Österreicher erhielt 1973 den Medizin-Nobelpreis für Tierverhaltensforschung mit Graugänsen?|Konrad Lorenz|Sigmund Freud|Karl Landsteiner|Erwin Schrödinger
Österreich|3|Wer malte „Der Kuss“?|Gustav Klimt|Egon Schiele|Oskar Kokoschka|Friedensreich Hundertwasser
Österreich|3|In welchem Jahr trat Österreich der EU bei?|1995|1986|1999|2004
Wissenschaft|1|Welches chemische Zeichen hat Gold?|Au|Go|Ag|Gd
Wissenschaft|2|Welches chemische Zeichen hat Eisen?|Fe|Ei|Ir|In
Wissenschaft|1|Welcher Planet ist der Sonne am nächsten?|Merkur|Venus|Mars|Erde
Wissenschaft|1|Welcher Planet ist der größte im Sonnensystem?|Jupiter|Saturn|Neptun|Uranus
Wissenschaft|2|Wie viele Planeten hat unser Sonnensystem?|8|7|9|10
Wissenschaft|1|Bei wie viel Grad Celsius gefriert Wasser unter normalem Druck?|0|−4|4|−10
Wissenschaft|2|In welcher Einheit misst man den elektrischen Widerstand?|Ohm|Volt|Ampere|Watt
Wissenschaft|2|In welcher Einheit misst man die elektrische Spannung?|Volt|Ohm|Watt|Hertz
Wissenschaft|2|Was ist das häufigste Gas in der Luft?|Stickstoff|Sauerstoff|Kohlendioxid|Argon
Wissenschaft|2|Wie viele Bits hat ein Byte?|8|4|16|10
Wissenschaft|1|Welches Organ pumpt das Blut durch den Körper?|Herz|Lunge|Leber|Niere
Wissenschaft|3|Wie viele Knochen hat ein erwachsener Mensch ungefähr?|206|106|306|406
Wissenschaft|2|Was ist das größte Organ des Menschen?|Haut|Leber|Lunge|Gehirn
Wissenschaft|2|Wer entwickelte die Relativitätstheorie?|Albert Einstein|Isaac Newton|Nikola Tesla|Max Planck
Wissenschaft|2|Was ist das härteste natürliche Mineral?|Diamant|Quarz|Topas|Saphir
Wissenschaft|3|Wie lange braucht das Licht von der Sonne zur Erde ungefähr?|8 Minuten|8 Sekunden|8 Stunden|80 Minuten
Wissenschaft|1|Aus welchen beiden Elementen besteht Wasser?|Wasserstoff und Sauerstoff|Helium und Sauerstoff|Wasserstoff und Stickstoff|Kohlenstoff und Sauerstoff
Wissenschaft|1|Welcher Planet wird „Roter Planet“ genannt?|Mars|Venus|Jupiter|Merkur
Wissenschaft|1|Welcher Planet ist für seine auffälligen Ringe bekannt?|Saturn|Mars|Erde|Merkur
Wissenschaft|2|Welches chemische Zeichen hat Natrium?|Na|N|Nt|Ni
Wissenschaft|2|In welcher Einheit misst man die Frequenz?|Hertz|Newton|Joule|Pascal
Wissenschaft|2|Welches Vitamin bildet die Haut bei Sonnenlicht?|Vitamin D|Vitamin C|Vitamin B12|Vitamin K
Wissenschaft|2|Welches Gas nehmen Pflanzen bei der Photosynthese auf?|Kohlendioxid|Sauerstoff|Stickstoff|Helium
Wissenschaft|2|Welche Blutgruppe gilt als Universalspender für rote Blutkörperchen?|0 negativ|AB positiv|A positiv|B negativ
Wissenschaft|3|Welches chemische Zeichen hat Wolfram?|W|Wo|Wf|Tu
Wissenschaft|3|Welches Element hat die Ordnungszahl 1?|Wasserstoff|Helium|Sauerstoff|Kohlenstoff
Wissenschaft|3|Wie heißt der größte Mond des Saturn?|Titan|Europa|Ganymed|Triton
Wissenschaft|3|Wie groß ist die Lichtgeschwindigkeit im Vakuum ungefähr?|300.000 km/s|30.000 km/s|3.000.000 km/s|150.000 km/s
Wissenschaft|3|Welche Einheit hat die elektrische Kapazität?|Farad|Henry|Tesla|Coulomb
Wissenschaft|3|Wer entdeckte das Penicillin?|Alexander Fleming|Louis Pasteur|Robert Koch|Marie Curie
Tiere|1|Wie viele Beine hat eine Spinne?|8|6|10|12
Tiere|1|Welches ist das schnellste Landtier?|Gepard|Löwe|Antilope|Pferd
Tiere|1|Welches ist das größte Tier der Erde?|Blauwal|Afrikanischer Elefant|Walhai|Pottwal
Tiere|2|Wie viele Herzen hat ein Oktopus?|3|1|2|8
Tiere|1|Welcher Vogel ist der größte der Welt?|Strauß|Emu|Kondor|Albatros
Tiere|2|Wie heißt ein weibliches Wildschwein?|Bache|Keiler|Ricke|Fähe
Tiere|1|Wie nennt man ein junges Reh?|Kitz|Kalb|Frischling|Welpe
Tiere|1|Was fressen Große Pandas fast ausschließlich?|Bambus|Eukalyptus|Fisch|Nüsse
Tiere|2|Welches Säugetier kann aktiv fliegen?|Fledermaus|Flughörnchen|Gleitbeutler|Kein Säugetier
Tiere|2|Wo leben Eisbären in freier Wildbahn?|Arktis|Antarktis|Beide Pole|Patagonien
Tiere|1|Zu welcher Gruppe gehört der Delfin?|Säugetiere|Fische|Reptilien|Amphibien
Tiere|2|Was trägt ein Dromedar auf dem Rücken?|1 Höcker|2 Höcker|Keinen Höcker|3 Höcker
Tiere|1|Welches Tier macht Honig?|Biene|Wespe|Ameise|Schmetterling
Tiere|1|Welches Tier hat einen Rüssel und große Ohren?|Elefant|Nashorn|Giraffe|Nilpferd
Tiere|1|Wie viele Beine hat ein Insekt?|6|8|4|10
Tiere|2|Welcher Vogel kann rückwärts fliegen?|Kolibri|Schwalbe|Specht|Möwe
Tiere|2|Wie heißt das männliche Schwein, das zur Zucht dient?|Eber|Sau|Ferkel|Bulle
Tiere|2|Welches Tier ist das höchste der Welt?|Giraffe|Elefant|Kamel|Strauß
Tiere|2|Welche Tiere halten zum Schlafen im Wasser oft Händchen?|Seeotter|Delfine|Pinguine|Biber
Tiere|2|Welches Tier trägt sein Junges in einem Beutel?|Känguru|Pinguin|Koboldmaki|Lama
Tiere|3|Wie viele Mägen beziehungsweise Magenkammern hat eine Kuh?|4|2|3|6
Tiere|3|Welches Säugetier legt Eier?|Schnabeltier|Fledermaus|Gürteltier|Faultier
Tiere|3|Welche Farbe hat die Haut eines Eisbären unter dem Fell?|Schwarz|Weiß|Rosa|Grau
Tiere|3|Wie heißt ein weiblicher Fuchs?|Fähe|Bache|Ricke|Zibbe
Tiere|3|Bei welchem Tier trägt das Männchen die Jungen aus?|Seepferdchen|Clownfisch|Koala|Krokodil
Sport|1|Wie viele Spieler stehen pro Fußballmannschaft beim Anpfiff am Feld?|11|10|12|9
Sport|1|Wie lange dauert ein Fußballspiel ohne Nachspielzeit?|90 Minuten|80 Minuten|100 Minuten|60 Minuten
Sport|2|Wie lang ist ein Marathon ungefähr?|42,2 km|40 km|45,5 km|38,4 km
Sport|1|Wie viele Punkte bringt ein Wurf von hinter der Dreierlinie im Basketball?|3|2|1|4
Sport|1|Wie viele Ringe hat das olympische Symbol?|5|4|6|7
Sport|1|In welcher Sportart gibt es einen „Hole-in-one“?|Golf|Billard|Bowling|Darts
Sport|2|Wie viele Kegel („Pins“) stehen beim Bowling?|10|9|12|8
Sport|2|Was ist die höchste Punktzahl mit drei Darts?|180|150|200|170
Sport|2|Welche Farbe hat das Trikot des Gesamtführenden bei der Tour de France?|Gelb|Grün|Rosa|Rot
Sport|2|Wie viele Spieler einer Volleyballmannschaft stehen am Feld (Halle)?|6|5|7|11
Sport|2|In welcher Sportart wird der Stanley Cup vergeben?|Eishockey|Football|Baseball|Golf
Sport|2|Welches Land gewann die Fußball-WM 2014?|Deutschland|Argentinien|Brasilien|Spanien
Sport|2|Wo findet das berühmte Hahnenkamm-Rennen statt?|Kitzbühel|Schladming|Wengen|Garmisch
Sport|1|Welcher Verein spielt im Santiago Bernabéu?|Real Madrid|FC Barcelona|Atlético Madrid|FC Sevilla
Sport|1|Welche Karte bedeutet im Fußball einen Platzverweis?|Rote Karte|Gelbe Karte|Blaue Karte|Grüne Karte
Sport|1|In welcher Sportart benutzt man Schläger, Netz und einen gelben Filzball?|Tennis|Badminton|Squash|Hockey
Sport|2|Alle wie viele Jahre finden Olympische Sommerspiele normalerweise statt?|Alle 4 Jahre|Alle 2 Jahre|Alle 3 Jahre|Alle 5 Jahre
Sport|2|Wie heißt der Rasen-Klassiker im Tennis in London?|Wimbledon|US Open|Roland Garros|Queen's Open
Sport|2|Wie viele Spieler einer Eishockeymannschaft sind normalerweise gleichzeitig am Eis, mit Tormann?|6|5|7|8
Sport|2|Welcher Österreicher wurde dreimal Formel-1-Weltmeister?|Niki Lauda|Jochen Rindt|Gerhard Berger|Alexander Wurz
Sport|2|In welcher Sportart war Hermann Maier erfolgreich?|Ski alpin|Skispringen|Biathlon|Langlauf
Sport|3|Wo fanden 1896 die ersten Olympischen Spiele der Neuzeit statt?|Athen|Paris|London|Rom
Sport|3|Wie lang ist ein olympisches Schwimmbecken?|50 Meter|25 Meter|100 Meter|40 Meter
Sport|3|Welches Land gewann die erste Fußball-WM 1930?|Uruguay|Brasilien|Argentinien|Italien
Sport|3|Aus welchem Land stammt der Kampfsport Taekwondo?|Korea|Japan|China|Thailand
Sport|3|Wie heißt im Golf ein Schlag weniger als Par?|Birdie|Bogey|Eagle|Albatros
Musik|1|Welche Band sang „Bohemian Rhapsody“?|Queen|The Beatles|Pink Floyd|Led Zeppelin
Musik|2|Aus welchem Land kommt ABBA?|Schweden|Norwegen|Dänemark|Finnland
Musik|1|Wer ist als „King of Pop“ bekannt?|Michael Jackson|Elvis Presley|Prince|Freddie Mercury
Musik|2|Wie viele Tasten hat ein normales Klavier?|88|76|92|100
Musik|2|Welcher Österreicher sang „Rock Me Amadeus“?|Falco|Udo Jürgens|Rainhard Fendrich|Wolfgang Ambros
Musik|1|Aus welcher Stadt kommen die Beatles?|Liverpool|London|Manchester|Birmingham
Musik|2|Wer komponierte „Die Zauberflöte“?|Mozart|Beethoven|Haydn|Schubert
Musik|1|Welches Instrument spielt man mit einem Bogen?|Geige|Harfe|Klarinette|Trompete
Musik|3|Wer schrieb den „Donauwalzer“?|Johann Strauss (Sohn)|Joseph Haydn|Franz Schubert|Gustav Mahler
Musik|2|Welcher Komponist war gegen Ende seines Lebens fast taub?|Beethoven|Bach|Mozart|Vivaldi
Musik|1|Wie viele Musiker spielen in einem Quartett?|4|3|5|2
Musik|1|Welches Instrument hat schwarze und weiße Tasten?|Klavier|Geige|Flöte|Trommel
Musik|2|Welche Band veröffentlichte „Smells Like Teen Spirit“?|Nirvana|Metallica|Pearl Jam|Green Day
Musik|2|Aus welchem Land kommt die Band AC/DC?|Australien|USA|Großbritannien|Kanada
Musik|2|Welche Sängerin ist als „Queen of Pop“ bekannt?|Madonna|Cher|Adele|Whitney Houston
Musik|2|Zu welcher Instrumentenfamilie gehört die Trompete?|Blechbläser|Holzbläser|Streicher|Schlagwerk
Musik|2|Welcher Österreicher gewann als Kunstfigur 2014 den Song Contest?|Conchita Wurst|Udo Jürgens|Cesár Sampson|Alf Poier
Musik|3|Wie viele Symphonien vollendete Beethoven?|9|5|7|41
Musik|3|Was bedeutet „piano“ in der Musik?|Leise|Laut|Schnell|Langsam
Musik|3|Mit welchem Lied gewann Udo Jürgens 1966 den Song Contest?|Merci, Chérie|Griechischer Wein|Aber bitte mit Sahne|Ich war noch niemals in New York
Musik|3|Wer komponierte „Die vier Jahreszeiten“?|Antonio Vivaldi|Johann Sebastian Bach|Georg Friedrich Händel|Joseph Haydn
Film & Serien|1|Wie heißt der Zauberschüler mit der Blitznarbe?|Harry Potter|Frodo Beutlin|Percy Jackson|Eragon
Film & Serien|2|Welches Schiff sinkt in dem Film von James Cameron aus 1997?|Titanic|Britannic|Lusitania|Poseidon
Film & Serien|2|Welche Farbe hat die Pille, die Neo in „Matrix“ nimmt?|Rot|Blau|Grün|Gelb
Film & Serien|2|Wie heißt der Chemielehrer in „Breaking Bad“?|Walter White|Jesse Pinkman|Saul Goodman|Hank Schrader
Film & Serien|2|In welcher Stadt spielt die Serie „Friends“?|New York|Los Angeles|Chicago|Boston
Film & Serien|1|Wer spielte den Terminator?|Arnold Schwarzenegger|Sylvester Stallone|Bruce Willis|Jean-Claude Van Damme
Film & Serien|3|Auf welcher Insel liegt der „Jurassic Park“ im ersten Film?|Isla Nublar|Skull Island|Isla Muerta|Shutter Island
Film & Serien|1|Wie heißt das Haustier von SpongeBob?|Gary|Larry|Barry|Harry
Film & Serien|2|Welche Familie wohnt in der Evergreen Terrace?|Die Simpsons|Die Griffins|Die Smiths|Die Flodders
Film & Serien|2|Wie heißt Han Solos Raumschiff?|Millennium Falke|Enterprise|Serenity|Nostromo
Film & Serien|2|Aus welchem Land stammt die Serie „Haus des Geldes“?|Spanien|Mexiko|Italien|Argentinien
Film & Serien|1|Welche Farbe haben die Schlümpfe?|Blau|Grün|Rot|Gelb
Film & Serien|1|Wie heißt der kleine Clownfisch, der in einem Pixar-Film gesucht wird?|Nemo|Dorie|Marlin|Kahn
Film & Serien|1|Welche Farbe hat der Oger Shrek?|Grün|Blau|Grau|Braun
Film & Serien|2|Wie heißt der Bösewicht mit dem schwarzen Helm in „Star Wars“?|Darth Vader|Yoda|Jabba|Boba Fett
Film & Serien|2|Welcher Regisseur drehte „Pulp Fiction“?|Quentin Tarantino|Martin Scorsese|Steven Spielberg|David Fincher
Film & Serien|2|Welcher Österreicher bekam zwei Oscars für Rollen in Tarantino-Filmen?|Christoph Waltz|Klaus Maria Brandauer|Arnold Schwarzenegger|Tobias Moretti
Film & Serien|2|In welcher Serie kämpfen Häuser um den Eisernen Thron?|Game of Thrones|Vikings|The Witcher|The Last Kingdom
Film & Serien|2|Wie heißt das Café in „Friends“?|Central Perk|Café Nervosa|MacLaren's|Monk's
Film & Serien|3|Wie viele Oscars gewann „Titanic“?|11|9|7|14
Film & Serien|3|Welcher Film war der erste abendfüllende, komplett computeranimierte Kinofilm?|Toy Story|Shrek|Das große Krabbeln|Antz
Film & Serien|3|Wie heißt der Computer in „2001: Odyssee im Weltraum“?|HAL 9000|Skynet|WOPR|Mutter
Film & Serien|3|Wer führte Regie bei „Psycho“?|Alfred Hitchcock|Stanley Kubrick|Billy Wilder|Orson Welles
Technik & Games|1|Wofür steht „WWW“ im Internet?|World Wide Web|World Web Works|Wide World Web|Web World Wide
Technik & Games|1|Welche Firma entwickelt das iPhone?|Apple|Samsung|Google|Sony
Technik & Games|1|Welche Firma baut die PlayStation?|Sony|Microsoft|Nintendo|Sega
Technik & Games|1|Welche Figur sammelt Münzen und rettet Prinzessin Peach?|Mario|Sonic|Link|Kirby
Technik & Games|2|Aus wie vielen Quadraten besteht jeder Tetris-Stein?|4|3|5|6
Technik & Games|1|Womit baut man in „Minecraft“?|Blöcke|Karten|Zahnräder|Kugeln
Technik & Games|2|Wofür steht „USB“?|Universal Serial Bus|United System Board|Ultra Speed Bus|Universal System Backup
Technik & Games|2|Was misst man bei einem Prozessor in Gigahertz?|Taktfrequenz|Speicherplatz|Stromverbrauch|Temperatur
Technik & Games|2|Welche Firma entwickelte „Fortnite“?|Epic Games|Valve|Blizzard|Ubisoft
Technik & Games|1|Wie viele Bytes sind ein Kilobyte im Dezimalsystem?|1000|100|1240|10000
Technik & Games|2|Welches Betriebssystem hat einen Pinguin als Maskottchen?|Linux|Windows|macOS|Android
Technik & Games|1|Wie heißt das gelbe Maskottchen von Pokémon?|Pikachu|Glumanda|Evoli|Mauzi
Technik & Games|1|Womit bewegt man am Computer normalerweise den Zeiger?|Maus|Drucker|Lautsprecher|Scanner
Technik & Games|1|Wie heißt der blaue Igel von Sega?|Sonic|Tails|Knuckles|Crash
Technik & Games|2|Wofür steht „WLAN“?|Wireless Local Area Network|World Local Access Net|Wide Link Area Network|Wired Local Area Network
Technik & Games|2|Wie heißt der Held der Spielreihe „The Legend of Zelda“?|Link|Zelda|Ganon|Epona
Technik & Games|2|Welche Firma entwickelt das Betriebssystem Windows?|Microsoft|Apple|IBM|Google
Technik & Games|2|Wofür steht „PDF“?|Portable Document Format|Public Data File|Printed Document Form|Personal Digital File
Technik & Games|3|Wie viele Bit hat eine IPv4-Adresse?|32|64|128|16
Technik & Games|3|Welche Firma brachte 1989 den Game Boy heraus?|Nintendo|Sega|Atari|Sony
Technik & Games|3|Wer gilt als Erfinder des World Wide Web?|Tim Berners-Lee|Bill Gates|Steve Jobs|Linus Torvalds
Technik & Games|3|Welche Zahl ergibt binär 1010 im Dezimalsystem?|10|8|12|5
Technik & Games|3|Wer entwickelte ursprünglich „Tetris“?|Alexei Paschitnow|Shigeru Miyamoto|Markus Persson|Hideo Kojima
Geschichte|2|In welchem Jahr fiel die Berliner Mauer?|1989|1990|1987|1991
Geschichte|1|In welchem Jahr betrat zum ersten Mal ein Mensch den Mond?|1969|1959|1972|1965
Geschichte|2|Wer war der erste Mensch auf dem Mond?|Neil Armstrong|Buzz Aldrin|Juri Gagarin|John Glenn
Geschichte|2|In welchem Jahr begann der Erste Weltkrieg?|1914|1912|1918|1939
Geschichte|2|In welchem Jahr endete der Zweite Weltkrieg?|1945|1944|1946|1948
Geschichte|2|In welchem Land steht die antike Stadt Pompeji?|Italien|Griechenland|Türkei|Tunesien
Geschichte|2|Wer malte die „Mona Lisa“?|Leonardo da Vinci|Michelangelo|Raffael|Rembrandt
Geschichte|2|Wie hieß die Ehefrau von Kaiser Franz Joseph, bekannt als „Sisi“?|Elisabeth|Maria Theresia|Sophie|Charlotte
Geschichte|2|Welches Volk baute Machu Picchu?|Inka|Maya|Azteken|Olmeken
Geschichte|2|In welchem Jahr kam Kolumbus zum ersten Mal in Amerika an?|1492|1392|1592|1502
Geschichte|2|In welchem Jahr wurden die ersten Euro-Scheine und -Münzen ausgegeben?|2002|1999|2000|2004
Geschichte|2|Wer erfand den modernen Buchdruck mit beweglichen Lettern in Europa?|Johannes Gutenberg|Martin Luther|Leonardo da Vinci|Galileo Galilei
Geschichte|1|Wie nannte man die Herrscher im alten Ägypten?|Pharaonen|Zaren|Kaiser|Sultane
Geschichte|1|Welches Volk baute das Kolosseum?|Römer|Griechen|Ägypter|Wikinger
Geschichte|2|Wie hieß das Schiff, das 1912 auf seiner Jungfernfahrt sank?|Titanic|Lusitania|Olympic|Britannic
Geschichte|2|Welcher französische Feldherr verlor die Schlacht bei Waterloo?|Napoleon|Ludwig XIV.|Karl der Große|Robespierre
Geschichte|2|In welcher Stadt wurde 1914 Thronfolger Franz Ferdinand ermordet?|Sarajevo|Belgrad|Wien|Budapest
Geschichte|2|Wer war der erste Präsident der USA?|George Washington|Abraham Lincoln|Thomas Jefferson|John Adams
Geschichte|3|In welchem Jahr begann die Französische Revolution?|1789|1776|1799|1815
Geschichte|3|In welchem Jahr endete die zweite Türkenbelagerung Wiens?|1683|1529|1648|1740
Geschichte|3|Wer war der erste Mensch im Weltall?|Juri Gagarin|Neil Armstrong|Alan Shepard|German Titow
Geschichte|3|Welche Kaiserin führte in Österreich 1774 die allgemeine Unterrichtspflicht ein?|Maria Theresia|Elisabeth|Zita|Marie-Louise
Geschichte|3|Wie viele Jahre dauerte der Hundertjährige Krieg ungefähr?|116|100|99|130
"""
}
