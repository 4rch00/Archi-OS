package com.nuvio.tv.cast

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.games.GameHttp
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * The TV as a receiver: films, channels and files sent from Archi OS on the PC or the phone, or with
 * "Cast to Device" in Windows, play here. Only in the home network, only while the app is in front, and
 * it can be switched off. What the TV plays by itself stays its own business: nobody can see or stop it from outside.
 */
internal object CastReceiver {
    /** What somebody sent and wants to see now. */
    class Sent(val url: String, val title: String)

    /** The player while it plays something that was sent. */
    interface Player {
        val positionMs: Long
        val durationMs: Long
        val playing: Boolean
        val ended: Boolean
        fun toggle()
        fun seek(ms: Long)
    }

    private val main = Handler(Looper.getMainLooper())
    private var front = WeakReference<Activity>(null)
    private var running: CastServer? = null

    /** Waits for [CastReceiverHost] to open it. */
    var asked by mutableStateOf<Sent?>(null)
        private set

    /** Goes up when a sender wants it to end. */
    var ending by mutableStateOf(0)
        private set

    @Volatile private var ready: Sent? = null
    @Volatile private var current: Sent? = null
    @Volatile private var player: Player? = null
    @Volatile private var openedAt = 0L
    @Volatile private var lastPosition = 0L
    @Volatile private var lastDuration = 0L

    fun isOn(context: Context): Boolean = store(context).getBoolean("on", true)

    fun setOn(activity: Activity, on: Boolean) {
        store(activity).edit().putBoolean("on", on).apply()
        if (on) resume(activity) else stop()
    }

    fun resume(activity: Activity) {
        front = WeakReference(activity)
        if (running != null || !isOn(activity)) return
        val context = activity.applicationContext
        val id = store(context).getString("id", null) ?: UUID.randomUUID().toString().also { store(context).edit().putString("id", it).apply() }
        val name = "Archi OS · " + (runCatching { Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.takeIf { it.isNotBlank() } ?: android.os.Build.MODEL)
        val lock = runCatching {
            (context.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("cast").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        running = CastServer(id, name, { runCatching { lock?.release() } }).also { it.start() }
    }

    fun pause(activity: Activity) {
        if (front.get() === activity) front = WeakReference(null)
        stop()
    }

    private fun stop() {
        running?.stop()
        running = null
    }

    fun taken() { asked = null }

    /** [url]: what the player is showing. Null if nobody sent that. */
    fun playing(url: String, player: Player): (() -> Unit)? {
        if (current?.url != url) return null
        this.player = player
        return { if (this.player === player) { remember(player); this.player = null; current = null } }
    }

    private fun remember(player: Player) {
        lastPosition = player.positionMs
        lastDuration = player.durationMs
    }

    // ------------------------------------------------ what a sender may ask, from the server's threads

    val state: String
        get() {
            val player = player
            return when {
                player != null -> if (player.ended) "STOPPED" else if (player.playing) "PLAYING" else if (player.durationMs <= 0) "TRANSITIONING" else "PAUSED_PLAYBACK"
                current != null && SystemClock.elapsedRealtime() - openedAt < 30_000 -> "TRANSITIONING"
                ready != null -> "STOPPED"
                else -> "NO_MEDIA_PRESENT"
            }
        }

    val position: Long get() = player?.let { remember(it); it.positionMs } ?: lastPosition
    val duration: Long get() = player?.durationMs?.coerceAtLeast(0) ?: lastDuration

    fun load(url: String, title: String) {
        ready = Sent(url, title)
        lastPosition = 0
        lastDuration = 0
    }

    fun play(): Boolean {
        val next = ready
        val now = player
        if (now != null && (next == null || next === current)) {
            if (!now.playing) main.post { if (!now.playing) now.toggle() }
            return true
        }
        if (next == null) return false
        if (next === current && SystemClock.elapsedRealtime() - openedAt < 30_000) return true
        current = next
        openedAt = SystemClock.elapsedRealtime()
        main.post { asked = next }
        return true
    }

    fun hold() { player?.let { now -> if (now.playing) main.post { if (now.playing) now.toggle() } } }

    fun seek(ms: Long) { player?.let { now -> main.post { now.seek(ms) } } }

    fun end() {
        ready = null
        if (player != null) main.post { ending++ }
    }

    private fun audio() = front.get()?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    var volume: Int
        get() = audio()?.let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) } ?: 50
        set(value) {
            // Only whoever has something playing here may make it louder.
            if (player != null) audio()?.let { runCatching { it.setStreamVolume(AudioManager.STREAM_MUSIC, (value.coerceIn(0, 100) * it.getStreamMaxVolume(AudioManager.STREAM_MUSIC) + 50) / 100, 0) } }
        }

    fun address(): String = GameHttp.lanAddress()

    private fun store(context: Context) = context.applicationContext.getSharedPreferences("cast_receiver", Context.MODE_PRIVATE)
}
