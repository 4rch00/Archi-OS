package com.nuvio.app.music

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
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

    /** True when [data] has music this device has not taken in, so an otherwise unchanged copy still has to be read. */
    fun needsFirstRead(data: JsonObject): Boolean

    /** The music entries for a merged setup, combined from both sides; empty when neither has any. */
    fun combined(merged: JsonObject, local: JsonObject, remote: JsonObject): Map<String, JsonElement?>

    /** The Nuvio account signed in now: another account's music is never mixed into this one's. */
    fun useNuvioAccount(userId: String)
}
