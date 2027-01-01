package com.nuvio.app.features.remote

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.games.GameHttp
import com.nuvio.app.features.games.GameLogo
import com.nuvio.app.features.games.start
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.MouseInfo
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.util.prefs.Preferences
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * The phone as touchpad and keyboard for this app on the PC: only in the home network, only with the
 * scanned code, and only while one of the app's own windows is in front. The pointer stays inside it.
 */
internal object PhoneRemote {
    private val store: Preferences by lazy { Preferences.userRoot().node("archios/remote") }
    private var server: Server? = null

    /** What the code on the screen leads to; null while it is off. */
    var address by mutableStateOf<String?>(null)
        private set

    fun startIfOn() {
        if (runCatching { store.getBoolean("on", false) }.getOrDefault(false)) open()
    }

    /** Asked for from the phone of whoever leads a game: on without anybody going to the settings. */
    fun offer(): String? {
        open()
        return synchronized(this) { server }?.address
    }

    fun setOn(on: Boolean) {
        runCatching {
            store.putBoolean("on", on)
            // A new code every time it is switched on: phones from before are out.
            if (!on) store.remove("code")
        }
        if (on) open() else close()
    }

    @Synchronized
    private fun open() {
        if (server != null) return
        val code = runCatching { store.get("code", null) }.getOrNull() ?: (GameHttp.newCode() + GameHttp.newCode() + GameHttp.newCode()).also { runCatching { store.put("code", it) } }
        val words = mapOf(
            "game" to tr("Back to the game"), "type" to tr("Type here"), "hint" to tr("Text appears on the PC as you write."), "field" to tr("The TV is waiting for text."), "back" to tr("Back"),
            "home" to tr("Full screen"), "menu" to "", "touch" to tr("Move here with one finger, tap to click, scroll with two"), "on" to tr("Connected"), "off" to tr("Not connected"),
        )
        val made = runCatching { Server(code, words).start() }.getOrNull() ?: return
        server = made
        // Asking for the network adapters takes a while on some computers.
        thread(isDaemon = true, name = "phone-remote") { val at = made.address; SwingUtilities.invokeLater { if (server === made) address = at } }
    }

    @Synchronized
    private fun close() {
        server?.stop()
        server = null
        address = null
    }

    private class Server(code: String, words: Map<String, String>) : GameHttp(code, listOf(8795, 8796, 8797)) {
        override val page: String = RemotePage.of(words, pointer = true)
        override val logo get() = GameLogo.QUIZ
        @Volatile private var typing = false
        @Volatile private var asked = 0L
        @Volatile private var looking = false
        override val stamp: String get() = if (typing) "t" else "n"

        override fun handle(post: Boolean, what: String, fields: Map<String, String>): Reply? = when {
            post && what == "key" -> done(true).also { SwingUtilities.invokeLater { press(fields["k"].orEmpty()) } }
            post && what == "text" -> done(true).also { SwingUtilities.invokeLater { write(fields["t"].orEmpty().take(2_000)) } }
            post && what == "move" -> done(true).also { SwingUtilities.invokeLater { move(fields["x"]?.toDoubleOrNull() ?: 0.0, fields["y"]?.toDoubleOrNull() ?: 0.0) } }
            post && what == "scroll" -> done(true).also { SwingUtilities.invokeLater { scroll(fields["y"]?.toDoubleOrNull() ?: 0.0) } }
            what == "state" -> {
                asked = System.nanoTime()
                look()
                await(fields["v"])
                json("{\"v\":\"$stamp\",\"typing\":$typing,\"secret\":false}")
            }
            else -> null
        }

        /** Looks whether a text field is open, but only while a phone is asking. */
        private fun look() {
            if (looking) return
            looking = true
            thread(isDaemon = true, name = "phone-remote-look") {
                try {
                    while (System.nanoTime() - asked < 5_000_000_000L) {
                        SwingUtilities.invokeLater { typing = front() != null && runCatching { target()?.inputMethodRequests != null }.getOrDefault(false) }
                        Thread.sleep(250)
                    }
                } finally {
                    looking = false
                }
            }
        }
    }

