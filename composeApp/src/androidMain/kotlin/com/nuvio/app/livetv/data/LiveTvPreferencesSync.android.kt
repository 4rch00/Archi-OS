package com.nuvio.app.livetv.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

private val syncJson = Json { isLenient = true; ignoreUnknownKeys = true }

/**
 * Android `org.json` glue for the shared Live TV preferences: Google Drive and cloud sync still
 * work with `org.json` JSONObjects, so these keep their existing signatures and convert at the
 * boundary to/from the common kotlinx.serialization JSON implementation.
 */
suspend fun LiveTvPreferences.exportForSync(): JSONObject =
    JSONObject(exportForSyncJson().toString())

fun LiveTvPreferences.syncHasSources(data: JSONObject?): Boolean {
    if (data == null) return false
    val json = runCatching { syncJson.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull() ?: return false
    return syncHasSourcesJson(json)
}

suspend fun LiveTvPreferences.importFromSync(data: JSONObject): Set<String> {
    val json = runCatching { syncJson.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull() ?: return emptySet()
    return importFromSyncJson(json)
}

/** `org.json` boundary for the shared [SyncManifest] (used by LiveTvDriveSync.merge). */
internal object AndroidSyncManifest {
    fun entry(keys: Collection<String>, playlistFields: Collection<String>): JSONObject? =
        SyncManifest.entry(keys, playlistFields)?.let { JSONObject(it.toString()) }

    fun parse(data: JSONObject?): SyncManifest.Parsed? {
        val json = data?.let { runCatching { syncJson.parseToJsonElement(it.toString()) as? JsonObject }.getOrNull() } ?: return null
        return SyncManifest.parse(json)
    }
}

/** Kept here while `PictureShape` (which uses Android media3 types in the player folder) is Android-only. */
suspend fun LiveTvPreferences.setPictureShape(key: String, shape: com.nuvio.app.livetv.player.PictureShape) {
    writePictureShape(key, if (shape == com.nuvio.app.livetv.player.PictureShape.AUTO) null else shape.name)
}
