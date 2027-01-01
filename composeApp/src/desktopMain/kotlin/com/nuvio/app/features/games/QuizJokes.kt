package com.nuvio.app.features.games

/** What the two think is funny: ordinary jokes, and some whose point is that there is none. */
internal object QuizJokes {
    val all: List<String> by lazy { jokes + flat }

    private val jokes = listOf(
        "Was sagt ein großer Stift zu einem kleinen Stift? Wachsmalstift!", "Warum können Geister so schlecht lügen? Weil man durch sie hindurchsieht.", "Wie nennt man einen Bumerang, der nicht zurückkommt? Stock.",
        "Was ist orange und geht über die Berge? Eine Wanderine.", "Treffen sich zwei Magnete. Sagt der eine: Was soll ich heute bloß anziehen?", "Was macht ein Clown im Büro? Faxen.",
        "Warum ging der Pilz auf die Party? Weil er ein Champignon ist.", "Welche Sprache spricht man in der Sauna? Schwitzerdeutsch.", "Was ist ein Keks unter einem Baum? Ein schattiges Plätzchen.",
        "Wie heißt ein Spanier ohne Auto? Carlos.", "Was liegt am Strand und spricht undeutlich? Eine Nuschel.", "Was sitzt auf dem Baum und winkt? Ein Huhu.",
        "Warum trinken Mäuse keinen Alkohol? Weil sie Angst vor dem Kater haben.", "Was ist weiß und steht hinter einem Baum? Scheue Milch.", "Wie nennt man ein helles Mammut? Hellmut.",
        "Was macht eine Wolke, wenn es sie juckt? Sie fliegt zum Wolkenkratzer.", "Warum haben Fische Schuppen? Damit sie ihre Fahrräder unterstellen können.", "Was ist gesund, kräftig und spielt den Beleidigten? Ein Schmollkornbrot.",
        "Was ist braun, klebrig und läuft durch die Wüste? Ein Karamel.", "Geht ein Cowboy zum Friseur. Kommt er heraus: Pony weg.", "Was macht ein Pirat am Computer? Er drückt die Enter-Taste.",
        "Was ist grün und klopft an die Tür? Ein Klopfsalat.", "Was ist ein Cowboy ohne Pferd? Ein Sattelschlepper.", "Warum summen Bienen? Weil sie den Text vergessen haben.",
        "Was steht im Wald und macht muh? Eine Kuh, die Urlaub hat.", "Zwei Kerzen unterhalten sich. Fragt die eine: Ist Wasser eigentlich gefährlich? Davon kannst du ausgehen!", "Was essen Autos am liebsten? Parkplätzchen.",
        "Was ist das Gegenteil von Reformhaus? Reh hinterm Haus.", "Wie nennt man eine Gruppe von Wölfen? Wolfgang.", "Was ist rot und sitzt auf dem Klo? Eine Klomate.",
        "Was machen zwei wütende Schafe? Sie kriegen sich in die Wolle.", "Ich habe einen Joghurt fallen lassen. Er war nicht mehr haltbar.", "Was ist ein studierter Bauer? Ein Ackerdemiker.",
        "Warum stehen Studenten schon um sieben auf? Weil um acht der Supermarkt zumacht.", "Was ist klein, braun und fliegt ums Licht? Eine Frikadelle im Anflug. Ich arbeite noch daran.", "Was ist niedlich und hüpft qualmend durch den Wald? Ein Kaminchen.",
    )

    private val flat = listOf(
        "Was ist rot und steht am Straßenrand? Eine Ampel. Nein? Dann eben nicht.", "Geht ein Mann in eine Bar. Er bestellt ein Wasser, zahlt und geht wieder. Ein schöner Abend.", "Was ist grün und hängt am Baum? Ein Blatt. Was habt ihr denn gedacht?",
        "Was ist der Unterschied zwischen einem Krokodil? Je grüner, desto schwimmt es.", "Treffen sich zwei Jäger. Sie kennen sich schon länger und reden über das Wetter.", "Warum hat Peter Eis fallen lassen? Es war kalt.",
        "Klopf, klopf. Wer ist da? Der Postbote. Er hatte ein Paket.", "Was ist blau und riecht nach roter Farbe? Blaue Farbe. Die riechen alle gleich.", "Sagt ein Pferd zum anderen gar nichts. Es sind Pferde.",
        "Was hat vier Beine und kann fliegen? Zwei Vögel. Das war einfach.", "Kommt ein Hund in eine Bäckerei. Hunde sind dort verboten, also geht er wieder.", "Was ist gelb und kann nicht schwimmen? Ein Bagger. Und warum? Er ist ein Bagger.",
        "Zwei Fische schwimmen im Meer. Der eine biegt ab, der andere nicht.", "Was sagt man zu jemandem mit drei Fernsehern? Du hast aber drei Fernseher.", "Ein Schwabe, ein Bayer und ein Wiener sitzen im Zug. Er ist pünktlich. Das war der Witz.",
        "Was liegt auf dem Tisch und ist eine Gabel? Eine Gabel. Ich sage ja, mein Humor ist hoch.", "Warum überquerte das Huhn die Straße? Niemand hat es je gefragt.", "Was ist schwer, grau und steht im Zoo? Meistens das Kassenhaus.",
        "Stehen zwei Kühe auf der Weide. Sagt die eine muh. Die andere findet das auch.", "Ich kenne einen Witz über Papier. Er ist aber schlecht, also lese ich ihn nicht vor.", "Was macht man mit einem Hund ohne Beine? Man trägt ihn. Was seid ihr denn für Menschen?",
        "Kommt ein Mann zum Arzt. Der Arzt hilft ihm. So soll es ja auch sein.", "Fragt der Kellner: Wie fanden Sie das Schnitzel? Der Gast: Gut, danke. Ende.", "Was passiert, wenn man eine Banane fallen lässt? Sie fällt.",
    )

    /** What they add, because nobody laughed. */
    val after = listOf("", "", "", " Ihr dürft lachen.", " Ich lache später.", " Den habe ich selbst erfunden. Fast.", " Das war Niveau, falls es jemand sucht.", " Gern geschehen.", " Ich könnte auch im Fernsehen sein. Moment.")
}
