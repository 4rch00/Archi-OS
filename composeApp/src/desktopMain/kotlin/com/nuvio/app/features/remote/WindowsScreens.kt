package com.nuvio.app.features.remote

import com.sun.jna.Function
import com.sun.jna.ptr.IntByReference
import java.awt.GraphicsEnvironment
import java.util.concurrent.TimeUnit

/** What Windows knows about the screens. */
internal object WindowsScreens {
    val isWindows: Boolean = System.getProperty("os.name", "").startsWith("Windows")

    /** How many pictures go out right now, a duplicated one included; Java itself only sees extended ones. */
    fun count(): Int {
        val seen = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.size }.getOrDefault(1)
        if (!isWindows) return seen
        return runCatching {
            val paths = IntByReference()
            val ok = Function.getFunction("user32", "GetDisplayConfigBufferSizes").invokeInt(arrayOf<Any>(ONLY_ACTIVE, paths, IntByReference()))
            if (ok == 0) maxOf(paths.value, seen) else seen
        }.getOrDefault(seen)
    }

    /** Neither the PC nor the picture goes to sleep while somebody watches on the television. */
    fun stayAwake() {
        if (isWindows) runCatching { Function.getFunction("kernel32", "SetThreadExecutionState").invokeInt(arrayOf<Any>(SYSTEM_AND_DISPLAY)) }
    }

    /** Whether this PC can send its picture wirelessly; null: Windows does not say. Takes a moment. */
    fun canSend(): Boolean? = if (!isWindows) false else runCatching {
        val p = ProcessBuilder("netsh", "wlan", "show", "drivers").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader(charset(System.getProperty("native.encoding") ?: "UTF-8")).readText()
        p.waitFor(5, TimeUnit.SECONDS)
        // "Wireless Display Supported: Yes (…)", in German "Drahtlose Anzeige unterstützt: Ja (…)".
        text.lineSequence().firstOrNull { l -> l.contains("wireless display", true) || l.contains("drahtlose anzeige", true) || l.contains("drahtlosanzeige", true) }
            ?.substringAfter(':')?.trim()?.lowercase()?.let { if (it.startsWith("yes") || it.startsWith("ja")) true else if (it.startsWith("no") || it.startsWith("nein")) false else null }
    }.getOrNull()

    private const val ONLY_ACTIVE = 2
    private const val SYSTEM_AND_DISPLAY = 0x3
}
