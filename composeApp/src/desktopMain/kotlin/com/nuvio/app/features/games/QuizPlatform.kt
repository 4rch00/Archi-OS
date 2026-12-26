package com.nuvio.app.features.games

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.youtube.MusicQrCode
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
