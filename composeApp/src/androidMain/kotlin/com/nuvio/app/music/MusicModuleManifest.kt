package com.nuvio.app.music

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Everything that can go wrong while adding, updating or reading a module, each shown to the listener as one
 * plain sentence. Kept in one place so the manifest parser, the zip checks, the store and the installer agree.
 */
enum class MusicModuleProblem {
    NOT_A_LINK,
    NOT_HTTPS,
    UNREACHABLE,
    NO_RELEASE,
    NO_MODULE_IN_RELEASE,
    DOWNLOAD_TOO_BIG,
    NOT_A_ZIP,
    ZIP_TOO_BIG,
    UNSAFE_ZIP,
    NO_MANIFEST,
    BAD_MANIFEST,
    MANIFEST_TOO_BIG,
    NOT_A_MODULE,
    MISSING_FILES,
    RUNS_CODE,
    TOUCHES_PROTECTED,
    ID_MISMATCH,
    NOT_INSTALLED,
    CHANGED_FILE,
    DATA_SAVER,
    STORAGE,
    BAD_CATALOG,
    NO_UPDATE_SOURCE,
}

/** The module kinds Nuvio knows by name, and how the words module makers write map onto them. */
object MusicModuleKinds {
    const val LOOK = "look"
    const val THEME = "theme"
    const val PLAYER = "player"
    const val BAR = "bar"
    const val MINI = "mini"
    const val FONT = "font"
    const val PAGE = "page"
    const val SOURCE = "source"
    const val LYRICS = "lyrics"
    const val INFO = "info"
    const val AUDIO_FX = "audio_fx"
    const val SHADER = "shader"
    const val INTEGRATION = "integration"

    /** Kinds this version can name. Whether one actually works depends on the kinds a later stage registers. */
    val KNOWN: Set<String> = setOf(LOOK, THEME, PLAYER, BAR, MINI, FONT, PAGE, SOURCE, LYRICS, INFO, AUDIO_FX, SHADER, INTEGRATION)

    /** Kinds that would run code brought by the module. Nuvio never installs these. */
    val CODE: Set<String> = setOf("code", "script", "scripts", "js", "javascript", "native", "pack", "mochypck", "plugin", "apk", "dex")

    private val Aliases = mapOf(
        "looks" to LOOK, "skin" to LOOK, "skins" to LOOK,
        "themes" to THEME, "whole_app" to THEME, "app_theme" to THEME,
        "players" to PLAYER, "now_playing" to PLAYER,
        "nav_bar" to BAR, "navbar" to BAR, "navigation" to BAR,
        "mini_player" to MINI, "miniplayer" to MINI,
        "fonts" to FONT,
        "pages" to PAGE,
        "sources" to SOURCE, "stream" to SOURCE, "streaming" to SOURCE, "songs" to SOURCE, "audio" to SOURCE,
        "audio_source" to SOURCE, "catalog" to SOURCE, "search" to SOURCE,
        "lyric" to LYRICS,
        "metadata" to INFO, "song_info" to INFO, "covers" to INFO, "cover" to INFO, "canvas" to INFO,
        "fx" to AUDIO_FX, "effects" to AUDIO_FX, "effect" to AUDIO_FX, "dsp" to AUDIO_FX, "eq" to AUDIO_FX,
        "audiofx" to AUDIO_FX, "mixer" to AUDIO_FX,
        "shaders" to SHADER, "glass" to SHADER,
        "integrations" to INTEGRATION, "account" to INTEGRATION, "service" to INTEGRATION, "sync" to INTEGRATION,
    )

    private val Clean = Regex("[^a-z0-9_]")

    /** A kind as written, made canonical; unknown kinds are kept (cleaned) so they can be shown, null when empty. */
    fun normalize(raw: String?): String? {
        val key = raw?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_')?.replace(Clean, "")?.take(32)
        if (key.isNullOrEmpty()) return null
        return Aliases[key] ?: key
    }

    /** What a Mochy catalog entry's `adds` feature names mean as kinds. */
    fun fromFeature(raw: String?): String? = when (raw?.trim()?.lowercase()) {
        null, "" -> null
        "audio", "source", "songs" -> SOURCE
        "lyrics" -> LYRICS
        "look", "theme" -> LOOK
        "metadata", "info" -> INFO
        "effects", "fx", "dsp", "mixer" -> AUDIO_FX
        "integration", "account", "sync" -> INTEGRATION
        else -> normalize(raw)
    }

    fun isCode(kind: String): Boolean = kind in CODE
}

