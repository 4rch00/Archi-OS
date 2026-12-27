package com.nuvio.app.features.games

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Rectangles are left, top, right, bottom; the field is 1000 by 560. */
internal class GolfCourse(
    val name: String,
    val startX: Float,
    val startY: Float,
    val holeX: Float,
    val holeY: Float,
    val walls: List<FloatArray> = emptyList(),
    /** Alucard's head and other round things the ball bounces off: x, y, radius. */
    val bumpers: List<FloatArray> = emptyList(),
    /** Slows down. */
    val sand: List<FloatArray> = emptyList(),
    /** Back to where the ball was, and one more. */
    val blood: List<FloatArray> = emptyList(),
) {
    /** How far it still is around all the walls, on a grid of [CELL]. */
    private val way: FloatArray by lazy {
        val far = FloatArray(COLUMNS * ROWS) { Float.MAX_VALUE }
        val queue = java.util.PriorityQueue<Pair<Float, Int>>(64) { a, b -> a.first.compareTo(b.first) }
        val hole = cell(holeX, holeY)
        far[hole] = 0f
        queue += 0f to hole
        while (queue.isNotEmpty()) {
            val (d, at) = queue.poll()!!
            if (d > far[at]) continue
            val x = at % COLUMNS
            val y = at / COLUMNS
            for (dx in -1..1) for (dy in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (dx == 0 && dy == 0 || nx !in 0 until COLUMNS || ny !in 0 until ROWS) continue
                val to = ny * COLUMNS + nx
                val cx = (nx + 0.5f) * CELL
                val cy = (ny + 0.5f) * CELL
                if (to != hole && (walls.any { inside(it, cx, cy, Golf.BALL) } || bumpers.any { hypot(cx - it[0], cy - it[1]) < it[2] + Golf.BALL } || blood.any { inside(it, cx, cy, 0f) })) continue
                val next = d + CELL * if (dx != 0 && dy != 0) 1.414f else 1f
                if (next < far[to]) {
                    far[to] = next
                    queue += next to to
                }
            }
        }
        far
    }

    private fun cell(x: Float, y: Float) = (y / CELL).toInt().coerceIn(0, ROWS - 1) * COLUMNS + (x / CELL).toInt().coerceIn(0, COLUMNS - 1)

    fun distance(x: Float, y: Float): Float = way[cell(x, y)].let { if (it == Float.MAX_VALUE) 5_000f else it } + hypot(x - holeX, y - holeY) * 0.05f

    companion object {
        const val CELL = 20f
        const val COLUMNS = 50
        const val ROWS = 28
        fun inside(r: FloatArray, x: Float, y: Float, edge: Float) = x > r[0] - edge && x < r[2] + edge && y > r[1] - edge && y < r[3] + edge
    }
}

internal data class GolfBall(val name: String, val face: String, val x: Float, val y: Float, val color: Int, val turn: Boolean = false, val done: Boolean = false)

/** [path]: x and y every [Golf.SAMPLE_MS]. */
internal class GolfShot(val ball: Int, val path: FloatArray, val id: Int)

/** Where a ball rolls. The same push always ends in the same place. */
internal object Golf {
    const val BALL = 11f
    const val HOLE = 20f
    const val SAMPLE_MS = 32
    private const val STEP = 0.004f
    private const val FASTEST = 1_450f
    private const val FRICTION = 560f
    private const val BOUNCE = 0.78f
    /** Any faster and it jumps over. */
    private const val CATCH = 640f

    class Result(val x: Float, val y: Float, val holed: Boolean, val drowned: Boolean, val path: FloatArray)

