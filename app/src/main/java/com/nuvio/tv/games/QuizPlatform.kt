package com.nuvio.tv.games

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.nuvio.tv.core.qr.QrCodeGenerator
import kotlin.concurrent.thread
import kotlinx.coroutines.delay

/** What differs between the TV and the PC; the show itself is the same file in both apps. */
internal const val QuizWifiHint = "Geht die Seite nicht auf? Das Handy muss im selben WLAN sein wie der Fernseher, nicht im Gäste-WLAN."
internal const val QuizTeamHint = "OK auf dem Team neben einem Namen wechselt es."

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
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.28f).sp, fontWeight = weight, fontFamily = if (size >= 24 && weight >= FontWeight.Bold) com.nuvio.tv.ui.theme.HeadingFamily else null, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)
}

/** Chosen as soon as the remote rests on it. */
/** The remote chooses by moving; there is no button of its own for it. */
internal const val PicksByClick = false

internal fun Modifier.steps(@Suppress("UNUSED_PARAMETER") onStep: (Int) -> Unit): Modifier = this

internal fun Modifier.selects(onSelect: () -> Unit): Modifier = this.onFocusChanged { if (it.hasFocus) onSelect() }

/** Clickable with the remote: a white ring shows where you are. [start]: the remote begins here. */
@Composable
internal fun Modifier.press(shape: Shape, start: Boolean = false, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    LaunchedEffect(start) {
        if (!start) return@LaunchedEffect
        delay(80)
        runCatching { requester.requestFocus() }
    }
    return this.focusRequester(requester).onFocusChanged { focused = it.isFocused }
        .border(4.dp, if (focused) Color.White else Color.Transparent, shape).padding(8.dp)
        .clip(shape).clickable(onClick = onClick)
}

@Composable
internal fun QuizCode(address: String, modifier: Modifier) {
    val code = remember(address) { QrCodeGenerator.generate(address, 640, 2).asImageBitmap() }
    Image(code, contentDescription = "QR-Code", modifier = modifier.fillMaxSize())
}

@Composable
internal fun QuizBack(onBack: () -> Unit) = BackHandler(onBack = onBack)