/** The shelves modules sit on, with Mochy's words for them. */
object MusicModuleCategories {
    const val LOOKS = "looks"
    const val SOURCES = "sources"
    const val PACKS = "packs"
    const val INTEGRATIONS = "integrations"
    const val AUDIO_FX = "audio_fx"
    const val MINIGAMES = "minigames"
    const val LYRICS = "lyrics"
    const val INFO = "info"
    const val TOOLS = "tools"

    val ALL: List<String> = listOf(LOOKS, SOURCES, PACKS, INTEGRATIONS, AUDIO_FX, MINIGAMES, LYRICS, INFO, TOOLS)

    private val Aliases = mapOf(
        "look" to LOOKS, "looks" to LOOKS, "theme" to LOOKS, "skin" to LOOKS, "player" to LOOKS, "players" to LOOKS,
        "source" to SOURCES, "sources" to SOURCES, "audio" to SOURCES, "stream" to SOURCES, "catalog" to SOURCES,
        "pack" to PACKS, "packs" to PACKS, "modulepack" to PACKS,
        "integration" to INTEGRATIONS, "integrations" to INTEGRATIONS, "account" to INTEGRATIONS, "service" to INTEGRATIONS,
        "audio_fx" to AUDIO_FX, "audiofx" to AUDIO_FX, "fx" to AUDIO_FX, "effects" to AUDIO_FX, "dsp" to AUDIO_FX,
        "minigame" to MINIGAMES, "minigames" to MINIGAMES, "game" to MINIGAMES, "games" to MINIGAMES,
        "lyrics" to LYRICS, "lyric" to LYRICS,
        "info" to INFO, "metadata" to INFO, "covers" to INFO, "canvas" to INFO,
        "tool" to TOOLS, "tools" to TOOLS, "other" to TOOLS,
    )

    fun parse(raw: String?): String? {
        val key = raw?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_') ?: return null
        return Aliases[key] ?: Aliases[key.replace("_", "")]
    }

    /** The shelf for a module that did not say, worked out from its first kind. */
    fun fromKinds(kinds: List<String>): String = when (kinds.firstOrNull()) {
        MusicModuleKinds.LOOK, MusicModuleKinds.THEME, MusicModuleKinds.PLAYER, MusicModuleKinds.BAR,
        MusicModuleKinds.MINI, MusicModuleKinds.FONT, MusicModuleKinds.PAGE, MusicModuleKinds.SHADER -> LOOKS
        MusicModuleKinds.SOURCE -> SOURCES
        MusicModuleKinds.LYRICS -> LYRICS
        MusicModuleKinds.INFO -> INFO
        MusicModuleKinds.AUDIO_FX -> AUDIO_FX
        MusicModuleKinds.INTEGRATION -> INTEGRATIONS
        else -> TOOLS
    }
}

/**
 * The fields of a manifest.json, read loosely: every one is raw JSON so a list where a word was expected, or a
 * number where text was expected, never sinks the whole manifest. Mochy's own fields are read as they are;
 * `kind`/`type`/`kinds`, `minAppVersion`, `capabilities` and `files` are the few Nuvio adds.
 */
@Serializable
internal data class MusicModuleManifestRaw(
    val id: JsonElement? = null,
    val name: JsonElement? = null,
    val version: JsonElement? = null,
    val description: JsonElement? = null,
    val author: JsonElement? = null,
    val icon: JsonElement? = null,
    val category: JsonElement? = null,
    val subcategory: JsonElement? = null,
    val flairs: JsonElement? = null,
    val kind: JsonElement? = null,
    val type: JsonElement? = null,
    val kinds: JsonElement? = null,
    val minAppVersion: JsonElement? = null,
    val minNuvioVersion: JsonElement? = null,
    val capabilities: JsonElement? = null,
    val needs: JsonElement? = null,
    val permissions: JsonElement? = null,
    val files: JsonElement? = null,
    val resources: JsonElement? = null,
    val url: JsonElement? = null,
    val code: JsonElement? = null,
    val scripts: JsonElement? = null,
    val audio: JsonElement? = null,
)

/** A module's manifest after it has been read and checked. */
data class MusicModuleManifest(
    /** The cleaned id the module is stored under. */
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String?,
    /** A path inside the zip or an https link, as written; never loaded in this stage. */
    val icon: String?,
    /** One of [MusicModuleCategories.ALL]. */
    val category: String,
    val flairs: List<String>,
    /** Canonical kinds, declared or worked out from the parts the manifest has. */
    val kinds: List<String>,
    val minAppVersion: String?,
    val capabilities: List<String>,
    /** Files the manifest says it ships, relative to the manifest's folder. */
    val files: List<String>,
    /** True when the manifest asks to run code of its own. Such a module is never installed. */
    val runsCode: Boolean,
    /** Top-level fields this version does not read yet, kept so they can be shown. */
    val unknownFields: List<String>,
)

