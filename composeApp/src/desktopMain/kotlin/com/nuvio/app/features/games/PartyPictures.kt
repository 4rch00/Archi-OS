package com.nuvio.app.features.games

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** What Alucard can draw, stroke by stroke, on a sheet of 1000 by 1000. [words]: every name that counts, the first one is told at the end. */
internal class PartyPicture(val words: List<String>, val strokes: List<String>)

internal object PartyPictures {
    private const val BLACK = 0
    private const val RED = 1
    private const val BLUE = 2
    private const val GREEN = 3
    private const val GOLD = 4

    private class Pen {
        val strokes = ArrayList<String>()
        fun line(ink: Int, vararg points: Int) { strokes += "$ink;14;" + points.joinToString(",") { it.coerceIn(0, 1000).toString() } }
        fun arc(ink: Int, x: Int, y: Int, wide: Int, high: Int = wide, from: Int = 0, to: Int = 360) {
            val steps = (kotlin.math.abs(to - from) / 12).coerceAtLeast(4)
            line(ink, *(0..steps).flatMap { i ->
                val angle = (from + (to - from) * i / steps.toDouble()) * PI / 180
                listOf((x + wide * cos(angle)).roundToInt(), (y + high * sin(angle)).roundToInt())
            }.toIntArray())
        }
    }

    private fun picture(vararg words: String, draw: Pen.() -> Unit) = PartyPicture(words.toList(), Pen().apply(draw).strokes)

