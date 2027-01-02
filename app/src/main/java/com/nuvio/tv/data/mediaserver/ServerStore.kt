package com.nuvio.tv.data.mediaserver

import android.content.Context
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.Serializable

interface ServerPersistence {
    fun read(profileId: Int): String?
    fun write(profileId: Int, value: String?)
    fun clear()
}

@Serializable
data class StoredServers(
    val connections: List<ServerConnection> = emptyList(),
    val tokens: Map<String, String> = emptyMap(),
    val pendingPush: Boolean = false,
    val syncedKeys: List<String>? = null,
    /** Servers of the main profile this one already got; one that was removed here does not come back. */
    val taken: List<String> = emptyList(),
    /** From before 0.6.13: where the account's sign-in had taken the place of this one's. */
    val earlier: Map<String, List<String>> = emptyMap()
) {
    override fun toString(): String = "StoredServers(connections=${connections.size})"
}

@Singleton
class AndroidServerPersistence @Inject constructor(
    @ApplicationContext context: Context
) : ServerPersistence {
    private val preferences = ProtectedProfilePreferences(context, "media_servers", "com.nuvio.tv.mediaservers.v1")

    override fun read(profileId: Int): String? = preferences.read(profileId)
    override fun write(profileId: Int, value: String?) = preferences.write(profileId, value)
    override fun clear() = preferences.clear()
}