    private val robot: Robot? by lazy { runCatching { Robot() }.getOrNull() }
    private var restX = 0.0
    private var restY = 0.0
    private var restScroll = 0.0

    private fun front(): Window? = Window.getWindows().firstOrNull { it.isShowing && it.isActive }
    private fun target(): Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner

    private fun move(x: Double, y: Double) {
        val bounds = front()?.bounds ?: return
        val at = MouseInfo.getPointerInfo()?.location ?: return
        val toX = at.x + x.coerceIn(-900.0, 900.0) + restX
        val toY = at.y + y.coerceIn(-900.0, 900.0) + restY
        restX = toX - toX.toInt()
        restY = toY - toY.toInt()
        robot?.mouseMove(toX.toInt().coerceIn(bounds.x + 1, bounds.x + bounds.width - 2), toY.toInt().coerceIn(bounds.y + 1, bounds.y + bounds.height - 2))
    }

    private fun scroll(y: Double) {
        if (front() == null) return
        restScroll -= y / 22
        val steps = restScroll.toInt()
        restScroll -= steps
        if (steps != 0) robot?.mouseWheel(steps.coerceIn(-12, 12))
    }

    private fun click(button: Int) {
        val bounds = front()?.bounds ?: return
        // Only inside the own window.
        if (MouseInfo.getPointerInfo()?.location?.let(bounds::contains) != true) return
        robot?.mousePress(button)
        robot?.mouseRelease(button)
    }

    private fun press(name: String) {
        when (name) {
            "louder", "quieter" -> volume(if (name == "louder") 0xAF else 0xAE)
            "click" -> click(InputEvent.BUTTON1_DOWN_MASK)
            "right-click" -> click(InputEvent.BUTTON3_DOWN_MASK)
            "full" -> if (front() != null) toggleDesktopAppFullscreen()
            "back" -> tap(KeyEvent.VK_ESCAPE)
            "enter" -> tap(KeyEvent.VK_ENTER, typed = '\n')
            "play" -> tap(KeyEvent.VK_SPACE, typed = ' ')
            "rewind" -> tap(KeyEvent.VK_LEFT)
            "forward" -> tap(KeyEvent.VK_RIGHT)
        }
    }

    /** Windows' own volume keys. */
    private fun volume(key: Int) {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return
        runCatching {
            val event = com.sun.jna.Function.getFunction("user32", "keybd_event")
            event.invokeVoid(arrayOf<Any>(key.toByte(), 0.toByte(), 0, com.sun.jna.Pointer.NULL ?: 0L))
            event.invokeVoid(arrayOf<Any>(key.toByte(), 0.toByte(), 2, com.sun.jna.Pointer.NULL ?: 0L))
        }
    }

    /** What stands in the open text field becomes [text]. */
    private fun write(text: String) {
        val field = target()?.takeIf { front() != null && it.inputMethodRequests != null } ?: return
        tap(KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK)
        if (text.isEmpty()) return tap(KeyEvent.VK_DELETE)
        text.filter { !it.isISOControl() }.forEach { field.dispatchEvent(KeyEvent(field, KeyEvent.KEY_TYPED, System.currentTimeMillis(), 0, KeyEvent.VK_UNDEFINED, it)) }
    }

    private fun tap(code: Int, mask: Int = 0, typed: Char = KeyEvent.CHAR_UNDEFINED) {
        val to = target()?.takeIf { front() != null } ?: return
        val now = System.currentTimeMillis()
        to.dispatchEvent(KeyEvent(to, KeyEvent.KEY_PRESSED, now, mask, code, typed))
        if (typed == ' ') to.dispatchEvent(KeyEvent(to, KeyEvent.KEY_TYPED, now, mask, KeyEvent.VK_UNDEFINED, typed))
        to.dispatchEvent(KeyEvent(to, KeyEvent.KEY_RELEASED, now, mask, code, typed))
    }
}
