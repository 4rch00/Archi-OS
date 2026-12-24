package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** How an import ended. */
internal enum class ImportOutcome { DONE, STOPPED, FAILED }

/** The last import of one source: how it ended, when, and how many songs were found of how many. */
internal data class LastImport(
    val source: String,
    val outcome: ImportOutcome,
    val at: Long,
    val matched: Int,
    val total: Int,
)

/**
 * What became of the last import of each source (Spotify, Apple Music, Tidal). It is kept on the device, so the tag
 * on an import's card still says "finished", "stopped" or "failed" after the page was left or the app was closed.
 */
internal object MusicImportHistory {
    private const val PREFS = "music_import_history"
    private const val KEY = "items"

    private val _all = MutableStateFlow<Map<String, LastImport>>(emptyMap())
    val all: StateFlow<Map<String, LastImport>> = _all.asStateFlow()

    private var prefs: SharedPreferences? = null

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        _all.value = decode(store.getString(KEY, null))
    }

    fun record(
        context: Context,
        source: String,
        outcome: ImportOutcome,
        matched: Int = 0,
        total: Int = 0,
        now: Long = System.currentTimeMillis(),
    ) {
        init(context)
        val next = _all.value + (source to LastImport(source, outcome, now, matched.coerceAtLeast(0), total.coerceAtLeast(0)))
        _all.value = next
        prefs?.edit()?.putString(KEY, encode(next))?.apply()
    }

    /** The import that ended most recently, whichever source it was. */
    fun latest(): LastImport? = _all.value.values.maxByOrNull { it.at }

    internal fun encode(items: Map<String, LastImport>): String {
        val array = JSONArray()
        items.values.forEach { item ->
            array.put(
                JSONObject()
                    .put("source", item.source)
                    .put("outcome", item.outcome.name)
                    .put("at", item.at)
                    .put("matched", item.matched)
                    .put("total", item.total)
            )
        }
        return array.toString()
    }

    internal fun decode(raw: String?): Map<String, LastImport> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val array = JSONArray(raw)
            buildMap {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val source = item.optString("source").takeIf { it.isNotBlank() } ?: continue
                    val outcome = runCatching { ImportOutcome.valueOf(item.optString("outcome")) }.getOrNull() ?: continue
                    put(
                        source,
                        LastImport(
                            source = source,
                            outcome = outcome,
                            at = item.optLong("at"),
                            matched = item.optInt("matched"),
                            total = item.optInt("total"),
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }
}
