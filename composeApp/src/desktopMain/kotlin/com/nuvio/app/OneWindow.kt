package com.nuvio.app

import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

/** The app runs only once: opened a second time, the window that is already there comes to the front. */
internal object OneWindow {
    private var lock: FileLock? = null
    @Volatile var onAgain: (List<String>) -> Unit = {}

    private val folder: Path by lazy {
        val home = Path.of(System.getProperty("user.home").orEmpty())
        val base = if (System.getProperty("os.name").orEmpty().startsWith("Windows")) System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { Path.of(it) } ?: home.resolve("AppData/Local") else home.resolve(".cache")
        base.resolve("ArchiOS-run").also { Files.createDirectories(it) }
    }

    /** False: another one is open and has been told. When in doubt the app starts. */
    fun claim(args: Array<String>): Boolean = runCatching {
        val file = RandomAccessFile(folder.resolve("one.lock").toFile(), "rw").channel
        // After a restart of its own the one before may still be closing.
        val until = System.currentTimeMillis() + 12_000
        while (true) {
            lock = file.tryLock()
            if (lock != null) break
            if (tell(args)) return false
            if (System.currentTimeMillis() > until) return@runCatching true
            Thread.sleep(250)
        }
        listen()
        true
    }.getOrDefault(true)

    /** Before the app starts itself anew: from now on it no longer answers. */
    @Volatile var leaving = false

    private fun tell(args: Array<String>): Boolean = runCatching {
        val port = Files.readString(folder.resolve("one.port")).trim().toInt()
        Socket(InetAddress.getLoopbackAddress(), port).use { s ->
            s.soTimeout = 1_500
            s.getOutputStream().apply { write((args.joinToString("\u0001") + "\n").toByteArray()); flush() }
            s.getInputStream().read() == 'o'.code
        }
    }.getOrDefault(false)

    private fun listen() {
        val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        Files.writeString(folder.resolve("one.port"), server.localPort.toString())
        thread(isDaemon = true, name = "one-window") {
            while (true) runCatching {
                server.accept().use { s ->
                    s.soTimeout = 1_500
                    val said = s.getInputStream().bufferedReader().readLine().orEmpty().take(4_000)
                    if (leaving) return@use
                    s.getOutputStream().apply { write('o'.code); flush() }
                    onAgain(said.split('\u0001').filter { it.isNotEmpty() })
                }
            }
        }
    }

    /** Closes for good, even when something hangs while tidying up. */
    fun quit(): Nothing {
        thread(isDaemon = true, name = "quit") { Thread.sleep(2_500); Runtime.getRuntime().halt(0) }
        kotlin.system.exitProcess(0)
    }
}
