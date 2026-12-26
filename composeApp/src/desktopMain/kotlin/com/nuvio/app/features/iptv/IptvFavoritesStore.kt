package com.nuvio.app.features.iptv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission

/**
 * Every profile has its own favourites; sources and everything else are shared. The first profile's
 * are in the files there always were, the others' in files of their own ("favorites-p2.json").
 */
internal object IptvFavoriteLists {
    private val TvFile = Regex("""tv-favorites-p(\d+)\.json""")

    val activeProfile: Int get() = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId.coerceAtLeast(1)

    fun fileName(base: String, profile: Int) = if (profile <= 1) "$base.json" else "$base-p$profile.json"

    /** The profiles after the first that have a list of their own by now. */
    fun savedProfiles(): List<Int> = runCatching {
        Files.newDirectoryStream(IptvSourceStore.dataDir()).use { files ->
            files.mapNotNull { TvFile.matchEntire(it.fileName.toString())?.groupValues?.get(1)?.toIntOrNull() }.sorted()
        }
    }.getOrDefault(emptyList())

    /** Another account signed in: its profiles start from its own lists. */
    fun deleteOtherProfiles() = savedProfiles().forEach { profile ->
        listOf("tv-favorites", "favorites").forEach { base ->
            runCatching { Files.deleteIfExists(IptvSourceStore.dataDir().resolve(fileName(base, profile))) }
        }
    }

    /** The sources the active profile's favourites come from. */
    fun sourceIds(): Set<String> = buildSet {
        IptvFavoritesStore.load().forEach { add(it.substringBefore(':')) }
        IptvTvFavorites.load().forEach { add(it.substringBefore('|')) }
    }
}

/** Favourite channel keys, stored next to the playlist sources. */
internal object IptvFavoritesStore {
    private val json = Json { ignoreUnknownKeys = true }

    private fun path(profile: Int): Path {
        val override = System.getProperty("nuvio.iptv.storageDir")
        val dir = if (override != null) {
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
        return dir.resolve(IptvFavoriteLists.fileName("favorites", profile))
    }

    fun load(profile: Int = IptvFavoriteLists.activeProfile): Set<String> = runCatching {
        val file = path(profile)
        if (!Files.isRegularFile(file)) {
            // A profile without a list yet starts with what everyone shared until now. One that
            // already has its own on a TV starts with that instead (see IptvTvFavorites).
            return if (profile <= 1 || com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.sharedFavorites(profile).isNotEmpty() ||
                profile in IptvFavoriteLists.savedProfiles()
            ) emptySet() else load(1)
        }
        json.parseToJsonElement(Files.readString(file)).jsonArray
            .mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
            .filter { it.isNotBlank() }
            .toSet()
    }.getOrDefault(emptySet())

    /** Written in the given order (the order they were starred), so load() keeps it. */
    fun save(keys: Set<String>, profile: Int = IptvFavoriteLists.activeProfile) {
        runCatching {
            val file = path(profile)
            Files.createDirectories(file.parent)
            val payload = buildJsonArray {
                keys.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            }
            val temporary = Files.createTempFile(file.parent, "favorites-", ".json")
            try {
                setOwnerOnly(temporary)
                Files.writeString(temporary, payload.toString())
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                setOwnerOnly(file)
            } finally {
                Files.deleteIfExists(temporary)
            }
        }
        com.nuvio.app.features.iptv.sync.LiveTvSyncLocal.noteChanged()
    }

    private fun setOwnerOnly(file: Path) {
        runCatching {
            Files.setPosixFilePermissions(
                file,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        }
    }
}
