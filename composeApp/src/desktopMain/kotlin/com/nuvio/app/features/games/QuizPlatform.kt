package com.nuvio.app.features.games

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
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

/** A click chooses, a second one or the button starts. Choosing by hovering made the row slide under the pointer and choose again. */
internal const val PicksByClick = true

internal fun Modifier.selects(@Suppress("UNUSED_PARAMETER") onSelect: () -> Unit): Modifier = this

/** The mouse wheel goes one game on or back; a fast spin does not race through all of them. */
@Composable
internal fun Modifier.steps(onStep: (Int) -> Unit): Modifier {
    val step = androidx.compose.runtime.rememberUpdatedState(onStep)
    return this.pointerInput(Unit) {
        var last = 0L
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                if (event.type != androidx.compose.ui.input.pointer.PointerEventType.Scroll) continue
                val change = event.changes.first()
                val by = change.scrollDelta.y + change.scrollDelta.x
                change.consume()
                if (by == 0f || change.uptimeMillis - last < 140) continue
                last = change.uptimeMillis
                step.value(if (by > 0) 1 else -1)
            }
        }
    }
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

    override val folder: java.io.File? get() = runCatching { file.parent.toFile() }.getOrNull()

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
internal fun QuizMusicLoop(music: QuizMusic?, speed: () -> Double = { 1.0 }) {
    val band = remember { QuizBand() }
    val fast by androidx.compose.runtime.rememberUpdatedState(speed)
    androidx.compose.runtime.SideEffect { band.wanted = music }
    androidx.compose.runtime.DisposableEffect(band) {
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        thread(isDaemon = true, name = "quiz-music", priority = Thread.MAX_PRIORITY) {
            runCatching {
                val part = ShortArray(QuizSound.RATE / 20)
                val bytes = ByteArray(part.size * 2)
                AudioSystem.getSourceDataLine(AudioFormat(QuizSound.RATE.toFloat(), 16, 1, true, false)).use { line ->
                    // Half a second in store, so a busy moment is never heard.
                    line.open(line.format, QuizSound.RATE)
                    line.start()
                    while (running.get()) {
                        if (band.silent) { Thread.sleep(60); continue }
                        band.speed = runCatching { fast() }.getOrDefault(1.0)
                        band.fill(part)
                        for (i in part.indices) { bytes[2 * i] = part[i].toInt().toByte(); bytes[2 * i + 1] = (part[i].toInt() shr 8).toByte() }
                        line.write(bytes, 0, bytes.size)
                    }
                    line.stop()
                    line.flush()
                }
            }
        }
        onDispose { running.set(false) }
    }
}

/**
 * Reads the host's lines aloud with a German voice of Windows; without one it stays silent and the
 * line on the screen is enough. The text goes to the helper as data, never as part of a command.
 */
@Composable
internal fun rememberQuizVoice(): (String) -> Unit {
    val voice = remember { WindowsVoice() }
    androidx.compose.runtime.DisposableEffect(voice) { onDispose { voice.close() } }
    return voice::say
}

private class WindowsVoice {
    private val lock = Any()
    private var helper: Process? = null
    private var closed = false

    fun say(text: String) {
        if (!System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) return
        thread(isDaemon = true, name = "quiz-voice") {
            runCatching {
                synchronized(lock) {
                    if (closed) return@thread
                    val running = helper?.takeIf { it.isAlive } ?: ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", Script)
                        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().also { helper = it }
                    running.outputStream.apply {
                        write((java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)) + "\n").toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            }
        }
    }

    fun close() = synchronized(lock) {
        closed = true
        runCatching { helper?.destroy() }
        helper = null
    }

    private companion object {
/** Windows' newer voices first, among them the men; the old speech system only when there are none. A woman's voice is lowered. */
        const val Script = "\$t = \$null; \$n = \$null; " +
            "try { " +
            "\$ErrorActionPreference = 'Stop'; " +
            "Add-Type -AssemblyName System.Runtime.WindowsRuntime; " +
            "\$null = [Windows.Media.SpeechSynthesis.SpeechSynthesizer, Windows.Media.SpeechSynthesis, ContentType = WindowsRuntime]; " +
            "\$t = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { \$_.Name -eq 'AsTask' -and \$_.GetParameters().Count -eq 1 -and \$_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' } | Select-Object -First 1; " +
            "\$v = [Windows.Media.SpeechSynthesis.SpeechSynthesizer]::AllVoices | Where-Object { \$_.Language -like 'de*' } | Sort-Object { [string]\$_.Gender -ne 'Male' }, { \$_.Language -ne 'de-AT' } | Select-Object -First 1; " +
            "if (-not \$v) { throw 'none' }; " +
            "\$n = New-Object Windows.Media.SpeechSynthesis.SpeechSynthesizer; \$n.Voice = \$v; " +
            "try { if ([string]\$v.Gender -eq 'Male') { \$n.Options.AudioPitch = 0.92 } else { \$n.Options.AudioPitch = 0.6 }; \$n.Options.SpeakingRate = 1.08 } catch { }; " +
            "\$p = New-Object System.Media.SoundPlayer " +
            "} catch { \$n = \$null }; " +
            "\$ErrorActionPreference = 'Continue'; " +
            "if (-not \$n) { " +
            "Add-Type -AssemblyName System.Speech; " +
            "\$s = New-Object System.Speech.Synthesis.SpeechSynthesizer; " +
            "\$v = \$s.GetInstalledVoices() | Where-Object { \$_.Enabled -and \$_.VoiceInfo.Culture.Name -like 'de*' } | Sort-Object { [string]\$_.VoiceInfo.Gender -ne 'Male' } | Select-Object -First 1; " +
            "if (-not \$v) { while ([Console]::In.ReadLine() -ne \$null) { }; exit }; " +
            "\$s.SelectVoice(\$v.VoiceInfo.Name); \$s.Rate = 1 " +
            "}; " +
            "while ((\$l = [Console]::In.ReadLine()) -ne \$null) { " +
            "\$x = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String(\$l)); " +
            "if (\$n) { try { " +
            "\$r = \$t.MakeGenericMethod([Windows.Media.SpeechSynthesis.SpeechSynthesisStream]).Invoke(\$null, @(\$n.SynthesizeTextToStreamAsync(\$x))); \$r.Wait(); " +
            "\$m = New-Object System.IO.MemoryStream; [System.IO.WindowsRuntimeStreamExtensions]::AsStreamForRead(\$r.Result).CopyTo(\$m); \$m.Position = 0; " +
            "\$p.Stop(); \$p.Stream = \$m; \$p.Play() " +
            "} catch { } } else { \$s.SpeakAsyncCancelAll(); [void]\$s.SpeakAsync(\$x) } " +
            "} "
    }
}

/** Kept in the Nuvio account beside the start page. */
@Composable
internal fun rememberSharedPlayers(): SharedPlayers = AccountPlayers

private object AccountPlayers : SharedPlayers {
    private const val KEY = "archi_players"

    override suspend fun load(): String? = com.nuvio.app.features.home.HomeCatalogSettingsSyncService.loadShared(KEY)
    override suspend fun save(text: String): Boolean = com.nuvio.app.features.home.HomeCatalogSettingsSyncService.saveShared(KEY, text)
}

internal fun decodePicture(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap =
    org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()

/** Only a phone can run a game without a big screen. */
internal const val CanGoHandheld = false

@Composable
internal fun HandheldPage(@Suppress("UNUSED_PARAMETER") address: String, @Suppress("UNUSED_PARAMETER") modifier: Modifier) = Unit
