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
    val voice = remember { WindowsVoice().also { it.warm() } }
    androidx.compose.runtime.DisposableEffect(voice) { onDispose { voice.close() } }
    return voice::say
}

/**
 * The host's own voice: Thorsten, a free German voice (CC0), spoken by Piper on this computer. It is fetched
 * once (about 100 MB), checked, and needs no internet afterwards. Until it is there Windows speaks.
 */
/** Is he still speaking? Windows' own voice does not say so, there it is counted by the length of the line. */
internal fun hostTalks(): Boolean = HostVoice.talking || System.currentTimeMillis() < windowsTalksUntil

@Volatile private var windowsTalksUntil = 0L

private object HostVoice {
    private class Part(val file: String, val address: String, val sha256: String)

    private val parts = listOf(
        Part("piper.zip", "https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip", "f3c58906402b24f3a96d92145f58acba6d86c9b5db896d207f78dc80811efcea"),
        Part("stimme.tar.bz2", "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-de_DE-thorsten_emotional-medium.tar.bz2", "4e55e6c7ba21700b6fb71e9544e1615bb348f74114799d23395826fdb33ee6f7"),
    )
    private const val MODEL = "vits-piper-de_DE-thorsten_emotional-medium/de_DE-thorsten_emotional-medium.onnx"
    private val folder: java.io.File? by lazy { DesktopQuizMemory.folder?.resolve("stimme-1") }
    private val fetching = java.util.concurrent.atomic.AtomicBoolean(false)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "host-voice").apply { isDaemon = true } }
    private val turn = java.util.concurrent.atomic.AtomicInteger()
    private var helper: Process? = null
    private var said = 0
    @Volatile var talking = false
        private set

    /** How far it is, in percent; -1: it did not come. */
    var loaded by androidx.compose.runtime.mutableStateOf(0)
        private set
    /** How he speaks, by the numbers of the model; -1: another way with every line. */
    val styles = listOf("Wechselt ab" to -1, "Gut gelaunt" to 0, "Ruhig" to 4, "Überrascht" to 6, "Grantig" to 1, "Beschwipst" to 3, "Verschlafen" to 5, "Flüstert" to 7)
    var style by androidx.compose.runtime.mutableStateOf(DesktopQuizMemory.get("voiceStyle")?.toIntOrNull()?.takeIf { it in styles.indices } ?: 0)
        private set

    fun choose(next: Int) {
        style = next
        DesktopQuizMemory.put("voiceStyle", "$next")
        if (ready) say("So klinge ich jetzt, meine Damen und Herren. Und? Bereit für ein paar falsche Antworten?") { }
    }

    private fun speaker(): Int = styles[style].second.takeIf { it >= 0 } ?: listOf(0, 0, 4, 6, 1).random()

    private const val WHOLE = 102_700_000L

    val ready: Boolean get() = folder?.resolve("fertig")?.isFile == true

    /** In the background, and only one time; what is broken or half is thrown away. */
    fun prepare() {
        val here = folder ?: return
        if (ready || !fetching.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "host-voice-load") {
            val fresh = java.io.File(here.path + ".neu")
            runCatching {
                fresh.deleteRecursively()
                fresh.mkdirs()
                loaded = 0
                var bytes = 0L
                parts.forEach { part ->
                    val file = fresh.resolve(part.file)
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    val http = java.net.URI(part.address).toURL().openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
                    java.security.DigestInputStream(http.getInputStream(), digest).use { input ->
                        file.outputStream().use { out ->
                            val part = ByteArray(65_536)
                            while (true) {
                                val n = input.read(part)
                                if (n < 0) break
                                out.write(part, 0, n)
                                bytes += n
                                loaded = (bytes * 99 / WHOLE).toInt().coerceIn(0, 99)
                            }
                        }
                    }
                    check(digest.digest().joinToString("") { "%02x".format(it) } == part.sha256) { "wrong file" }
                    // Windows brings its own tar, which knows zip and bz2.
                    val tar = java.io.File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\tar.exe").takeIf { it.isFile }?.path ?: "tar"
                    val work = ProcessBuilder(tar, "-xf", part.file).directory(fresh).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                    check(work.waitFor(3, java.util.concurrent.TimeUnit.MINUTES) && work.exitValue() == 0) { "not unpacked" }
                    file.delete()
                }
                check(fresh.resolve(MODEL).isFile && fresh.resolve("piper/piper.exe").isFile)
                // The model says it needs a newer reader than Piper brings, but uses nothing of it.
                java.io.RandomAccessFile(fresh.resolve(MODEL), "rw").use { it.seek(1); if (it.read() > 8) { it.seek(1); it.write(8) } }
                fresh.resolve("fertig").writeText("1")
                here.deleteRecursively()
                check(fresh.renameTo(here))
                loaded = 100
            }.onFailure {
                fresh.deleteRecursively()
                loaded = -1
            }
            fetching.set(false)
        }
    }

    /** False: it cannot speak, somebody else has to. A new line cuts off the one before. */
    fun say(text: String, otherwise: (String) -> Unit) {
        val mine = turn.incrementAndGet()
        talking = text.isNotEmpty()
        if (text.isEmpty()) return
        worker.execute {
            if (turn.get() != mine) return@execute
            val file = runCatching { make(text) }.getOrNull()
            if (file == null) {
                stop()
                if (turn.get() == mine) {
                    talking = false
                    otherwise(text)
                }
            } else {
                thread(isDaemon = true, name = "host-voice-play") {
                    runCatching { play(file, mine) }
                    if (turn.get() == mine) talking = false
                }
            }
        }
    }

    /** Piper stays open: starting it takes a second, a line only a moment. All names are relative, so no letter in the user's name matters. */
    private fun make(text: String): java.io.File? {
        val here = folder ?: return null
        val running = helper?.takeIf { it.isAlive } ?: ProcessBuilder(
            here.resolve("piper/piper.exe").path, "-m", MODEL, "--espeak_data", "piper/espeak-ng-data", "--json-input", "--length_scale", "0.86", "--sentence_silence", "0.28", "--noise_scale", "0.8", "--noise_w", "0.95",
        ).directory(here).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { helper = it }
        val name = "satz${said++ % 4}.wav"
        val line = buildString {
            append("{\"text\":\"")
            text.filter { !it.isSurrogate() && it != '\u200d' && it != '\ufe0f' }.forEach { c ->
                when {
                    c == '"' || c == '„' || c == '“' || c == '\\' || c.isISOControl() -> append(' ')
                    c.code < 128 -> append(c)
                    else -> append("\\u%04x".format(c.code))
                }
            }
            append("\",\"speaker_id\":${speaker()},\"output_file\":\"$name\"}\n")
        }
        running.outputStream.apply { write(line.toByteArray(Charsets.US_ASCII)); flush() }
        // It answers with the name of the file as soon as it is written.
        val answer = java.util.concurrent.CompletableFuture.supplyAsync { running.inputReader().readLine() }.get(12, java.util.concurrent.TimeUnit.SECONDS)
        return here.resolve(name).takeIf { answer != null && it.length() > 100 }
    }

    private fun play(file: java.io.File, mine: Int) {
        AudioSystem.getAudioInputStream(file.readBytes().inputStream()).use { sound ->
            // A little deeper than it was spoken: more of a showman.
            val deep = sound.format.let { AudioFormat(it.sampleRate * 0.91f, it.sampleSizeInBits, it.channels, true, false) }
            (runCatching { AudioSystem.getSourceDataLine(deep).apply { open(deep) } }.getOrNull() ?: AudioSystem.getSourceDataLine(sound.format).apply { open(sound.format) }).use { line ->
                line.start()
                val part = ByteArray(4_096)
                while (turn.get() == mine) {
                    val n = sound.read(part)
                    if (n <= 0) break
                    line.write(part, 0, n)
                }
                if (turn.get() == mine) line.drain() else line.stop()
            }
        }
    }

    fun stop() {
        runCatching { helper?.destroy() }
        helper = null
    }

    fun close() {
        turn.incrementAndGet()
        talking = false
        worker.execute(::stop)
    }
}

