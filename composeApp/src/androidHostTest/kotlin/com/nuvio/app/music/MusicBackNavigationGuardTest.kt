package com.nuvio.app.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A swipe back must return to the previous page on every Music page, the same way. The shared page frame and sheet
 * register the system back themselves, so a page built on them has it for free; these checks keep that true, and keep
 * a page from drawing its own back button without handling the swipe.
 */
class MusicBackNavigationGuardTest {
    private fun musicSources(): List<File> {
        val relative = "src/androidMain/kotlin/com/nuvio/app/music"
        val dir = listOf(File(relative), File("composeApp/$relative")).firstOrNull { it.isDirectory }
            ?: error("the Music sources were not found from ${File(".").absolutePath}")
        return dir.listFiles { file -> file.extension == "kt" }.orEmpty().toList()
    }

    private fun bodyAfter(text: String, signature: String, length: Int): String {
        val start = text.indexOf(signature)
        assertTrue("$signature was not found", start >= 0)
        return text.substring(start, minOf(text.length, start + length))
    }

    @Test
    fun theSharedPageFrameHandlesTheSystemBack() {
        val text = musicSources().first { it.name == "MusicSourcesScreen.kt" }.readText()
        val frame = bodyAfter(text, "internal fun SrcPage(", 1_800)
        assertTrue(
            "SrcPage must call BackHandler(onBack = onBack) so every page built on it goes back on a swipe",
            frame.replace("\r\n", "\n").contains("BackHandler(onBack = onBack)")
        )
    }

    @Test
    fun theSharedSheetHandlesTheSystemBack() {
        val text = musicSources().first { it.name == "MusicSourcesScreen.kt" }.readText()
        val sheet = bodyAfter(text, "internal fun SrcSheet(", 800)
        assertTrue(
            "SrcSheet must call BackHandler(onBack = onDismiss) so a swipe back closes it",
            sheet.replace("\r\n", "\n").contains("BackHandler(onBack = onDismiss)")
        )
    }

    @Test
    fun theBackButtonIsOnlyDrawnByThePageFrame() {
        val offenders = musicSources()
            .filter { it.name != "MusicSourcesScreen.kt" && it.readText().contains("SrcBackButton(") }
            .map { it.name }
        assertTrue(
            "These files draw SrcBackButton themselves; build the page on SrcPage so the swipe back works too: $offenders",
            offenders.isEmpty()
        )
    }
}
