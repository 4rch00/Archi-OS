package com.nuvio.app.features.games

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    "Geht die Seite nicht auf? Das Handy muss im selben WLAN sein, nicht im Gäste-WLAN. Fragt Windows, ob 4R0S ins Netzwerk darf, dann erlaub es für private Netzwerke."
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
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.28f).sp, fontWeight = weight, fontFamily = if (size >= 24 && weight >= FontWeight.Bold) com.nuvio.app.core.ui.headingFont else null, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)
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

/** Reads the host's lines aloud. Until his voice is here it stays silent, and the line on the screen is enough. */
@Composable
internal fun rememberQuizVoice(): (String) -> Unit {
    remember { if (onWindows) ShowVoice.start(PcVoice) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { ShowVoice.close() } }
    return { ShowVoice.say(it) }
}

private val onWindows = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)

/** Is he still speaking? */
internal fun hostTalks(): Boolean = ShowVoice.talking

private object PcVoice : VoiceHome {
    private const val FROM = "https://github.com/k2-fsa/sherpa-onnx/releases/download"
    override val memory: QuizMemory get() = DesktopQuizMemory
    override val steps = 8
    override val byItself = true
    override val parts = listOf(
        VoicePart("$FROM/v2.0.4/sherpa-onnx-v2.0.4-win-x64-jni.tar.bz2", "354d7c1e67cdedfb7f2e1b32470dcd4538c663e94264bf192f5282f8687e3132", 8_362_898, "sprache.tar.bz2", packed = true),
        VoicePart("$FROM/tts-models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11.tar.bz2", "82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427", 128_774_318, "stimmen.tar.bz2", packed = true),
    )
    override val folder: java.io.File by lazy {
        val games = DesktopQuizMemory.folder ?: java.io.File(System.getProperty("java.io.tmpdir"))
        // The voices of before only take up room now.
        listOf("stimme-1", "stimme-1.neu").forEach { games.resolve(it).takeIf(java.io.File::isDirectory)?.deleteRecursively() }
        // The library cannot open a path with an umlaut in somebody's name.
        val home = if (games.path.all { it.code < 128 }) games else java.io.File(System.getenv("ProgramData") ?: "C:\\ProgramData", "Archi OS")
        home.resolve("showmaster-1")
    }

    override fun unpack(file: java.io.File, into: java.io.File) {
        // Windows brings its own tar, which knows bz2.
        val tar = java.io.File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\tar.exe").takeIf { it.isFile }?.path ?: "tar"
        val work = ProcessBuilder(tar, "-xf", file.name).directory(into).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        check(work.waitFor(4, java.util.concurrent.TimeUnit.MINUTES) && work.exitValue() == 0) { "not unpacked" }
    }

    override fun open(folder: java.io.File) {
        // Its own runtime first: Windows has an older one of the same name.
        val files = folder.walkTopDown().filter { it.extension == "dll" }.associateBy { it.name }
        listOf("onnxruntime.dll", "sherpa-onnx-jni.dll").forEach { System.load((files[it] ?: error(it)).absolutePath) }
    }

    override fun play(samples: FloatArray, rate: Int, goesOn: () -> Boolean) {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, v -> (v * 32_767).toInt().let { out[i * 2] = it.toByte(); out[i * 2 + 1] = (it shr 8).toByte() } }
        val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
        AudioSystem.getSourceDataLine(format).apply { open(format, rate / 5 * 2) }.use { line ->
            line.start()
            var at = 0
            while (goesOn() && at < out.size) {
                val n = minOf(4_096, out.size - at)
                line.write(out, at, n)
                at += n
            }
            if (goesOn()) line.drain() else line.stop()
        }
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

/** What there is to say about the hosts' voices; null: this computer has none. */
internal fun voiceState(): String? = if (onWindows) ShowVoice.state() else null
internal val VoicePeople: List<String> get() = ShowVoice.people
internal fun voicePerson(): Int = ShowVoice.person
internal fun hostIsWoman(): Boolean = ShowVoice.who.woman
internal fun chooseVoicePerson(person: Int) = ShowVoice.choose(person)
internal val VoiceStyles: List<String> get() = if (onWindows) ShowVoice.voices else emptyList()
internal fun voiceStyle(): Int = ShowVoice.voice
internal fun chooseVoiceStyle(style: Int) = ShowVoice.chooseVoice(style)
