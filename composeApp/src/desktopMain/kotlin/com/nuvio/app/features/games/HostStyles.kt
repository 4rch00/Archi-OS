package com.nuvio.app.features.games

import kotlin.random.Random

/** What is done to a voice after it has spoken, where the device can do it. */
internal enum class VoiceColor { NONE, WOBBLE, RADIO, HALL, ROBOT, SHOUT }

/**
 * The characters the host can play. Each differs in four things at once, so nobody has to guess which one it
 * is: how high he speaks, how fast, what is done to the sound, and above all what he puts between the words.
 * [mood] is the number of the feeling in Thorsten's voice.
 */
internal enum class HostStyle(val title: String, val pitch: Float, val pace: Float, val mood: Int, val color: VoiceColor, val hello: String) {
    SHOW("Showmaster", 0.92f, 1f, 0, VoiceColor.NONE, "Meine Damen und Herren, so klinge ich auf der großen Bühne!"),
    GENTLEMAN("Gentleman", 0.86f, 0.84f, 4, VoiceColor.NONE, "Ich darf mich vorstellen. Ihr ergebener Gastgeber für heute Abend."),
    DRUNK("Betrunken", 0.89f, 0.72f, 3, VoiceColor.WOBBLE, "Ich bin überhaupt nicht betrunken. Ich stehe nur schief."),
    RUDE("Asozial", 0.84f, 1.14f, 1, VoiceColor.SHOUT, "Was ist denn hier los? Habt ihr nichts Besseres zu tun?"),
    HYPER("Überdreht", 1.24f, 1.34f, 6, VoiceColor.NONE, "Ich bin so aufgeregt! Ihr auch? Ich nämlich total!"),
    CONFUSED("Verwirrt", 1.05f, 0.86f, 6, VoiceColor.NONE, "Willkommen bei der Wettervorhersage."),
    GRUMPY("Grantler", 0.88f, 0.94f, 1, VoiceColor.NONE, "Ihr schon wieder. Mir bleibt auch nichts erspart."),
    SLEEPY("Verschlafen", 0.86f, 0.66f, 5, VoiceColor.NONE, "Ich bin wach. Wirklich. Nur noch fünf Minuten."),
    SPORT("Sportreporter", 1.03f, 1.36f, 0, VoiceColor.RADIO, "Das Stadion bebt, die Mannschaften sind bereit!"),
    COUNT("Vampir", 0.74f, 0.80f, 4, VoiceColor.HALL, "Willkommen in meinem Schloss. Zum Trinken gibt es nur Rotes."),
    ROBOT("Roboter", 0.95f, 0.92f, 4, VoiceColor.ROBOT, "Ich habe Gefühle installiert. Sie werden noch geladen."),
    WHISPER("Flüstert", 0.95f, 0.92f, 7, VoiceColor.NONE, "Nicht weitersagen. Die Antwort kenne nur ich.");

