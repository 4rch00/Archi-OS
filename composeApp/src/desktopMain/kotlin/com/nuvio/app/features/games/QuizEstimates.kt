package com.nuvio.app.features.games

/** Whoever guesses closest wins. */
internal data class QuizEstimate(val text: String, val number: Long, val unit: String) {
    fun written(value: Long): String {
        // Years are written without a point.
        val digits = if (unit.isEmpty()) "$value" else "$value".reversed().chunked(3).joinToString(".").reversed()
        return if (unit.isEmpty()) digits else "$digits $unit"
    }
}

internal object QuizEstimates {
    /** Question | number | unit */
    val all: List<QuizEstimate> by lazy {
        Text.trim().lines().map { line -> line.trim().split('|').let { QuizEstimate(it[0], it[1].toLong(), it[2]) } }
    }

    private const val Text = """
Wie viele Zähne hat ein erwachsener Mensch, Weisheitszähne mitgezählt?|32|Zähne
Wie hoch ist der Eiffelturm mit Antenne?|330|Meter
Wie viele Knochen hat ein erwachsener Mensch ungefähr?|206|Knochen
Wie hoch ist der Großglockner?|3798|Meter
Wie hoch ist der Mount Everest?|8849|Meter
Wie lang ist die Donau?|2857|Kilometer
Wie viele Tasten hat ein normales Klavier?|88|Tasten
In welchem Jahr wurde Wolfgang Amadeus Mozart geboren?|1756|
In welchem Jahr fuhr die erste Dampflokomotive im Linienbetrieb der ersten öffentlichen Eisenbahn (Stockton–Darlington)?|1825|
In welchem Jahr sank die Titanic?|1912|
In welchem Jahr betrat der erste Mensch den Mond?|1969|
In welchem Jahr fiel die Berliner Mauer?|1989|
In welchem Jahr kam das erste iPhone auf den Markt?|2007|
Wie viele Felder hat ein Schachbrett?|64|Felder
Wie lang ist ein Marathon?|42195|Meter
Wie viele Sekunden hat ein Tag?|86400|Sekunden
Wie viele Stufen führen im Stephansdom zur Türmerstube im Südturm?|343|Stufen
Wie hoch ist der Südturm des Wiener Stephansdoms?|136|Meter
Wie hoch ist das Wiener Riesenrad?|65|Meter
Wie viele Punkte hat ein Würfel insgesamt?|21|Punkte
Wie viele Karten hat ein Pokerblatt ohne Joker?|52|Karten
Wie viele Mitgliedstaaten haben die Vereinten Nationen?|193|Staaten
Wie weit ist der Mond im Schnitt von der Erde entfernt?|384400|Kilometer
Wie schnell ist der Schall in der Luft bei 20 Grad?|343|Meter pro Sekunde
Wie viele Tage braucht der Merkur einmal um die Sonne?|88|Tage
Wie groß ist der Durchmesser der Erde am Äquator?|12756|Kilometer
Wie viele Bundesstaaten haben die USA?|50|Staaten
Wie viele Wochen dauert eine Schwangerschaft, ab der letzten Regel gerechnet?|40|Wochen
Wie viele Minuten dauert ein Fußballspiel ohne Nachspielzeit?|90|Minuten
Wie viele Teile hat ein klassischer Dominosatz (Doppelsechs)?|28|Steine
Wie hoch hängt ein Basketballkorb?|305|Zentimeter
Wie viele Löcher hat eine große Golfrunde?|18|Löcher
Wie viel wiegt ein Goldbarren, wie ihn Zentralbanken lagern, ungefähr?|12|Kilogramm
Bei wie viel Grad Celsius schmilzt Gold?|1064|Grad
Wie viele Herzen hat ein Oktopus?|3|Herzen
Wie viele Tage ist eine Hündin im Schnitt trächtig?|63|Tage
Wie alt wurde Jeanne Calment, der älteste belegte Mensch?|122|Jahre
Wie viele Zeichen passen in eine klassische SMS?|160|Zeichen
In welchem Jahr begann der Erste Weltkrieg?|1914|
In welchem Jahr wurde das Wiener Riesenrad gebaut?|1897|
Wie lang ist die Chinesische Mauer mit allen Abschnitten laut offizieller Messung?|21196|Kilometer
Wie viele Kilometer sind es auf der Autobahn ungefähr von Wien nach Salzburg?|295|Kilometer
Wie viele Felder hat ein Sudoku?|81|Felder
"""
}
