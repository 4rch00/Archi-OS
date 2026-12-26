package com.nuvio.app.features.home

import com.nuvio.app.core.storage.AppFileCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One row of the start page as it looked last time. */
@Serializable
internal data class RememberedRow(
    val key: String,
    val items: List<MetaPreview>,
    val availableItemCount: Int,
    val hasMore: Boolean,
)

@Serializable
internal data class RememberedHome(
    val rows: List<RememberedRow> = emptyList(),
    val hero: List<MetaPreview> = emptyList(),
)

/** Keeps the last start page of each profile, so it is there at once on the next start. */
internal object HomeMemory {
    private const val MAX_ROWS = 60
    private const val MAX_ITEMS = 24

    private val json = Json {
        ignoreUnknownKeys = true
        allowSpecialFloatingPointValues = true
    }

    private fun path(profileId: Int) = "home/$profileId.json"

    fun load(profileId: Int): RememberedHome? = runCatching {
        AppFileCache.read(path(profileId))?.takeIf(String::isNotBlank)?.let(::decode)
    }.getOrNull()

    fun save(profileId: Int, home: RememberedHome) {
        runCatching { AppFileCache.write(path(profileId), encode(home)) }
    }

    fun encode(home: RememberedHome): String = json.encodeToString(
        RememberedHome.serializer(),
        home.copy(rows = home.rows.take(MAX_ROWS).map { row -> row.copy(items = row.items.take(MAX_ITEMS)) }),
    )

    fun decode(text: String): RememberedHome = json.decodeFromString(RememberedHome.serializer(), text)
}