sealed interface MusicModuleManifestResult {
    data class Ok(val manifest: MusicModuleManifest) : MusicModuleManifestResult
    data class Invalid(val problem: MusicModuleProblem) : MusicModuleManifestResult
}

internal object MusicModuleManifestParser {
    const val MAX_NAME = 80
    const val MAX_DESCRIPTION = 600
    const val MAX_LIST = 64
    const val MAX_LIST_ITEM = 120

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Mochy's look parts: any of these makes a manifest without a declared kind a look. */
    private val LookKeys = listOf(
        "look", "player", "players", "lockScreen", "lockScreens", "bar", "mini", "font", "pages", "actions", "glass",
        "floating", "background", "appBackground", "sheet", "menu", "theme", "sheets",
    )

    /** Every field read here or by Mochy's format; the rest count as unknown. */
    private val KnownKeys = setOf(
        "id", "name", "version", "description", "author", "icon", "banner", "category", "subcategory", "flairs",
        "kind", "type", "kinds", "minAppVersion", "minNuvioVersion", "capabilities", "needs", "permissions", "files",
        "resources", "domains", "allowDownloads", "checkValidLossless", "support", "settings", "url", "code", "scripts",
        "audio", "\$schema",
    ) + LookKeys

    fun parse(text: String, maxBytes: Int = MusicModuleSecurity.MAX_MANIFEST_BYTES): MusicModuleManifestResult {
        if (text.toByteArray(Charsets.UTF_8).size > maxBytes) return MusicModuleManifestResult.Invalid(MusicModuleProblem.MANIFEST_TOO_BIG)
        val root = runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject
            ?: return MusicModuleManifestResult.Invalid(MusicModuleProblem.BAD_MANIFEST)
        val raw = runCatching { json.decodeFromJsonElement(MusicModuleManifestRaw.serializer(), root) }.getOrNull()
            ?: return MusicModuleManifestResult.Invalid(MusicModuleProblem.BAD_MANIFEST)

        val rawId = raw.id.text()
        val name = (raw.name.text() ?: rawId)?.take(MAX_NAME)
            ?: return MusicModuleManifestResult.Invalid(MusicModuleProblem.BAD_MANIFEST)
        val id = MusicModuleSecurity.sanitizeId(rawId ?: name)
            ?: return MusicModuleManifestResult.Invalid(MusicModuleProblem.BAD_MANIFEST)

        val resources = raw.resources.names().map { it.lowercase() }.toSet()
        val codeNamed = raw.code.text() != null || (raw.scripts != null && raw.scripts !is JsonNull)

        val declared = (raw.kind.names() + raw.type.names() + raw.kinds.names())
            .mapNotNull(MusicModuleKinds::normalize).distinct()
        val kinds = declared.ifEmpty {
            buildList {
                if (LookKeys.any { root.has(it) } || (root["settings"] as? JsonArray)?.any(::settingChangesLook) == true) add(MusicModuleKinds.LOOK)
                if (root.has("audio")) add(MusicModuleKinds.AUDIO_FX)
                if ("search" in resources || "stream" in resources || "catalog" in resources) add(MusicModuleKinds.SOURCE)
                if ("lyrics" in resources) add(MusicModuleKinds.LYRICS)
                if ("metadata" in resources || "cover" in resources || "canvas" in resources) add(MusicModuleKinds.INFO)
                if (isEmpty() && raw.url.text() != null) add(MusicModuleKinds.SOURCE)
            }.distinct()
        }.take(MAX_LIST)
        val runsCode = codeNamed || kinds.any(MusicModuleKinds::isCode)
        if (kinds.isEmpty() && !runsCode) return MusicModuleManifestResult.Invalid(MusicModuleProblem.NOT_A_MODULE)

        val files = raw.files.names(limit = MusicModuleSecurity.MAX_ENTRIES, itemMax = MusicModuleSecurity.MAX_PATH_LENGTH)
        val cleanFiles = files.map { MusicModuleSecurity.safeRelativePath(it) ?: return MusicModuleManifestResult.Invalid(MusicModuleProblem.UNSAFE_ZIP) }

        val capabilities = (raw.capabilities.names() + raw.needs.names() + raw.permissions.names())
            .mapNotNull(MusicModuleSecurity::normalizeCapability).distinct().take(MAX_LIST)

        val category = MusicModuleCategories.parse(raw.category.text()) ?: MusicModuleCategories.fromKinds(kinds)
        val author = raw.author.text() ?: (raw.author as? JsonObject)?.get("name").text()

        return MusicModuleManifestResult.Ok(
            MusicModuleManifest(
                id = id,
                name = name,
                version = raw.version.text()?.take(40) ?: "1",
                description = raw.description.text()?.take(MAX_DESCRIPTION).orEmpty(),
                author = author?.take(MAX_NAME),
                icon = raw.icon.text()?.take(MusicModuleSecurity.MAX_PATH_LENGTH),
                category = category,
                flairs = raw.flairs.names().filter { it.length <= 24 }.distinct().take(3),
                kinds = kinds,
                minAppVersion = (raw.minAppVersion.text() ?: raw.minNuvioVersion.text())?.take(40),
                capabilities = capabilities,
                files = cleanFiles,
                runsCode = runsCode,
                unknownFields = root.keys.filter { it !in KnownKeys }.map { it.take(MAX_LIST_ITEM) }.sorted().take(MAX_LIST),
            )
        )
    }

