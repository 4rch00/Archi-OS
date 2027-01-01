package com.nuvio.app.features.games

/**
 * The host with no manners at all, for friends who want it that way. Rude about answers, speed, points
 * and effort; never about looks, origin, faith, love life, illness or anything else a person is.
 */
internal object QuizSavage {
    val lines: Map<QuizMoment, List<String>> = mapOf(
        QuizMoment.JOIN to listOf(
            "Na super, {a} ist da. Wer hat vergessen, die Tür zuzusperren?", "{a} spielt mit. Ich rechne das als Sozialstunden ab.", "Oida, {a} auch noch. Der Abend war eh schon hin.",
            "{a}! Setz dich dorthin, wo du niemanden ansteckst mit deinem Halbwissen.", "Willkommen, {a}. Dein Platz ist der letzte. Den kennst du ja.",
        ),
        QuizMoment.START to listOf(
            "So, ihr Wappler. Handys raus, Hirn könnt ihr gleich in der Jacke lassen.", "Heast, los jetzt. Je früher wir anfangen, desto früher ist der Scheiß vorbei.", "Ich habe die Fragen extra leicht gemacht. Ihr werdet trotzdem scheitern, ihr Koffer.",
            "Willkommen zur Restlrampe des Wissens. Auf geht’s, ihr Nudelaugen.",
        ),
        QuizMoment.LAST_QUESTION to listOf("Letzte Frage, doppelte Punkte. Also doppelt so viel, was ihr gleich verscheißt.", "Letzte Frage. Dann dürft ihr heimgehen und euch schämen."),
        QuizMoment.ALL_RIGHT to listOf("Alle richtig? Wer von euch Gaunern hat gegoogelt?", "Alle richtig. Na bravo, sogar ein Haufen Deppen trifft einmal.", "Alle richtig. Die Frage war für Volksschüler. Zweite Klasse. Nachzügler."),
        QuizMoment.ALL_WRONG to listOf(
            "Alle falsch. Ihr seid ein ganzer Kasten voller Volltrottel.", "Alle falsch! Hat’s bei euch Gruppenrabatt auf Blödheit gegeben?", "Kein einziger. {r} wäre es gewesen, ihr Vollkoffer.",
            "Ich habe schon Joghurt mit mehr Kultur gesehen als euch.", "Alle falsch. Sperrt das Wohnzimmer ab, bevor das wer sieht.", "Scheiße, seid ihr schlecht. Und ich habe wirklich nichts erwartet.",
        ),
        QuizMoment.ONLY_ONE_RIGHT to listOf("Nur {a} hat’s gewusst. Der Rest ist Dekoration, und nicht einmal schöne.", "{a} richtig. Die anderen: Klappe halten und mitschreiben.", "Nur {a} war wach. Und das will bei {a} was heißen."),
        QuizMoment.WRONG to listOf(
            "{a}, du Vollkoffer! {r} wäre es gewesen.", "Heast {a}, wie kann man nur so danebenhauen?", "{a}, du bist so falsch gelegen, das Navi sagt: Bitte wenden. Im Leben.", "{a}, halt das Handy einfach nur. Nicht mehr drücken.",
            "Falsch, {a}. Du hast vier Knöpfe, und jeder einzelne ist klüger als du.", "{a}, das war so deppert, ich brauche kurz eine Pause.", "{a}, wer hat dir erlaubt zu antworten?", "{a}, deine Antwort stinkt bis zu mir herauf.",
            "Bist du deppert, {a}. Das war keine Frage, das war eine Feststellung.", "{a}, geh in die Küche und hol was zu trinken. Da kannst du wenigstens nichts falsch machen. Glaube ich.",
            "{a}, du bist kein Joker. Du bist die Karte mit der Spielanleitung.", "{a}, sogar das Sofa unter dir schämt sich.",
        ),
        QuizMoment.SLOW to listOf("{a}, schläfst du, oder ist das dein normaler Betrieb?", "Oida {a}, drück halt irgendwas!", "{a}, bis du fertig bist, ist das Bier warm und die Runde tot.", "{a}, sogar die Post ist schneller. Die österreichische. Am Freitag.", "Hallo? {a}? Jemand soll kurz gegen das Sofa treten."),
        QuizMoment.STREAK to listOf("{a} hat einen Lauf. Genieß es, du Streber, das hält nicht.", "{a} schon wieder richtig. Hast du keine Freunde, oder warum weißt du das alles?", "{a}, hör auf zu glänzen, die anderen heulen gleich."),
        QuizMoment.PRAISE to listOf("{a} richtig. Auch ein besoffenes Huhn trifft einmal das Korn.", "Richtig, {a}. Glück gehabt, du Wappler.", "{a} hat’s gewusst. Ich bin genauso schockiert wie ihr.", "Stimmt, {a}. Bild dir jetzt ja nichts ein.", "{a}, geht doch! Warum nicht immer so, du fauler Sack?"),
        QuizMoment.PERSONAL to listOf(
            "Du Volltrottel, das war die leichteste Frage heute!", "Wenn Dummheit Punkte brächte, wärst du Weltmeister, du Koffer.", "Hast du das mit dem Hintern getippt?", "Oida. Einfach nur: Oida.",
            "Du bist der Grund, warum es Anleitungen für Türen gibt.", "Leg das Handy weg, du Wappler, du machst es nur dreckig.", "Ich würde dir ja was erklären, aber ich habe keine Buntstifte da.", "Setzen, Fünf. Und halt beim Hinsetzen die Klappe.",
            "Dein Hirn hat heute frei. Seit wann genau, weiß keiner.", "So deppert kann man sich gar nicht stellen. Respekt, du schaffst es.", "Du hast geraten, und sogar das hast du verschissen.", "Geh bitte kurz raus und komm als jemand mit Ahnung wieder herein.",
            "Du bist das Gegenteil von Google.", "Ein Ziegelstein hätte hier mehr Punkte. Und wäre nützlicher.", "Schämst du dich wenigstens? Nein? Solltest du.", "Dir hat der Lehrer damals aus Mitleid den Vierer gegeben, gib’s zu.",
            "Wer dich in sein Team holt, hat eine Wette verloren.", "Nicht einmal der Kühlschrank ist so leer wie deine Birne.", "Mach die Chips auf, Nudelaug. Für mehr reicht es heute nicht.", "Bei dir ist nicht Hopfen und Malz verloren. Das hast du schon getrunken.",
            "Alter, was war das? Nein, sag nichts. Bitte sag nie wieder was.", "Du bist wie ein Montag: Keiner hat dich bestellt, und trotzdem bist du da.", "Ich habe Steine gesehen, die schneller kapiert haben, worum es geht.", "Beim nächsten Mal fragen wir gleich deinen linken Nachbarn. Der weiß auch nichts, ist aber leiser.",
            "Was du nicht weißt, würde mehrere Bibliotheken füllen.", "Du spielst, als hätte dir jemand Geld fürs Verlieren versprochen.", "Halt dich fest, du Genie: Das war Scheiße.", "Heast, hast du die Frage überhaupt gelesen, oder war dir das zu viel Text?",
            "Du bist so weit weg von der Lösung, du brauchst ein Visum.", "Für diese Antwort holst du jetzt die nächste Runde. Und zwar aus eigener Tasche.", "Wenn du noch einmal so antwortest, ziehe ich dir Punkte ab, die du gar nicht hast.", "Mit dir verliert man sogar gegen den Anrufbeantworter.",
            "Dein Bauchgefühl ist Blähungen, du Depp.", "Ich nehme alles zurück, was ich Nettes über dich gedacht habe. War eh nichts.", "Sag einmal, übst du das Verlieren daheim, oder ist das Naturtalent?", "Das Einzige, was du heute noch gewinnst, ist den Abwasch.",
            "Du hast gerade die Evolution um eine Minute zurückgeworfen.", "Dich müsste man als Falschantwort patentieren.", "Frag einmal dein Handy, ob es jemanden Besseren kennt.", "Andere haben einen Blackout. Du hast Dauerbeleuchtung ohne Birne.",
        ),
        QuizMoment.NEW_LEADER to listOf("{a} führt. Das ist, als würde der Schnellste im Stau gewinnen.", "{a} vorne! Und ihr anderen lasst euch das gefallen, ihr Waschlappen?", "Jetzt führt ausgerechnet {a}. Es geht bergab mit dem Abend."),
        QuizMoment.LAST_PLACE to listOf("{a} ganz hinten. Überraschung: null.", "{a}, von da hinten siehst du uns noch? Wink einmal, du Wappler.", "{a}, du bist so weit hinten, du spielst schon fast woanders mit.", "Der letzte Platz gehört {a}. Mit Namensschild, Polster und Zahnbürste."),
        QuizMoment.PAUSE to listOf("Pause, weil {a} zu blöd fürs WLAN ist.", "Alle warten auf {a}. Wie immer, du Nervensäge.", "{a} ist weg. Gönnt euch die Ruhe, bald ist es wieder vorbei."),
        QuizMoment.BACK to listOf("{a} ist wieder da. Schade eigentlich.", "Schau an, {a} hat den Weg zurück gefunden. Die erste richtige Antwort heute."),
        QuizMoment.WINNER to listOf("{a} gewinnt! Gegen die Deppen hier kein Kunststück, aber bitte.", "{a} gewinnt. Schreib’s dir auf, du Gscheidl, das kommt nie wieder.", "Sieg für {a}! Der Rest: schleicht’s euch und lernt’s was."),
        QuizMoment.LOSER to listOf("Und ganz unten: {a}. Du räumst auf, du Koffer, und zwar alles.", "{a}, das war unterirdisch. Dort unten gibt es nicht einmal mehr Empfang.", "{a} verliert. Komm, das hält ja keiner nüchtern aus. Prost."),
    )

