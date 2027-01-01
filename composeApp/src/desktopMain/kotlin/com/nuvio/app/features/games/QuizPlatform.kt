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

/** Is he still speaking? Windows' own voice does not say so, there it is counted by the length of the line. */
internal fun hostTalks(): Boolean = HostVoice.talking || System.currentTimeMillis() < windowsTalksUntil

@Volatile private var windowsTalksUntil = 0L

/** Who can lend him a voice. All are free German voices; Thorsten comes first, the others once they are chosen. */
private enum class HostWho(val title: String, val model: String, val size: Long, val sha256: String) {
    THORSTEN("Thorsten", "thorsten_emotional-medium", 80_215_792, "4e55e6c7ba21700b6fb71e9544e1615bb348f74114799d23395826fdb33ee6f7"),
    KARLSSON("Karlsson", "karlsson-low", 67_100_500, "5ba231af059746ac2052c9b7d7eaf116e07003dc6948066ab4f40951dca260af"),
    KERSTIN("Kerstin", "kerstin-low", 67_107_768, "4bfe121d5f690a3b87acecd7ae1e70b48f4589ce6ae9f45a1809e6eb19fad97b"),
    RAMONA("Ramona", "ramona-low", 67_084_795, "79f985c10f86c4d58205b519abc488aa65eb713d54665ff729880a02e2625a42"),
    EVA("Eva", "eva_k-x_low", 26_521_242, "daec8658456d8e5ec714972f2e5a71f8a84d58b974db396f4eaeace0df06455a");

    val path get() = "vits-piper-de_DE-$model/de_DE-$model.onnx"
}

/**
 * The host's own voices, spoken by Piper on this computer. Each is fetched once (25 to 80 MB), checked, and
 * needs no internet afterwards. Until the first one is there Windows speaks.
 */
private object HostVoice {
    private class Part(val file: String, val address: String, val sha256: String)

    private val piper = Part("piper.zip", "https://github.com/rhasspy/piper/releases/download/2023.11.14-2/piper_windows_amd64.zip", "f3c58906402b24f3a96d92145f58acba6d86c9b5db896d207f78dc80811efcea")
    private fun partOf(who: HostWho) = Part("stimme.tar.bz2", "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-de_DE-${who.model}.tar.bz2", who.sha256)

