package com.nuvio.app.features.games

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay

/** What all games share: who plays, and the address the phones know. */
internal object GamePlayers {
    private var open: PlayerBook? = null

    @Synchronized
    fun book(memory: QuizMemory): PlayerBook = open ?: PlayerBook(
        // Tabs and line breaks do not survive every place things are kept in.
        saved = memory.get("players")?.let { runCatching { String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8) }.getOrNull() },
        device = lasting(memory, "device", 12),
        onSave = { memory.put("players", java.util.Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8))) },
    ).also { open = it }

    /** For whoever plays on this device itself. */
    fun ownKey(memory: QuizMemory): String = lasting(memory, "own", 24)

    /** Always the same address, so a page still open on a phone finds its way back, also another day and to another game. */
    fun roomCode(memory: QuizMemory): String =
        memory.get("room")?.takeIf { Regex("[a-z0-9]{5}").matches(it) } ?: GameHttp.newCode().also { memory.put("room", it) }

    private fun lasting(memory: QuizMemory, key: String, length: Int): String =
        memory.get(key)?.takeIf { Regex("[a-z0-9]{$length}").matches(it) } ?: (1..length).map { CHARS[java.security.SecureRandom().nextInt(CHARS.length)] }.joinToString("").also { memory.put(key, it) }

    private const val CHARS = "abcdefghijkmnpqrstuvwxyz23456789"
}

/** The same players on every device of the account. Without an account, or offline, everything stays here. */
@Composable
internal fun KeepPlayersTogether(book: PlayerBook) {
    val shared = rememberSharedPlayers()
    LaunchedEffect(book, shared) {
        var known: String? = null
        while (true) {
            if (book.text() != known) {
                // Null: could not be read, so nothing is written over it either.
                val there = runCatching { shared.load() }.getOrNull()
                if (there != null) {
                    book.learn(there)
                    val all = book.text()
                    if (all == there || runCatching { shared.save(all) }.getOrDefault(false)) known = all
                }
            }
            delay(20_000)
        }
    }
}

internal interface SharedPlayers {
    /** Empty when nothing is there yet; null when it is not known. */
    suspend fun load(): String?
    suspend fun save(text: String): Boolean
}
