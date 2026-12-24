package com.nuvio.app.music

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where a source module's songs sit in the order Nuvio tries ways to play a song. Never ahead of downloads or local files. */
internal enum class MusicSourcePlacement {
    /** Before Monochrome and the listener's add-ons: the module's songs win over the built-in sources. */
    FIRST,

    /** With the add-ons: after Monochrome and the add-ons, before YouTube while "prefer add-on sources" is on. The default. */
    AFTER_ADDONS,

    /** Only when every other way to play the song has failed. */
    FALLBACK,
}

/** What one source module's service can do, read from the manifest kept in the store. */
internal data class MusicSourceService(
    val moduleId: String,
    val name: String,
    /** The service's https link without a trailing slash or a file name: `https://my-flac.example` or `https://host/api`. */
    val base: String,
    /** The exact host names this module may reach: the service's own and the manifest's `domains`. Nothing else. */
    val hosts: Set<String>,
    /** What the manifest says the service answers: `search`, `stream`, `lyrics`, `metadata`, `album`, `artist`. */
    val resources: Set<String>,
    val playsSongs: Boolean,
    val hasLyrics: Boolean,
    val hasInfo: Boolean,
    val allowDownloads: Boolean,
    /** Manifest `checkValidLossless`: only ask while the output can carry lossless audio. */
    val requiresLossless: Boolean,
    val placement: MusicSourcePlacement,
    /** The values of the module's own `quality` setting, in the order it lists them. */
    val qualityOptions: List<String>,
    /** The module's own settings and their defaults. These are the module's words, never the listener's data. */
    val defaults: Map<String, String>,
)

internal enum class MusicSourceInvalid {
    NOT_JSON,
    NO_SERVICE_LINK,
    NOT_HTTPS,
    BAD_HOST,
    BAD_DOMAIN,
    TOO_MANY_DOMAINS,
}

internal sealed interface MusicSourceParse {
    data class Ok(val service: MusicSourceService) : MusicSourceParse
    data class Invalid(val reason: MusicSourceInvalid) : MusicSourceParse
}

/** Reads the web-service part of a module manifest: the link, the sites, what it answers and its own settings. */
internal object MusicSourceManifestParser {
    /** The module kinds this stage handles: a source of songs, a lyrics provider, a song-info provider. */
    val SERVICE_KINDS: Set<String> = setOf(MusicModuleKinds.SOURCE, MusicModuleKinds.LYRICS, MusicModuleKinds.INFO)

    private const val MAX_SETTINGS = 16
    private const val MAX_QUALITY_OPTIONS = 16
    private const val MAX_VALUE = 100

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val SettingKey = Regex("[A-Za-z0-9_.-]{1,40}")

    /** Names the app sets itself; a manifest cannot make a request carry them with another value. */
    private val Reserved = setOf("q", "title", "artist", "album", "duration", "videoid", "quality", "id")

    /** Mochy's website manifests: a site's own file for "install to home screen". Not a module. */
    private val WebsiteKeys = listOf("start_url", "display", "short_name", "icons")

