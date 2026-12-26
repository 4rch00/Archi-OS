package com.nuvio.app.features.games

/** Who you are tonight. Everyone gets one, and can take another on the phone. */
internal object QuizFaces {
    private val titles = linkedMapOf(
        "🧛" to "Graf Alucard",
        "🦆" to "Sir Quakalot",
        "🥒" to "Gräfin Gurke",
        "🧔" to "Kevin, 43",
        "🍸" to "Tante Inge nach drei Spritzern",
        "🍞" to "Der Toast",
        "🐙" to "Oktavia Achtarm",
        "🦄" to "Horst, das Einhorn",
        "🥔" to "Kartoffelkönig Knolle",
        "🐸" to "Froschkönig a. D.",
        "🤡" to "Der Schwiegersohn",
        "👵" to "Omas Rache",
        "🦥" to "Speedy",
        "🐷" to "Schnitzel auf der Flucht",
        "🧟" to "Montagmorgen",
        "🦖" to "Rudi, fast ausgestorben",
        "🐔" to "Chicken Norris",
        "👽" to "Der neue Nachbar",
        "🧦" to "Die verlorene Socke",
        "🐌" to "Turbo-Toni",
        "🦞" to "Hummer-Hannes",
        "🤖" to "Staubsauger 3000",
        "🐐" to "Ziege Gudrun",
        "🧀" to "Käsefuß Karl",
    )
    val all: List<String> = titles.keys.toList()

    fun title(face: String): String = titles[face].orEmpty()
}
