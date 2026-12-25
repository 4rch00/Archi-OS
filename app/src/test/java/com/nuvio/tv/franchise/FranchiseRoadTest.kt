package com.nuvio.tv.franchise

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FranchiseRoadTest {
    private fun stops(p: FranchisePack, r: FranchiseRoute) = p.nodesOf(r).map { FranchiseProgress.resolve(it, WatchedSnapshot()) }

    @Test fun everyRouteCanBeWalkedAndScrolled() = bundledPacks.forEach { p ->
        p.routes.forEach { r ->
            val stops = stops(p, r)
            val page = RoadPage(Road.chapters(stops, "Saga", p.finale), p.finale, false)
            assertEquals(stops.size, page.chapters.sumOf { it.stops.size })
            var last = 0f
            stops.indices.forEach { i ->
                val s = page.scrollFor(RoadFocus.Stop(i))
                val c = page.chapters.indexOfLast { it.offset <= i }
                val y = page.roadY[c] + Road.y(i - page.chapters[c].offset) - s
                assertTrue("${p.id}/${r.id} stop $i at $y", y - 125f >= 0f && y + 125f <= PAGE_H)
                assertTrue("${p.id}/${r.id} goes up at $i", s >= last)
                last = s
            }
        }
    }

    @Test fun roadIsUnbrokenAndLitAsFarAsWatched() {
        val stops = listOf(StopStatus.WATCHED, StopStatus.WATCHED, StopStatus.NOT_STARTED).map { FranchiseStop(node("x"), it) }
        val seg = Road.segments(Road.points(0, 3, true))
        assertEquals(4, seg.size)
        seg.zipWithNext { a, b -> assertEquals(a.to, b.from) }
        assertEquals(2, Road.lit(stops, 4))
        assertEquals(4, Road.lit(stops.take(2), 4))
        assertEquals(0, Road.lit(stops.drop(2), 4))
    }

    @Test fun arrows() {
        val nav = RoadNavigator(true, listOf("a", "b"), listOf("r1", "r2"), "a", "r1", 3)
        fun to(f: RoadFocus, dx: Int, dy: Int) = (nav.move(f, dx, dy) as RoadNavigator.Move.To).focus
        assertEquals(RoadFocus.Pack("a"), to(RoadFocus.Continue, 0, 1))
        assertEquals(RoadFocus.Pack("b"), to(RoadFocus.Pack("a"), 1, 0))
        assertEquals(RoadFocus.Route("r1"), to(RoadFocus.Pack("b"), 0, 1))
        assertEquals(RoadFocus.Stop(0), to(RoadFocus.Route("r2"), 0, 1))
        assertEquals(RoadFocus.Route("r1"), to(RoadFocus.Stop(0), 0, -1))
        assertEquals(RoadNavigator.Move.End, nav.move(RoadFocus.Stop(2), 0, 1))
        assertEquals(RoadFocus.Stop(2), nav.valid(RoadFocus.Stop(9)))
        listOf(RoadFocus.Continue, RoadFocus.Details, RoadFocus.Pack("a"), RoadFocus.Route("r1"), RoadFocus.Stop(4))
            .forEach { assertEquals(it, RoadFocus.decode(it.encode())) }
    }
}