internal fun playSound(sound: QuizSound) {
    thread(isDaemon = true, name = "quiz-sound") {
        runCatching {
            val samples = sound.samples
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(QuizSound.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
            try {
                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep(samples.size * 1000L / QuizSound.RATE + 120)
            } finally {
                track.release()
            }
        }
    }
}

@Composable
internal fun rememberQuizMemory(): QuizMemory {
    val context = LocalContext.current.applicationContext
    return remember(context) {
        val store = context.getSharedPreferences("archi_quiz", android.content.Context.MODE_PRIVATE)
        object : QuizMemory {
            override val folder: java.io.File? get() = context.filesDir
            override fun get(key: String): String? = store.getString(key, null)
            override fun put(key: String, value: String) = store.edit().putString(key, value).apply()
        }
    }
}

/** Plays [music] over and over; another one or null ends it. Silent while the app is in the background. */
@Composable
internal fun QuizMusicLoop(music: QuizMusic?, speed: () -> Double = { 1.0 }) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val band = remember { QuizBand() }
    val fast = androidx.compose.runtime.rememberUpdatedState(speed)
    androidx.compose.runtime.SideEffect { band.wanted = music }
    androidx.compose.runtime.DisposableEffect(band, owner) {
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val here = java.util.concurrent.atomic.AtomicBoolean(false)
        val observer = androidx.lifecycle.LifecycleEventObserver { source, _ ->
            here.set(source.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        }
        owner.lifecycle.addObserver(observer)
        thread(isDaemon = true, name = "quiz-music") {
            runCatching {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
                val part = ShortArray(QuizSound.RATE / 20)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(QuizSound.RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    )
                    // Half a second in store, so a busy moment is never heard.
                    .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(QuizSound.RATE).build()
                try {
                    while (running.get()) {
                        if (!here.get() || band.silent) {
                            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                            Thread.sleep(60)
                            continue
                        }
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                        band.speed = runCatching { fast.value() }.getOrDefault(1.0)
                        band.fill(part)
                        if (track.write(part, 0, part.size) < 0) break
                    }
                } finally {
                    track.release()
                }
            }
        }
        onDispose {
            running.set(false)
            owner.lifecycle.removeObserver(observer)
        }
    }
}

/** Reads the host's lines aloud: with his own voice where it was fetched, else with the German one of the device. */
@Composable
internal fun rememberQuizVoice(): (String) -> Unit {
    val context = LocalContext.current.applicationContext
    val memory = rememberQuizMemory()
    remember(context) { ShowVoice.start(AndroidVoice(context, memory)) }
    val voice = remember(context) { DeviceVoice(context) }
    androidx.compose.runtime.DisposableEffect(voice) { onDispose { voice.close(); ShowVoice.close() } }
    return { if (ShowVoice.say(it)) voice.say("") else voice.say(it) }
}

/** How Google, Samsung and others mark the voices of men. */
private val MEN = listOf("-deb-", "-deg-", "SMTm", "#male", "-male")

/** Is he still speaking? */
internal fun hostTalks(): Boolean = ShowVoice.talking || talker?.speaks() == true

@Volatile private var talker: DeviceVoice? = null

private class AndroidVoice(context: android.content.Context, override val memory: QuizMemory) : VoiceHome {
    override val folder = java.io.File(context.noBackupFilesDir, "showmaster-1")
    /** Fewer steps than on a PC; the processors here are smaller. */
    override val steps = 5
    override val byItself = false
    override val parts = listOf(
        Triple("duration_predictor.int8.onnx", "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db", 3_700_147L),
        Triple("text_encoder.int8.onnx", "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff", 36_416_150L),
        Triple("vector_estimator.int8.onnx", "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd", 78_400_833L),
        Triple("vocoder.int8.onnx", "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152", 25_991_073L),
        Triple("tts.json", "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09", 8_253L),
        Triple("unicode_indexer.bin", "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30", 262_144L),
        Triple("voice.bin", "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8", 517_168L),
    ).map { (name, sum, size) -> VoicePart("https://huggingface.co/csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/resolve/cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4/$name", sum, size) }

    /** The library is part of the app and opens by itself with the first voice. */
    override fun unpack(file: java.io.File, into: java.io.File) = Unit
    override fun open(folder: java.io.File) = Unit

    override fun play(samples: FloatArray, rate: Int, goesOn: () -> Boolean) {
        val out = ShortArray(samples.size) { (samples[it] * 32_767).toInt().toShort() }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(rate).build()
        try {
            track.play()
            var at = 0
            while (goesOn() && at < out.size) {
                val n = track.write(out, at, minOf(4_096, out.size - at))
                if (n <= 0) break
                at += n
            }
            // What is still in the buffer is heard to the end.
            if (goesOn()) { track.stop(); var last = -1; while (goesOn() && track.playbackHeadPosition.let { it < out.size && it != last.also { _ -> last = it } }) Thread.sleep(40) }
        } finally {
            track.release()
        }
    }
}

/** What Android itself offers; the men's or women's voice that fits who leads the show. */
private class DeviceVoice(context: android.content.Context) {
    private var ready = false
    private var waiting: String? = null
    private var speech: android.speech.tts.TextToSpeech? = null
    private var voices = emptyList<android.speech.tts.Voice>()

    init {
        talker = this
        speech = runCatching {
            android.speech.tts.TextToSpeech(context) { status ->
                val engine = speech
                if (status == android.speech.tts.TextToSpeech.SUCCESS && engine != null) {
                    ready = runCatching { engine.setLanguage(java.util.Locale.GERMANY) >= android.speech.tts.TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                    runCatching {
                        voices = engine.voices.orEmpty().filter { v -> v.locale.language == "de" && "notInstalled" !in v.features.orEmpty() }
                            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }, { it.name }))
                    }
                    waiting?.let { say(it) }
                }
                waiting = null
            }
        }.getOrNull()
    }

    fun speaks(): Boolean = ready && runCatching { speech?.isSpeaking == true }.getOrDefault(false)

    fun say(text: String) {
        talker = this
        if (!ready) {
            waiting = text.ifEmpty { null }
            return
        }
        if (text.isEmpty()) {
            runCatching { speech?.stop() }
            return
        }
        val engine = speech ?: return
        val who = ShowVoice.who
        val fitting = voices.firstOrNull { v -> MEN.any { it in v.name } != who.woman }
        runCatching {
            (fitting ?: voices.firstOrNull())?.let { engine.voice = it }
            // Where there is no man's voice, the one there is gets lower.
            engine.setPitch(if (!who.woman && fitting == null) 0.72f else 1f)
            engine.setSpeechRate(1.06f)
            engine.speak(who.alive(ShowVoice.clean(text), sounds = false), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "quiz")
        }
    }

    fun close() {
        ready = false
        if (talker === this) talker = null
        runCatching { speech?.shutdown() }
        speech = null
    }
}

/** Kept in the Nuvio account beside the start page. */
@Composable
internal fun rememberSharedPlayers(): SharedPlayers {
    val context = LocalContext.current.applicationContext
    return remember(context) { AccountPlayers(context) }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface GamePlayersEntryPoint {
    fun homeCatalogSync(): com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService
}

private class AccountPlayers(context: android.content.Context) : SharedPlayers {
    private val account by lazy {
        dagger.hilt.android.EntryPointAccessors.fromApplication(context, GamePlayersEntryPoint::class.java).homeCatalogSync()
    }

    override suspend fun load(): String? = account.loadShared("archi_players")
    override suspend fun save(text: String): Boolean = account.saveShared("archi_players", text)
}

/** Only a phone can run a game without a big screen. */
internal const val CanGoHandheld = false

@Composable
internal fun HandheldPage(@Suppress("UNUSED_PARAMETER") address: String, @Suppress("UNUSED_PARAMETER") modifier: Modifier) = Unit

internal fun decodePicture(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap =
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()

/** What there is to say about the hosts' voices. */
internal fun voiceState(): String? = ShowVoice.state() + if (ShowVoice.canSpeak) "" else " Bis dahin spricht die Stimme dieses Geräts."
internal val VoicePeople: List<String> get() = ShowVoice.people
internal fun voicePerson(): Int = ShowVoice.person
internal fun hostIsWoman(): Boolean = ShowVoice.who.woman
internal fun chooseVoicePerson(person: Int) = ShowVoice.choose(person)
internal val VoiceStyles: List<String> get() = if (ShowVoice.canSpeak) ShowVoice.voices else emptyList()
internal fun voiceStyle(): Int = ShowVoice.voice
internal fun chooseVoiceStyle(style: Int) = ShowVoice.chooseVoice(style)

