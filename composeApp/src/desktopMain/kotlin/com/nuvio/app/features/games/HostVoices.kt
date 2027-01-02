package com.nuvio.app.features.games

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import java.io.File
import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** The two who lead through the show. [voices]: which voices of the model fit, the best one first. */
internal enum class Showmaster(val title: String, val woman: Boolean, val voices: List<Int>, val hello: String) {
    EGO("Graf Ego von Eigenlob", false, listOf(6, 7, 8, 5, 9), "So! Da bin ich. Ihr habt lange genug auf mich gewartet."),
    VICTORIA("Victoria von Obenherab", true, listOf(0, 1, 2, 3, 4), "Guten Abend, ihr Lieben. Ihr dürft mich jetzt bewundern.");

    /**
     * The same line, only said the way these two are: full of themselves, and amused about it. What stands in <> is
     * heard and not read; [sounds] is off where a voice would read it out.
     */
    fun alive(line: String, sounds: Boolean, dice: Random = Random.Default): String {
        val before = when (dice.nextInt(100)) {
            in 0..11 -> if (sounds) "<sigh> " else ""
            in 12..31 -> (if (this == EGO) egoFirst else victoriaFirst).random(dice) + " "
            else -> ""
        }
        val after = when (dice.nextInt(100)) {
            in 0..21 -> if (sounds) " <laugh>" else ""
            in 22..33 -> " " + (if (this == EGO) egoLast else victoriaLast).random(dice)
            else -> ""
        }
        // Long lines are long enough.
        return if (line.length > 150) line else before + line + after
    }

    private companion object {
        val egoFirst = listOf("Ach.", "Nun ja.", "Na bravo.", "Also bitte.", "Hört, hört.", "Meine Güte.", "Aha.", "Köstlich.", "Ich bitte euch.")
        val egoLast = listOf("Gern geschehen.", "Applaus dürft ihr selbst machen.", "Ich war wieder großartig.", "Das merkt euch.", "So spricht ein Graf.", "Ihr dürft mich zitieren.")
        val victoriaFirst = listOf("Ach herrje.", "Schätzchen.", "Nun ja.", "Wie niedlich.", "Oh bitte.", "Na so etwas.", "Ihr Lieben.", "Interessant.")
        val victoriaLast = listOf("Nicht wahr?", "Ich sage es ja nur.", "Man gönnt sich ja sonst nichts.", "Bin ich nicht reizend?", "Das musste gesagt werden.", "Keine Ursache.")
    }
}

/** One thing the voices need: where it comes from, and how it has to look. */
internal class VoicePart(val address: String, val sha256: String, val size: Long, val file: String = address.substringAfterLast('/'), val packed: Boolean = false)

/** What every device does in its own way. */
internal interface VoiceHome {
    val folder: File
    val memory: QuizMemory
    val parts: List<VoicePart>
    /** How carefully it is spoken: more steps sound a little cleaner and take longer. */
    val steps: Int
    /** Nobody has to ask for the download. */
    val byItself: Boolean
    fun unpack(file: File, into: File)
    /** Makes the library known, from the folder where it was put. */
    fun open(folder: File)
    /** Plays until it is through or [goesOn] says no. */
    fun play(samples: FloatArray, rate: Int, goesOn: () -> Boolean)
}

/**
 * The hosts' own voices: Supertonic 3, spoken on this device by sherpa-onnx. Fetched once (about 140 MB), checked,
 * and then without internet. Until they are here, and where a device is too slow for them, the line on the screen
 * or the device's own voice has to do.
 */
internal object ShowVoice {
    /** The last place: both, taking turns. */
    val people = Showmaster.entries.map { it.title } + "Beide im Wechsel"
    val voices = List(5) { "Stimme ${it + 1}" }