    /** The line as this one would say it. On the screen it stays as it was written. */
    fun says(line: String, dice: Random = Random.Default): String {
        if (line.isBlank()) return line
        val end = line.trimEnd()
        fun front(chance: Float, vararg what: String) = if (dice.nextFloat() < chance) what.random(dice) + " " else ""
        fun back(chance: Float, vararg what: String) = if (dice.nextFloat() < chance) " " + what.random(dice) else ""
        return when (this) {
            SHOW, WHISPER -> line
            GENTLEMAN -> front(0.6f, "Verehrte Gäste.", "Mit Verlaub.", "Wenn Sie gestatten.", "Meine Hochachtung.", "Erlauben Sie mir die Bemerkung.") + end + back(0.4f, "Wenn ich so frei sein darf.", "Ganz vorzüglich.", "Zum Wohl.")
            DRUNK -> front(0.7f, "Hoppla.", "Huch.", "Sooo.", "Na Prost.", "Moment, wer dreht denn hier den Raum?") + slur(end, dice) + back(0.6f, "Hicks!", "Prost!", "Hicks. Tschuldigung.", "Wo ist mein Glas?")
            RUDE -> front(0.75f, "Ey!", "Alter!", "Boah, ey.", "Hömma!", "Junge, Junge.") + lazy(end) + back(0.55f, "Weißte Bescheid.", "Is so.", "Kein Plan, ey.", "Haste mal 'ne Kippe?")
            HYPER -> front(0.75f, "Jaaa!", "Uiuiui!", "Oh mein Gott!", "Wahnsinn!", "Juhu!") + end.replace(Regex("\\.(?=\\s|$)"), "!") + back(0.55f, "Ist das aufregend!", "Ich liebe es!", "Noch mal! Noch mal!")
            CONFUSED -> front(0.7f, "Ähm.", "Moment. Wo war ich?", "Wer sind Sie alle?", "Ach ja. Genau.") + lost(end, dice) + back(0.6f, "Oder war das gestern?", "Nein. Doch. Oder?", "Was war die Frage?", "Hat jemand meine Brille gesehen?")
            GRUMPY -> front(0.65f, "Na servas.", "Geh bitte.", "Na super.", "Auch das noch.") + end + back(0.5f, "Mir doch wurscht.", "Früher war das besser.", "Eh klar.")
            SLEEPY -> front(0.65f, "Haaah.", "Was? Ich bin wach.", "Hmmm.") + end.replace(", ", "... ") + back(0.5f, "Gute Nacht.", "Weckt mich, wenn es vorbei ist.", "Chrrr.")
            SPORT -> front(0.75f, "Und da ist es!", "Unglaublich!", "Was für ein Moment!", "Das gibt es doch nicht!") + end + back(0.5f, "Die Halle tobt!", "Das müssen wir uns noch einmal ansehen!", "Was für ein Abend!")
            COUNT -> front(0.6f, "Muahaha.", "Gute Nacht, Sterbliche.", "Ich rieche Angst.") + end + back(0.45f, "Muahaha.", "Köstlich.", "Die Nacht ist noch lang.")
            ROBOT -> front(0.6f, "Piep.", "Berechnung läuft.", "Achtung.") + end + back(0.5f, "Ende der Durchsage.", "Fehler vier null vier. Humor nicht gefunden.", "Piep piep.")
        }
    }

    private fun slur(line: String, dice: Random): String {
        val soft = line.replace(Regex("(?<=[a-zäöü])(?:ss|ß)"), "sch").replace(Regex("(?<=[a-zäöü])st"), "scht").replace(Regex("(?<=[aeiouäöü])s(?=\\b)"), "sch").replace("nicht", "nich")
        val words = soft.split(' ')
        if (words.size < 6) return soft
        val at = dice.nextInt(2, words.size - 2)
        return words.take(at).joinToString(" ").trimEnd(',', '.') + "... hicks... " + words.drop(at).joinToString(" ")
    }

    private fun lazy(line: String): String = Short.fold(line) { now, (long, short) -> now.replace(Regex("\\b$long\\b"), short) }

    private fun lost(line: String, dice: Random): String {
        val words = line.split(' ')
        if (words.size < 5) return line
        val at = dice.nextInt(1, words.size - 1)
        return words.take(at).joinToString(" ").trimEnd(',', '.') + listOf("... äh... ", "... wie heißt das... ", "... Moment... ").random(dice) + words.drop(at).joinToString(" ")
    }

    companion object {
        private val Short = listOf("nicht" to "nich", "ist" to "is", "eine" to "'ne", "einen" to "'nen", "etwas" to "was", "jetzt" to "jetz", "mal" to "ma", "haben wir" to "hamwa", "hast du" to "haste", "bist du" to "biste", "weißt du" to "weißte", "habe" to "hab", "und" to "un")

        /** The first place is chance: somebody else with every line, and never the same twice in a row. */
        val titles: List<String> = listOf("🎲 Zufall") + entries.map { it.title }

        private var before: HostStyle? = null

        fun at(place: Int): HostStyle = (entries.getOrNull(place - 1) ?: (entries - setOfNotNull(before)).random()).also { before = it }
    }
}