private class WindowsVoice {
    private val lock = Any()
    private var helper: Process? = null
    private var closed = false

    fun say(text: String) {
        if (!System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) return
        if (HostVoice.ready) return HostVoice.say(text, ::windows)
        HostVoice.prepare()
        windows(text)
    }

    /** The voice comes while people are still joining. */
    fun warm() { if (System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) HostVoice.prepare() }

    private fun windows(text: String) {
        if (text.isEmpty()) {
            // Only cut off when he is really still at it: a new start takes a moment.
            if (System.currentTimeMillis() < windowsTalksUntil) synchronized(lock) { runCatching { helper?.destroy() }; helper = null }
            windowsTalksUntil = 0L
            return
        }
        windowsTalksUntil = System.currentTimeMillis() + 900 + text.length * 68L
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
        windowsTalksUntil = 0L
        HostVoice.close()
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

/** What there is to say about the host's voice. */
internal fun voiceState(): String? {
    if (!System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)) return null
    val done = HostVoice.loaded
    return when {
        HostVoice.ready -> "Seine eigene Stimme ist bereit."
        done < 0 -> "Seine eigene Stimme konnte nicht geladen werden, Windows spricht. Öffne das Quiz neu, dann versucht er es noch einmal."
        else -> "Seine eigene Stimme lädt: $done %. Bis dahin spricht Windows."
    }
}

internal val VoiceStyles: List<String> get() = if (HostVoice.ready) HostVoice.styles.map { it.first } else emptyList()
internal fun voiceStyle(): Int = HostVoice.style
internal fun chooseVoiceStyle(style: Int) = HostVoice.choose(style)
