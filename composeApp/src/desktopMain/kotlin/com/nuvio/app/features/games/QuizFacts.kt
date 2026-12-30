package com.nuvio.app.features.games

/**
 * Questions made from lists of facts. The wrong answers are other answers of the same list, so they
 * always fit. [Table.ask] has "%" where the first part of a pair goes; [Table.back] asks the other
 * way round and is only there where every answer belongs to one thing alone.
 */
internal object QuizFacts {
    class Table(val category: String, val level: Int, val family: String, val ask: String, val back: String?, facts: String) {
        val pairs: List<Pair<String, String>> = facts.trim().split(';').map { it.trim() }.filter { it.isNotEmpty() }.map {
            it.substringBefore('=').trim() to it.substringAfter('=').trim()
        }
    }

    /** The built-in facts and, once they are there, those from the internet. */
    val tables: List<Table> get() = own + moreQuizFacts + themeQuizFacts + QuizOnline.tables

    fun questions(tables: List<Table>): List<QuizQuestion> =
        tables.flatMap { table ->
            // The same wrong answers on every device and every day: a question is one question.
            val random = kotlin.random.Random(table.ask.hashCode())
            fun make(ask: String, own: List<Pair<String, String>>, family: String): List<QuizQuestion> {
                val values = own.map { it.second }.distinct()
                return own.map { (key, value) -> QuizQuestion(table.category, ask.replace("%", key), value, others(values, value, random), table.level, family) }
            }
            make(table.ask, table.pairs, table.family) +
                table.back?.let { back -> make(back, table.pairs.map { (a, b) -> b to a }, table.family) }.orEmpty()
        }

    /** Three wrong ones; for a year such as could be right, not one from another century. */
    private fun others(values: List<String>, right: String, random: kotlin.random.Random): List<String> {
        val number = right.toIntOrNull()
        if (number != null) values.filter { it != right && it.toIntOrNull()?.let { n -> kotlin.math.abs(n - number) in 1..25 } == true }.let { if (it.size >= 3) return it.shuffled(random).take(3) }
        val found = LinkedHashSet<String>()
        if (values.size > 12) while (found.size < 3) values[random.nextInt(values.size)].let { if (it != right) found += it }
        else found += values.filter { it != right }.shuffled(random).take(3)
        return found.toList()
    }