    fun roll(course: GolfCourse, fromX: Float, fromY: Float, degrees: Float, power: Float): Result {
        var x = fromX
        var y = fromY
        val speed = FASTEST * power.coerceIn(0f, 100f) / 100f
        var vx = cos(Math.toRadians(degrees.toDouble())).toFloat() * speed
        var vy = sin(Math.toRadians(degrees.toDouble())).toFloat() * speed
        val path = ArrayList<Float>()
        path += x
        path += y
        var step = 0
        val every = (SAMPLE_MS / (STEP * 1000)).toInt()
        while (step < 4_000) {
            val v = hypot(vx, vy)
            if (v < 6f) break
            val slow = FRICTION * STEP * if (course.sand.any { GolfCourse.inside(it, x, y, 0f) }) 3.4f else 1f
            val keep = ((v - slow) / v).coerceAtLeast(0f)
            vx *= keep
            vy *= keep
            x += vx * STEP
            y += vy * STEP
            if (x < BALL) { x = BALL; vx = abs(vx) * BOUNCE }
            if (x > 1000 - BALL) { x = 1000 - BALL; vx = -abs(vx) * BOUNCE }
            if (y < BALL) { y = BALL; vy = abs(vy) * BOUNCE }
            if (y > 560 - BALL) { y = 560 - BALL; vy = -abs(vy) * BOUNCE }
            for (r in course.walls) {
                val nx = x.coerceIn(r[0], r[2])
                val ny = y.coerceIn(r[1], r[3])
                val dx = x - nx
                val dy = y - ny
                val d = hypot(dx, dy)
                if (d >= BALL) continue
                if (d == 0f) {
                    // Inside: out on the nearest side.
                    val out = listOf(x - r[0], r[2] - x, y - r[1], r[3] - y)
                    when (out.indices.minBy { out[it] }) {
                        0 -> { x = r[0] - BALL; vx = -abs(vx) * BOUNCE }
                        1 -> { x = r[2] + BALL; vx = abs(vx) * BOUNCE }
                        2 -> { y = r[1] - BALL; vy = -abs(vy) * BOUNCE }
                        else -> { y = r[3] + BALL; vy = abs(vy) * BOUNCE }
                    }
                } else {
                    val ux = dx / d
                    val uy = dy / d
                    x = nx + ux * BALL
                    y = ny + uy * BALL
                    val into = vx * ux + vy * uy
                    if (into < 0) {
                        vx -= (1 + BOUNCE) * into * ux
                        vy -= (1 + BOUNCE) * into * uy
                    }
                }
            }
            for (b in course.bumpers) {
                val dx = x - b[0]
                val dy = y - b[1]
                val d = hypot(dx, dy).coerceAtLeast(0.01f)
                if (d >= b[2] + BALL) continue
                val ux = dx / d
                val uy = dy / d
                x = b[0] + ux * (b[2] + BALL)
                y = b[1] + uy * (b[2] + BALL)
                val into = vx * ux + vy * uy
                if (into < 0) {
                    vx -= 1.95f * into * ux
                    vy -= 1.95f * into * uy
                }
            }
            step++
            if (step % every == 0) {
                path += x
                path += y
            }
            if (hypot(x - course.holeX, y - course.holeY) < HOLE - 2 && hypot(vx, vy) < CATCH) {
                path += course.holeX
                path += course.holeY
                return Result(course.holeX, course.holeY, holed = true, drowned = false, path = path.toFloatArray())
            }
            if (course.blood.any { GolfCourse.inside(it, x, y, -4f) }) {
                path += x
                path += y
                return Result(fromX, fromY, holed = false, drowned = true, path = path.toFloatArray())
            }
        }
        path += x
        path += y
        return Result(x, y, holed = false, drowned = false, path = path.toFloatArray())
    }

    private fun r(vararg v: Int) = FloatArray(v.size) { v[it].toFloat() }

    val courses = listOf(
        GolfCourse("Zum Aufwärmen", 120f, 280f, 860f, 280f, bumpers = listOf(r(500, 200, 42), r(500, 360, 42))),
        GolfCourse("Der erste Sarg", 120f, 440f, 860f, 120f, walls = listOf(r(420, 180, 580, 560)), sand = listOf(r(640, 330, 800, 470))),
        GolfCourse("Knoblauchfeld", 100f, 280f, 900f, 280f, bumpers = listOf(r(360, 130, 34), r(360, 280, 34), r(360, 430, 34), r(560, 205, 34), r(560, 355, 34), r(740, 280, 34))),
        GolfCourse("Um die Ecke", 110f, 110f, 110f, 460f, walls = listOf(r(0, 260, 720, 310)), sand = listOf(r(300, 380, 420, 540))),
        GolfCourse("Blutbrücke", 110f, 280f, 890f, 280f, blood = listOf(r(420, 0, 580, 215), r(420, 345, 580, 560))),
        GolfCourse("Die Gruft", 100f, 470f, 890f, 100f, walls = listOf(r(260, 170, 310, 560), r(500, 0, 550, 380), r(720, 180, 770, 560))),
        GolfCourse("Alucards Kopf", 120f, 280f, 880f, 280f, walls = listOf(r(790, 170, 840, 235), r(790, 325, 840, 390)), bumpers = listOf(r(560, 280, 84))),
        GolfCourse("Zwei Türme", 500f, 490f, 500f, 80f, walls = listOf(r(330, 230, 670, 280)), blood = listOf(r(0, 200, 130, 340), r(870, 200, 1000, 340)), bumpers = listOf(r(240, 150, 36), r(760, 150, 36))),
        GolfCourse("Der letzte Gang", 90f, 90f, 910f, 470f, walls = listOf(r(180, 0, 225, 380), r(390, 180, 435, 560), r(600, 0, 645, 380), r(760, 330, 1000, 375)), sand = listOf(r(470, 420, 570, 540)), bumpers = listOf(r(720, 480, 30))),
    )
}