    fun parse(moduleId: String, name: String, kinds: List<String>, text: String): MusicSourceParse {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("\uFEFF")) }.getOrNull() as? JsonObject
            ?: return MusicSourceParse.Invalid(MusicSourceInvalid.NOT_JSON)

        val rawUrl = root["url"].text() ?: return MusicSourceParse.Invalid(MusicSourceInvalid.NO_SERVICE_LINK)
        val base = when (val b = normalizeBase(rawUrl)) {
            is BaseResult.Ok -> b.base
            is BaseResult.Bad -> return MusicSourceParse.Invalid(b.reason)
        }
        val ownHost = base.toHttpUrlOrNull()?.host ?: return MusicSourceParse.Invalid(MusicSourceInvalid.BAD_HOST)

        val domainNames = root["domains"].names(limit = MusicModuleHostRules.MAX_HOSTS + 1, itemMax = 253)
        if (domainNames.size > MusicModuleHostRules.MAX_HOSTS) return MusicSourceParse.Invalid(MusicSourceInvalid.TOO_MANY_DOMAINS)
        val hosts = LinkedHashSet<String>()
        hosts += ownHost
        for (raw in domainNames) {
            hosts += MusicModuleHostRules.declaredHost(raw) ?: return MusicSourceParse.Invalid(MusicSourceInvalid.BAD_DOMAIN)
        }
        if (hosts.size > MusicModuleHostRules.MAX_HOSTS) return MusicSourceParse.Invalid(MusicSourceInvalid.TOO_MANY_DOMAINS)

        val resources = root["resources"].names().map { it.lowercase() }.toSet()
        val settings = (root["settings"] as? JsonArray).orEmpty().take(MAX_SETTINGS).mapNotNull { it as? JsonObject }
        val qualitySetting = settings.firstOrNull { it["key"].text().equals("quality", ignoreCase = true) }
        val qualityOptions = (qualitySetting?.get("options") as? JsonArray).orEmpty()
            .mapNotNull { option -> optionValue(option) }
            .distinct()
            .take(MAX_QUALITY_OPTIONS)
        val defaults = LinkedHashMap<String, String>()
        for (setting in settings) {
            val key = setting["key"].text()?.takeIf { SettingKey.matches(it) && it.lowercase() !in Reserved } ?: continue
            val value = setting["default"].text()?.take(MAX_VALUE) ?: continue
            defaults[key] = value
        }

        return MusicSourceParse.Ok(
            MusicSourceService(
                moduleId = moduleId,
                name = name,
                base = base,
                hosts = hosts,
                resources = resources,
                playsSongs = MusicModuleKinds.SOURCE in kinds && (resources.isEmpty() || "search" in resources),
                hasLyrics = MusicModuleKinds.LYRICS in kinds && (resources.isEmpty() || "lyrics" in resources),
                hasInfo = MusicModuleKinds.INFO in kinds && (resources.isEmpty() || "metadata" in resources),
                allowDownloads = flag(root["allowDownloads"], default = true),
                requiresLossless = flag(root["checkValidLossless"], default = false),
                placement = placementOf(root["placement"].text()),
                qualityOptions = qualityOptions,
                defaults = defaults,
            )
        )
    }

    /** True when the manifest looks like a site's own web manifest and names nothing a module does. */
    fun isWebsiteManifest(root: JsonObject): Boolean {
        val moduleKeys = listOf("resources", "url", "domains", "kind", "kinds", "type", "look", "player", "audio", "settings")
        return moduleKeys.none { it in root } && WebsiteKeys.any { it in root }
    }

    sealed interface BaseResult {
        data class Ok(val base: String) : BaseResult
        data class Bad(val reason: MusicSourceInvalid) : BaseResult
    }

    /**
     * The service's base link from what a manifest or a person wrote: https only, a public website name on port 443,
     * no login, no query, no fragment. A trailing `manifest.json` (or any `.json` file name) and slashes are dropped.
     */
    fun normalizeBase(raw: String): BaseResult {
        var text = raw.trim()
        if (text.isEmpty()) return BaseResult.Bad(MusicSourceInvalid.NO_SERVICE_LINK)
        if (!text.contains("://")) text = "https://$text"
        val parsed = text.toHttpUrlOrNull() ?: return BaseResult.Bad(MusicSourceInvalid.BAD_HOST)
        val host = parsed.host
        return when (MusicModuleHostRules.check(parsed, setOf(host))) {
            MusicSourceUrlVerdict.OK -> BaseResult.Ok(baseOf(parsed))
            MusicSourceUrlVerdict.NOT_HTTPS -> BaseResult.Bad(MusicSourceInvalid.NOT_HTTPS)
            else -> BaseResult.Bad(MusicSourceInvalid.BAD_HOST)
        }
    }

    private fun baseOf(parsed: HttpUrl): String {
        val segments = parsed.encodedPathSegments.toMutableList()
        if (segments.isNotEmpty() && segments.last().endsWith(".json", ignoreCase = true)) segments.removeAt(segments.lastIndex)
        val path = segments.filter { it.isNotEmpty() }.joinToString("/")
        return "https://" + parsed.host + if (path.isEmpty()) "" else "/$path"
    }

    private fun placementOf(raw: String?): MusicSourcePlacement = when (raw?.trim()?.lowercase()?.replace("-", "_")?.replace(" ", "_")) {
        "first", "before_builtin", "before_built_in", "before_youtube", "beforeyoutube" -> MusicSourcePlacement.FIRST
        "last", "fallback", "after_builtin", "after_built_in", "after_youtube" -> MusicSourcePlacement.FALLBACK
        else -> MusicSourcePlacement.AFTER_ADDONS
    }

    private fun optionValue(option: JsonElement): String? =
        (option as? JsonObject)?.get("value").text() ?: option.text()

    private fun flag(element: JsonElement?, default: Boolean): Boolean {
        val raw = (element as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: return default
        return when (raw) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> default
        }
    }
}