    private val own = listOf(
        Table("Geografie", 1, "Hauptstadt", "Was ist die Hauptstadt von %?", "Zu welchem Land gehört die Hauptstadt %?",
            "Deutschland=Berlin; Frankreich=Paris; Spanien=Madrid; Griechenland=Athen; Russland=Moskau; Polen=Warschau; Ungarn=Budapest; Kroatien=Zagreb; Schweden=Stockholm; Dänemark=Kopenhagen; Belgien=Brüssel; Irland=Dublin; Japan=Tokio; China=Peking; Ägypten=Kairo"),
        Table("Geografie", 2, "Hauptstadt", "Was ist die Hauptstadt von %?", "Welches Land hat die Hauptstadt %?",
            "Norwegen=Oslo; Finnland=Helsinki; Rumänien=Bukarest; Bulgarien=Sofia; Serbien=Belgrad; Slowenien=Ljubljana; Island=Reykjavík; Argentinien=Buenos Aires; Indien=Neu-Delhi; Thailand=Bangkok; Südkorea=Seoul; Kuba=Havanna; Peru=Lima; Kenia=Nairobi; Malta=Valletta; Irak=Bagdad; Iran=Teheran; Zypern=Nikosia; Mexiko=Mexiko-Stadt; Vietnam=Hanoi"),
        Table("Geografie", 3, "Hauptstadt", "Was ist die Hauptstadt von %?", "Welches Land hat die Hauptstadt %?",
            "Albanien=Tirana; Estland=Tallinn; Lettland=Riga; Litauen=Vilnius; Moldau=Chișinău; Nordmazedonien=Skopje; Montenegro=Podgorica; Georgien=Tiflis; Armenien=Eriwan; Aserbaidschan=Baku; Kolumbien=Bogotá; Venezuela=Caracas; Uruguay=Montevideo; Paraguay=Asunción; Ecuador=Quito; Senegal=Dakar; Ghana=Accra; Nigeria=Abuja; Äthiopien=Addis Abeba; Nepal=Kathmandu; Usbekistan=Taschkent; Sambia=Lusaka; Uganda=Kampala; Tunesien=Tunis; Costa Rica=San José; Panama=Panama-Stadt; Jamaika=Kingston; Philippinen=Manila; Kambodscha=Phnom Penh; Bangladesch=Dhaka"),
        Table("Geografie", 2, "Fluss", "An welchem Fluss liegt %?", null,
            "Paris=Seine; Rom=Tiber; Köln=Rhein; Hamburg=Elbe; Kairo=Nil; Prag=Moldau; Warschau=Weichsel; Berlin=Spree; Bagdad=Tigris; Florenz=Arno; Turin=Po; Innsbruck=Inn; Lissabon=Tejo"),
        Table("Geografie", 2, "Berg", "In welchem Land liegt der Berg %?", null,
            "Zugspitze=Deutschland; Kilimandscharo=Tansania; Fuji=Japan; Olymp=Griechenland; Ätna=Italien; Ararat=Türkei; Denali=USA; Triglav=Slowenien; Aconcagua=Argentinien; Teide=Spanien; Elbrus=Russland"),
        Table("Geografie", 2, "Wahrzeichen", "In welcher Stadt steht dieses Wahrzeichen: %?", "Welches Wahrzeichen steht in %?",
            "Brandenburger Tor=Berlin; Freiheitsstatue=New York; Kolosseum=Rom; Sagrada Família=Barcelona; Big Ben=London; Christusstatue Cristo Redentor=Rio de Janeiro; Golden Gate Bridge=San Francisco; Akropolis=Athen; Burj Khalifa=Dubai; Atomium=Brüssel; Kreml=Moskau; Karlsbrücke=Prag; Hagia Sophia=Istanbul; Opernhaus mit den weißen Segeln=Sydney"),
        Table("Geografie", 3, "Insel", "Zu welchem Land gehört die Insel %?", null,
            "Korsika=Frankreich; Kreta=Griechenland; Madeira=Portugal; Mallorca=Spanien; Sardinien=Italien; Gotland=Schweden; Bali=Indonesien; Tasmanien=Australien; Rügen=Deutschland; Krk=Kroatien; Sansibar=Tansania; Osterinsel=Chile"),
        Table("Geografie", 3, "Kontinent", "Auf welchem Kontinent liegt %?", null,
            "Bhutan=Asien; Gabun=Afrika; Suriname=Südamerika; Belize=Nordamerika; Malawi=Afrika; Laos=Asien; Guyana=Südamerika; Andorra=Europa; Honduras=Nordamerika; Dschibuti=Afrika; Brunei=Asien; Bolivien=Südamerika"),
        Table("Geografie", 2, "Währung", "Womit bezahlt man in %?", null,
            "Japan=Yen; Großbritannien=Pfund; Schweiz=Franken; Polen=Złoty; Tschechien=Krone; Ungarn=Forint; Indien=Rupie; China=Yuan; Türkei=Lira; Russland=Rubel; Südafrika=Rand; Brasilien=Real; Mexiko=Peso; Israel=Schekel; Thailand=Baht"),

        Table("Österreich", 1, "Landeshauptstadt", "Was ist die Landeshauptstadt von %?", "Zu welchem Bundesland gehört die Landeshauptstadt %?",
            "Tirol=Innsbruck; Oberösterreich=Linz; Kärnten=Klagenfurt; Niederösterreich=St. Pölten"),
        Table("Österreich", 2, "See", "In welchem Bundesland liegt der See %?", null,
            "Millstätter See=Kärnten; Achensee=Tirol; Zeller See=Salzburg; Ossiacher See=Kärnten; Grundlsee=Steiermark; Lüner See=Vorarlberg; Attersee=Oberösterreich; Weißensee=Kärnten; Plansee=Tirol"),
        Table("Österreich", 2, "Ort", "In welchem Bundesland liegt %?", null,
            "Hallstatt=Oberösterreich; Schladming=Steiermark; Kufstein=Tirol; Villach=Kärnten; Dornbirn=Vorarlberg; Krems=Niederösterreich; Rust=Burgenland; Steyr=Oberösterreich; Leoben=Steiermark; Lech am Arlberg=Vorarlberg; Saalbach=Salzburg; Melk=Niederösterreich; Ischgl=Tirol; Mörbisch=Burgenland; Hallein=Salzburg; Wels=Oberösterreich; Baden=Niederösterreich; Wolfsberg=Kärnten"),
        Table("Österreich", 1, "Dialekt", "Was bedeutet das österreichische Wort „%“?", "Wie sagt man in Österreich zu „%“?",
            "Sackerl=Tüte; Semmel=Brötchen; Karfiol=Blumenkohl; Topfen=Quark; Schlagobers=Schlagsahne; Kukuruz=Mais; Faschiertes=Hackfleisch; Kasten=Schrank; Stiege=Treppe; Jänner=Januar; Ribisel=Johannisbeere; Melanzani=Aubergine; Powidl=Pflaumenmus; Tixo=Klebeband; Schwammerl=Pilz; Beistrich=Komma; Sessel=Stuhl; Matura=Abitur; Spital=Krankenhaus; Rauchfang=Schornstein"),
        Table("Österreich", 3, "Person", "Wofür ist % bekannt?", null,
            "Sigmund Freud=Psychoanalyse; Gregor Mendel=Vererbungslehre; Christian Doppler=Doppler-Effekt; Viktor Kaplan=Wasserturbine; Josef Ressel=Schiffsschraube; Karl Landsteiner=Blutgruppen; Friedensreich Hundertwasser=Bunte Häuser ohne gerade Linien; Bertha von Suttner=Friedensbewegung; Peter Mitterhofer=Schreibmaschine; Franz Klammer=Skirennen; Romy Schneider=Schauspiel; Felix Baumgartner=Sprung aus der Stratosphäre"),

        Table("Wissenschaft", 2, "Element", "Welches Element hat das chemische Zeichen %?", null,
            "O=Sauerstoff; H=Wasserstoff; N=Stickstoff; C=Kohlenstoff; He=Helium; Ca=Kalzium; Cl=Chlor; S=Schwefel; Zn=Zink; Cu=Kupfer; Al=Aluminium; Mg=Magnesium"),
        Table("Wissenschaft", 3, "Element", "Welches Element hat das chemische Zeichen %?", null,
            "K=Kalium; Hg=Quecksilber; Pb=Blei; Ag=Silber; Sn=Zinn; Sb=Antimon; P=Phosphor; Pt=Platin; U=Uran; Mn=Mangan; Si=Silizium; Li=Lithium; Ne=Neon; Xe=Xenon; Br=Brom"),
        Table("Wissenschaft", 3, "Einheit", "Was misst man in der Einheit %?", null,
            "Newton=Kraft; Joule=Energie; Pascal=Druck; Kelvin=Temperatur; Candela=Lichtstärke; Becquerel=Radioaktivität; Coulomb=Elektrische Ladung; Dezibel=Lautstärke; Mol=Stoffmenge; Watt=Leistung; Ampere=Stromstärke; Lichtjahr=Entfernung; Henry=Induktivität; Tesla=Magnetische Flussdichte"),
        Table("Wissenschaft", 2, "Fachgebiet", "Womit beschäftigt sich die %?", null,
            "Botanik=Pflanzen; Zoologie=Tiere; Geologie=Gesteine und Erde; Kardiologie=Herz; Dermatologie=Haut; Ornithologie=Vögel; Paläontologie=Fossilien; Meteorologie=Wetter; Neurologie=Nerven; Mykologie=Pilze; Linguistik=Sprache; Entomologie=Insekten; Orthopädie=Knochen und Gelenke; Pädiatrie=Kinderheilkunde; Seismologie=Erdbeben"),
        Table("Wissenschaft", 3, "Entdecker", "Wer steckt hinter dieser Entdeckung oder Erfindung: %?", null,
            "Schwerkraftgesetz=Isaac Newton; Evolutionstheorie=Charles Darwin; Röntgenstrahlen=Wilhelm Conrad Röntgen; Dynamit=Alfred Nobel; Periodensystem=Dmitri Mendelejew; Radium und Polonium=Marie Curie; Batterie=Alessandro Volta; Impfung gegen Tollwut=Louis Pasteur; Erreger der Tuberkulose=Robert Koch; Quantenhypothese=Max Planck; Heliozentrisches Weltbild=Nikolaus Kopernikus; Blitzableiter=Benjamin Franklin"),
        Table("Wissenschaft", 2, "Körper", "Wo im Körper findet man %?", null,
            "die Netzhaut=Auge; den Steigbügel=Ohr; die Speiche=Unterarm; das Schienbein=Unterschenkel; den Meniskus=Knie; die Elle=Unterarm; den Bizeps=Oberarm; das Schlüsselbein=Schulter; die Aorta=Herz; das Zwerchfell=Unter der Lunge; die Hornhaut=Auge"),

        Table("Tiere", 2, "Jungtier", "Wie nennt man das Junge von %?", null,
            "Pferden=Fohlen; Schafen=Lamm; Hunden=Welpe; Wildschweinen=Frischling; Schweinen=Ferkel; Rindern=Kalb; Hühnern=Küken; Ziegen=Kitz; Enten=Küken; Füchsen=Welpe; Bären=Jungbär; Fröschen=Kaulquappe; Schmetterlingen=Raupe"),
        Table("Tiere", 2, "Weibchen", "Wie heißt das weibliche Tier bei %?", null,
            "Pferden=Stute; Hühnern=Henne; Schafen=Aue; Schweinen=Sau; Rehen=Ricke; Hasen=Häsin; Ziegen=Geiß"),
        Table("Tiere", 2, "Tierart", "Was für ein Tier ist %?", null,
            "ein Kakadu=Vogel; ein Barsch=Fisch; eine Kreuzotter=Schlange; ein Dalmatiner=Hund; eine Vogelspinne=Spinne; ein Lipizzaner=Pferd; eine Maine Coon=Katze; ein Schimpanse=Affe; ein Gecko=Echse; ein Hummer=Krebs; ein Monarchfalter=Schmetterling; ein Axolotl=Lurch; ein Merino=Schaf; ein Orca=Wal"),
        Table("Tiere", 3, "Heimat", "Wo lebt % in freier Wildbahn?", null,
            "der Koala=Australien; der Lemur=Madagaskar; das Lama=Südamerika; der Kaiserpinguin=Antarktis; der Komodowaran=Indonesien; der Große Panda=China; der Kiwi=Neuseeland; das Zebra=Afrika; der Grizzlybär=Nordamerika"),
        Table("Tiere", 1, "Laut", "Welches Tier macht dieses Geräusch: %?", null,
            "Wiehern=Pferd; Grunzen=Schwein; Miauen=Katze; Bellen=Hund; Quaken=Frosch; Muhen=Kuh; Blöken=Schaf; Krähen=Hahn; Summen=Biene; Gurren=Taube; Trompeten=Elefant; Zischen=Schlange"),

        Table("Sport", 2, "Stadion", "Welcher Fußballverein spielt in diesem Stadion: %?", null,
            "Anfield=FC Liverpool; Old Trafford=Manchester United; Camp Nou=FC Barcelona; Signal Iduna Park=Borussia Dortmund; Allianz Arena=FC Bayern München; Emirates Stadium=FC Arsenal; Stamford Bridge=FC Chelsea; Allianz Stadion in Wien-Hütteldorf=SK Rapid Wien; Ibrox Stadium=Glasgow Rangers; Parc des Princes=Paris Saint-Germain; Estádio da Luz=Benfica Lissabon; Celtic Park=Celtic Glasgow; Veltins-Arena=FC Schalke 04"),
        Table("Sport", 3, "Weltmeister", "Wer wurde in diesem Jahr Fußball-Weltmeister der Männer: %?", null,
            "1954=Deutschland; 1966=England; 1978=Argentinien; 1982=Italien; 1998=Frankreich; 2002=Brasilien; 2006=Italien; 2010=Spanien; 2018=Frankreich; 2022=Argentinien; 1990=Deutschland; 1994=Brasilien; 1950=Uruguay"),
        Table("Sport", 3, "Olympia", "Wo fanden die Olympischen Sommerspiele % statt?", null,
            "1972=München; 1992=Barcelona; 1996=Atlanta; 2000=Sydney; 2004=Athen; 2008=Peking; 2012=London; 2016=Rio de Janeiro; 2024=Paris; 1980=Moskau; 1984=Los Angeles; 1988=Seoul"),
        Table("Sport", 2, "Begriff", "In welcher Sportart gibt es den Begriff „%“?", null,
            "Ippon=Judo; Touchdown=American Football; Slam Dunk=Basketball; Strike und Spare=Bowling; Ass und Doppelfehler=Tennis; Icing=Eishockey; Home Run=Baseball; Scrum=Rugby; Telemark-Landung=Skispringen; Uppercut=Boxen; Boxenstopp=Formel 1; Bullseye=Darts; Riposte=Fechten"),
        Table("Sport", 2, "Sportler", "Welche Sportart machte % berühmt?", null,
            "Muhammad Ali=Boxen; Michael Jordan=Basketball; Roger Federer=Tennis; Usain Bolt=Sprint; Tiger Woods=Golf; Ayrton Senna=Formel 1; Pelé=Fußball; Marcel Hirscher=Ski alpin; Michael Phelps=Schwimmen; Tony Hawk=Skateboard; Wayne Gretzky=Eishockey; Thomas Morgenstern=Skispringen; Magnus Carlsen=Schach; Phil Taylor=Darts; Lance Armstrong=Radsport"),

        Table("Musik", 1, "Lied", "Wer singt oder spielt das Lied „%“?", null,
            "Waterloo=ABBA; Billie Jean=Michael Jackson; We Will Rock You=Queen; Yesterday=The Beatles; Shake It Off=Taylor Swift; Shape of You=Ed Sheeran; Rolling in the Deep=Adele; Umbrella=Rihanna; Highway to Hell=AC/DC; Poker Face=Lady Gaga; Der Kommissar=Falco; Du hast=Rammstein; Toxic=Britney Spears; Hips Don't Lie=Shakira"),
        Table("Musik", 2, "Lied", "Wer singt oder spielt das Lied „%“?", null,
            "Hotel California=Eagles; Purple Rain=Prince; Stairway to Heaven=Led Zeppelin; Wonderwall=Oasis; Enter Sandman=Metallica; Africa=Toto; Livin' on a Prayer=Bon Jovi; Take On Me=a-ha; Every Breath You Take=The Police; Fürstenfeld=STS; Wind of Change=Scorpions; Zombie=The Cranberries; Creep=Radiohead; Clocks=Coldplay; Lose Yourself=Eminem; Dancing in the Dark=Bruce Springsteen; I Am from Austria=Rainhard Fendrich; Schifoan=Wolfgang Ambros; Major Tom=Peter Schilling; 99 Luftballons=Nena"),
        Table("Musik", 3, "Komponist", "Wer komponierte %?", null,
            "„Carmen“=Georges Bizet; „Schwanensee“=Pjotr Tschaikowski; „Aida“=Giuseppe Verdi; „Der Messias“=Georg Friedrich Händel; den „Bolero“=Maurice Ravel; „Peer Gynt“=Edvard Grieg; „Die Moldau“=Bedřich Smetana; „Der Ring des Nibelungen“=Richard Wagner; „Tosca“=Giacomo Puccini; den „Radetzkymarsch“=Johann Strauss (Vater); „Die Winterreise“=Franz Schubert; „Rhapsody in Blue“=George Gershwin; „Der Barbier von Sevilla“=Gioachino Rossini; „Für Elise“=Ludwig van Beethoven"),
        Table("Musik", 2, "Sänger", "Zu welcher Band gehört oder gehörte %?", null,
            "Freddie Mercury=Queen; Kurt Cobain=Nirvana; Mick Jagger=The Rolling Stones; Bono=U2; Campino=Die Toten Hosen; Till Lindemann=Rammstein; James Hetfield=Metallica; Axl Rose=Guns N' Roses; Chris Martin=Coldplay; John Lennon=The Beatles; Jim Morrison=The Doors; Farin Urlaub=Die Ärzte; Dave Gahan=Depeche Mode; Ozzy Osbourne=Black Sabbath; Steven Tyler=Aerosmith; Chester Bennington=Linkin Park"),
        Table("Musik", 2, "Instrument", "Zu welcher Gruppe gehört dieses Instrument: %?", null,
            "Cello=Streichinstrumente; Posaune=Blechblasinstrumente; Klarinette=Holzblasinstrumente; Pauke=Schlaginstrumente; Orgel=Tasteninstrumente; Harfe=Zupfinstrumente; Tuba=Blechblasinstrumente; Querflöte=Holzblasinstrumente; Bratsche=Streichinstrumente; Triangel=Schlaginstrumente; Zither=Zupfinstrumente"),

        Table("Film & Serien", 2, "Regie", "Wer führte Regie bei „%“?", null,
            "E.T. – Der Außerirdische=Steven Spielberg; Inception=Christopher Nolan; Avatar=James Cameron; Der Pate=Francis Ford Coppola; Shining=Stanley Kubrick; Gladiator=Ridley Scott; Forrest Gump=Robert Zemeckis; Der Herr der Ringe=Peter Jackson; Taxi Driver=Martin Scorsese; Fight Club=David Fincher; Krieg der Sterne von 1977=George Lucas; Edward mit den Scherenhänden=Tim Burton; Kill Bill=Quentin Tarantino; Die Vögel=Alfred Hitchcock; Spiel mir das Lied vom Tod=Sergio Leone"),
        Table("Film & Serien", 1, "Serienfigur", "Aus welcher Serie kennt man %?", null,
            "Homer=Die Simpsons; Eleven=Stranger Things; Sheldon Cooper=The Big Bang Theory; Jon Schnee=Game of Thrones; Thomas Shelby=Peaky Blinders; Barney Stinson=How I Met Your Mother; Rachel Green=Friends; Peter Griffin=Family Guy; Eric Cartman=South Park; Rick Grimes=The Walking Dead; Tony Soprano=Die Sopranos; Saul Goodman=Better Call Saul; Al Bundy=Eine schrecklich nette Familie; Bender=Futurama; Mundl=Ein echter Wiener geht nicht unter"),
        Table("Film & Serien", 2, "Schauspieler", "Wer spielte %?", null,
            "Jack Sparrow=Johnny Depp; Iron Man=Robert Downey Jr.; Rocky=Sylvester Stallone; Forrest Gump=Tom Hanks; Neo in „Matrix“=Keanu Reeves; Indiana Jones=Harrison Ford; Hannibal Lecter in „Das Schweigen der Lämmer“=Anthony Hopkins; Wolverine in „X-Men“=Hugh Jackman; Ripley in „Alien“=Sigourney Weaver; John McClane in „Stirb langsam“=Bruce Willis; Maximus in „Gladiator“=Russell Crowe; Katniss in „Die Tribute von Panem“=Jennifer Lawrence; den Joker in „The Dark Knight“=Heath Ledger; Vivian in „Pretty Woman“=Julia Roberts; Hermine in „Harry Potter“=Emma Watson; Jack in „Titanic“=Leonardo DiCaprio; Sisi in den Filmen der 1950er=Romy Schneider"),
        Table("Film & Serien", 3, "Filmjahr", "In welchem Jahr kam „%“ in den USA ins Kino?", null,
            "Pulp Fiction=1994; Matrix=1999; Avatar=2009; Jurassic Park=1993; Zurück in die Zukunft=1985; Der weiße Hai=1975; Alien=1979; Shrek=2001; Findet Nemo=2003; The Avengers=2012; Barbie=2023; Joker=2019; Der Pate=1972; Casablanca=1942; Ghostbusters=1984; Terminator=1984; Rocky=1976"),

        Table("Film & Serien", 2, "Emoji", "Emoji-Rätsel: Welcher Film ist das?  %", null,
            "🦁👑=Der König der Löwen; 🚢🧊💔=Titanic; 🦈🏖️😱=Der weiße Hai; 👻🔫🚫=Ghostbusters; 🦖🏝️🚙=Jurassic Park; 🐟🔍🌊=Findet Nemo; ⏰🚗⚡=Zurück in die Zukunft; 🧙💍🌋=Der Herr der Ringe; 🎈🏠👴=Oben; 🐀👨‍🍳🍲=Ratatouille; 🍫🏃🪶=Forrest Gump; 🤖🌱🚀=WALL·E; ❄️👭⛄=Die Eiskönigin; 🥊🏆🥩=Rocky; 🕷️👨🏙️=Spider-Man; 👽🚲🌕=E.T.; 💃🍉🕺=Dirty Dancing; 🧸🤠🚀=Toy Story; 🐼🥋🥟=Kung Fu Panda; 🏠👦🎄=Kevin – Allein zu Haus"),
        Table("Film & Serien", 2, "Emoji", "Emoji-Rätsel: Welches Märchen ist das?  %", null,
            "👧🐺👵=Rotkäppchen; 👸🍎🪞=Schneewittchen; 👦👧🍭🏠=Hänsel und Gretel; 👠🎃🕛=Aschenputtel; 🐸👸💋=Der Froschkönig; 🏰💇‍♀️🪜=Rapunzel; 🐺🐐🐐=Der Wolf und die sieben Geißlein; 😴👸🌹=Dornröschen; 🐱👢🎩=Der gestiefelte Kater; 🫏🐶🐱🐔=Die Bremer Stadtmusikanten"),
        Table("Allgemein", 1, "Marke", "Wofür ist die Marke % vor allem bekannt?", null,
            "Manner=Waffeln; Swarovski=Kristalle; KTM=Motorräder; Almdudler=Kräuterlimonade; IKEA=Möbel; Rolex=Uhren; LEGO=Bausteine; Michelin=Reifen; Steinway=Klaviere; Lufthansa=Flüge; Faber-Castell=Stifte; Haribo=Gummibärchen; Miele=Haushaltsgeräte; Stihl=Motorsägen; Leica=Kameras; Zippo=Feuerzeuge; Birkenstock=Sandalen; Tupperware=Plastikdosen; Barilla=Nudeln; Atomic=Ski"),
        Table("Sport", 2, "Verein", "Aus welchem Land kommt der Fußballverein %?", null,
            "Real Madrid=Spanien; Juventus=Italien; Ajax=Niederlande; Benfica=Portugal; Celtic=Schottland; Galatasaray=Türkei; Sturm Graz=Österreich; Young Boys=Schweiz; Olympiakos=Griechenland; Dinamo Zagreb=Kroatien; Slavia Prag=Tschechien; Boca Juniors=Argentinien; Flamengo=Brasilien; Schachtar Donezk=Ukraine; Roter Stern=Serbien; Olympique Lyon=Frankreich; RSC Anderlecht=Belgien; FC Liverpool=England; Borussia Dortmund=Deutschland; LA Galaxy=USA"),

        Table("Technik & Games", 2, "Spielefirma", "Welche Firma steckt hinter „%“?", null,
            "Super Mario=Nintendo; Minecraft=Mojang; World of Warcraft=Blizzard; Half-Life=Valve; Grand Theft Auto=Rockstar Games; Assassin's Creed=Ubisoft; League of Legends=Riot Games; Die Sims=Electronic Arts; Resident Evil=Capcom; The Witcher 3=CD Projekt; Final Fantasy=Square Enix; Among Us=Innersloth; The Last of Us=Naughty Dog; Pac-Man=Namco; Elden Ring=FromSoftware; Skyrim=Bethesda; Candy Crush=King; Clash of Clans=Supercell"),
        Table("Technik & Games", 2, "Spielfigur", "Aus welcher Spielereihe kommt %?", null,
            "Lara Croft=Tomb Raider; Master Chief=Halo; Kratos=God of War; Geralt=The Witcher; Pikachu=Pokémon; Ezio Auditore=Assassin's Creed; Nathan Drake=Uncharted; Solid Snake=Metal Gear Solid; Ryu und Ken=Street Fighter; Gordon Freeman=Half-Life; Samus Aran=Metroid; Scorpion und Sub-Zero=Mortal Kombat; Leon Kennedy=Resident Evil; Trevor und Franklin=Grand Theft Auto; Cloud Strife=Final Fantasy; Jonesy=Fortnite"),
        Table("Technik & Games", 2, "Abkürzung", "Wofür steht die Abkürzung %?", null,
            "CPU=Central Processing Unit; GPU=Graphics Processing Unit; RAM=Random Access Memory; SSD=Solid State Drive; HTML=Hypertext Markup Language; VPN=Virtual Private Network; URL=Uniform Resource Locator; GPS=Global Positioning System; NFC=Near Field Communication; HDMI=High Definition Multimedia Interface; ISP=Internet Service Provider; BIOS=Basic Input/Output System; AI=Artificial Intelligence; RPG=Role-Playing Game"),
        Table("Technik & Games", 3, "Gründer", "Wer gründete % oder war dabei?", null,
            "Microsoft=Bill Gates; Apple=Steve Jobs; Facebook=Mark Zuckerberg; Amazon=Jeff Bezos; Google=Larry Page; Wikipedia=Jimmy Wales; Dell=Michael Dell; Oracle=Larry Ellison; Alibaba=Jack Ma; Netflix=Reed Hastings; Valve=Gabe Newell; Epic Games=Tim Sweeney; Ford=Henry Ford; Red Bull=Dietrich Mateschitz; IKEA=Ingvar Kamprad; Telegram=Pawel Durow"),
        Table("Technik & Games", 3, "Bauteil", "Was macht dieses Bauteil: %?", null,
            "Kondensator=Speichert elektrische Ladung; Diode=Lässt Strom nur in eine Richtung; Transistor=Schaltet und verstärkt; Transformator=Ändert die Wechselspannung; Relais=Schaltet mit einem Magneten; Sicherung=Unterbricht bei zu viel Strom; Widerstand=Begrenzt den Strom; Akku=Speichert chemische Energie; Gleichrichter=Macht Gleich- aus Wechselstrom; Fotozelle=Reagiert auf Licht; Thermoelement=Misst Temperatur"),

        Table("Geschichte", 3, "Jahr", "In welchem Jahr war das: %?", null,
            "Untergang der Titanic=1912; Beginn des Zweiten Weltkriegs=1939; Unabhängigkeitserklärung der USA=1776; Mauerbau in Berlin=1961; Ermordung von John F. Kennedy=1963; Reaktorunglück von Tschernobyl=1986; Attentate vom 11. September=2001; Schlacht bei Waterloo=1815; Wiedervereinigung Deutschlands=1990; Krönung Karls des Großen zum Kaiser=800; Thesenanschlag Martin Luthers=1517; Beginn des Dreißigjährigen Kriegs=1618; Erster Motorflug der Brüder Wright=1903; Russische Oktoberrevolution=1917; Erste Türkenbelagerung Wiens=1529; Schlacht bei Hastings=1066; Mondlandung von Apollo 11=1969; Ausrufung der Ersten Republik in Österreich=1918"),
        Table("Geschichte", 2, "Person", "Was war %?", null,
            "Kleopatra=Königin von Ägypten; Julius Cäsar=Römischer Feldherr; Dschingis Khan=Herrscher der Mongolen; Marco Polo=Reisender aus Venedig; Winston Churchill=Britischer Premierminister; Mahatma Gandhi=Führer der indischen Unabhängigkeit; Nelson Mandela=Präsident von Südafrika; Jeanne d'Arc=Französische Nationalheldin; Katharina die Große=Zarin von Russland; Alexander der Große=König von Makedonien; Vasco da Gama=Portugiesischer Seefahrer; Otto von Bismarck=Deutscher Reichskanzler; Leopold Figl=Österreichischer Bundeskanzler; Spartakus=Anführer eines Sklavenaufstands; Tutanchamun=Junger Pharao"),
        Table("Geschichte", 2, "Kunstwerk", "Wer schuf „%“?", null,
            "Sternennacht=Vincent van Gogh; Der Schrei=Edvard Munch; Guernica=Pablo Picasso; David (Marmorstatue in Florenz)=Michelangelo; Das Mädchen mit dem Perlenohrgehänge=Jan Vermeer; Die Nachtwache=Rembrandt; Der Denker=Auguste Rodin; Die Geburt der Venus=Sandro Botticelli; Seerosen=Claude Monet; Die Beständigkeit der Erinnerung (weiche Uhren)=Salvador Dalí; Der Wanderer über dem Nebelmeer=Caspar David Friedrich; Campbell's-Suppendosen=Andy Warhol; Feldhase=Albrecht Dürer; Das letzte Abendmahl=Leonardo da Vinci"),

        Table("Allgemein", 2, "Buch", "Wer schrieb „%“?", null,
            "Faust=Johann Wolfgang von Goethe; Romeo und Julia=William Shakespeare; Der kleine Prinz=Antoine de Saint-Exupéry; Die Verwandlung=Franz Kafka; Harry Potter=J. K. Rowling; Der Herr der Ringe=J. R. R. Tolkien; 1984=George Orwell; Pippi Langstrumpf=Astrid Lindgren; Es=Stephen King; Momo=Michael Ende; Der alte Mann und das Meer=Ernest Hemingway; Emil und die Detektive=Erich Kästner; Moby-Dick=Herman Melville; Don Quijote=Miguel de Cervantes; Wilhelm Tell=Friedrich Schiller; Sakrileg=Dan Brown; Frankenstein=Mary Shelley; Dracula=Bram Stoker; Die Schachnovelle=Stefan Zweig; Oliver Twist=Charles Dickens"),
        Table("Allgemein", 1, "Sprache", "Auf welcher Sprache heißt „Danke“ so: „%“?", null,
            "Merci=Französisch; Gracias=Spanisch; Grazie=Italienisch; Tack=Schwedisch; Spasibo=Russisch; Arigato=Japanisch; Obrigado=Portugiesisch; Köszönöm=Ungarisch; Teşekkürler=Türkisch; Dank je wel=Niederländisch; Efcharisto=Griechisch; Dziękuję=Polnisch; Kiitos=Finnisch; Hvala=Kroatisch; Shukran=Arabisch"),
        Table("Allgemein", 2, "Essen", "Aus welchem Land kommt %?", null,
            "Sushi=Japan; Paella=Spanien; Gulasch=Ungarn; Pho=Vietnam; Tacos=Mexiko; Kimchi=Korea; Pierogi=Polen; Borschtsch=Ukraine; Haggis=Schottland; Smørrebrød=Dänemark; Raclette=Schweiz; Moussaka=Griechenland; Feijoada=Brasilien; Couscous=Marokko; Pad Thai=Thailand; Poutine=Kanada; Tiramisu=Italien; Crème brûlée=Frankreich"),
        Table("Allgemein", 2, "Zutat", "Was ist die wichtigste Zutat von %?", null,
            "Guacamole=Avocado; Marzipan=Mandeln; Tofu=Sojabohnen; Pommes frites=Kartoffeln; Sauerkraut=Weißkohl; Tzatziki=Joghurt und Gurke; Sake=Reis; Omelett=Eier; Polenta=Maisgrieß; Pesto alla genovese=Basilikum; Falafel=Kichererbsen; Tequila=Agave; Rum=Zuckerrohr; Risotto=Reis; Tahin=Sesam"),
        Table("Allgemein", 1, "Automarke", "Aus welchem Land kommt die Automarke %?", null,
            "Ferrari=Italien; Toyota=Japan; Volvo=Schweden; Renault=Frankreich; Škoda=Tschechien; Seat=Spanien; Hyundai=Südkorea; BMW=Deutschland; Tesla=USA; Jaguar=Großbritannien; Dacia=Rumänien; BYD=China; Puch=Österreich"),
        Table("Allgemein", 3, "Sternzeichen", "In welchem Monat beginnt das Sternzeichen %?", null,
            "Widder=März; Stier=April; Zwillinge=Mai; Krebs=Juni; Löwe=Juli; Jungfrau=August; Waage=September; Skorpion=Oktober; Schütze=November; Steinbock=Dezember; Wassermann=Jänner; Fische=Februar"),
        Table("Allgemein", 3, "Gottheit", "Wofür war % zuständig?", null,
            "Poseidon=Meer; Aphrodite=Liebe; Ares=Krieg; Hades=Unterwelt; Thor=Donner; Dionysos=Wein; Hermes=Botschaften; Hephaistos=Schmiede und Feuer; Demeter=Ernte; Athene=Weisheit; Nike=Sieg; Morpheus=Träume; Hypnos=Schlaf"),
    )
}
