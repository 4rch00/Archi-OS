package com.nuvio.app.features.iptv

import com.nuvio.app.features.iptv.sync.LiveTvSyncLocal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Guides (XMLTV) that aren't tied to one playlist, like the TV app's "EPG sources".
 *
 * Each enabled one is loaded with the playlists. They can be added here or arrive through Live TV
 * sync from a TV; both paths write the same file.
 */
internal data class IptvGuideSource(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
)

internal object IptvGuideSourceStore {
    private val json = Json { ignoreUnknownKeys = true }
    private fun path() = IptvSourceStore.dataDir().resolve("guides.json")

    fun load(): List<IptvGuideSource> = runCatching {
        val file = path()
        if (!Files.isRegularFile(file)) return emptyList()
        json.parseToJsonElement(Files.readString(file)).jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val url = o["url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            IptvGuideSource(
                id = id,
                name = o["name"]?.jsonPrimitive?.contentOrNull ?: "Guide",
                url = url,
                enabled = o["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
            )
        }
    }.getOrDefault(emptyList())

    fun save(guides: List<IptvGuideSource>) {
        val before = load()
        val file = path()
        Files.createDirectories(file.parent)
        val payload = buildJsonArray {
            guides.forEach { g ->
                add(buildJsonObject {
                    put("id", JsonPrimitive(g.id))
                    put("name", JsonPrimitive(g.name))
                    put("url", JsonPrimitive(g.url))
                    put("enabled", JsonPrimitive(g.enabled))
                })
            }
        }
        val temporary = Files.createTempFile(file.parent, "guides-", ".json")
        try {
            IptvSourceStore.setOwnerOnly(temporary)
            Files.writeString(temporary, payload.toString())
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temporary)
        }
        if (before != guides) IptvSession.invalidate()
        LiveTvSyncLocal.noteRemoved(before.map { it.id }.toSet() - guides.map { it.id }.toSet())
        LiveTvSyncLocal.noteChanged()
    }

    /** Adds a guide and returns its id, so the caller can point channels at it. */
    fun add(name: String, url: String): String {
        val trimmed = url.trim()
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("file:")) {
            "Use an http(s) link to an XMLTV file, or a file: path"
        }
        val id = java.util.UUID.randomUUID().toString()
        val label = name.trim().ifBlank { trimmed.substringAfterLast('/').ifBlank { "Guide" } }
        save(load() + IptvGuideSource(id = id, name = label, url = trimmed))
        return id
    }

    fun remove(id: String) {
        save(load().filterNot { it.id == id })
    }

    /** Turning a guide on or off re-reads the playlists so its listings appear or go. */
    fun setEnabled(id: String, enabled: Boolean) {
        save(load().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun update(id: String, name: String, url: String) {
        val trimmed = url.trim()
        save(
            load().map {
                if (it.id == id) {
                    it.copy(name = name.trim().ifBlank { it.name }, url = trimmed.ifBlank { it.url })
                } else {
                    it
                }
            },
        )
    }
}

/**
 * A channel's guide channel, picked by hand: which XMLTV id feeds it.
 *
 * Automatic matching uses the channel's `tvg-id` and then its name, which fails when a provider's
 * ids differ from the guide's. This lets a channel be pointed at the right guide channel instead.
 */
internal object IptvGuideAssignmentStore {
    /** The sentinel meaning "no guide at all", the TV app's EpgAssignment.None. */
    const val NONE = "__none__"

    private val json = Json { ignoreUnknownKeys = true }
    private fun path() = IptvSourceStore.dataDir().resolve("guide-assignments.json")

    /** Channel key -> XMLTV channel id (or [NONE]). */
    fun load(): Map<String, String> = runCatching {
        val file = path()
        if (!Files.isRegularFile(file)) return emptyMap()
        json.parseToJsonElement(Files.readString(file)).jsonObject.mapNotNull { (key, value) ->
            value.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let { key to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Writes one channel's choice, then re-reads the playlists so the guide picks it up. */
    fun set(channelKey: String, xmltvId: String?) {
        val current = load().toMutableMap()
        if (xmltvId == null) current.remove(channelKey) else current[channelKey] = xmltvId
        write(current)
    }

    fun clear() = write(emptyMap())

    private fun write(assignments: Map<String, String>) {
        if (assignments == load()) return
        runCatching {
            val file = path()
            Files.createDirectories(file.parent)
            val payload = buildJsonObject {
                assignments.forEach { (key, id) -> put(key, JsonPrimitive(id)) }
            }
            val temporary = Files.createTempFile(file.parent, "guide-assignments-", ".json")
            try {
                IptvSourceStore.setOwnerOnly(temporary)
                Files.writeString(temporary, payload.toString())
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
        IptvSession.invalidate()
    }
}
