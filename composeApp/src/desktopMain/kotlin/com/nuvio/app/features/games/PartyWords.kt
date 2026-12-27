package com.nuvio.app.features.games

/** Words for drawing and for hiding. */
internal object PartyWords {
    private fun list(text: String) = text.trim().split(Regex("\\s*,\\s*"))

    val drawable = list(
        """Apfel, Banane, Baum, Haus, Auto, Fahrrad, Hund, Katze, Fisch, Vogel, Sonne, Mond, Stern, Regenschirm, Brille, Schneemann, Schlange, Spinne, Elefant, Giraffe,
        Pinguin, Schildkröte, Krokodil, Schmetterling, Biene, Marienkäfer, Fledermaus, Vampir, Sarg, Knoblauch, Schloss, Burg, Drache, Ritter, Hexe, Zauberstab, Geist, Skelett, Kürbis, Grabstein,
        Pirat, Schatzkiste, Schiff, Anker, Insel, Palme, Vulkan, Berg, Regenbogen, Blitz, Wolke, Schneeflocke, Feuer, Lagerfeuer, Zelt, Rucksack, Schuh, Socke, Hut, Krone,
        Hose, Kleid, Krawatte, Uhr, Wecker, Lampe, Kerze, Sofa, Bett, Stuhl, Tisch, Badewanne, Toilette, Zahnbürste, Schere, Hammer, Säge, Leiter, Schlüssel, Tür,
        Fenster, Buch, Bleistift, Telefon, Fernseher, Fernbedienung, Computer, Maus, Kopfhörer, Mikrofon, Gitarre, Klavier, Trommel, Trompete, Fußball, Basketball, Tennisschläger, Angel, Schlitten, Ski,
        Pizza, Hamburger, Eis, Torte, Brezel, Spiegelei, Käse, Karotte, Erdbeere, Ananas, Weintrauben, Pilz, Kaffeetasse, Weinglas, Bierkrug, Flasche, Teekanne, Pfanne, Gabel, Löffel,
        Flugzeug, Rakete, Hubschrauber, Zug, Bus, Traktor, Bagger, Feuerwehrauto, Heißluftballon, Fallschirm, U-Boot, Leuchtturm, Windmühle, Brücke, Ampel, Zebrastreifen, Tankstelle, Riesenrad, Achterbahn, Karussell,
        Roboter, Alien, Einhorn, Meerjungfrau, Dinosaurier, Affe, Löwe, Schwein, Kuh, Schaf, Huhn, Ente, Frosch, Igel, Hase, Eule, Hai, Wal, Oktopus, Krebs,
        Seestern, Schnecke, Kaktus, Tulpe, Sonnenblume, Kleeblatt, Weihnachtsbaum, Geschenk, Luftballon, Sandburg, Schaukel, Rutsche, Trampolin, Hängematte, Gießkanne, Gartenzwerg, Vogelscheuche, Bienenstock, Spinnennetz, Mülltonne,
        Vampir beim Zahnarzt, Hund auf Skateboard, Katze im Karton, Fisch mit Hut, Schwein mit Flügeln, Oma auf Motorrad, Schneemann in der Sauna, Pinguin am Strand, Geist unter der Dusche, Kuh auf dem Mond,
        Schlafwandler, Einbrecher, Clown, Astronaut, Koch, Friseur, Arzt, Polizist, Cowboy, König, Zahnarzt, Kellner, Bauer, Taucher, Boxer, Tänzerin, Zauberer, Baby, Zwillinge, Spiegel""",
    )

    val topics: Map<String, List<String>> = mapOf(
        "Essen" to list("Pizza, Schnitzel, Sushi, Spaghetti, Gulasch, Burger, Käsespätzle, Döner, Kaiserschmarrn, Suppe, Salat, Pommes"),
        "Tiere" to list("Hund, Katze, Pferd, Elefant, Pinguin, Hai, Fledermaus, Papagei, Schlange, Igel, Affe, Schildkröte"),
        "Orte" to list("Strand, Kino, Krankenhaus, Schule, Flughafen, Friedhof, Zoo, Supermarkt, Schwimmbad, Kirche, Bahnhof, Museum"),
        "Berufe" to list("Lehrer, Koch, Pilot, Zahnarzt, Polizist, Friseur, Bauer, Kellner, Richter, Taxifahrer, Elektriker, Schauspieler"),
        "In der Wohnung" to list("Kühlschrank, Badewanne, Sofa, Fernseher, Staubsauger, Spiegel, Bett, Waschmaschine, Lampe, Balkon, Toaster, Teppich"),
        "Sport" to list("Fußball, Tennis, Schwimmen, Boxen, Skifahren, Golf, Basketball, Reiten, Klettern, Bowling, Yoga, Tischtennis"),
        "Gruselig" to list("Vampir, Geist, Friedhof, Spinne, Hexe, Werwolf, Zombie, Keller, Gewitter, Skelett, Clown, Vollmond"),
        "Urlaub" to list("Koffer, Sonnencreme, Hotel, Reisepass, Zelt, Strandtuch, Kreuzfahrt, Landkarte, Sonnenbrille, Flugzeug, Souvenir, Buffet"),
        "Fahrzeuge" to list("Fahrrad, Motorrad, Bus, Traktor, U-Bahn, Hubschrauber, Rakete, Segelboot, Bagger, Rettungswagen, Roller, Straßenbahn"),
        "Feste" to list("Weihnachten, Geburtstag, Hochzeit, Silvester, Ostern, Halloween, Fasching, Grillfest, Taufe, Oktoberfest, Schulball, Einweihungsparty"),
        "Getränke" to list("Kaffee, Tee, Bier, Wein, Limonade, Milch, Wasser, Kakao, Sekt, Orangensaft, Smoothie, Energydrink"),
        "Wetter und Natur" to list("Regenbogen, Blitz, Schnee, Vulkan, Wüste, Wasserfall, Nebel, Sonnenuntergang, Erdbeben, Hagel, Dschungel, Gletscher"),
        "Am Körper" to list("Nase, Knie, Bart, Zunge, Bauch, Ellbogen, Ohr, Haare, Zehe, Rücken, Zahn, Herz"),
        "Musik" to list("Gitarre, Klavier, Konzert, Kopfhörer, Schlagzeug, Karaoke, Oper, Radio, Tanzfläche, Chor, Geige, Dirigent"),
    )
}