    private var home: VoiceHome? = null
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "host-voice").apply { isDaemon = true } }
    private val turn = AtomicInteger()
    private val fetching = AtomicBoolean(false)
    private var model: OfflineTts? = null
    private var libraryOpen = false

    var person by mutableIntStateOf(0)
        private set
    var voice by mutableIntStateOf(0)
        private set
    /** Who speaks now, or did last. */
    var who by mutableStateOf(Showmaster.EGO)
        private set
    /** In percent; -1: it did not come. */
    var loaded by mutableIntStateOf(0)
        private set
    private var loading by mutableStateOf(false)
    var ready by mutableStateOf(false)
        private set
    /** Why this device cannot do it, for people to read. */
    private var blocked by mutableStateOf<String?>(null)
    /** Who says the next line, where that matters. */
    @Volatile var next: Showmaster? = null
    @Volatile var talking = false
        private set

    fun start(home: VoiceHome) {
        if (this.home != null) return
        this.home = home
        person = home.memory.get("master")?.toIntOrNull()?.takeIf { it in people.indices } ?: 0
        voice = home.memory.get("masterVoice")?.toIntOrNull()?.takeIf { it in voices.indices } ?: 0
        who = Showmaster.entries.getOrElse(person) { Showmaster.EGO }
        ready = home.folder.resolve(DONE).isFile
        blocked = when {
            // It was opened and the app was gone: never again by itself.
            home.folder.resolve(TRYING).isFile -> "Die neue Stimme verträgt sich nicht mit diesem Gerät."
            home.memory.get("masterSlow") == "1" -> SLOW
            else -> null
        }
        if (home.byItself) prepare()
    }

    val canSpeak: Boolean get() = ready && blocked == null

    fun state(): String = when {
        blocked != null -> blocked + " Wähl den Showmaster noch einmal, dann wird es neu versucht."
        ready -> "${if (person < 2) who.title else "Beide"} ${if (person < 2) "liest" else "lesen"} die Sprüche vor."
        loading -> "Die Stimmen werden geladen: $loaded %. Bis dahin stehen die Sprüche da."
        loaded < 0 -> "Die Stimmen konnten nicht geladen werden. Wähl den Showmaster noch einmal, dann wird es neu versucht."
        else -> "Wähl einen Showmaster, dann wird seine Stimme einmal geladen (etwa 170 MB)."
    }

    fun choose(next: Int) {
        person = next
        who = Showmaster.entries.getOrElse(next) { who }
        home?.memory?.put("master", "$next")
        again()
    }

    fun chooseVoice(next: Int) {
        voice = next
        home?.memory?.put("masterVoice", "$next")
        again()
    }

    private fun again() {
        home?.let { home ->
            if (blocked != null) {
                home.folder.resolve(TRYING).delete()
                home.memory.put("masterSlow", "0")
                slow = 0
                blocked = null
            }
        }
        if (ready) say(who.hello) else prepare()
    }

    /** In the background and only once at a time; what is broken or half is thrown away. */
    private fun prepare() {
        val home = home ?: return
        if (ready || !fetching.compareAndSet(false, true)) return
        loading = true
        loaded = 0
        thread(isDaemon = true, name = "host-voice-load") {
            val fresh = File(home.folder.path + ".neu")
            val worked = runCatching {
                fresh.mkdirs()
                val whole = home.parts.sumOf { it.size }
                var before = 0L
                home.parts.forEach { part ->
                    val mark = fresh.resolve(part.file + ".ok")
                    // What came the last time does not have to come again.
                    if (!mark.isFile) {
                        fetch(part, fresh.resolve(part.file)) { loaded = ((before + it) * 99 / whole).toInt().coerceIn(0, 99) }
                        if (part.packed) { home.unpack(fresh.resolve(part.file), fresh); fresh.resolve(part.file).delete() }
                        mark.writeText("1")
                    }
                    before += part.size
                }
                fresh.resolve(DONE).writeText("1")
                home.folder.deleteRecursively()
                check(fresh.renameTo(home.folder))
            }.isSuccess
            loaded = if (worked) 100 else -1
            loading = false
            ready = worked
            fetching.set(false)
        }
    }

    private fun fetch(part: VoicePart, into: File, progress: (Long) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val http = URI(part.address).toURL().openConnection().apply { connectTimeout = 15_000; readTimeout = 30_000 }
        var bytes = 0L
        DigestInputStream(http.getInputStream(), digest).use { input ->
            into.outputStream().use { out ->
                val some = ByteArray(65_536)
                while (true) {
                    val n = input.read(some)
                    if (n < 0) break
                    out.write(some, 0, n)
                    bytes += n
                    progress(bytes)
                }
            }
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != part.sha256) {
            into.delete()
            error("wrong file")
        }
    }

    /** False: nothing can be heard from here, somebody else has to speak. A new line cuts off the one before. */
    fun say(text: String): Boolean {
        val mine = turn.incrementAndGet()
        talking = false
        if (!canSpeak) return false
        if (text.isBlank()) return true
        if (person > 1) who = next ?: Showmaster.entries.filter { it != who }.random()
        next = null
        val now = who
        talking = true
        worker.execute {
            if (turn.get() != mine) return@execute
            runCatching { speak(now.alive(clean(text), sounds = true), now.voices[voice], mine) }
            if (turn.get() == mine) talking = false
        }
        return true
    }

    /** Sentence by sentence: the first is heard while the next is still being made. */
    private fun speak(text: String, sid: Int, mine: Int) {
        val home = home ?: return
        val tts = opened(home) ?: return
        val ready = java.util.concurrent.LinkedBlockingQueue<FloatArray>()
        var rate = 44_100
        val player = thread(isDaemon = true, name = "host-voice-play") {
            while (true) {
                val part = ready.take()
                if (part.isEmpty() || turn.get() != mine) break
                runCatching { home.play(part, rate) { turn.get() == mine } }
            }
        }
        var heard = 0f
        var worked = 0f
        for (sentence in sentences(text)) {
            if (turn.get() != mine) break
            val from = System.nanoTime()
            val made = tts.generate(sentence, GenerationConfig(speed = tempo(sentence), sid = sid, numSteps = if (pace < 0.35f) home.steps + 4 else home.steps, extra = mapOf("lang" to "de"))) ?: break
            worked += (System.nanoTime() - from) / 1e9f
            heard += made.samples.size / made.sampleRate.toFloat()
            rate = made.sampleRate
            ready += breath(loud(made.samples), made.sampleRate, sentence)
        }
        ready += FloatArray(0)
        player.join()
        // Who needs longer to make it than to say it leaves gaps; three lines like that, and it is given up.
        if (heard > 1f) pace = worked / heard
        if (heard > 1f) slow = if (worked > heard * 0.95f) slow + 1 else 0
        if (slow >= 3) {
            home.memory.put("masterSlow", "1")
            blocked = SLOW
            shut()
        }
    }
    private var slow = 0
    /** How long it takes to make one second of speech. Where that is next to nothing, it is spoken more carefully. */
    private var pace = 1f

    /** Nobody says everything equally fast: a shout is quicker, a question and a long thought take their time. */
    internal fun tempo(sentence: String, dice: Random = Random.Default): Float {
        val base = when {
            sentence.endsWith("!") && sentence.length < 60 -> 1.07f
            sentence.endsWith("?") -> 0.99f
            sentence.endsWith("…") || sentence.endsWith("...") -> 0.95f
            sentence.length > 110 -> 1.05f
            else -> 1.02f
        }
        return base + (dice.nextFloat() - 0.5f) * 0.05f
    }

    /** Somebody who speaks breathes in between; and a soft end, so nothing clicks. */
    private fun breath(samples: FloatArray, rate: Int, sentence: String): FloatArray {
        val pause = when (sentence.lastOrNull()) { '…' -> 430; '?' -> 340; '!' -> 210; else -> 270 } * rate / 1_000
        val out = samples.copyOf(samples.size + pause)
        val soft = minOf(rate / 125, samples.size / 2)
        for (i in 0 until soft) {
            out[i] *= i / soft.toFloat()
            out[samples.size - 1 - i] *= i / soft.toFloat()
        }
        return out
    }

    private fun opened(home: VoiceHome): OfflineTts? = model ?: run {
        val at = home.folder
        val trying = at.resolve(TRYING)
        trying.writeText("1")
        val made = runCatching {
            if (!libraryOpen) { home.open(at); libraryOpen = true }
            val files = at.walkTopDown().firstOrNull { it.name == "tts.json" }?.parentFile ?: error("no model")
            fun path(name: String) = files.resolve(name).path
            OfflineTts(
                config = OfflineTtsConfig(
                    OfflineTtsModelConfig(
                        supertonic = OfflineTtsSupertonicModelConfig(
                            path("duration_predictor.int8.onnx"), path("text_encoder.int8.onnx"), path("vector_estimator.int8.onnx"), path("vocoder.int8.onnx"), path("tts.json"), path("unicode_indexer.bin"), path("voice.bin"),
                        ),
                        numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
                    ),
                ),
            ).takeIf { it.works }?.also { it.generate("Ja.", GenerationConfig(numSteps = 2, extra = mapOf("lang" to "de"))) }
        }.getOrNull()
        trying.delete()
        if (made == null) blocked = "Die neue Stimme lässt sich auf diesem Gerät nicht öffnen."
        model = made
        made
    }

    /** All voices equally loud, whatever the model made of it. */
    private fun loud(samples: FloatArray): FloatArray {
        var sum = 0.0
        var n = 0
        samples.forEach { if (it > 0.01f || it < -0.01f) { sum += it * it; n++ } }
        if (n == 0) return samples
        val by = (0.11 / kotlin.math.sqrt(sum / n)).toFloat().coerceIn(0.3f, 4f)
        return FloatArray(samples.size) { (samples[it] * by).coerceIn(-0.98f, 0.98f) }
    }

    internal fun clean(text: String): String = text.filter { !it.isSurrogate() && it !in Silent && !it.isISOControl() }.replace(" – ", ", ").replace(Regex("\\s+"), " ").trim()
    private val Silent = setOf('„', '“', '”', '"', '»', '«', '*', '\u200d', '\ufe0f', '<', '>')

    /** Very short ones stay with their neighbour: one word alone sounds torn off. */
    internal fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        text.split(Regex("(?<=[.!?…])\\s+")).filter { it.isNotBlank() }.forEach { part -> if (out.isNotEmpty() && out.last().length < 28) out[out.size - 1] = out.last() + " " + part else out += part }
        return out
    }

    private fun shut() { model?.close(); model = null }

    /** The games are left: the memory is given back. */
    fun close() {
        turn.incrementAndGet()
        talking = false
        worker.execute(::shut)
    }

    private const val DONE = "fertig"
    private const val TRYING = "wird-geoeffnet"
    private const val SLOW = "Dieses Gerät ist für die neuen Stimmen zu langsam."
}