    private val folder: java.io.File? by lazy { DesktopQuizMemory.folder?.resolve("stimme-1") }
    private val fetching = java.util.concurrent.atomic.AtomicBoolean(false)
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "host-voice").apply { isDaemon = true } }
    private val turn = java.util.concurrent.atomic.AtomicInteger()
    /** The voices that are open, the one used last at the end. Two are enough; each needs its room in memory. */
    private val helpers = LinkedHashMap<HostWho, Process>()
    private var said = 0
    @Volatile var talking = false
        private set

    /** How far it is, in percent; -1: it did not come. */
    var loaded by androidx.compose.runtime.mutableStateOf(0)
        private set
    /** Which of them is being fetched beside the first. */
    var coming by androidx.compose.runtime.mutableStateOf<HostWho?>(null)
        private set
    private var failed by androidx.compose.runtime.mutableStateOf(false)
    private var here by androidx.compose.runtime.mutableStateOf(emptySet<HostWho>())

    /** The first place of both is chance. */
    val people = listOf("🎲 Zufall") + HostWho.entries.map { it.title }
    var style by androidx.compose.runtime.mutableStateOf(DesktopQuizMemory.get("hostStyle")?.toIntOrNull()?.takeIf { it in HostStyle.titles.indices } ?: 1)
        private set
    var person by androidx.compose.runtime.mutableStateOf(DesktopQuizMemory.get("hostWho")?.toIntOrNull()?.takeIf { it in people.indices } ?: 1)
        private set

    fun choose(next: Int) {
        style = next
        DesktopQuizMemory.put("hostStyle", "$next")
        if (ready) HostStyle.at(next).let { say(it.hello, it) { } }
    }

    fun choosePerson(next: Int) {
        person = next
        DesktopQuizMemory.put("hostWho", "$next")
        fetchMissing()
        if (ready && (next == 0 || HostWho.entries[next - 1].isHere())) HostStyle.at(style).let { say(it.hello, it) { } }
    }

    fun state(): String {
        val wanted = HostWho.entries.getOrNull(person - 1)
        return when {
            loaded < 0 && !ready -> "Seine eigene Stimme konnte nicht geladen werden, Windows spricht. Öffne das Quiz neu, dann versucht er es noch einmal."
            !ready -> "Seine eigene Stimme lädt: $loaded %. Bis dahin spricht Windows."
            coming != null -> "${coming?.title} lädt: $loaded %. Bis dahin spricht jemand anderer."
            failed && (wanted == null || wanted !in here) -> "Diese Stimme konnte nicht geladen werden. Tippe sie noch einmal an."
            else -> "Er liest seine Sprüche vor."
        }
    }

    private fun HostWho.isHere(): Boolean = this in here || (if (this == HostWho.THORSTEN) ready else folder?.resolve("$path.fertig")?.isFile == true).also { if (it) here = here + this }

    /** Who spoke last, or will. */
    private var last by androidx.compose.runtime.mutableStateOf<HostWho?>(null)
    val woman: Boolean get() = ready && ((if (person == 0) last else HostWho.entries[person - 1].takeIf { it in here }) ?: HostWho.THORSTEN).let { it == HostWho.KERSTIN || it == HostWho.RAMONA || it == HostWho.EVA }

    private fun speaker(): HostWho = when (person) {
        0 -> HostWho.entries.filter { it.isHere() }.randomOrNull()
        else -> HostWho.entries[person - 1].takeIf { it.isHere() }
    } ?: HostWho.THORSTEN

    val ready: Boolean get() = folder?.resolve("fertig")?.isFile == true

    /** In the background, and only one time; what is broken or half is thrown away. */
    fun prepare() {
        val here = folder ?: return
        if (ready) return fetchMissing()
        if (!fetching.compareAndSet(false, true)) return
        thread(isDaemon = true, name = "host-voice-load") {
            val fresh = java.io.File(here.path + ".neu")
            runCatching {
                fresh.deleteRecursively()
                fresh.mkdirs()
                val whole = 22_500_000L + HostWho.THORSTEN.size
                val first = fetch(piper, fresh, 0, whole)
                fetch(partOf(HostWho.THORSTEN), fresh, first, whole)
                check(fresh.resolve("piper/piper.exe").isFile)
                readable(fresh.resolve(HostWho.THORSTEN.path))
                fresh.resolve("fertig").writeText("1")
                here.deleteRecursively()
                check(fresh.renameTo(here))
                loaded = 100
            }.onFailure {
                fresh.deleteRecursively()
                loaded = -1
            }
            fetching.set(false)
            if (ready) fetchMissing()
        }
    }

    /** The chosen voice, or with chance all of them, one after the other. */
    private fun fetchMissing() {
        val home = folder ?: return
        fun next() = (if (person == 0) HostWho.entries else listOf(HostWho.entries[person - 1])).firstOrNull { !it.isHere() }
        if (!ready || next() == null || !fetching.compareAndSet(false, true)) return
        failed = false
        thread(isDaemon = true, name = "host-voice-load") {
            while (true) {
                val who = next() ?: break
                coming = who
                val worked = runCatching {
                    fetch(partOf(who), home, 0, who.size)
                    readable(home.resolve(who.path))
                    home.resolve("${who.path}.fertig").writeText("1")
                }.isSuccess
                if (!worked) {
                    failed = true
                    break
                }
            }
            coming = null
            fetching.set(false)
        }
    }

    private fun fetch(part: Part, into: java.io.File, before: Long, whole: Long): Long {
        val file = into.resolve(part.file)
        var bytes = before
        loaded = (bytes * 99 / whole).toInt().coerceIn(0, 99)
        try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val http = java.net.URI(part.address).toURL().openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
            java.security.DigestInputStream(http.getInputStream(), digest).use { input ->
                file.outputStream().use { out ->
                    val some = ByteArray(65_536)
                    while (true) {
                        val n = input.read(some)
                        if (n < 0) break
                        out.write(some, 0, n)
                        bytes += n
                        loaded = (bytes * 99 / whole).toInt().coerceIn(0, 99)
                    }
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == part.sha256) { "wrong file" }
            // Windows brings its own tar, which knows zip and bz2.
            val tar = java.io.File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32\\tar.exe").takeIf { it.isFile }?.path ?: "tar"
            val work = ProcessBuilder(tar, "-xf", part.file).directory(into).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            check(work.waitFor(3, java.util.concurrent.TimeUnit.MINUTES) && work.exitValue() == 0) { "not unpacked" }
        } finally {
            file.delete()
        }
        return bytes
    }

    /** The models say they need a newer reader than Piper brings, but use nothing of it. */
    private fun readable(model: java.io.File) {
        check(model.isFile)
        java.io.RandomAccessFile(model, "rw").use { it.seek(1); if (it.read() > 8) { it.seek(1); it.write(8) } }
    }

    /** False: it cannot speak, somebody else has to. A new line cuts off the one before. */
    fun say(text: String, how: HostStyle = HostStyle.at(style), otherwise: (String) -> Unit) {
        val mine = turn.incrementAndGet()
        talking = text.isNotEmpty()
        if (text.isEmpty()) return
        worker.execute {
            if (turn.get() != mine) return@execute
            // Only Thorsten can whisper.
            val who = if (how == HostStyle.WHISPER) HostWho.THORSTEN else speaker()
            last = who
            val file = runCatching { make(how.says(text), who, how.mood) }.getOrNull()
            if (file == null) {
                stop()
                if (turn.get() == mine) {
                    talking = false
                    otherwise(text)
                }
            } else {
                thread(isDaemon = true, name = "host-voice-play") {
                    runCatching { play(file, mine, how) }
                    if (turn.get() == mine) talking = false
                }
            }
        }
    }

    /** Piper stays open: starting it takes a second, a line only a moment. All names are relative, so no letter in the user's name matters. */
    private fun make(text: String, who: HostWho, mood: Int): java.io.File? {
        val here = folder ?: return null
        val running = helpers.remove(who)?.takeIf { it.isAlive } ?: ProcessBuilder(
            here.resolve("piper/piper.exe").path, "-m", who.path, "--espeak_data", "piper/espeak-ng-data", "--json-input", "--length_scale", "0.86", "--sentence_silence", "0.28", "--noise_scale", "0.8", "--noise_w", "0.95",
        ).directory(here).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        helpers[who] = running
        if (helpers.size > 2) helpers.remove(helpers.keys.first())?.destroy()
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
            append("\"")
            if (who == HostWho.THORSTEN) append(",\"speaker_id\":$mood")
            append(",\"output_file\":\"$name\"}\n")
        }
        running.outputStream.apply { write(line.toByteArray(Charsets.US_ASCII)); flush() }
        // It answers with the name of the file as soon as it is written.
        val answer = java.util.concurrent.CompletableFuture.supplyAsync { running.inputReader().readLine() }.get(12, java.util.concurrent.TimeUnit.SECONDS)
        return here.resolve(name).takeIf { answer != null && it.length() > 100 }
    }

    private fun play(file: java.io.File, mine: Int, how: HostStyle) {
        val (bytes, rate) = AudioSystem.getAudioInputStream(file.readBytes().inputStream()).use { it.readAllBytes() to it.format.sampleRate.toInt() }
        val spoken = FloatArray(bytes.size / 2) { ((bytes[it * 2 + 1].toInt() shl 8) or (bytes[it * 2].toInt() and 255)) / 32_768f }
        val ready = VoiceSound.change(spoken, rate, how.pitch, how.pace, how.color)
        val out = ByteArray(ready.size * 2)
        ready.forEachIndexed { i, v -> (v.coerceIn(-1f, 1f) * 32_767).toInt().let { out[i * 2] = it.toByte(); out[i * 2 + 1] = (it shr 8).toByte() } }
        val format = AudioFormat(rate.toFloat(), 16, 1, true, false)
        AudioSystem.getSourceDataLine(format).apply { open(format) }.use { line ->
            line.start()
            var at = 0
            while (turn.get() == mine && at < out.size) {
                val n = minOf(4_096, out.size - at)
                line.write(out, at, n)
                at += n
            }
            if (turn.get() == mine) line.drain() else line.stop()
        }
    }

    fun stop() {
        helpers.values.forEach { runCatching { it.destroy() } }
        helpers.clear()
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
        if (HostVoice.ready) return HostVoice.say(text, otherwise = ::windows)
        HostVoice.prepare()
        windows(HostStyle.at(HostVoice.style).says(text))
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
    return HostVoice.state()
}

/** Who speaks, and as whom. The first of each is chance. */
internal val VoicePeople: List<String> get() = if (HostVoice.ready) HostVoice.people else emptyList()
internal fun voicePerson(): Int = HostVoice.person
/** A woman's voice belongs to a woman. */
internal fun hostIsWoman(): Boolean = HostVoice.woman
internal fun chooseVoicePerson(person: Int) = HostVoice.choosePerson(person)
internal val VoiceStyles: List<String> get() = HostStyle.titles
internal fun voiceStyle(): Int = HostVoice.style
internal fun chooseVoiceStyle(style: Int) = HostVoice.choose(style)
