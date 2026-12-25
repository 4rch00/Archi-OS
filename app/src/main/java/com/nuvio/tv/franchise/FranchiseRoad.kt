package com.nuvio.tv.franchise

import kotlin.math.sin

/*
 * Where everything on a road map goes. All numbers are in the design's own units: a screen is
 * 1440 x 810 of them, whatever the TV. Positions are worked out here instead of measured, so only
 * the part of a long road that is on screen has to be drawn.
 */

internal const val PAGE_W = 1440f
internal const val PAGE_H = 810f

internal data class RoadPoint(val x: Float, val y: Float)

/** One piece of the road, a cubic curve. */
internal data class RoadSegment(val from: RoadPoint, val c1: RoadPoint, val c2: RoadPoint, val to: RoadPoint)

/** Consecutive stops with the same group name. [offset] is the first one's place on the route. */
internal data class RoadChapter(val title: String, val offset: Int, val stops: List<FranchiseStop>,
    /** Set for the franchise's big one, whose own card opens its stretch of road. */
    val finale: FranchiseFinale? = null
) {
    val cast: List<Pair<FranchiseCharacter, FranchiseStop>> = stops.flatMap { s -> s.node.introduces.map { it to s } }.take(9)
}

internal object Road {
    const val WIDTH = 1144f
    const val LEFT = (PAGE_W - WIDTH) / 2
    const val TILE_W = 132f
    const val TILE_H = 198f
    const val STEP = 244f
    private const val AMPLITUDE = 270f
    private const val TOP = 40f

    fun x(index: Int): Float = WIDTH / 2 + AMPLITUDE * sin(index * 0.78f)
    fun y(inChapter: Int): Float = TOP + TILE_H / 2 + inChapter * STEP

    fun height(count: Int, more: Boolean): Float = y(count - 1) + TILE_H / 2 + if (more) 72f else 48f

    /** The road in from the card above, through each stop, and on to the next card when there is one. */
    fun points(offset: Int, count: Int, more: Boolean): List<RoadPoint> = buildList {
        add(RoadPoint(x(offset), 0f))
        repeat(count) { add(RoadPoint(x(offset + it), y(it))) }
        if (more) add(RoadPoint(x(offset + count), height(count, true)))
    }

    /** Catmull-Rom through [p] as cubic curves; piece i ends at point i + 1. */
    fun segments(p: List<RoadPoint>): List<RoadSegment> = (0 until p.size - 1).map { i ->
        val a = p[maxOf(0, i - 1)]
        val b = p[i]
        val c = p[i + 1]
        val d = p[minOf(p.size - 1, i + 2)]
        RoadSegment(
            b,
            RoadPoint(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6),
            RoadPoint(c.x - (d.x - b.x) / 6, c.y - (d.y - b.y) / 6),
            c
        )
    }

    /** How many pieces are lit: through the last watched stop, and on out of a finished chapter. */
    fun lit(stops: List<FranchiseStop>, segmentCount: Int): Int {
        val last = stops.indexOfLast { it.isWatched }
        return if (last < 0) 0 else if (last == stops.lastIndex) segmentCount else last + 1
    }

    fun chapters(stops: List<FranchiseStop>, untitled: String, finale: FranchiseFinale? = null): List<RoadChapter> {
        val out = ArrayList<RoadChapter>()
        var start = 0
        for (i in 1..stops.size) {
            if (i == stops.size || stops[i].node.group != stops[start].node.group || stops[i].node.key == FranchiseFinale.FINALE_KEY) {
                out += RoadChapter(stops[start].node.group.ifBlank { untitled }, start, stops.subList(start, i).toList(),
                    finale.takeIf { stops[start].node.key == FranchiseFinale.FINALE_KEY })
                start = i
            }
        }
        return out
    }
}

/** What the highlight is on. */
internal sealed interface RoadFocus {
    data object Continue : RoadFocus
    data object Details : RoadFocus
    data class Pack(val id: String) : RoadFocus
    data class Route(val id: String) : RoadFocus
    data class Stop(val index: Int) : RoadFocus

    fun encode(): String = when (this) {
        Continue -> "c"
        Details -> "d"
        is Pack -> "k:$id"
        is Route -> "r:$id"
        is Stop -> "s:$index"
    }

    companion object {
        fun decode(s: String): RoadFocus = when (s.substringBefore(':')) {
            "d" -> Details
            "k" -> Pack(s.drop(2))
            "r" -> Route(s.drop(2))
            "s" -> Stop(s.drop(2).toIntOrNull() ?: 0)
            else -> Continue
        }
    }
}

