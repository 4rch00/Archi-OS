package com.nuvio.tv.remote

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.games.GameHttp
import com.nuvio.tv.games.GameLogo
import com.nuvio.tv.games.start
import com.nuvio.tv.keyboard.TvKeyboard
import java.lang.ref.WeakReference
import org.json.JSONObject

/**
 * The phone as a remote control for this app, with a keyboard: only in the home network, only with the
 * scanned code, only while the app is in front. It presses keys inside the app and nothing else on the TV.
 */
object PhoneRemote {
    private const val STORE = "phone_remote"
    private val main = Handler(Looper.getMainLooper())
    private var front = WeakReference<Activity>(null)
    private var server: Server? = null
    private var opening = false

    /** What the code on the screen leads to; null while it is off. */
    var address by mutableStateOf<String?>(null)
        private set

    /** A phone has the page open right now. */
    var connected by mutableStateOf(false)
        private set

    /** The pages for setting up that a phone has asked for; [PhoneHub] opens them. */
    var wanted by mutableStateOf(emptySet<String>())
        private set
    @Volatile private var pages: Map<String, String> = emptyMap()
    @Volatile private var notes: List<Pair<Boolean, String>> = emptyList()
    @Volatile private var edition = 0

    fun opened(page: String, at: String?) {
        pages = if (at == null) pages - page else pages + (page to at)
        edition++
    }

    /** What worked and what did not, for the phone to read. */
    fun note(ok: Boolean, text: String) {
        notes = (listOf(ok to text) + notes).distinct().take(6)
        edition++
    }

    /** Whether a text field is open that uses the TV's keyboard instead of ours. */
    fun isTyping(activity: Activity): Boolean = TvKeyboard.field == null && runCatching { keyboard(activity).isAcceptingText }.getOrDefault(false)

    /** A text field opened: the code gets ready without anybody switching something on. It stays on once a phone has come. */
    fun offer(activity: Activity) = open(activity)

    /** Asked for from the phone of whoever leads a game; the address comes a moment later. */
    fun offer(): String? {
        if (address == null) main.post { front.get()?.let(::open) }
        return address
    }

    fun isOn(context: Context): Boolean = store(context).getBoolean("on", false)

    fun setOn(activity: Activity, on: Boolean) {
        // A new code every time it is switched on: phones from before are out.
        store(activity).edit().putBoolean("on", on).apply { if (!on) remove("code") }.apply()
        stop()
        if (on) resume(activity)
    }

    /** The app is in front. */
    fun resume(activity: Activity) {
        front = WeakReference(activity)
        if (isOn(activity)) open(activity)
    }

    private fun open(activity: Activity) {
        if (server != null || opening || front.get() == null) return
        opening = true
        val store = store(activity)
        val code = store.getString("code", null) ?: (GameHttp.newCode() + GameHttp.newCode() + GameHttp.newCode()).also { store.edit().putString("code", it).apply() }
        val words = mapOf(
            "game" to tr("Back to the game"), "type" to tr("Type here"), "hint" to tr("Text appears on the TV as you write."), "field" to tr("The TV is waiting for text."),
            "back" to tr("Back"), "home" to tr("Home"), "menu" to tr("Options"), "touch" to "",
            "remote" to tr("Remote"), "set" to tr("Set up"), "add" to tr("Paste sources"), "addText" to tr("Add-ons, plugins, Live TV logins, playlists and TV guides: paste anything, even a whole message. It is recognised and checked first."),
            "order" to tr("Arrange the start page"), "orderText" to tr("Sort and hide rows and add-ons, put collections together. Taken over on the TV at once."),
            "help" to tr("Help"), "help1" to tr("Nothing happens? The phone and the TV have to be in the same Wi-Fi, not in the guest network. 4RCHI0S has to stay open on the TV."),
            "help2" to tr("A source is refused? Copy the whole link again, without spaces. For logins you need server, name and password; for a portal its address and the MAC address."),
            "help3" to tr("Changed something by mistake? Every added source can be taken back with one tap."), "wait" to tr("One moment, the TV is getting it ready …"), "late" to tr("The TV does not answer. Is 4RCHI0S open there?"), "done" to tr("Last done"),
            "on" to tr("Connected"), "off" to tr("Not connected"),
        )
        Thread({
            val made = runCatching { Server(code, words).start() }.getOrNull()
            val at = made?.address
            main.post {
                opening = false
                // Left or switched off in the meantime.
                if (front.get() == null || server != null) made?.stop() else { server = made; address = at }
            }
        }, "phone-remote").start()
    }

