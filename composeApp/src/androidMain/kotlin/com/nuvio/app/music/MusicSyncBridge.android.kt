package com.nuvio.app.music

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

internal actual object MusicSyncBridge {
    private fun context() = MusicPrefs.applicationContext()

    actual val keys: Set<String> = MusicLibrarySync.KEYS

    actual val changes: Flow<Unit> = merge(
        MusicLibrary.liked.drop(1).map { },
        MusicLibrary.playlists.drop(1).map { },
    )

    actual suspend fun removedSourceIds(): Set<String> {
        val ctx = context() ?: return emptySet()
        return runCatching {
            MusicLibrary.init(ctx)
            MusicLibrary.backupRemovedIds()
        }.getOrDefault(emptySet())
    }

    actual suspend fun forgetRemovedSources(ids: Set<String>) {
        if (ids.isEmpty()) return
        runCatching { MusicLibrary.forgetBackupRemoved(ids) }
    }

    actual suspend fun exportForSync(): Map<String, JsonObject> {
        val ctx = context() ?: return emptyMap()
        return runCatching {
            MusicLibrarySync.export(ctx).mapValues { (_, value) ->
                Json.parseToJsonElement(value.toString()) as? JsonObject ?: JsonObject(emptyMap())
            }
        }.getOrDefault(emptyMap())
    }

    actual fun hasMusic(data: JsonObject?): Boolean {
        if (data == null) return false
        return runCatching { MusicLibrarySync.hasMusic(JSONObject(data.toString())) }.getOrDefault(false)
    }

    actual suspend fun importFromSync(data: JsonObject): Boolean {
        val ctx = context() ?: return false
        return runCatching { MusicLibrarySync.import(ctx, JSONObject(data.toString())) }.getOrDefault(false)
    }
}
