package com.nuvio.app.features.games

/**
 * Even more to say. The same rules as in [QuizMaster]: he teases about the game, the couch and himself,
 * never about looks, origin, faith, love life or anything else a person is.
 */
internal object QuizLines {
    /** Just so, in between. */
    fun chat(tone: QuizTone): List<String> = when (tone) {
        QuizTone.NICE -> kind
        QuizTone.CHEEKY -> kind + cheeky
        else -> cheeky + merciless
    }

    fun more(moment: QuizMoment, tone: QuizTone): List<String> = extra[moment]?.get(tone).orEmpty()

    private val kind = listOf(
        "Ich finde, ihr macht das ganz wunderbar.", "Trinkt zwischendurch ein Glas Wasser, das hilft beim Denken.", "Wer hat eigentlich die Snacks gemacht? Applaus dafür!", "Das Schönste am Quiz sind die Leute. Und die Punkte. Aber vor allem die Leute.",
        "{a}, ich drücke dir die Daumen. Den anderen auch.", "Falsche Antworten sind nur richtige Antworten auf andere Fragen.", "Atmet einmal tief durch. Gleich geht es weiter.", "Ich habe heute schon viel gelernt. Zum Beispiel eure Namen.",
        "{a} und {b}, ihr wärt ein gutes Team.", "Es ist noch nichts entschieden!", "Mit euch macht das richtig Spaß.", "Wer lacht, hat schon gewonnen. Punkte gibt es dafür leider keine.",
    )

    private val cheeky = listOf(
        "Ich habe die Antworten übrigens alle. Ich sage nur nichts.", "Kurze Durchsage: Raten ist auch eine Strategie. Keine gute.", "Wer jetzt aufs Klo geht, verliert keine Punkte. Nur den Anschluss.", "Ich moderiere seit dreihundert Jahren. So etwas wie euch hatte ich noch nicht.",
        "{a} schaut gerade sehr konzentriert. Oder das Bild ist eingefroren.", "{a}, dein Handy leuchtet. Dein Gesicht noch nicht.", "Ein Vampir, ein Quiz und ihr. Was soll schon schiefgehen.", "Ich trinke übrigens nur Tomatensaft. Fragt bitte nicht weiter.",
        "{a} und {b}, tauscht einmal die Handys. Schlechter kann es nicht werden.", "Man hört das Denken bis hierher. Es quietscht ein bisschen.", "Wenn das Sofa mitspielen dürfte, läge es auf Platz drei.", "Google ist verboten. Die Oma anrufen auch.",
        "Ich sehe alles. Auch das Schummeln, {a}.", "Die Chips sind schon leer. Bei den Ideen wird es auch knapp.", "Jemand hat gerade geseufzt. Das zählt nicht als Antwort.", "Ich bin unsterblich und habe trotzdem nicht ewig Zeit.",
        "Wer zuletzt lacht, hat die Frage nicht verstanden.", "{a}, ich habe auf dich gesetzt. Es war nur ein Euro, aber trotzdem.", "Stellt euch vor, es wäre um Geld gegangen.", "In Transsilvanien wärt ihr damit schon berühmt. Dort leben zwölf Leute.",
        "Bitte Ruhe im Publikum. Ach so, ihr seid ja das Publikum.", "{b}, hast du {a} gerade etwas zugeflüstert? Es war sicher falsch.", "Mein Sarg ist gemütlicher als diese Stille.", "Das ist kein Fehler, das ist künstlerische Freiheit.",
        "Ich zähle bis drei. Dann zähle ich weiter, ich habe ja Zeit.", "Tipp vom Profi: Die richtige Antwort ist meistens die richtige.", "Wer hat hier Knoblauchbrot mitgebracht? Ich frage für mich.", "Die Spannung steigt. Der Füllstand der Gläser sinkt.",
        "{a}, nicht so fest aufs Handy drücken. Es kann nichts dafür.", "Kurze Umfrage: Wer weiß noch, wie das Spiel heißt?", "Ich könnte jetzt einen Witz erzählen. Aber ihr spielt ja schon.", "Wer jetzt gähnt, bekommt die nächste Frage auf Latein.",
        "Fledermäuse schlafen kopfüber. Manche hier denken so.", "Wenn ihr so weitermacht, lerne ich noch etwas. Über Geduld.", "{a}, das Pokerface üben wir noch.", "Bis jetzt ist niemand gegangen. Das werte ich als Erfolg.",
        "Ich höre Stimmen. Sie sagen alle etwas anderes, und alle liegen falsch.", "Falls jemand fragt: Das hier ist Bildungsfernsehen.", "{b}, schau nicht zu {a}. Dort steht die Antwort auch nicht.", "Der Kühlschrank hat angerufen. Er vermisst euch.",
    )