    val chat = listOf(
        "Hört auf zu tuscheln, ihr Falotten, ich höre alles.", "Ich habe dreihundert Jahre überlebt, und heute Abend überlege ich es mir anders.", "{a}, schau nicht so deppert, es ist noch gar nichts passiert.", "Wer hat eigentlich {a} eingeladen? Ich frage für alle.",
        "{a} und {b}, zusammen seid ihr fast ein ganzer Trottel. Fast.", "Trinkt was. Schlechter wird es dadurch auch nicht mehr.", "Ich moderiere für Blut. Bei euch wäre mir Tomatensaft schon zu schade.", "{a}, nimm die Finger vom Handy, es ist noch gar nicht so weit, du Hektiker.",
        "So viel heiße Luft in einem Raum, und trotzdem hebt keiner ab.", "{b}, hör auf, {a} zu helfen. Ihr wisst es beide nicht.", "Oida, ist das fad. Mach wer was Blödes. Also weiter wie bisher.", "Jeder hier zahlt heute Lehrgeld. {a} zahlt Miete.",
        "Haltet die Goschen, ich muss mich auf meine Beleidigungen konzentrieren.", "{a}, du atmest so laut, als würdest du denken. Keine Sorge, glaubt dir eh keiner.", "Wenn einer von euch gewinnt, zweifle ich endgültig am System.", "Ich sage es, wie es ist: Der Snackteller hat heute die beste Leistung gebracht.",
    )

