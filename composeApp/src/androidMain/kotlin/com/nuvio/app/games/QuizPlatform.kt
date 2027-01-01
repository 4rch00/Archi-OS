package com.nuvio.app.games

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlin.concurrent.thread

/** What differs from the PC and the TV; the show itself is the same file in all three apps. */
internal const val QuizWifiHint = "Geht die Seite nicht auf? Alle Handys müssen im selben WLAN sein, nicht im Gäste-WLAN. Lass 4R0S hier offen, solange ihr spielt."
internal const val QuizTeamHint = "Tipp auf das Team unter einem Namen, um es zu wechseln."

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

internal fun Modifier.steps(@Suppress("UNUSED_PARAMETER") onStep: (Int) -> Unit): Modifier = this

@Composable
internal fun Modifier.press(shape: Shape, @Suppress("UNUSED_PARAMETER") start: Boolean = false, onClick: () -> Unit): Modifier =
    this.clip(shape).clickable(onClick = onClick)

@Composable
internal fun QuizCode(address: String, modifier: Modifier) {
    val code = remember(address) { qrPicture(address).asImageBitmap() }
    Image(code, contentDescription = "QR-Code", modifier = modifier.fillMaxSize())
}

private fun qrPicture(text: String): Bitmap {
    val matrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, 640, 640, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    return Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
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
    private val kind = android.os.Build.SUPPORTED_ABIS.firstOrNull { it in setOf("arm64-v8a", "armeabi-v7a", "x86_64") }.orEmpty()
    override val folder = java.io.File(context.noBackupFilesDir, "showmaster-1")
    /** Fewer steps than on a PC; the processors here are smaller. */
    override val steps = 5
    override val byItself = false
    override val parts = listOf(
        VoicePart("https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-static-link-onnxruntime-2.0.4.aar", "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087", 42_076_452, "sprache.aar", packed = true),
    ) + listOf(
        Triple("duration_predictor.int8.onnx", "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db", 3_700_147L),
        Triple("text_encoder.int8.onnx", "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff", 36_416_150L),
        Triple("vector_estimator.int8.onnx", "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd", 78_400_833L),
        Triple("vocoder.int8.onnx", "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152", 25_991_073L),
        Triple("tts.json", "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09", 8_253L),
        Triple("unicode_indexer.bin", "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30", 262_144L),
        Triple("voice.bin", "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8", 517_168L),
    ).map { (name, sum, size) -> VoicePart("https://huggingface.co/csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/resolve/cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4/$name", sum, size) }

    /** Of the library only what this device's processor understands is kept. */
    override fun unpack(file: java.io.File, into: java.io.File) {
        java.util.zip.ZipFile(file).use { zip ->
            val entry = zip.getEntry("jni/$kind/libsherpa-onnx-jni.so") ?: error("no library for this device")
            zip.getInputStream(entry).use { input -> into.resolve("libsherpa-onnx-jni.so").outputStream().use { input.copyTo(it) } }
        }
        // Newer systems only open code that nobody can change any more.
        into.resolve("libsherpa-onnx-jni.so").setReadOnly()
    }

    @android.annotation.SuppressLint("UnsafeDynamicallyLoadedCode")
    override fun open(folder: java.io.File) = System.load(folder.resolve("libsherpa-onnx-jni.so").absolutePath)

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
internal fun rememberSharedPlayers(): SharedPlayers = AccountPlayers

private object AccountPlayers : SharedPlayers {
    private const val KEY = "archi_players"

    override suspend fun load(): String? = com.nuvio.app.features.home.HomeCatalogSettingsSyncService.loadShared(KEY)
    override suspend fun save(text: String): Boolean = com.nuvio.app.features.home.HomeCatalogSettingsSyncService.saveShared(KEY, text)
}

internal const val CanGoHandheld = true

/** The game's own page, inside the app. Nothing but this phone's own game can open in it. */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun HandheldPage(address: String, modifier: Modifier) {
    val context = LocalContext.current
    // No power saving on the Wi-Fi while everyone plays through this phone.
    androidx.compose.runtime.DisposableEffect(context) {
        val lock = runCatching {
            val wifi = context.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            @Suppress("DEPRECATION")
            val mode = if (android.os.Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi.createWifiLock(mode, "archi-games").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        onDispose { runCatching { lock?.release() } }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        modifier = modifier,
        factory = {
            android.webkit.WebView(it).apply {
                setBackgroundColor(0xFF0B0A08.toInt())
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                // The text size of the phone would push the cards off the screen.
                settings.textZoom = 100
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean = request.url.host != "127.0.0.1"
                }
                loadUrl(address)
            }
        },
        onRelease = { it.destroy() },
    )
}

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

