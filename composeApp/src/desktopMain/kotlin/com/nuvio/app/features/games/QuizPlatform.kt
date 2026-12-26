package com.nuvio.app.features.games

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.youtube.MusicQrCode
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.concurrent.thread

/** What differs between the PC and the TV; the show itself is the same file in both apps. */
internal const val QuizWifiHint =
    "Geht die Seite nicht auf? Das Handy muss im selben WLAN sein, nicht im Gäste-WLAN. Fragt Windows, ob Archi OS ins Netzwerk darf, dann erlaub es für private Netzwerke."
internal const val QuizTeamHint = "Klick auf das Team neben einem Namen, um es zu wechseln."

@Composable
internal fun ShowText(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = Color(0xFFF5F5F7),
    weight: FontWeight = FontWeight.Normal,
    align: TextAlign = TextAlign.Start,
    lines: Int = Int.MAX_VALUE,
) {
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.28f).sp, fontWeight = weight, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Modifier.press(shape: Shape, @Suppress("UNUSED_PARAMETER") start: Boolean = false, onClick: () -> Unit): Modifier =
    this.clip(shape).clickable(onClick = onClick)

@Composable
internal fun QuizCode(address: String, modifier: Modifier) = MusicQrCode(address, modifier.fillMaxSize())

@Composable
internal fun QuizBack(@Suppress("UNUSED_PARAMETER") onBack: () -> Unit) = Unit

internal fun playSound(sound: QuizSound) {
    thread(isDaemon = true, name = "quiz-sound") {
        runCatching {
            val samples = sound.samples
            val bytes = ByteArray(samples.size * 2) { i -> (samples[i / 2].toInt() shr (if (i % 2 == 0) 0 else 8)).toByte() }
            AudioSystem.getSourceDataLine(AudioFormat(QuizSound.RATE.toFloat(), 16, 1, true, false)).use { line ->
                line.open()
                line.start()
                line.write(bytes, 0, bytes.size)
                line.drain()
            }
        }
    }
}

/** A small file beside the Live TV settings. */
@Composable
internal fun rememberQuizMemory(): QuizMemory = remember { DesktopQuizMemory }

private object DesktopQuizMemory : QuizMemory {
    private val file: Path by lazy {
        val home = Path.of(System.getProperty("user.home").orEmpty())
        val folder = if (System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) {
            (System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) } ?: home.resolve("AppData/Roaming")).resolve("ArchisOS Games")
        } else {
            home.resolve(".config/archi-os-games")
        }
        folder.resolve("quiz.properties")
    }

    private fun read() = Properties().apply {
        runCatching { if (Files.isRegularFile(file)) Files.newBufferedReader(file).use(::load) }
    }

    override fun get(key: String): String? = read().getProperty(key)

    override fun put(key: String, value: String) {
        runCatching {
            Files.createDirectories(file.parent)
            val all = read().apply { setProperty(key, value) }
            Files.newBufferedWriter(file).use { all.store(it, null) }
        }
    }
}

/** Plays [music] over and over; another one or null ends it. */
@Composable
internal fun QuizMusicLoop(music: QuizMusic?) {
    androidx.compose.runtime.DisposableEffect(music) {
        val running = java.util.concurrent.atomic.AtomicBoolean(music != null)
        if (music != null) thread(isDaemon = true, name = "quiz-music") {
            runCatching {
                val samples = music.samples
                val bytes = ByteArray(samples.size * 2) { i -> (samples[i / 2].toInt() shr (if (i % 2 == 0) 0 else 8)).toByte() }
                AudioSystem.getSourceDataLine(AudioFormat(QuizSound.RATE.toFloat(), 16, 1, true, false)).use { line ->
                    val part = QuizSound.RATE / 5
                    line.open(line.format, part * 2)
                    line.start()
                    var at = 0
                    while (running.get()) {
                        val count = minOf(part, bytes.size - at)
                        line.write(bytes, at, count)
                        at = (at + count) % bytes.size
                    }
                    line.stop()
                    line.flush()
                }
            }
        }
        onDispose { running.set(false) }
    }
}