/** "Knapp am Archi vorbei": minigolf, the phone is the club. */
internal class PartyGolf(table: PartyTable) : PartyRules(table), PartyGame.Returning {
    private class Ball(var x: Float, var y: Float, var strokes: Int = 0, var done: Boolean = false)

    private val holes = Golf.courses.let { all -> if (t.option("holes") >= all.size) all else all.shuffled(t.random).take(t.option("holes")).sortedBy(all::indexOf) }
    private var hole = 0
    private val balls = LinkedHashMap<String, Ball>()
    private var turn = ""
    private var shot: GolfShot? = null
    private var shots = 0
    /** Between two holes: how it went. */
    private var showing = false
    private var news = ""
    private val course get() = holes[hole]

    override fun begin() = tee()

    private fun tee() {
        showing = false
        balls.clear()
        t.players.forEach { balls[it] = Ball(course.startX, course.startY) }
        news = "Bahn ${hole + 1}: ${course.name}"
        // Who is behind begins.
        next(t.active.minBy { t.points[it] ?: 0 })
    }

    private fun open() = t.active.filter { balls.getValue(it).let { b -> !b.done && b.strokes < MOST } }

    private fun next(id: String) {
        shot = null
        turn = id
        if (t.isBot(id)) {
            t.clock(0)
            t.botIn(1_600)
        } else {
            t.clock(t.option("seconds") * 1000L)
        }
    }

    private fun hit(degrees: Float, power: Float) {
        val ball = balls.getValue(turn)
        val result = Golf.roll(course, ball.x, ball.y, degrees, power)
        val before = hypot(ball.x - course.holeX, ball.y - course.holeY)
        ball.x = result.x
        ball.y = result.y
        ball.strokes += if (result.drowned) 2 else 1
        ball.done = result.holed
        val name = t.name(turn)
        shot = GolfShot(balls.keys.indexOf(turn), result.path, ++shots)
        val near = hypot(ball.x - course.holeX, ball.y - course.holeY)
        news = when {
            result.holed && ball.strokes == 1 -> "$name: mit einem Schlag drin!"
            result.holed -> "$name ist drin, mit ${ball.strokes} Schlägen."
            result.drowned -> "$name badet in Blut. Ein Strafschlag."
            near < 70 && before > 90 -> "Knapp am Archi vorbei!"
            else -> "$name, Schlag ${ball.strokes}."
        }
        when {
            result.holed && ball.strokes <= 2 -> t.say(PartyMoment.GOOD, name)
            result.drowned -> t.say(PartyMoment.BAD, name)
            near < 70 && !result.holed && before > 90 -> t.say(PartyMoment.CLOSE, name)
        }
        if (ball.done) t.points[turn] = (t.points[turn] ?: 0) + worth(ball.strokes)
        t.clock(result.path.size / 2L * Golf.SAMPLE_MS + 900L)
    }

    override fun act(id: String, what: String, value: String): Boolean {
        if (what == "ready" && showing) return true.also { on() }
        if (id != turn || what != "shot" || shot != null || showing) return false
        val part = value.split(',')
        val degrees = part.getOrNull(0)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: return false
        val power = part.getOrNull(1)?.toFloatOrNull()?.takeIf { it.isFinite() } ?: return false
        if (power < 3f) return false
        hit(degrees, power)
        return true
    }

    override fun timeUp() {
        when {
            showing -> on()
            shot != null -> after()
            else -> {
                balls.getValue(turn).strokes++
                news = "${t.name(turn)} überlegt zu lange. Das zählt als Schlag."
                after()
            }
        }
    }