    /** The app is no longer in front: nobody can reach it then. */
    fun pause(activity: Activity) {
        if (front.get() === activity) front = WeakReference(null)
        stop()
    }

    private fun stop() {
        val old = server ?: return
        server = null
        address = null
        connected = false
        wanted = emptySet()
        pages = emptyMap()
        Thread({ old.stop() }, "phone-remote-stop").start()
    }

    private fun store(context: Context) = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    private class Server(code: String, words: Map<String, String>) : GameHttp(code, listOf(8795, 8796, 8797)) {
        override val page: String = RemotePage.of(words, pointer = false, setUp = true)
        override val logo get() = GameLogo.QUIZ
        @Volatile private var typing = false
        @Volatile private var secret = false
        @Volatile private var asked = 0L
        @Volatile private var looking = false
        @Volatile private var fieldNo = 0
        override val stamp: String get() = (if (typing) "t" else "n") + edition + "f" + fieldNo

        override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? = when {
            post && what == "key" -> done(fields["k"].orEmpty().let { k -> k in KEYS || k == "hold" || k == "louder" || k == "quieter" }).also { main.post { press(fields["k"].orEmpty()) } }
            post && what == "text" -> done(true).also { main.post { write(fields["t"].orEmpty().take(2_000)) } }
            post && what == "open" -> done(fields["w"] in PAGES).also { fields["w"]?.takeIf { it in PAGES }?.let { w -> main.post { wanted = wanted + w } } }
            what == "state" -> {
                asked = SystemClock.elapsedRealtime()
                if (!looking) {
                    looking = true
                    main.post {
                        connected = true
                        front.get()?.let { if (!isOn(it)) store(it).edit().putBoolean("on", true).apply() }
                    }
                    main.post(look)
                }
                await(fields["v"])
                json(JSONObject().put("v", stamp).put("typing", typing).put("field", fieldNo).put("secret", secret)
                    .put("pages", JSONObject(pages)).put("notes", org.json.JSONArray(notes.map { org.json.JSONArray(listOf(it.first, it.second)) })).toString())
            }
            else -> null
        }

        /** Looks whether a text field is open, but only while a phone is asking. */
        private val look = object : Runnable {
            private var seen: String? = null

            override fun run() {
                val activity = front.get()
                val was = typing
                val own = TvKeyboard.field
                secret = own?.secret == true
                typing = own != null || activity != null && runCatching { keyboard(activity).isAcceptingText }.getOrDefault(false)
                // Another field than before: what was written for the last one must not land in this one.
                if (typing && activity != null) {
                    val now = own?.no?.toString() ?: fieldNow(activity)
                    if (now != null && now != seen) {
                        if (seen != null) fieldNo++
                        seen = now
                    }
                } else seen = null
                // Once, when the field opens: asked again and again, a Fire TV closed the field as well.
                if (own == null && typing && !was && activity != null) runCatching { keyboard(activity).hideSoftInputFromWindow(window(activity).windowToken, 0) }
                if (activity != null && SystemClock.elapsedRealtime() - asked < 5_000) main.postDelayed(this, 250) else {
                    looking = false
                    connected = false
                }
            }
        }
    }

    private fun keyboard(activity: Activity) = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private val KEYS = mapOf(
        "up" to KeyEvent.KEYCODE_DPAD_UP, "down" to KeyEvent.KEYCODE_DPAD_DOWN, "left" to KeyEvent.KEYCODE_DPAD_LEFT, "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
        "ok" to KeyEvent.KEYCODE_DPAD_CENTER, "back" to KeyEvent.KEYCODE_BACK, "enter" to KeyEvent.KEYCODE_ENTER, "del" to KeyEvent.KEYCODE_DEL,
        "play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "rewind" to KeyEvent.KEYCODE_MEDIA_REWIND, "forward" to KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    )

    private fun press(name: String) {
        val activity = front.get() ?: return
        when (name) {
            "louder", "quieter" -> runCatching {
                (activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                    .adjustStreamVolume(AudioManager.STREAM_MUSIC, if (name == "louder") AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            }
            "hold" -> {
                val since = SystemClock.uptimeMillis()
                val view = window(activity)
                view.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, since)
                main.postDelayed({ view.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, since, repeat = 1, flags = KeyEvent.FLAG_LONG_PRESS) }, 520)
                main.postDelayed({ view.key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, since) }, 700)
            }
            else -> {
                val view = window(activity)
                // The keyboard on the TV goes first, as with the real remote.
                if (name == "back" && runCatching { keyboard(activity).hideSoftInputFromWindow(view.windowToken, 0) }.getOrDefault(false)) return
                view.tap(KEYS[name] ?: return)
            }
        }
    }

