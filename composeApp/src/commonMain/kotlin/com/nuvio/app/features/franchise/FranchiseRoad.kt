package com.nuvio.app.features.franchise

import kotlin.math.sin

/*
 * Where everything on a road map goes, in the design's own units: 1440 of them across a wide window, 560 across
 * a phone. The road is cut into one piece per stop, so only the ones on screen are drawn.
 */
internal data class RoadPoint(val x: Float, val y: Float)

/** One piece of the road, a cubic curve. */
internal data class RoadSegment(val from: RoadPoint, val c1: RoadPoint, val c2: RoadPoint, val to: RoadPoint)

/** One stop with where this profile is with it. */
internal data class RoadStop(val node: FranchiseNode, val state: StopState, val seen: Int, val total: Int?, val fraction: Float) {
    val watched: Boolean get() = state == StopState.SEEN
}

/** Consecutive stops with the same group name. [offset]: the first one's place on the route. */
internal data class RoadChapter(val title: String, val offset: Int, val stops: List<RoadStop>, val finale: FranchiseFinale? = null) {
    val cast: List<Pair<FranchiseCharacter, RoadStop>> = stops.flatMap { s -> s.node.introduces.map { it to s } }
}

internal class Road(val wide: Boolean) {
    val width = if (wide) 1144f else 520f
    private val amplitude = if (wide) 270f else 118f

    fun x(index: Int): Float = width / 2 + amplitude * sin(index * 0.78f)
    fun y(inChapter: Int): Float = TOP + TILE_H / 2 + inChapter * STEP
    fun height(count: Int, more: Boolean): Float = y(count - 1) + TILE_H / 2 + if (more) 72f else 48f

    /** What of a chapter's road belongs to one of its stops. */
    fun top(at: Int): Float = if (at == 0) 0f else y(at) - STEP / 2
    fun bottom(at: Int, count: Int, more: Boolean): Float = if (at == count - 1) height(count, more) else y(at) + STEP / 2

    /** In from the card above, through each stop, and on to the next card when there is one. */
    fun segments(offset: Int, count: Int, more: Boolean): List<RoadSegment> {
        val p = buildList {
            add(RoadPoint(x(offset), 0f))
            repeat(count) { add(RoadPoint(x(offset + it), y(it))) }
            if (more) add(RoadPoint(x(offset + count), height(count, true)))
        }
        return (0 until p.size - 1).map { i ->
            val a = p[maxOf(0, i - 1)]
            val b = p[i]
            val c = p[i + 1]
            val d = p[minOf(p.size - 1, i + 2)]
            RoadSegment(b, RoadPoint(b.x + (c.x - a.x) / 6, b.y + (c.y - a.y) / 6), RoadPoint(c.x - (d.x - b.x) / 6, c.y - (d.y - b.y) / 6), c)
        }
    }

    companion object {
        const val TILE_W = 132f
        const val TILE_H = 198f
        const val STEP = 250f
        private const val TOP = 44f

        /** How many pieces are lit: through the last watched stop, and on out of a finished chapter. */
        fun lit(stops: List<RoadStop>, segments: Int): Int {
            val last = stops.indexOfLast { it.watched }
            return if (last < 0) 0 else if (last == stops.lastIndex) segments else last + 1
        }

        fun chapters(stops: List<RoadStop>, untitled: String, finale: FranchiseFinale? = null): List<RoadChapter> = buildList {
            var start = 0
            for (i in 1..stops.size) if (i == stops.size || stops[i].node.group != stops[start].node.group || stops[i].node.key == FranchiseFinale.KEY) {
                add(RoadChapter(stops[start].node.group ?: untitled, start, stops.subList(start, i).toList(), finale.takeIf { stops[start].node.key == FranchiseFinale.KEY }))
                start = i
            }
        }

        /** What to watch next: something begun, else the first one not seen. */
        fun next(stops: List<RoadStop>): RoadStop? = stops.firstOrNull { it.state == StopState.STARTED } ?: stops.firstOrNull { !it.watched }
    }
}
