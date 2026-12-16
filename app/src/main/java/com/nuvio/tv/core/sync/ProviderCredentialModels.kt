package com.nuvio.tv.core.sync

import com.nuvio.tv.data.remote.supabase.SupabaseProviderCredential
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal object ProviderCredentialIds {
    const val MDBLIST = "mdblist"
    const val ANIMESKIP = "animeskip"
    const val GEMINI = "gemini"

    fun debrid(providerId: String): String = "debrid:$providerId"
}

internal data class ProviderCredentialValue(
    val provider: String,
    val field: String,
    val value: String
) {
    fun credentialJson() = buildJsonObject {
        put(field, value.trim())
    }
}

internal data class ProviderCredentialSnapshot(
    val profileId: Int,
    val values: List<ProviderCredentialValue>
) {
    init {
        require(values.map(ProviderCredentialValue::provider).distinct().size == values.size)
    }

    fun mergeRemote(rows: List<SupabaseProviderCredential>): ProviderCredentialSnapshot {
        val remoteByProvider = rows.associateBy { it.provider.lowercase() }
        return copy(
            values = values.map { local ->
                val remote = remoteByProvider[local.provider] ?: return@map local
                val element = remote.credentialJson[local.field] as? JsonPrimitive
                    ?: error("Invalid credential payload for ${local.provider}")
                val value = element.contentOrNull
                    ?: error("Invalid credential value for ${local.provider}")
                local.copy(value = value.trim())
            }
        )
    }
}

/**
 * Credentials the server knows about. The Gemini key is device-local: the backend rejects
 * the "gemini" provider, which failed the whole seed/push RPC on every launch.
 */
internal fun isServerCredential(provider: String): Boolean =
    !provider.equals(ProviderCredentialIds.GEMINI, ignoreCase = true)

internal fun shouldSeedProviderCredentials(
    snapshot: ProviderCredentialSnapshot,
    rows: List<SupabaseProviderCredential>
): Boolean {
    val remoteProviders = rows.mapTo(mutableSetOf()) { row -> row.provider.lowercase() }
    return snapshot.values.any { credential ->
        isServerCredential(credential.provider) && credential.provider.lowercase() !in remoteProviders
    }
}

/** Log-safe error text: Supabase exceptions embed request headers (including the access token). */
internal fun sanitizeSyncError(error: Throwable): String {
    val raw = error.message ?: error.javaClass.simpleName
    val cut = raw.indexOf("\nHeaders:")
    val text = (if (cut >= 0) raw.substring(0, cut) else raw).lineSequence().firstOrNull().orEmpty()
    return "${error.javaClass.simpleName}: ${text.take(300)}"
}
