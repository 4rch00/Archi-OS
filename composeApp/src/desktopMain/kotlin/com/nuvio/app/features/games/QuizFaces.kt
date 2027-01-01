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
        "🐼" to "Bernd aus dem Homeoffice",
        "🐧" to "Baron von Frost",
        "🦈" to "Hai-Ner, Vegetarier",
        "🌵" to "Bitte umarmen",
        "🥑" to "Toni Avocado",
        "🍕" to "Das letzte Stück",
        "🦉" to "Nora Nachtschicht",
        "🐻" to "Vor dem ersten Kaffee",
        "🦁" to "König Gerhard beim Friseur",
        "🍍" to "Miss Ananas",
        "⛄" to "Schneemann im Juli",
        "🐹" to "Harald Hamsterkauf",
    )
    val all: List<String> = titles.keys.toList()

    fun title(face: String): String = titles[face].orEmpty()

    /** The picture of a face, by its place in [all]; phones and screen show the same one. */
    fun bytes(at: Int): ByteArray? = if (at !in all.indices) null else runCatching {
        QuizFaces::class.java.getResourceAsStream("/assets/games/gesicht_$at.webp")?.use { it.readBytes() }
    }.getOrNull()

    private val pictures = java.util.concurrent.ConcurrentHashMap<Int, androidx.compose.ui.graphics.ImageBitmap>()

    fun ready(face: String) = pictures[all.indexOf(face)]

    fun picture(face: String): androidx.compose.ui.graphics.ImageBitmap? {
        val at = all.indexOf(face)
        return pictures[at] ?: bytes(at)?.let { runCatching { decodePicture(it) }.getOrNull() }?.also { pictures[at] = it }
    }
}
