package com.nuvio.app.features.games

import kotlin.random.Random

internal enum class PartyMoment { START, GOOD, BAD, LUCK, CLOSE, NIGHT, DEATH, WINNER, NOBODY }

/** Alucard's two cents in the small games. No line comes again before the others were used. */
internal class PartyTalk(private val random: Random) {
    private val left = HashMap<PartyMoment, MutableList<String>>()

    fun line(moment: PartyMoment, about: String): String {
        val all = lines.getValue(moment).filter { about.isNotEmpty() || "%s" !in it }
        if (all.isEmpty()) return ""
        val pool = left.getOrPut(moment) { mutableListOf() }
        if (pool.none { it in all }) pool += all
        val line = pool.filter { it in all }.random(random)
        pool -= line
        return line.replace("%s", about)
    }

    companion object {
        val lines = mapOf(
            PartyMoment.START to listOf(
                "Ich habe vierhundert Jahre gewartet, und dann kommt ihr.",
                "Setzt euch. Wer verliert, macht den Abwasch.",
                "Ich bin nur wegen der Snacks hier. Also wegen euch.",
                "Regeln sind für Sterbliche. Leider gelten sie heute auch für mich.",
                "Bitte lächeln. Es könnte das letzte Mal sein, dass ihr Grund dazu habt.",
            ),
            PartyMoment.GOOD to listOf(
                "%s kann ja doch was. Ich bin so überrascht wie ihr.",
                "Sauber, %s. Dich beiße ich zuletzt.",
                "%s, das war fast gut. Bild dir nichts ein.",
                "Applaus für %s. Einer reicht.",
                "Wer hat %s heimlich üben lassen?",
            ),
            PartyMoment.BAD to listOf(
                "%s, ich habe Särge mit mehr Talent gesehen.",
                "Das war mutig, %s. Dumm, aber mutig.",
                "%s, sag einfach, die Katze war’s.",
                "Ich würde ja lachen, %s, aber ich habe Manieren. Ha!",
                "Keine Sorge, %s, schlechter geht immer. Beweis es uns.",
            ),
            PartyMoment.LUCK to listOf(
                "Reines Glück, %s. Ich habe es genau gesehen.",
                "%s hat dem Zufall wohl Geld geliehen.",
                "Bei so viel Glück, %s, solltest du heute keinen Lift nehmen.",
                "Das Schicksal mag %s. Es kennt dich eben nicht so gut.",
            ),
            PartyMoment.CLOSE to listOf(
                "Knapp am Archi vorbei, %s!",
                "So knapp, %s, dass es richtig wehtut. Mir nicht.",
                "Fast, %s. Fast ist übrigens das Gegenteil von geschafft.",
            ),
            PartyMoment.NIGHT to listOf(
                "Es ist Nacht. Meine Lieblingszeit. Augen zu, Handys an.",
                "Der Mond ist voll. Ein paar von euch auch.",
                "Schlaft gut. Zumindest einer von euch tut es gleich sehr lange.",
            ),
            PartyMoment.DEATH to listOf(
                "%s ist nicht mehr. Kann ich das Zimmer haben?",
                "Mach’s gut, %s. Dein Kuchenstück übernehme ich.",
                "%s hat den Tag heute eher kurz gehalten.",
            ),
            PartyMoment.WINNER to listOf(
                "%s gewinnt. Ich brauche einen Moment. Und einen Sarg.",
                "Verneigt euch vor %s. Aber nur kurz, sonst wird es peinlich.",
                "%s hat gewonnen. Die anderen haben immerhin geatmet.",
                "Glückwunsch, %s. Morgen kennt dich wieder keiner.",
            ),
            PartyMoment.NOBODY to listOf(
                "Niemand gewinnt. Also ich. Wie immer.",
                "Selten haben so viele Leute gemeinsam so wenig geschafft.",
            ),
        )
    }
}
