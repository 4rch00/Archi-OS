package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The arithmetic of tapping lyrics out by hand, kept apart from the screen so it can be tested. */
internal object LyricsTapMath {
    /**
     * A finger lands a little after the singer starts: it hears the word, decides, and presses. Taking this off the
     * position puts the line on the word instead of just behind it, and a line that shows a touch early reads better
     * than one that shows late.
     */
    const val TapLatencyMs = 180L

    /** Two taps closer than this are one line's double press, not two lines. */
    const val MinGapMs = 80L

    /** The time to keep for a tap made at [positionMs] when the line before it was stamped [previousMs]. */
    fun stamp(positionMs: Long, previousMs: Long?): Long {
        val base = (positionMs - TapLatencyMs).coerceAtLeast(0L)
        return if (previousMs == null) base else maxOf(base, previousMs + MinGapMs)
    }

    /** The lyric lines for [texts] once each has the time it was tapped at; lines past the last tap are left out. */
    fun toLines(texts: List<String>, times: List<Long>): List<LyricLine> =
        texts.zip(times).map { (text, time) -> LyricLine(timeMs = time, text = text) }

    /** How a stamp reads on the page, as 1:05.3. */
    fun clock(ms: Long): String {
        val tenths = (ms.coerceAtLeast(0L) / 100L)
        val minutes = tenths / 600
        val seconds = (tenths / 10) % 60
        return "$minutes:${seconds.toString().padStart(2, '0')}.${tenths % 10}"
    }
}

/**
 * Lyrics the listener tapped out for a song, kept on the phone. When a song has some, they are its lyrics, ahead of
 * every provider: the listener made them for this very recording.
 */
object MusicLyricsTapStore {
    private const val PrefsName = "music_lyrics_taps"

    private var prefs: SharedPreferences? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val changes = MutableStateFlow(0)

    /** Goes up on every save or removal, so a screen can read again whether the song has saved timing. */
    val revision: StateFlow<Int> = changes.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
    }

    fun has(songId: String): Boolean = prefs?.contains(songId) == true

    fun get(songId: String): List<LyricLine>? =
        prefs?.getString(songId, null)?.let(::decode)

    @Synchronized
    fun save(songId: String, lines: List<LyricLine>) {
        prefs?.edit()?.putString(songId, encode(lines))?.apply()
        changes.value += 1
    }

    @Synchronized
    fun clear(songId: String) {
        prefs?.edit()?.remove(songId)?.apply()
        changes.value += 1
    }

    internal fun encode(lines: List<LyricLine>): String = buildJsonArray {
        lines.forEach { line ->
            add(buildJsonObject {
                put("t", line.timeMs)
                put("x", line.text)
            })
        }
    }.toString()

    /** The lines in [raw], or null when it is not a list of timed lines. */
    internal fun decode(raw: String): List<LyricLine>? = runCatching {
        val rows: JsonArray = json.parseToJsonElement(raw).jsonArray
        rows.map { element ->
            val row: JsonObject = element.jsonObject
            LyricLine(
                timeMs = row["t"]?.jsonPrimitive?.longOrNull ?: error("no time"),
                text = (row["x"] as? JsonPrimitive)?.contentOrNull ?: error("no text"),
            )
        }.takeIf { it.isNotEmpty() }
    }.getOrNull()
}