    /** Tells the open text field from the others: which view, what kind of text, and where it is on the screen. */
    private fun fieldNow(activity: Activity): String? = runCatching {
        val view = window(activity).findFocus() ?: return null
        val info = android.view.inputmethod.EditorInfo()
        view.onCreateInputConnection(info) ?: return null
        val spot = android.graphics.Rect().also { view.getFocusedRect(it) }
        "${System.identityHashCode(view)}|${info.inputType}|${info.imeOptions}|${spot.left},${spot.top}"
    }.getOrNull()

    /** What stands in the open text field becomes [text]. */
    private fun write(text: String) {
        // An iPhone puts a space beside what is pasted; no password, address or login begins or ends with one.
        TvKeyboard.field?.let { return it.replace(if (it.secret || it.address) text.trim() else text) }
        val activity = front.get() ?: return
        if (!keyboard(activity).isAcceptingText) return
        val view = window(activity)
        // Straight into the field, all in one go. Keys and the clipboard came one after the other, and with fast typing they got mixed up.
        val field = view.findFocus()
        val into = runCatching { field?.onCreateInputConnection(android.view.inputmethod.EditorInfo()) }.getOrNull()
        val before = into?.let { runCatching { it.getTextBeforeCursor(4_000, 0) }.getOrNull() }
        if (into != null && before != null) {
            val done = runCatching {
                into.beginBatchEdit()
                into.finishComposingText()
                val marked = into.getSelectedText(0)?.length ?: 0
                val after = into.getTextAfterCursor(4_000, 0)?.length ?: 0
                if (marked > 0) into.commitText("", 1)
                into.deleteSurroundingText(before.length, after)
                into.commitText(text, 1).also { into.endBatchEdit() }
            }.getOrDefault(false)
            if (done) return
        }
        view.tap(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        if (text.isEmpty()) return view.tap(KeyEvent.KEYCODE_DEL)
        // Pasted, because single keys know no umlauts and no emojis.
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(LABEL, text)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        runCatching { clipboard.setPrimaryClip(clip) }.onFailure { return }
        view.tap(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        // Nothing of it stays behind.
        main.removeCallbacksAndMessages(LABEL)
        main.postAtTime({
            runCatching {
                if (clipboard.primaryClipDescription?.label == LABEL) {
                    if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                }
            }
        }, LABEL, SystemClock.uptimeMillis() + 1_500)
    }

    private const val LABEL = "4RCHI0S"
    private val PAGES = setOf("setup", "home")

    /** The window in front: the app itself or a dialog above it. */
    private fun window(activity: Activity): View = runCatching { windows().lastOrNull { it.hasWindowFocus() } }.getOrNull() ?: activity.window.decorView

    @Suppress("PrivateApi")
    private fun windows(): List<View> {
        if (Build.VERSION.SDK_INT >= 29) return android.view.inspector.WindowInspector.getGlobalWindowViews()
        val type = Class.forName("android.view.WindowManagerGlobal")
        val global = type.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val names = type.getMethod("getViewRootNames").invoke(global) as Array<String>
        val root = type.getMethod("getRootView", String::class.java)
        return names.mapNotNull { root.invoke(global, it) as? View }
    }

    private fun View.tap(code: Int, meta: Int = 0) {
        val since = SystemClock.uptimeMillis()
        key(KeyEvent.ACTION_DOWN, code, since, meta)
        key(KeyEvent.ACTION_UP, code, since, meta)
    }

    private fun View.key(action: Int, code: Int, since: Long, meta: Int = 0, repeat: Int = 0, flags: Int = 0) {
        val source = if (meta != 0) InputDevice.SOURCE_KEYBOARD else InputDevice.SOURCE_DPAD or InputDevice.SOURCE_KEYBOARD
        val event = KeyEvent(since, SystemClock.uptimeMillis(), action, code, repeat, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags or KeyEvent.FLAG_FROM_SYSTEM, source)
        runCatching { dispatchKeyEvent(event) }
    }
}