    val all: List<PartyPicture> = listOf(
        picture("Haus", "Häuschen") { line(BLACK, 250, 480, 250, 850, 750, 850, 750, 480); line(BLACK, 440, 850, 440, 660, 560, 660, 560, 850); line(BLACK, 600, 560, 690, 560, 690, 650, 600, 650, 600, 560); line(RED, 190, 490, 500, 200, 810, 490, 190, 490); line(RED, 640, 325, 640, 210, 710, 210, 710, 390) },
        picture("Sonne") { arc(GOLD, 500, 500, 180); for (i in 0 until 8) { val a = i * PI / 4; line(GOLD, (500 + 240 * cos(a)).toInt(), (500 + 240 * sin(a)).toInt(), (500 + 380 * cos(a)).toInt(), (500 + 380 * sin(a)).toInt()) } },
        picture("Baum") { line(BLACK, 450, 880, 460, 580); line(BLACK, 560, 880, 550, 580); arc(GREEN, 360, 480, 150, from = 60, to = 290); arc(GREEN, 500, 320, 170, from = 170, to = 370); arc(GREEN, 650, 480, 150, from = 250, to = 480); line(BLACK, 200, 880, 800, 880) },
        picture("Auto", "Wagen", "PKW") { arc(BLACK, 320, 700, 85); arc(BLACK, 700, 700, 85); line(BLUE, 230, 700, 130, 700, 130, 560, 300, 530, 400, 390, 650, 390, 750, 530, 880, 570, 880, 700, 790, 700); line(BLUE, 410, 700, 610, 700); line(BLUE, 520, 400, 520, 530, 330, 530) },
        picture("Fisch") { arc(BLUE, 450, 500, 270, 160); line(BLUE, 710, 480, 880, 360, 880, 640, 710, 520); arc(BLACK, 300, 460, 18); arc(BLUE, 340, 500, 120, 130, from = -60, to = 60); line(RED, 190, 540, 260, 550) },
        picture("Katze", "Kater", "Kätzchen") { arc(BLACK, 500, 540, 260, 230); line(BLACK, 290, 400, 280, 200, 420, 330); line(BLACK, 580, 330, 720, 200, 710, 400); arc(GREEN, 400, 490, 32); arc(GREEN, 600, 490, 32); line(RED, 470, 580, 530, 580, 500, 615, 470, 580); line(BLACK, 440, 620, 180, 580); line(BLACK, 440, 645, 190, 680); line(BLACK, 560, 620, 820, 580); line(BLACK, 560, 645, 810, 680) },
        picture("Schneemann") { arc(BLACK, 500, 740, 180); arc(BLACK, 500, 460, 130); arc(BLACK, 500, 260, 90); line(BLACK, 400, 180, 600, 180); line(BLACK, 440, 180, 440, 70, 560, 70, 560, 180); line(RED, 500, 260, 610, 280, 500, 290); arc(BLACK, 465, 235, 8); arc(BLACK, 530, 235, 8); line(BLACK, 380, 440, 230, 340); line(BLACK, 620, 440, 770, 340) },
        picture("Regenschirm", "Schirm") { arc(RED, 500, 480, 340, 300, from = 180, to = 360); arc(RED, 330, 480, 170, 45, from = 180, to = 360); arc(RED, 670, 480, 170, 45, from = 180, to = 360); line(BLACK, 500, 180, 500, 780); arc(BLACK, 560, 780, 60, from = 180, to = 0) },
        picture("Herz", "Liebe") { arc(RED, 360, 380, 150, from = 150, to = 350); arc(RED, 640, 380, 150, from = 190, to = 390); line(RED, 230, 455, 500, 820); line(RED, 770, 455, 500, 820) },
        picture("Mond", "Halbmond", "Sichelmond") { arc(GOLD, 480, 500, 320, from = 60, to = 300); arc(GOLD, 640, 500, 290, 278, from = 90, to = 270) },
        picture("Stern") { line(GOLD, 500, 150, 590, 410, 860, 410, 640, 570, 720, 830, 500, 670, 280, 830, 360, 570, 140, 410, 410, 410, 500, 150) },
        picture("Segelboot", "Boot", "Schiff", "Segelschiff") { line(BLACK, 200, 680, 300, 820, 700, 820, 800, 680, 200, 680); line(BLACK, 490, 680, 490, 160); line(RED, 520, 200, 750, 620, 520, 620, 520, 200); line(RED, 460, 280, 290, 620, 460, 620, 460, 280); line(BLUE, 60, 880, 160, 850, 260, 880, 360, 850, 460, 880, 560, 850, 660, 880, 760, 850, 860, 880, 950, 850) },
        picture("Blume", "Sonnenblume") { for (i in 0 until 6) { val a = i * PI / 3; arc(RED, (500 + 130 * cos(a)).toInt(), (340 + 130 * sin(a)).toInt(), 70) }; arc(GOLD, 500, 340, 62); line(GREEN, 500, 540, 500, 900); arc(GREEN, 580, 740, 80, 35, from = 180, to = 540) },
        picture("Brille", "Sonnenbrille") { arc(BLACK, 320, 500, 150); arc(BLACK, 680, 500, 150); arc(BLACK, 500, 490, 35, 30, from = 180, to = 360); line(BLACK, 175, 460, 60, 400); line(BLACK, 825, 460, 940, 400) },
        picture("Pizza", "Pizzastück") { line(GOLD, 200, 300, 500, 880, 800, 300); arc(BLACK, 500, 300, 300, 90, from = 180, to = 360); line(GOLD, 200, 300, 800, 300); arc(RED, 420, 430, 50); arc(RED, 590, 440, 50); arc(RED, 500, 620, 50); line(GREEN, 480, 350, 520, 370) },
        picture("Eis", "Eistüte", "Eiscreme", "Eiswaffel") { line(GOLD, 340, 480, 500, 900, 660, 480, 340, 480); arc(RED, 420, 390, 100, from = 60, to = 300); arc(BLUE, 580, 390, 100, from = 240, to = 480); arc(BLACK, 500, 260, 100, from = 150, to = 390); line(GOLD, 390, 600, 560, 740); line(GOLD, 610, 600, 440, 740) },
        picture("Kerze") { line(BLACK, 420, 420, 420, 820, 580, 820, 580, 420, 420, 420); line(BLACK, 500, 420, 500, 350); line(GOLD, 500, 360, 440, 290, 500, 150, 560, 290, 500, 360); line(BLACK, 300, 820, 700, 820, 660, 890, 340, 890, 300, 820) },
        picture("Geist", "Gespenst") { arc(BLACK, 500, 400, 230, from = 180, to = 360); line(BLACK, 270, 400, 270, 840, 350, 760, 425, 840, 500, 760, 575, 840, 650, 760, 730, 840, 730, 400); arc(BLACK, 420, 400, 35, 50); arc(BLACK, 580, 400, 35, 50); arc(BLACK, 500, 540, 45, 60) },
        picture("Schlange") { line(GREEN, 120, 780, 200, 640, 300, 640, 380, 780, 480, 860, 580, 780, 600, 600, 640, 420, 740, 320); arc(GREEN, 800, 290, 85, 55); arc(BLACK, 815, 275, 9); line(RED, 885, 300, 950, 300, 980, 270); line(RED, 950, 300, 980, 330) },
        picture("Rakete", "Raumschiff") { line(BLACK, 400, 700, 400, 350, 500, 130, 600, 350, 600, 700, 400, 700); line(RED, 400, 540, 290, 720, 400, 700); line(RED, 600, 540, 710, 720, 600, 700); arc(BLUE, 500, 400, 50); line(GOLD, 430, 720, 460, 880, 500, 780, 540, 880, 570, 720) },
        picture("Schlüssel") { arc(GOLD, 280, 500, 140); arc(GOLD, 280, 500, 60); line(GOLD, 420, 500, 860, 500); line(GOLD, 860, 500, 860, 620); line(GOLD, 760, 500, 760, 600) },
        picture("Fahrrad", "Rad") { arc(BLACK, 270, 650, 160); arc(BLACK, 730, 650, 160); line(RED, 270, 650, 400, 420, 640, 420, 480, 650, 270, 650); line(RED, 480, 650, 385, 370); line(BLACK, 330, 370, 440, 370); line(RED, 730, 650, 620, 340); line(BLACK, 620, 340, 720, 320) },
        picture("Pilz", "Fliegenpilz", "Schwammerl") { arc(RED, 500, 480, 310, 270, from = 180, to = 360); line(RED, 190, 480, 810, 480); line(BLACK, 420, 480, 390, 850, 610, 850, 580, 480); arc(BLACK, 380, 370, 38); arc(BLACK, 540, 300, 38); arc(BLACK, 660, 400, 32) },
        picture("Heißluftballon", "Ballon", "Luftballon") { arc(RED, 500, 360, 260, from = 140, to = 400); line(RED, 300, 525, 430, 720); line(RED, 700, 525, 570, 720); arc(GOLD, 500, 360, 110, 260, from = 110, to = 430); line(BLACK, 430, 720, 570, 720, 555, 850, 445, 850, 430, 720) },
        picture("Schnecke") { arc(GOLD, 540, 500, 210); arc(GOLD, 540, 500, 135); arc(GOLD, 540, 500, 60); line(GREEN, 860, 720, 300, 720, 220, 640, 200, 450, 290, 440, 330, 560); line(GREEN, 215, 440, 160, 330); line(GREEN, 260, 435, 270, 320) },
        picture("Krone", "König", "Königin") { line(GOLD, 220, 760, 180, 340, 350, 540, 500, 250, 650, 540, 820, 340, 780, 760, 220, 760); arc(RED, 500, 220, 25); arc(RED, 180, 310, 25); arc(RED, 820, 310, 25); line(GOLD, 225, 690, 775, 690) },
        picture("Tasse", "Kaffee", "Kaffeetasse", "Tee", "Becher") { line(BLACK, 260, 420, 290, 800, 630, 800, 660, 420, 260, 420); arc(BLACK, 670, 580, 110, 100, from = -80, to = 90); arc(BLUE, 390, 280, 25, 70, from = 90, to = 270); arc(BLUE, 520, 280, 25, 70, from = -90, to = 90) },
        picture("Spinne") { arc(BLACK, 500, 560, 130); arc(BLACK, 500, 390, 60); for (side in listOf(-1, 1)) for (i in 0 until 4) line(BLACK, 500 + side * 120, 500 + i * 40, 500 + side * 260, 370 + i * 90, 500 + side * 350, 520 + i * 100); line(BLACK, 500, 330, 500, 40); arc(RED, 480, 380, 8); arc(RED, 520, 380, 8) },
        picture("Berg", "Berge", "Gebirge") { line(BLACK, 80, 820, 370, 260, 560, 620); line(BLACK, 470, 460, 640, 200, 930, 820, 80, 820); line(BLUE, 300, 395, 340, 440, 380, 390, 420, 440, 440, 395); line(BLUE, 575, 300, 620, 350, 660, 300, 705, 340) },
        picture("Fledermaus", "Vampir", "Alucard") { arc(BLACK, 500, 480, 80, 110); line(BLACK, 440, 400, 430, 300, 480, 370); line(BLACK, 520, 370, 570, 300, 560, 400); line(BLACK, 430, 440, 250, 300, 60, 420, 180, 470, 230, 590, 330, 520, 440, 560); line(BLACK, 570, 440, 750, 300, 940, 420, 820, 470, 770, 590, 670, 520, 560, 560); line(RED, 480, 520, 490, 555, 500, 520, 510, 555, 520, 520); arc(RED, 470, 450, 9); arc(RED, 530, 450, 9) },
    )
}
