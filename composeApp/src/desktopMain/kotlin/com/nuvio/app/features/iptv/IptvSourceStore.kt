package com.nuvio.app.features.iptv

import com.nuvio.app.core.storage.DesktopSecretStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/** Private per-user source storage. IPTV URLs and Xtream logins may contain credentials. */
internal object IptvSourceStore {
    private val json = Json { ignoreUnknownKeys = true }

    internal fun dataDir(): Path {
        val override = System.getProperty("nuvio.iptv.storageDir")
        return if (override != null) {
            Path.of(override)
        } else {
            val osName = System.getProperty("os.name").orEmpty().lowercase()
            val userHome = Path.of(System.getProperty("user.home").orEmpty())
            when {
                osName.contains("win") -> {
                    val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                    (appData?.let { Path.of(it) } ?: userHome.resolve("AppData/Roaming"))
                        .resolve("ArchisOS IPTV")
                }
                osName.contains("mac") -> userHome.resolve("Library/Application Support/Nuvio IPTV")
                else -> {
                    val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() }
                    (config?.let { Path.of(it) } ?: userHome.resolve(".config")).resolve("nuvio-iptv")
                }
            }
        }
    }

    private fun path(): Path = dataDir().resolve("sources.json")

    fun load(): List<IptvSource> = runCatching {
        val file = path()
        if (!Files.isRegularFile(file)) return emptyList()
        json.parseToJsonElement(Files.readString(file)).jsonArray.mapNotNull { entry ->
            val o = entry.jsonObject
            val id = o.value("id") ?: return@mapNotNull null
            val url = o.secret("url") ?: return@mapNotNull null
            // An addon catalog whose Edit turned it into an M3U source still has an "addon|" id.
            // Read it back as an addon, so it loads as channels instead of failing as a playlist.
            val isAddon = id.startsWith("addon|")
            IptvSource(
                id = id,
                name = o.value("name") ?: "Playlist",
                url = url,
                epgUrl = o.secret("epgUrl").orEmpty(),
                kind = if (isAddon) "addon" else o.value("kind") ?: "m3u",
                username = o.secret("username").orEmpty(),
                password = o.secret("password").orEmpty(),
                catalogId = o.value("catalogId").orEmpty()
                    .ifBlank { if (isAddon) id.substringAfterLast('|') else "" },
                catalogType = o.value("catalogType").orEmpty(),
                // Only a switched-off add-on list is saved as "false"; anything else is on.
                enabled = o.value("enabled") != "false",
                enabledAt = o.value("enabledAt")?.toLongOrNull() ?: 0L,
            )
        }
    }.getOrDefault(emptyList())

    fun save(sources: List<IptvSource>) {
        val before = load()
        val file = path()
        Files.createDirectories(file.parent)
        val locked = unreadable(file)
        val payload = buildJsonArray {
            sources.forEach { source ->
                add(buildJsonObject {
                    put("id", JsonPrimitive(source.id))
                    put("name", JsonPrimitive(source.name))
                    put("url", JsonPrimitive(DesktopSecretStore.protect(source.url)))
                    put("epgUrl", JsonPrimitive(DesktopSecretStore.protect(source.epgUrl)))
                    put("kind", JsonPrimitive(source.kind))
                    put("username", JsonPrimitive(DesktopSecretStore.protect(source.username)))
                    put("password", JsonPrimitive(DesktopSecretStore.protect(source.password)))
                    put("catalogId", JsonPrimitive(source.catalogId))
                    put("enabled", JsonPrimitive(source.enabled))
                    put("enabledAt", JsonPrimitive(source.enabledAt))
                    put("catalogType", JsonPrimitive(source.catalogType))
                })
            }
            // Never thrown away, only because this Windows account can't read it at the moment.
            locked.filter { entry -> sources.none { it.id == entry.jsonObject.value("id") } }.forEach { add(it) }
        }
        val temporary = Files.createTempFile(file.parent, "sources-", ".json")
        try {
            setOwnerOnly(temporary)
            Files.writeString(temporary, payload.toString())
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            setOwnerOnly(file)
        } finally {
            Files.deleteIfExists(temporary)
        }
        // The playlist behind the sources changed: the next entry reloads. A sync that only touches
        // bookkeeping (when a list was switched on) keeps the loaded channels.
        fun loads(list: List<IptvSource>) = list.filter { it.enabled }
            .map { listOf(it.id, it.name, it.epgUrl, IptvLoader.sameSourceKey(it)) }
        if (loads(before) != loads(sources)) IptvSession.invalidate(keep = sources)
        // Removed here (by you): Live TV sync takes them off your other devices too.
        val now = sources.associateBy { it.id }
        val removed = HashSet<String>()
        before.forEach { old ->
            val kept = now[old.id]
            if (kept == null) {
                removed += old.id
                removed += com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.sourceGuideId(old.id)
            } else if (old.epgUrl.isNotBlank() && kept.epgUrl.isBlank()) {
                removed += com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.sourceGuideId(old.id)
            }
        }
        com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.noteRemoved(removed)
        com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.noteChanged()
    }

    /** Entries another Windows account has locked, for example after the folder was copied to a new PC. */
    private fun unreadable(file: Path) = runCatching {
        if (!Files.isRegularFile(file)) emptyList()
        else json.parseToJsonElement(Files.readString(file)).jsonArray.filter { it.jsonObject.value("url") != null && it.jsonObject.secret("url") == null }
    }.getOrDefault(emptyList())

    /** Kept encrypted for this Windows account; older files have it as plain text. null: it can't be opened here. */
    private fun JsonObject.secret(key: String): String? = value(key)?.let { kept -> DesktopSecretStore.unprotect(kept).takeIf { it.isNotEmpty() || kept.isEmpty() } }

    internal fun setOwnerOnly(file: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                file,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }

    private fun JsonObject.value(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
}