    private val merciless = listOf(
        "Ich habe schon Särge gesehen, in denen mehr los war.", "Zusammen habt ihr fast ein ganzes Lexikon. Leider das ohne Seiten.", "{a}, dein Bauchgefühl hat gerade gekündigt.", "Die Evolution schaut zu und macht sich Notizen.",
        "Wenn Wissen Macht ist, seid ihr heute Abend sehr friedlich.", "{a} gegen {b}, das ist wie Nebel gegen Rauch.", "Ich würde ja Tipps geben, aber ich will euch nicht überfordern.", "Irgendwo weint gerade ein Lehrer und weiß nicht, warum.",
        "{a}, die Antwort war so falsch, dass sie fast wieder Kunst ist.", "Ich bleibe nur, weil ich im Freien verbrennen würde.", "Dieser Punktestand gehört unter Denkmalschutz. Als Ruine.", "Man sagt, es gibt keine dummen Antworten. Man war noch nie hier.",
        "{b}, sag {a} bitte, dass das Quiz schon angefangen hat.", "Das Beste an dieser Runde war bis jetzt die Musik.", "Ich habe dreihundert Jahre gewartet, und dann kommt das.", "{a}, sogar die Pausentaste war mutiger als du.",
        "Euer Schwarmwissen hat sich offenbar verflogen.", "Gedankenlesen ist bei euch erholsam. So viel Platz.", "Ich notiere: {a} hat es versucht. Mehr steht da nicht.", "Der Zufall würde hier führen. Und zwar deutlich.",
        "Ich glaube an euch. Ich glaube aber auch an Werwölfe.", "Wenn Schweigen Gold ist, seid ihr gleich reich.", "Das war keine Wissenslücke, das war ein Panoramafenster.", "Wäre das eine Prüfung, würde das Papier durchfallen.",
        "{a}, ich drehe mich im Grab um. Und ich liege nicht einmal drin.", "Bitte nicht bewegen, ich suche gerade das Niveau.", "{b} hat heute noch viel vor. Zum Beispiel eine richtige Antwort.", "Ich habe Mitleid. Es vergeht aber gleich wieder.",
    )

