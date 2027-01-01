package com.nuvio.app.features.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Which streaming service a title is included with, from JustWatch by way of TMDB. Asked only for posters
 * somebody really looks at, a few at a time, and remembered for a week. Without a TMDB key nothing is asked.
 */
internal object PosterServices {
    private class Known(val picture: String, val day: Long)

    var on by mutableStateOf(true)
        private set
    private val known = mutableStateMapOf<String, Known>()
    private val few = Semaphore(3)
    private var region = "DE"
    private var write: (String) -> Unit = {}
    private var unsaved = 0

    /** [saved]: what was remembered, as [write] got it. */
    fun start(region: String, saved: String?, today: Long, write: (String) -> Unit) {
        if (region.length == 2) this.region = region.uppercase()
        val lines = saved.orEmpty().lines()
        on = lines.firstOrNull() != OFF
        if (lines.getOrNull(1) == this.region) lines.drop(2).forEach { line ->
            val (key, picture, day) = line.split('|').takeIf { it.size == 3 } ?: return@forEach
            if (today - (day.toLongOrNull() ?: 0) in 0..DAYS) known[key] = Known(picture, day.toLong())
        }
        this.write = write
    }

    fun change(on: Boolean) {
        this.on = on
        save()
    }

    /** The service's sign, "" for none, null while nobody knows yet. */
    fun sign(key: String): String? = known[key]?.picture

    /** [find]: TMDB's answer for this title. */
    suspend fun look(key: String, today: Long, find: suspend () -> String?) {
        if (key in known) return
        // Scrolled past: nobody needs to know.
        delay(450)
        few.withPermit {
            if (key in known) return
            val picture = read(find() ?: return, region)
            if (known.size >= MOST) known.entries.sortedBy { it.value.day }.take(MOST / 4).forEach { known.remove(it.key) }
            known[key] = Known(picture, today)
            if (++unsaved >= 12) save()
        }
    }

    private fun save() {
        unsaved = 0
        write((listOf(if (on) "on" else OFF, region) + known.map { (key, it) -> "$key|${it.picture}|${it.day}" }).joinToString("\n"))
    }

    /** The first service whose subscription includes it; buying and renting do not count. */
    internal fun read(answer: String, region: String): String = runCatching {
        Json.parseToJsonElement(answer).jsonObject["results"]?.jsonObject?.get(region)?.jsonObject?.get("flatrate")?.jsonArray.orEmpty()
            .map { it.jsonObject }.minByOrNull { it["display_priority"]?.jsonPrimitive?.intOrNull ?: 999 }
            ?.get("logo_path")?.jsonPrimitive?.contentOrNull?.takeIf { Regex("/[A-Za-z0-9._-]+").matches(it) }
    }.getOrNull().orEmpty()

    private const val OFF = "off"
    private const val DAYS = 7L
    private const val MOST = 800
}