    val extra: Map<QuizExtraMoment, List<String>> = mapOf(
        QuizExtraMoment.BOMB to listOf("Da, {a}, halt das. Und versuch einmal, nicht zu versagen.", "{a} hat die Bombe. Alle in Deckung, das wird nichts.", "Es tickt, {a}. Das ist die Bombe, nicht dein Hirn. Das wäre ja was Neues."),
        QuizExtraMoment.BOOM to listOf("BUMM! {a}, du Vollkoffer, weiterwerfen, nicht umarmen!", "{a} in tausend Teilen. Lasst es liegen, das kehrt morgen wer weg.", "Bumm. {a}, das war mit Abstand dein lautester Beitrag.", "Zu langsam, {a}! Wie in allem."),
        QuizExtraMoment.THEFT to listOf("{a} wurde ausgeraubt. Selber schuld, wenn man so deppert dasteht.", "{a}, heul leiser, die anderen feiern gerade deine Punkte.", "Weg sind sie, {a}! Keiner mag dich, und jetzt hast du es schriftlich."),
        QuizExtraMoment.BROKE to listOf("{a}, du hast auf dich selbst gesetzt. Wie blöd kann man sein?", "Alles weg, {a}. Mit Geld kannst du also auch nicht umgehen."),
        QuizExtraMoment.CAUGHT to listOf("Erwischt, {a}! Hinterm Vorhang stehen und die Füße rausschauen lassen, du Genie.", "{a}, du versteckst dich wie ein Elefant hinterm Besen."),
        QuizExtraMoment.UNLUCKY to listOf("{a}, sogar beim Kistenaufmachen versagst du. Das ist Handwerk für Kleinkinder.", "Pech, {a}. Nein, eigentlich nicht. Es passt einfach zu dir."),
        QuizExtraMoment.DROPPED to listOf("{a} ist raus. Endlich.", "Raus mit dir, {a}! Und mach die Tür von außen zu, du Wappler."),
        QuizExtraMoment.POLL to listOf("{a}! Einstimmig genug. Deine Freunde sind alle Arschlöcher, aber recht haben sie.", "Natürlich {a}. Das hätten sogar die Nachbarn getippt."),
        QuizExtraMoment.SPRINT to listOf("Zwei Knöpfe, ihr Deppen. Stimmt oder falsch. Das schafft eine Taube.", "Schnell jetzt, und wer blind drückt, den lache ich persönlich aus."),
        QuizExtraMoment.PERFECT to listOf("Alles richtig, {a}. Streber. Hol dir einen Keks und halt die Klappe.", "{a} hat alles richtig, ihr anderen Blindgänger nicht."),
        QuizExtraMoment.CLUELESS to listOf("{a}, du hattest ewig Zeit, und dann kommt so ein Dreck heraus?", "Keiner hat alles. Und {a} hat am meisten nichts."),
        QuizExtraMoment.FINALE to listOf("Finale, ihr Nieten! Jetzt zeigt sich, wer wirklich gar nichts kann.", "Das Finale. Betet, trinkt oder geht heim, mir egal."),
    )
}