    private fun JsonObject.has(key: String): Boolean = this[key].let { it != null && it !is JsonNull }

    private fun settingChangesLook(setting: JsonElement): Boolean {
        val o = setting as? JsonObject ?: return false
        if (o["look"] is JsonObject || o["glass"] is JsonObject) return true
        return (o["options"] as? JsonArray)?.any { (it as? JsonObject)?.let { opt -> opt["look"] is JsonObject || opt["glass"] is JsonObject } == true } == true
    }
}

/** Plain text from a JSON value: a string or number, trimmed, null when empty or not a plain value. */
internal fun JsonElement?.text(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

/**
 * A list of names as module makers write it: a JSON list of words, of objects with a `name`, or one
 * comma-separated line. Capped in count and length.
 */
internal fun JsonElement?.names(limit: Int = MusicModuleManifestParser.MAX_LIST, itemMax: Int = MusicModuleManifestParser.MAX_LIST_ITEM): List<String> {
    val raw = when (val e = this) {
        is JsonArray -> e.mapNotNull { item -> item.text() ?: (item as? JsonObject)?.get("name").text() }
        is JsonPrimitive -> e.text()?.split(',').orEmpty()
        else -> emptyList()
    }
    return raw.map { it.trim() }.filter { it.isNotEmpty() && it.length <= itemMax }.take(limit)
}

/**
 * Version numbers as module makers write them: `1.2`, `v1.2.0`, `2024.10.1`, `1.0-beta.2`. Numbers are compared
 * part by part, a missing part counts as 0, and a pre-release (anything after `-`) sorts before the release.
 */
object MusicModuleVersions {
    fun compare(a: String, b: String): Int {
        val (mainA, preA) = split(a)
        val (mainB, preB) = split(b)
        for (i in 0 until maxOf(mainA.size, mainB.size)) {
            val x = mainA.getOrElse(i) { 0L }
            val y = mainB.getOrElse(i) { 0L }
            if (x != y) return x.compareTo(y)
        }
        return when {
            preA == null && preB == null -> 0
            preA == null -> 1
            preB == null -> -1
            else -> comparePre(preA, preB)
        }
    }

    fun isNewer(candidate: String, installed: String): Boolean = compare(candidate, installed) > 0

    /** True when this app is at least [minimum]; a blank minimum always fits. */
    fun satisfies(appVersion: String, minimum: String?): Boolean =
        minimum.isNullOrBlank() || compare(appVersion, minimum) >= 0

    private fun split(raw: String): Pair<List<Long>, String?> {
        val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val main = clean.substringBefore('-')
        val pre = clean.substringAfter('-', "").takeIf { it.isNotEmpty() }
        val numbers = main.split('.', '_').map { part -> part.takeWhile(Char::isDigit).toLongOrNull() ?: 0L }
        return numbers to pre
    }

    private fun comparePre(a: String, b: String): Int {
        val pa = a.split('.', '-')
        val pb = b.split('.', '-')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i) ?: return -1
            val y = pb.getOrNull(i) ?: return 1
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val c = when {
                nx != null && ny != null -> nx.compareTo(ny)
                nx != null -> -1
                ny != null -> 1
                else -> x.compareTo(y)
            }
            if (c != 0) return c
        }
        return 0
    }
}
