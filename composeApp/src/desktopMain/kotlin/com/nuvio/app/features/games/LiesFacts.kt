package com.nuvio.app.features.games

/** Strange, but true. [text] has a gap "___" that [answer] belongs in; [lies] are Alucard's own. */
internal class LiesFact(val text: String, val answer: String, vararg val lies: String)

internal object LiesFacts {
    val all = listOf(
        LiesFact("Ein Wombat hinterlässt Häufchen in Form von ___.", "Würfeln", "Herzen", "Spiralen", "Murmeln", "Sternen"),
        LiesFact("Das Nationaltier Schottlands ist ___.", "das Einhorn", "das Hochlandrind", "die Eule", "das Ungeheuer von Loch Ness", "der Rotfuchs"),
        LiesFact("Ein Oktopus hat drei ___.", "Herzen", "Gehirne", "Zungen", "Mägen", "Augen"),
        LiesFact("In der Schweiz darf man manche Haustiere nicht allein halten, zum Beispiel ___.", "Meerschweinchen", "Hamster", "Schildkröten", "Katzen", "Vogelspinnen"),
        LiesFact("Botanisch gesehen ist die Banane ___.", "eine Beere", "eine Nuss", "ein Gemüse", "eine Wurzel", "ein Gras"),
        LiesFact("Seeotter halten sich beim Schlafen manchmal an ___ fest.", "den Pfoten", "Fischen", "Booten", "ihrem eigenen Schwanz", "Muscheln"),
        LiesFact("Kaiser Caligula wollte der Überlieferung nach ___ zum Konsul machen.", "sein Pferd", "seinen Koch", "seine Katze", "eine Statue", "seinen Friseur"),
        LiesFact("1932 führte Australiens Armee einen „Krieg“ gegen ___ und zog ohne Erfolg wieder ab.", "Emus", "Kängurus", "Kaninchen", "Krokodile", "Schafe"),
        LiesFact("Der Erfinder der Pringles-Dose wurde teilweise ___ beigesetzt.", "in einer Pringles-Dose", "in einem Kartoffelacker", "in einer Chipsfabrik", "auf hoher See", "in einem Snackautomaten"),
        LiesFact("Flamingos sind rosa wegen ___.", "ihres Futters", "der Sonne", "ihrer dünnen Haut", "des Salzes im Wasser", "ihrer Eltern"),
        LiesFact("Der kürzeste Krieg der Geschichte dauerte weniger als eine ___.", "Stunde", "Woche", "Minute", "Kaffeepause", "Nacht"),
        LiesFact("Die Augen eines Straußes sind größer als ___.", "sein Gehirn", "seine Eier", "sein Herz", "seine Füße", "eine Orange"),
        LiesFact("Auf der Venus dauert ein Tag länger als ___.", "ein Jahr auf der Venus", "ein Menschenleben", "zehn Jahre auf der Erde", "ein Tag auf jedem Stern", "der Flug dorthin und zurück"),
        LiesFact("Auf die Idee zum Klettverschluss kam sein Erfinder nach einem ___.", "Spaziergang mit dem Hund", "Besuch beim Friseur", "Teller Spaghetti", "Sturz vom Pferd", "Streit mit seiner Katze"),
        LiesFact("Ketchup wurde in den USA im 19. Jahrhundert als ___ verkauft.", "Medizin", "Haarfarbe", "Schuhcreme", "Zaunfarbe", "Lippenstift"),
        LiesFact("Schmetterlinge schmecken mit ihren ___.", "Füßen", "Flügeln", "Augen", "Haaren", "Ohren"),
        LiesFact("Ein Schwarm Krähen heißt im Englischen „a ___ of crows“.", "murder (Mord)", "party (Feier)", "funeral (Begräbnis)", "choir (Chor)", "storm (Sturm)"),
        LiesFact("Vor dem Radiergummi benutzte man zum Ausradieren ___.", "Brot", "Käse", "Hasenfell", "Kerzenwachs", "Speck"),
        LiesFact("Auf der japanischen Insel Ōkunoshima leben Hunderte wilde ___.", "Kaninchen", "Hamster", "Pinguine", "Papageien", "Ziegen"),
        LiesFact("Das Wort „Roboter“ kommt vom tschechischen Wort für ___.", "Fronarbeit", "Blech", "Diener", "Puppe", "Uhrwerk"),
        LiesFact("Norwegens Königsgarde hat ein Ehrenmitglied mit hohem Rang: einen ___.", "Pinguin", "Elch", "Lachs", "Eisbären", "Husky"),
        LiesFact("Der Eiffelturm wird im Sommer um einige Zentimeter ___.", "höher", "schiefer", "schmäler", "breiter", "kürzer"),
        LiesFact("Nintendo stellte bei der Gründung 1889 ___ her.", "Spielkarten", "Regenschirme", "Reiskocher", "Holzschuhe", "Papierdrachen"),
        LiesFact("Ein Faultier kann länger ___ als ein Delfin.", "die Luft anhalten", "singen", "schnell schwimmen", "wach bleiben", "auf einem Bein stehen"),
        LiesFact("Die Donau berührt mehr ___ als jeder andere Fluss der Welt.", "Länder", "Burgen", "Wüsten", "Vulkane", "Meere"),
        LiesFact("In der Antarktis gibt es einen Wasserfall, der aussieht wie ___.", "Blut", "Milch", "Tinte", "flüssiges Gold", "Limonade"),
        LiesFact("Percy Spencer kam auf die Mikrowelle, weil in seiner Tasche ___ schmolz.", "ein Schokoriegel", "eine Kerze", "ein Käsebrot", "ein Bleistift", "ein Kaugummi"),
        LiesFact("Haie gibt es schon länger als ___.", "Bäume", "das Meer", "Steine", "den Mond", "Salz"),
        LiesFact("Fledermäuse sind die einzigen Säugetiere, die aus eigener Kraft ___ können.", "fliegen", "im Dunkeln sehen", "kopfüber trinken", "Blut riechen", "singen"),
        LiesFact("Der Vorläufer des Croissants kommt nicht aus Paris, sondern aus ___.", "Wien", "Istanbul", "Brüssel", "Rom", "Budapest"),
        LiesFact("Auf dem allerersten Logo von Apple saß ___ unter einem Apfelbaum.", "Isaac Newton", "Eva", "Wilhelm Tell", "ein Wurm mit Brille", "Schneewittchen"),
        LiesFact("Der Hundertjährige Krieg dauerte ___ Jahre.", "116", "100", "99", "87", "134"),
        LiesFact("Der Punkt über dem kleinen i heißt im Englischen ___.", "tittle", "dottie", "pip", "speck", "crumb"),
        LiesFact("Erdbeeren sind botanisch keine Beeren, sondern ___.", "Sammelnussfrüchte", "Blütenblätter", "Wurzelfrüchte", "Steinfrüchte", "Pilze"),
        LiesFact("Die Flagge von Nepal ist die einzige Staatsflagge der Welt, die nicht ___ ist.", "rechteckig", "aus Stoff", "zweiseitig", "waagrecht", "symmetrisch genäht"),
        LiesFact("Der Mond entfernt sich jedes Jahr um knapp vier ___ von der Erde.", "Zentimeter", "Kilometer", "Meter", "Millimeter", "Lichtsekunden"),
    )
}
