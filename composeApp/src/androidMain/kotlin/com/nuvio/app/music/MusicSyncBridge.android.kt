package com.nuvio.app.music

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

internal actual object MusicSyncBridge {
    private fun context() = MusicPrefs.applicationContext()

    actual val keys: Set<String> = MusicLibrarySync.KEYS + MusicAddonsSync.KEY

    actual val changes: Flow<Unit> = merge(
        MusicLibrary.liked.drop(1).map { },
        MusicLibrary.playlists.drop(1).map { },
        MusicSaved.albums.drop(1).map { },
        MusicSaved.artists.drop(1).map { },
        MusicTasteSignals.revision.drop(1).map { },
        MusicLibrarySync.changes.drop(1).map { },
        MusicAddonRegistry.edits.drop(1).map { },
    )

    actual suspend fun removedSourceIds(): Set<String> {
        val ctx = context() ?: return emptySet()
        return runCatching {
            MusicLibrary.init(ctx)
            MusicLibrary.backupRemovedIds()
        }.getOrDefault(emptySet()) + runCatching { MusicAddonsSync.removedIds(ctx) }.getOrDefault(emptySet())
    }

    actual suspend fun forgetRemovedSources(ids: Set<String>) {
        if (ids.isEmpty()) return
        runCatching { MusicLibrary.forgetBackupRemoved(ids) }
        context()?.let { ctx -> runCatching { MusicAddonsSync.forgetRemoved(ctx, ids) } }
    }

    actual suspend fun exportForSync(): Map<String, JsonObject> {
        val ctx = context() ?: return emptyMap()
        val library = runCatching { MusicLibrarySync.export(ctx) }.getOrDefault(emptyMap())
        val addons = runCatching { mapOf(MusicAddonsSync.KEY to MusicAddonsSync.export(ctx)) }.getOrDefault(emptyMap())
        return (library + addons).mapValues { (_, value) ->
            Json.parseToJsonElement(value.toString()) as? JsonObject ?: JsonObject(emptyMap())
        }
    }

    actual fun hasMusic(data: JsonObject?): Boolean {
        if (data == null) return false
        return runCatching { MusicLibrarySync.hasMusic(JSONObject(data.toString())) }.getOrDefault(false)
    }

    actual suspend fun importFromSync(data: JsonObject): Boolean {
        val ctx = context() ?: return false
        val setup = musicOf(data)
        val library = runCatching { MusicLibrarySync.import(ctx, setup) }.getOrDefault(false)
        val addons = runCatching { MusicAddonsSync.import(ctx, setup) }.getOrDefault(false)
        return library || addons
    }

    actual fun needsFirstRead(data: JsonObject): Boolean {
        val ctx = context() ?: return false
        return runCatching { MusicLibrarySync.needsFirstRead(ctx, musicOf(data)) }.getOrDefault(false)
    }

    actual fun combined(merged: JsonObject, local: JsonObject, remote: JsonObject): Map<String, JsonElement?> {
        if (MusicLibrarySync.KEYS.none { it in local || it in remote || it in merged }) return emptyMap()
        return runCatching {
            val out = musicOf(merged)
            MusicLibrarySync.combine(out, musicOf(local), musicOf(remote))
            MusicLibrarySync.KEYS.associateWith { key -> out.optJSONObject(key)?.let { Json.parseToJsonElement(it.toString()) } }
        }.getOrDefault(emptyMap())
    }

    actual fun useNuvioAccount(userId: String) {
        context()?.let { MusicLibrarySync.useNuvioAccount(it, userId) }
    }

    /** Only the music entries of a setup, for the Android code that reads `org.json`. */
    private fun musicOf(data: JsonObject): JSONObject = JSONObject(JsonObject(data.filterKeys { it in keys }).toString())
}