    private val extra: Map<QuizMoment, Map<QuizTone, List<String>>> = mapOf(
        QuizMoment.WRONG to mapOf(
            QuizTone.CHEEKY to listOf(
                "{a}, das war fast richtig. Also ganz falsch.", "{a} hat sich entschieden. Leider dagegen.", "Mutig, {a}. Falsch, aber mutig.", "{a}, die Antwort lag direkt daneben. Du auch.", "Nein, {a}. Einfach nein.", "{a}, das hätte mein Sarg auch getippt.",
                "Interessante Theorie, {a}. {r} wäre trotzdem richtig gewesen.", "{a} hat geraten. Man hat es bis hierher gehört.", "{a}, dafür gibt es keinen Punkt. Nur ein Nicken.", "Daneben, {a}! Aber mit Schwung.", "{a}, ich hätte schwören können, du weißt das.", "Schade, {a}. Die Antwort hatte sogar freundlich gewinkt.",
            ),
            QuizTone.MERCILESS to listOf(
                "{a}, das war so falsch, dass die Frage sich entschuldigt hat.", "{a} hat getippt. Die Wissenschaft hat einen Schritt zurück gemacht.", "Vier Antworten, {a}. Du hast die eine gefunden, die weh tut.", "{a}, sogar der Bildschirm hat kurz weggeschaut.", "{r}, {a}. Es war {r}. Ich sage es gern noch langsamer.",
                "{a}, mit geschlossenen Augen wäre es besser gegangen.", "Ich habe {a} vertraut. Das passiert mir nicht noch einmal.", "{a}, das war kein Tipp. Das war ein Hilferuf.", "Falsch, {a}. Aber wenigstens schnell falsch.", "{a}, dein Daumen hat etwas Besseres verdient.",
            ),
        ),
        QuizMoment.PRAISE to mapOf(
            QuizTone.CHEEKY to listOf(
                "{a} hat es gewusst. Wer hat da geflüstert?", "Richtig, {a}! Ich bin genauso überrascht wie du.", "{a} glänzt. Bitte nicht blenden.", "Na schau, {a} kann es ja!", "{a}, das war elegant. Fast schon verdächtig.", "Punkt für {a}. Der Rest darf klatschen.",
                "{a} hat gerade allen hier die Show gestohlen.", "Richtig, {a}. Ich nehme alles zurück. Fast alles.", "{a}, dafür gibt es ein unsichtbares Sternchen.", "So geht das! Schaut alle auf {a}.",
            ),
            QuizTone.MERCILESS to listOf(
                "{a} richtig. Auch ein blindes Huhn hat einen Kalender.", "Richtig, {a}. Genieß es, so etwas kommt selten.", "{a} hat gedacht. Man hat den Rauch gesehen.", "Respekt, {a}. Der Zufall schickt schöne Grüße.", "{a} wusste es. Die anderen wissen jetzt wenigstens, wie das aussieht.", "Gut, {a}. Einer muss es ja machen.",
            ),
        ),
        QuizMoment.SLOW to mapOf(
            QuizTone.CHEEKY to listOf("{a} denkt noch. Wir schicken eine Postkarte.", "{a}, die Zeit ist um. Das Handy funktioniert, ich habe nachgesehen.", "{a} wollte es besonders genau wissen. Zu genau.", "Keine Antwort ist auch eine Antwort, {a}. Eine falsche.", "{a}, blinzeln zählt nicht als Tippen."),
            QuizTone.MERCILESS to listOf("{a}, in der Zeit habe ich drei Jahrhunderte erlebt.", "{a} lädt noch. Bitte nicht ausschalten.", "{a}, Tropfsteine sind schneller fertig.", "Von {a} kam nichts. Es war die beste Antwort bisher."),
        ),
        QuizMoment.ALL_WRONG to mapOf(
            QuizTone.CHEEKY to listOf("Alle falsch. Ihr seid euch wenigstens einig.", "Null Richtige. Das muss man als Gruppe erst einmal schaffen.", "Niemand? Wirklich niemand? Ich setze mich kurz hin.", "Gemeinsam daneben. Fast schon romantisch.", "Das war Teamarbeit. Leider."),
            QuizTone.MERCILESS to listOf("Alle falsch. Ich lösche das aus dem Protokoll, aus Mitleid.", "So viele Köpfe und kein Licht an.", "Keiner. Die Frage überlegt, ob sie zu schwer war. War sie nicht."),
        ),
        QuizMoment.ALL_RIGHT to mapOf(
            QuizTone.CHEEKY to listOf("Alle richtig? Das war zu leicht, das melde ich.", "Alle! Wer hat euch das Heft gegeben?", "Beeindruckend. Ich mache die nächste schwerer.", "Alle richtig. Ich muss mich kurz festhalten."),
            QuizTone.MERCILESS to listOf("Alle richtig. Sogar ihr. Die Welt ist ein Wunder.", "Das wusste also wirklich jeder. Ich wiederhole: wirklich jeder."),
        ),
        QuizMoment.LAST_PLACE to mapOf(
            QuizTone.CHEEKY to listOf("{a}, von da unten sieht man alle am besten.", "{a} hält das Feld von hinten zusammen. Wichtige Arbeit.", "{a}, es geht nur noch aufwärts. Das ist keine Aufmunterung, das ist Mathematik.", "{a} spart sich die Punkte fürs Finale. Klug."),
            QuizTone.MERCILESS to listOf("{a} ist so weit hinten, dort ist noch gestern.", "{a}, der letzte Platz und du, das ist etwas Festes.", "{a} hat die Tabelle umgedreht. Leider nur im Kopf."),
        ),
        QuizMoment.NEW_LEADER to mapOf(
            QuizTone.CHEEKY to listOf("{a} übernimmt! Festhalten, dort oben zieht es.", "Neuer Chef: {a}. Die Tür zum Klo ist links.", "{a} ganz vorne. Bitte nicht übermütig werden. Zu spät.", "{a} führt. Alle anderen: merken und jagen!"),
            QuizTone.MERCILESS to listOf("{a} führt. Unter Blinden ist das ein Beruf.", "{a} auf Platz eins. Das sagt viel über die Plätze zwei bis Ende."),
        ),
        QuizMoment.STREAK to mapOf(
            QuizTone.CHEEKY to listOf("{a} hat einen Lauf. Jemand sollte ein Bein stellen.", "{a} schon wieder! Das wird langsam unheimlich.", "{a} brennt! Bitte einen Eimer Fragen."),
            QuizTone.MERCILESS to listOf("{a} hört nicht auf. Der Rest hat nie angefangen.", "Noch einmal {a}. Habt ihr anderen eigentlich auch Handys?"),
        ),
        QuizMoment.JOIN to mapOf(
            QuizTone.CHEEKY to listOf("{a} ist da! Jetzt kann es ja nur besser werden.", "Willkommen, {a}. Setz dich, wo noch Punkte sind.", "{a} betritt die Bühne. Bitte so tun, als wärt ihr beeindruckt.", "Oh, {a}! Ich habe schon viel gehört. Von dir."),
            QuizTone.MERCILESS to listOf("{a} ist da. Der Durchschnitt hält sich fest.", "{a}, schön. Wir haben noch einen letzten Platz frei."),
        ),
    )
}
