package com.nuvio.app.features.franchise

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.watched.WatchedItem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat

/** The road maps with the real franchises: that all of them can be read, and how they look. */
@OptIn(ExperimentalComposeUiApi::class)
class FranchisePreviewTest {
    private fun load() {
        FranchiseRepository.load(1)
        repeat(100) { if (FranchiseRepository.packs.value.isEmpty() || FranchiseRepository.emblems.value.isEmpty()) Thread.sleep(50) }
    }

    @Test
    fun everyFranchiseCanBeReadAndHasItsEmblem() {
        load()
        val packs = FranchiseRepository.packs.value
        assertTrue(packs.size >= 33, "${packs.size}")
        val seen = Seen(listOf(WatchedItem(id = "tt0076759", type = "movie", name = "", markedAtEpochMs = 1)), emptySet(), mapOf("tt0080684" to 0.4f))
        packs.forEach { f ->
            assertTrue(f.emblem in FranchiseRepository.emblems.value, f.emblem)
            f.routes.forEach { route ->
                val stops = f.stops(route).map(seen::stop)
                val chapters = Road.chapters(stops, "x", f.finale)
                assertEquals(stops.size, chapters.sumOf { it.stops.size }, f.id)
                assertEquals(stops.size, stops.map { it.node.key }.toSet().size, f.id)
            }
        }
        assertEquals(20, dayNumber("2026-03-10") - dayNumber("2026-02-18"))
        assertEquals(366, dayNumber("2024-12-31") - dayNumber("2023-12-31"))
    }

    private fun draw(name: String, width: Int, height: Int, density: Float, down: Float = 0f, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width, height, Density(density)) { MaterialTheme(darkColorScheme()) { Box(Modifier.fillMaxSize().background(Color(0xFF0D0D0E))) { content() } } }
        var at = 0L
        fun run(frames: Int) = repeat(frames) { scene.render(at); at += 50_000_000; Thread.sleep(40); Snapshot.sendApplyNotifications() }
        try {
            run(60)
            if (down > 0) {
                repeat(20) { scene.sendPointerEvent(PointerEventType.Scroll, Offset(width / 2f, height * .8f), Offset(0f, down / 20)); run(2) }
                run(60)
            }
            File("build/previews").mkdirs()
            File("build/previews/$name.jpg").writeBytes(scene.render(at).encodeToData(EncodedImageFormat.JPEG, 80)!!.bytes)
        } finally {
            scene.close()
        }
    }

    @Test
    fun pictures() {
        load()
        FranchiseRepository.add("Scary Movie", listOf(FranchiseFind("tt0175142", true, "Scary Movie", 2000), FranchiseFind("tt0257106", true, "Scary Movie 2", 2001)), "own-1")
        draw("franchise-row", 1700, 420, 1f) { FranchiseRow(1, 20.dp, {}) }
        draw("franchise-page", 1600, 900, 1f) { FranchisePage("starwars", 40.dp, {}, {}) }
        draw("franchise-road", 1600, 900, 1f, 14f) { FranchisePage("starwars", 40.dp, {}, {}) }
        draw("franchise-own-phone", 1080, 2200, 2.7f) { FranchisePage("own-1", 16.dp, {}, {}) }
        draw("franchise-road-phone", 1080, 2200, 2.7f, 12f) { FranchisePage("mcu", 16.dp, {}, {}) }
        FranchiseRepository.remove("own-1")
    }
}
