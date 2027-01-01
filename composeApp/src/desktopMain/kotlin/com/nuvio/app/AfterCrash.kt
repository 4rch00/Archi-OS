package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.WindowExceptionHandler
import com.nuvio.app.features.settings.restartWindowsApp
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A mistake in the window is written down, without one window of error after the other: most of them are over at once and
 * the app goes on. Only when they do not stop, the picture is gone, and the app opens itself anew. Twice within two
 * minutes it says so and closes, so it never goes round and round.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal object AfterCrash {
    private const val TOO_MANY = 25
    private val times = ArrayDeque<Long>()
    private val once = AtomicBoolean(false)
    private val windows = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true) && !System.getProperty("os.name").orEmpty().contains("darwin", ignoreCase = true)
    private val folder get() = if (windows) File("C:/ProgramData/4RCHI0S") else File(System.getProperty("java.io.tmpdir"))

    /** The first one is the reason, what comes after it only its consequences: a few are kept, one below the other. */
    @Synchronized
    fun note(where: String, error: Throwable) {
        runCatching {
            val file = File(folder, "letzter-fehler.txt")
            val before = if (file.isFile && System.currentTimeMillis() - file.lastModified() < 3_600_000) file.readText().takeLast(60_000) else ""
            val memory = Runtime.getRuntime().run { "${(totalMemory() - freeMemory()) / 1_048_576} of ${maxMemory() / 1_048_576} MB" }
            file.writeText("$before\n== ${java.time.LocalDateTime.now()} $where, memory $memory\n${clean(error.stackTraceToString()).take(20_000)}\n")
        }
    }

    /** Addresses may hold a sign-in: of them only the server stays. */
    internal fun clean(text: String): String = text.replace(Regex("(https?://)(?:[^/@\\s]*@)?([^/\\s?]+)[^\\s]*")) { it.groupValues[1] + it.groupValues[2] + "/…" }

    val handler = WindowExceptionHandler { error ->
        val now = System.nanoTime() / 1_000_000
        val many = synchronized(times) {
            times += now
            while (times.first() < now - 10_000) times.removeFirst()
            times.size
        }
        // The first ones say why; a picture that fails again and again would only fill the disk.
        if (many <= 5) note("window", error)
        if (many >= TOO_MANY && once.compareAndSet(false, true)) thread(isDaemon = false, name = "after-crash") {
            val mark = File(folder, "neustart")
            val again = runCatching { System.currentTimeMillis() - mark.lastModified() < 120_000 }.getOrDefault(false)
            runCatching { mark.writeText("") }
            if (windows && !again) restartWindowsApp()
            else {
                javax.swing.JOptionPane.showMessageDialog(null, "4RCHI0S musste beendet werden. Bitte öffne es noch einmal.\nDer Grund steht in ${File(folder, "letzter-fehler.txt").path}", "4RCHI0S", javax.swing.JOptionPane.INFORMATION_MESSAGE)
                OneWindow.leaving = true
                Runtime.getRuntime().halt(1)
            }
        }
    }
}

/** A mistake in the work beside a page is written down and costs only that piece of work, never the whole app. */
private suspend fun guarded(block: suspend CoroutineScope.() -> Unit, scope: CoroutineScope) {
    try {
        scope.block()
    } catch (over: CancellationException) {
        throw over
    } catch (error: Throwable) {
        AfterCrash.note("beside a page", error)
    }
}

/** Stands in for LaunchedEffect on pages that deal with lists and servers of others. */
@Composable
internal fun SafeEffect(vararg keys: Any?, block: suspend CoroutineScope.() -> Unit) = LaunchedEffect(*keys) { guarded(block, this) }

/** Stands in for launch in the scope of a page. */
internal fun CoroutineScope.launchSafely(context: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> Unit): Job = launch(context) { guarded(block, this) }