/** Where a key press takes the highlight. */
internal class RoadNavigator(
    private val hasContinue: Boolean,
    private val packs: List<String>,
    private val routes: List<String>,
    private val pack: String,
    private val route: String,
    private val stopCount: Int
) {
    sealed interface Move {
        data class To(val focus: RoadFocus) : Move
        /** Past the last stop: show where the road ends, with the highlight left where it is. */
        data object End : Move
        data object Stay : Move
    }

    fun first(): RoadFocus = if (hasContinue) RoadFocus.Continue else RoadFocus.Details

    /** Keeps the highlight on something that still exists. */
    fun valid(f: RoadFocus): RoadFocus = when (f) {
        RoadFocus.Continue -> first()
        RoadFocus.Details -> f
        is RoadFocus.Pack -> if (f.id in packs) f else RoadFocus.Pack(pack)
        is RoadFocus.Route -> if (f.id in routes) f else RoadFocus.Route(route)
        is RoadFocus.Stop -> RoadFocus.Stop(f.index.coerceIn(0, stopCount - 1))
    }

    fun move(f: RoadFocus, dx: Int, dy: Int): Move = when (f) {
        // On the road any arrow follows it, one stop at a time.
        is RoadFocus.Stop -> {
            val next = f.index + if (dx != 0) dx else dy
            when {
                next < 0 -> if (dy != 0) Move.To(RoadFocus.Route(route)) else Move.Stay
                next >= stopCount -> Move.End
                else -> Move.To(RoadFocus.Stop(next))
            }
        }
        RoadFocus.Continue, RoadFocus.Details -> when {
            dy > 0 -> Move.To(RoadFocus.Pack(pack))
            dx > 0 && f == RoadFocus.Continue -> Move.To(RoadFocus.Details)
            dx < 0 && f == RoadFocus.Details && hasContinue -> Move.To(RoadFocus.Continue)
            else -> Move.Stay
        }
        is RoadFocus.Pack -> when {
            dy > 0 -> Move.To(RoadFocus.Route(route))
            dy < 0 -> Move.To(first())
            else -> packs.getOrNull(packs.indexOf(f.id) + dx)?.let { Move.To(RoadFocus.Pack(it)) } ?: Move.Stay
        }
        is RoadFocus.Route -> when {
            dy > 0 -> Move.To(RoadFocus.Stop(0))
            dy < 0 -> Move.To(RoadFocus.Pack(pack))
            else -> routes.getOrNull(routes.indexOf(f.id) + dx)?.let { Move.To(RoadFocus.Route(it)) } ?: Move.Stay
        }
    }
}

/** The whole page, top to bottom: the hero, the tabs, then each chapter's card and road, then the finale. */
internal class RoadPage(val chapters: List<RoadChapter>, finale: FranchiseFinale?, val hasTip: Boolean) {
    /** The finale still to come, at the very end. Once it is out it opens the last chapter instead. */
    val ending: FranchiseFinale? = finale.takeIf { chapters.none { it.finale != null } }
    val packsY = HERO_H + 22f
    val routesY = packsY + 56f
    val tipY = routesY + 78f
    val cardY = FloatArray(chapters.size)
    val roadY = FloatArray(chapters.size)
    val finaleY: Float
    val height: Float

    init {
        var y = routesY + 58f + 26f + if (hasTip) 78f else 0f
        chapters.forEachIndexed { i, c ->
            cardY[i] = y
            roadY[i] = y + cardHeight(c)
            y = roadY[i] + Road.height(c.stops.size, continues(i))
        }
        finaleY = y
        height = y + (ending?.let(::finaleHeight) ?: 0f) + 90f
    }

    fun continues(chapter: Int): Boolean = chapter < chapters.lastIndex || ending != null

    val maxScroll: Float get() = (height - PAGE_H).coerceAtLeast(0f)

    fun scrollFor(f: RoadFocus): Float = when (f) {
        RoadFocus.Continue, RoadFocus.Details -> 0f
        is RoadFocus.Pack, is RoadFocus.Route -> 420f
        is RoadFocus.Stop -> {
            val c = chapters.indexOfLast { it.offset <= f.index }.coerceAtLeast(0)
            val inChapter = f.index - chapters[c].offset
            val center = roadY[c] + Road.y(inChapter)
            // A chapter's first stop shows its opening card too, when both fit; others sit in the middle.
            if (inChapter == 0 && center + 130f - cardY[c] < PAGE_H - 30f) cardY[c] - 24f else center - PAGE_H / 2
        }
    }.coerceIn(0f, maxScroll)

    companion object {
        const val HERO_H = 632f
        fun cardHeight(c: RoadChapter): Float = c.finale?.let(::finaleHeight) ?: if (c.cast.isEmpty()) 248f else 462f
        fun finaleHeight(f: FranchiseFinale): Float =
            finaleTop(f) + (if (f.title.length > 24) 170f else 116f) + 120f + (if (f.character?.image != null) 180f else 0f) +
                if (f.character != null) 64f else 0f
        fun finaleTop(f: FranchiseFinale): Float = if (f.backdrop != null) 330f else 80f
    }
}