    private fun after() {
        val left = open()
        if (left.isEmpty()) {
            shot = null
            showing = true
            t.clock(SHOW)
            return
        }
        // Reihum, whoever is already in is left out.
        var id = turn
        do id = t.after(id) while (id !in left)
        next(id)
    }

    private fun on() {
        if (hole == holes.lastIndex) return winByPoints { "$it hat am wenigsten danebengehauen." }
        hole++
        tee()
    }

    override fun gone(id: String) {
        if (!showing && id == turn && shot == null) if (open().isEmpty()) after() else next(open().first())
    }

    override fun botMove() {
        if (showing || shot != null) return
        val ball = balls.getValue(turn)
        var best = Triple(Float.MAX_VALUE, 0f, 0f)
        repeat(70) {
            val degrees = t.random.nextFloat() * 360f
            val power = 12f + t.random.nextFloat() * 88f
            val end = Golf.roll(course, ball.x, ball.y, degrees, power)
            val value = if (end.holed) -1f else if (end.drowned) 9_000f else course.distance(end.x, end.y)
            if (value < best.first) best = Triple(value, degrees, power)
        }
        // His hands are four hundred years old.
        hit(best.second + (t.random.nextFloat() - 0.5f) * 5f, best.third * (0.95f + t.random.nextFloat() * 0.1f))
    }

    private fun field(aiming: Boolean = false) = Block.Golf(
        hole + 1, course,
        balls.entries.mapIndexed { i, (id, b) -> GolfBall(t.name(id), "", b.x, b.y, i, turn = id == turn && !showing, done = b.done) }, shot, aiming,
    )

    private fun table() = Block.People(balls.map { (id, b) ->
        Person(t.name(id), if (b.done) "drin mit ${b.strokes} · +${worth(b.strokes)}" else if (b.strokes >= MOST) "nicht geschafft" else "${b.strokes} ${if (b.strokes == 1) "Schlag" else "Schläge"}", id == turn && !showing)
    })

    override fun stage(): List<Block> = listOf(
        Block.Title(if (showing) "Bahn ${hole + 1} ist geschafft" else "Bahn ${hole + 1} von ${holes.size}: ${course.name}"),
        field(), Block.Line(news, Tone.GOLD), table(),
    )

    override fun hand(id: String): List<Block> = when {
        showing -> listOf(Block.Title("Bahn ${hole + 1} ist geschafft"), table(), Block.Choices("ready", listOf(Choice("1", if (hole == holes.lastIndex) "Zum Ergebnis" else "Nächste Bahn", on = true))))
        id == turn && shot == null -> listOf(Block.Title("Du bist dran!"), field(aiming = true), Block.Line("Zieh vom Ball weg wie bei einer Schleuder und lass los. Schlag ${balls.getValue(id).strokes + 1} von $MOST.", Tone.PLAIN))
        else -> listOf(Block.Title(if (id == turn) "Und er rollt …" else "${t.name(turn)} zielt"), Block.Line(news, Tone.GOLD), table())
    }

    companion object {
        const val MOST = 6
        const val SHOW = 9_000L
        fun worth(strokes: Int): Int = listOf(10, 7, 5, 3, 2, 1).getOrElse(strokes - 1) { 0 }
        val kind = PartyKind(
            "golf", GameLogo.GOLF, "⛳", 1, 6, true,
            "Minigolf in Alucards Garten, dein Handy ist der Schläger. Särge, Knoblauch und Blutlachen stehen im Weg. Bis 6 Leute, auch allein.",
            listOf(
                "Zieh am Handy vom Ball weg und lass los: Je weiter, desto fester.",
                "Alle schlagen reihum. Je weniger Schläge, desto mehr Punkte. Nach $MOST Schlägen ist Schluss.",
                "Särge und Köpfe werfen den Ball zurück, Sand bremst ihn.",
                "In der Blutlache ist der Ball weg: zurück auf Anfang und ein Strafschlag.",
                "Zu schnell springt der Ball über das Loch.",
            ),
            listOf(
                PartyOption("holes", "Bahnen", listOf(3 to "3", 5 to "5", 9 to "Alle 9"), 5),
                PartyOption("seconds", "Sekunden pro Schlag", listOf(20 to "20", 40 to "40", 60 to "60"), 40),
            ),
            ::PartyGolf,
        )
    }
}
