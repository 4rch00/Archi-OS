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
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.28f).sp, fontWeight = weight, textAlign = align, maxLines = lines, overflow = TextOverflow.Ellipsis)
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

/** Reads the host's lines aloud with the device's German voice; without one the line on the screen is enough. */
@Composable
internal fun rememberQuizVoice(): (String) -> Unit {
    val context = LocalContext.current.applicationContext
    val voice = remember(context) { DeviceVoice(context) }
    androidx.compose.runtime.DisposableEffect(voice) { onDispose { voice.close() } }
    return { voice.say(it) }
}

/** How Google, Samsung and others mark the voices of men. */
private val MEN = listOf("-deb-", "-deg-", "SMTm", "#male", "-male")

/** Is he still speaking? */
internal fun hostTalks(): Boolean = talker?.speaks() == true

@Volatile private var talker: DeviceVoice? = null

private class DeviceVoice(context: android.content.Context) {
    private var ready = false
    private var waiting: String? = null
    private var speech: android.speech.tts.TextToSpeech? = null

    init {
        HostChoice.memory = context.getSharedPreferences("quiz_host", android.content.Context.MODE_PRIVATE)
        talker = this
        speech = runCatching {
            android.speech.tts.TextToSpeech(context) { status ->
                val engine = speech
                if (status == android.speech.tts.TextToSpeech.SUCCESS && engine != null) {
                    ready = runCatching { engine.setLanguage(java.util.Locale.GERMANY) >= android.speech.tts.TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                    runCatching {
                        voices = engine.voices.orEmpty().filter { v -> v.locale.language == "de" && "notInstalled" !in v.features.orEmpty() }
                            .sortedWith(compareBy({ v -> MEN.none { it in v.name } }, { it.isNetworkConnectionRequired }, { -it.quality }, { it.name })).distinctBy { it.name.substringBefore("-local").substringBefore("-network") }.take(8)
                    }
                    waiting?.let { say(it) }
                }
                waiting = null
            }
        }.getOrNull()
    }

    /** Lets a new choice be heard. */
    fun hello() = HostStyle.at(HostChoice.style).let { say(it.hello, it) }

    fun speaks(): Boolean = ready && runCatching { speech?.isSpeaking == true }.getOrDefault(false)

    fun say(text: String, how: HostStyle = HostStyle.at(HostChoice.style)) {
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
        val chosen = if (HostChoice.person == 0) voices.randomOrNull() else voices.getOrNull(HostChoice.person - 1) ?: voices.firstOrNull()
        runCatching {
            if (chosen != null) engine.voice = chosen
            HostChoice.last = chosen?.name
            // He is a man unless somebody else was chosen: where there is no man's voice, the one there is gets lower.
            val own = if (HostChoice.person != 1 || chosen != null && MEN.any { it in chosen.name }) 1f else 0.72f
            engine.setPitch(own * how.pitch)
            engine.setSpeechRate(how.pace)
        }
        runCatching { engine.speak(how.says(text), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "quiz") }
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

/** What there is to say about the host's voice; here the device brings its own. */
internal fun voiceState(): String? = null

/** Who speaks and as whom, kept on this device. The first of each is chance. */
private object HostChoice {
    var memory: android.content.SharedPreferences? = null
        set(value) {
            if (field != null || value == null) return
            field = value
            style = value.getInt("style", 1).coerceIn(HostStyle.titles.indices)
            person = value.getInt("who", 1).coerceAtLeast(0)
        }
    var style by androidx.compose.runtime.mutableIntStateOf(1)
    var person by androidx.compose.runtime.mutableIntStateOf(1)
    var last by androidx.compose.runtime.mutableStateOf<String?>(null)
}

private var voices by androidx.compose.runtime.mutableStateOf(emptyList<android.speech.tts.Voice>())

internal val VoicePeople: List<String> get() = if (voices.size < 2) emptyList() else listOf("🎲 Zufall") + voices.mapIndexed { i, v -> "Stimme ${i + 1}" + if (MEN.any { it in v.name }) " (Mann)" else "" }
internal fun voicePerson(): Int = HostChoice.person
/** A woman's voice belongs to a woman; the first place stays his. */
internal fun hostIsWoman(): Boolean = (if (HostChoice.person == 0) HostChoice.last else voices.getOrNull(HostChoice.person - 1)?.name)?.let { name -> HostChoice.person != 1 && MEN.none { it in name } } == true
internal fun chooseVoicePerson(person: Int) {
    HostChoice.person = person
    HostChoice.memory?.edit()?.putInt("who", person)?.apply()
    talker?.hello()
}
internal val VoiceStyles: List<String> get() = HostStyle.titles
internal fun voiceStyle(): Int = HostChoice.style
internal fun chooseVoiceStyle(style: Int) {
    HostChoice.style = style
    HostChoice.memory?.edit()?.putInt("style", style)?.apply()
    talker?.hello()
}

