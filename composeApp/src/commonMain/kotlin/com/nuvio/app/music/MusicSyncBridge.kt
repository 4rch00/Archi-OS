package com.nuvio.app.music

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

/**
 * Bridge between the shared Live TV sync code and the Android-only Music library sync.
 * Music for this Android update lives in androidMain, so the shared code reaches its sync
 * entry points through this small platform bridge.
 */
internal expect object MusicSyncBridge {
    val keys: Set<String>
    val changes: Flow<Unit>
    suspend fun removedSourceIds(): Set<String>
    suspend fun forgetRemovedSources(ids: Set<String>)
    suspend fun exportForSync(): Map<String, JsonObject>
    fun hasMusic(data: JsonObject?): Boolean
    suspend fun importFromSync(data: JsonObject): Boolean
}
