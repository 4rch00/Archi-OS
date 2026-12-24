package com.nuvio.app.music

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * The checks every module goes through, written as plain functions so each rule can be tested on its own.
 * When a rule is unsure, it says no.
 */
internal object MusicModuleSecurity {
    /** Largest zip that will be downloaded. */
    const val MAX_DOWNLOAD_BYTES = 32L * 1024 * 1024
    /** Most entries (files and folders) one zip may hold. */
    const val MAX_ENTRIES = 300
    /** Most bytes all of a zip's files may unpack to. */
    const val MAX_TOTAL_BYTES = 48L * 1024 * 1024
    /** Most bytes one file may unpack to. */
    const val MAX_FILE_BYTES = 16L * 1024 * 1024
    /** A manifest is a few kilobytes; anything past this is something else. */
    const val MAX_MANIFEST_BYTES = 256 * 1024
    /** A file that unpacks to more than this many times its packed size is treated as a zip bomb. */
    const val MAX_COMPRESSION_RATIO = 100L
    /** The ratio check only starts once a file passes this size, so tiny well-packed files are fine. */
    const val RATIO_CHECK_THRESHOLD = 1L * 1024 * 1024
    const val MAX_PATH_LENGTH = 240
    const val MAX_DEPTH = 8
    const val MAX_ID_LENGTH = 64

    /** Files a module may bring: data, pictures, fonts and shader or effect source that Nuvio reads but never runs as a program. */
    val ALLOWED_EXTENSIONS: Set<String> = setOf(
        "json", "png", "jpg", "jpeg", "webp", "gif", "ttf", "otf", "agsl", "sksl", "glsl", "frag", "eel", "txt", "md", "lrc",
    )

    /** Files that are programs. A zip holding any of them is refused as a whole. */
    val CODE_EXTENSIONS: Set<String> = setOf(
        "apk", "aab", "dex", "jar", "so", "class", "js", "mjs", "cjs", "mochypck", "sh", "bat", "cmd", "exe", "dll",
        "wasm", "html", "htm", "xhtml", "kts", "py", "lua", "elf", "bin", "odex", "vdex", "oat",
    )

    private val ReservedIds = setOf(
        "modules", "module", "settings", "nuvio", "default", "original", "system", "accounts", "account", "backup",
        "backups", "state", "staging", "music", "catalog", "store",
    )

    sealed interface PathCheck {
        data class Safe(val path: String) : PathCheck
        /** Harmless clutter that is left out, like macOS's __MACOSX folder or hidden files. */
        data object Skip : PathCheck
        /** A path trick: the whole zip is refused. */
        data object Hostile : PathCheck
    }

    enum class FileDecision { KEEP, SKIP, CODE }

    /** Checks a zip entry's name. Directory entries may end in one `/`. */
    fun checkEntryName(name: String, isDirectory: Boolean = false): PathCheck {
        if (name.isEmpty() || name.length > MAX_PATH_LENGTH) return PathCheck.Hostile
        if (name.any { it.code < 0x20 || it.code == 0x7F }) return PathCheck.Hostile
        if ('\\' in name || ':' in name) return PathCheck.Hostile
        if (name.startsWith('/')) return PathCheck.Hostile
        val body = if (isDirectory || name.endsWith('/')) name.removeSuffix("/") else name
        if (body.isEmpty()) return PathCheck.Hostile
        val parts = body.split('/')
        if (parts.size > MAX_DEPTH) return PathCheck.Hostile
        for (part in parts) {
            if (part.isEmpty() || part == "." || part == "..") return PathCheck.Hostile
            if (part.startsWith("~") || part.endsWith(".lnk", ignoreCase = true)) return PathCheck.Hostile
            if (part.trim() != part || part.endsWith('.')) return PathCheck.Hostile
        }
        if (parts.first() == "__MACOSX" || parts.any { it.startsWith(".") }) return PathCheck.Skip
        return PathCheck.Safe(body)
    }

    /** A module-relative path that is safe to open, or null. Used again every time a file is read. */
    fun safeRelativePath(path: String): String? =
        (checkEntryName(path) as? PathCheck.Safe)?.path?.takeIf { !path.endsWith('/') }

    fun fileDecision(path: String): FileDecision {
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when {
            ext in CODE_EXTENSIONS -> FileDecision.CODE
            ext in ALLOWED_EXTENSIONS -> FileDecision.KEEP
            else -> FileDecision.SKIP
        }
    }

    fun exceedsCompressionRatio(written: Long, compressedSize: Long): Boolean =
        compressedSize > 0L && written > RATIO_CHECK_THRESHOLD && written > compressedSize * MAX_COMPRESSION_RATIO

    /**
     * A module id made safe for a folder name: lower case, only `a-z 0-9 . _ -`, no `..`, starting with a letter or
     * digit, at most [MAX_ID_LENGTH] long, and not one of Nuvio's own names. Null when nothing usable is left.
     */
    fun sanitizeId(raw: String): String? {
        val cleaned = raw.trim().lowercase()
            .replace(Regex("[^a-z0-9._-]"), "-")
            .replace(Regex("\\.{2,}"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('.', '-', '_')
            .take(MAX_ID_LENGTH)
            .trim('.', '-', '_')
        if (cleaned.isEmpty() || !cleaned.first().isLetterOrDigit()) return null
        if (cleaned in ReservedIds) return null
        return cleaned
    }

    fun isValidId(id: String): Boolean = sanitizeId(id) == id

    /** A capability as written, cleaned to `a-z 0-9 . _ : / -`; null when empty or too long. */
    fun normalizeCapability(raw: String): String? {
        val c = raw.trim().lowercase()
        if (c.isEmpty() || c.length > 80) return null
        if (c.any { !(it in 'a'..'z' || it in '0'..'9' || it in "._:/-") }) return null
        return c
    }
}

/**
 * What a module may touch. Routes and settings keys are allowlisted, and the allowlists start empty: nothing is
 * granted until a later stage adds an entry on purpose. On top of that a hard deny list wins over any allowlist:
 * accounts, tokens and sign-in, backup and restore, and the Modules screen itself are never reachable.
 */
internal object MusicModulePermissions {
    /** Routes a module may open or take over. Empty: deny by default. */
    val allowedRoutes: Set<String> = emptySet()

    /** Settings keys each stage has registered for modules, by the stage that registered them. */
    private val grantedSettingsKeys = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    /** Settings keys a module may read or change. Empty until a stage registers its own: deny by default. */
    val allowedSettingsKeys: Set<String>
        get() = grantedSettingsKeys.values.flatten().toSet()

    /**
     * The keys of [keys] that are fit to grant: written the way [normalizeTarget] writes them, and not on the hard
     * deny list. Whatever a stage asks for, accounts, tokens, backup and the Modules screen never get through.
     */
    fun cleanSettingsKeys(keys: Set<String>): Set<String> =
        keys.mapNotNull { normalizeTarget(it) }.filterNot { isHardDenied(it) }.toSet()

    /** A stage registers the settings keys modules may touch; registering again replaces that stage's earlier keys. */
    fun registerSettingsKeys(owner: String, keys: Set<String>) {
        grantedSettingsKeys[owner] = cleanSettingsKeys(keys)
    }

    /** Screens no module can ever replace, cover or open with its own content. */
    val PROTECTED_ROUTES: Set<String> = setOf("settings/modules", "modules", "music/settings/modules", "settings/modules/add")

    /** Words that mark something a module may never reach, matched anywhere in a route, key or capability. */
    private val HardDenyWords = listOf(
        "account", "token", "auth", "login", "signin", "sign_in", "sign-in", "password", "passwd", "cookie", "secret",
        "credential", "session", "backup", "restore", "module", "apikey", "api_key", "api-key", "private",
    )

    fun normalizeTarget(raw: String): String? {
        val t = raw.trim().lowercase().replace('\\', '/').trim('/').replace(Regex("/{2,}"), "/")
        if (t.isEmpty() || ".." in t || t.any { it.code < 0x20 }) return null
        return t
    }

    /** True for anything that names accounts, tokens, backup or the Modules screen. Unreadable input counts as denied. */
    fun isHardDenied(target: String): Boolean {
        val t = normalizeTarget(target) ?: return true
        if (t in PROTECTED_ROUTES) return true
        return HardDenyWords.any { it in t }
    }

    fun mayTouchRoute(route: String, allow: Set<String> = allowedRoutes): Boolean {
        val r = normalizeTarget(route) ?: return false
        return !isHardDenied(r) && r in allow
    }

    fun mayTouchSetting(key: String, allow: Set<String> = allowedSettingsKeys): Boolean {
        val k = normalizeTarget(key) ?: return false
        return !isHardDenied(k) && k in allow
    }

    /** Whether a module may replace or cover the screen at [route]. The Modules screen always answers no. */
    fun mayOverride(route: String, allow: Set<String> = allowedRoutes): Boolean = mayTouchRoute(route, allow)

    /** The capabilities in a manifest that hit the hard deny list; any at all refuses the install. */
    fun deniedCapabilities(capabilities: List<String>): List<String> = capabilities.filter(::isHardDenied)

    /**
     * Capabilities that are currently granted: `route:<r>` and `setting:<k>` when allowlisted. Anything else is
     * shown as needed but not granted.
     */
    fun grantedCapabilities(
        capabilities: List<String>,
        routes: Set<String> = allowedRoutes,
        settings: Set<String> = allowedSettingsKeys,
    ): List<String> = capabilities.filter { c ->
        when {
            c.startsWith("route:") -> mayTouchRoute(c.removePrefix("route:"), routes)
            c.startsWith("setting:") -> mayTouchSetting(c.removePrefix("setting:"), settings)
            else -> false
        }
    }
}

/** A zip unpacked and checked, waiting in a staging folder. */
internal sealed interface MusicModuleExtractResult {
    /** [moduleDir] is the manifest's folder inside [stagingDir]. */
    data class Ok(
        val stagingDir: File,
        val moduleDir: File,
        val manifest: MusicModuleManifest,
        val skippedFiles: Int,
    ) : MusicModuleExtractResult

    data class Failed(val problem: MusicModuleProblem) : MusicModuleExtractResult
}

/** Unpacks a module zip into a staging folder with every check from [MusicModuleSecurity] applied. */
internal object MusicModuleZip {

    private class Refused(val problem: MusicModuleProblem) : Exception()

    /**
     * Reads [input] as a zip into [stagingDir] (emptied first). The manifest.json may sit at the zip's root or
     * in the one folder zip tools often wrap everything in. On any failure the staging folder is removed.
     */
    fun extract(input: InputStream, stagingDir: File): MusicModuleExtractResult {
        stagingDir.deleteRecursively()
        if (!stagingDir.mkdirs()) return MusicModuleExtractResult.Failed(MusicModuleProblem.STORAGE)
        return try {
            val skipped = unpack(input, stagingDir)
            val (dir, manifest) = locateManifest(stagingDir)
            if (manifest.runsCode) throw Refused(MusicModuleProblem.RUNS_CODE)
            if (MusicModulePermissions.deniedCapabilities(manifest.capabilities).isNotEmpty()) throw Refused(MusicModuleProblem.TOUCHES_PROTECTED)
            val missing = manifest.files.any { rel -> !File(dir, rel).isFile }
            if (missing) throw Refused(MusicModuleProblem.MISSING_FILES)
            MusicModuleExtractResult.Ok(stagingDir, dir, manifest, skipped)
        } catch (e: Refused) {
            stagingDir.deleteRecursively()
            MusicModuleExtractResult.Failed(e.problem)
        } catch (e: ZipException) {
            stagingDir.deleteRecursively()
            MusicModuleExtractResult.Failed(MusicModuleProblem.NOT_A_ZIP)
        } catch (e: IOException) {
            stagingDir.deleteRecursively()
            MusicModuleExtractResult.Failed(MusicModuleProblem.NOT_A_ZIP)
        } catch (e: IllegalArgumentException) {
            // ZipInputStream throws this for entry names that are not valid text
            stagingDir.deleteRecursively()
            MusicModuleExtractResult.Failed(MusicModuleProblem.UNSAFE_ZIP)
        }
    }

    private fun unpack(input: InputStream, target: File): Int {
        val base = target.canonicalFile
        val prefix = base.path.trimEnd(File.separatorChar) + File.separatorChar
        var entries = 0
        var files = 0
        var skipped = 0
        var total = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                if (entries > MusicModuleSecurity.MAX_ENTRIES) throw Refused(MusicModuleProblem.ZIP_TOO_BIG)
                val path = when (val check = MusicModuleSecurity.checkEntryName(entry.name, entry.isDirectory)) {
                    MusicModuleSecurity.PathCheck.Hostile -> throw Refused(MusicModuleProblem.UNSAFE_ZIP)
                    MusicModuleSecurity.PathCheck.Skip -> { skipped++; continue }
                    is MusicModuleSecurity.PathCheck.Safe -> check.path
                }
                if (entry.isDirectory) continue
                when (MusicModuleSecurity.fileDecision(path)) {
                    MusicModuleSecurity.FileDecision.CODE -> throw Refused(MusicModuleProblem.RUNS_CODE)
                    MusicModuleSecurity.FileDecision.SKIP -> { skipped++; continue }
                    MusicModuleSecurity.FileDecision.KEEP -> Unit
                }
                val file = File(base, path)
                val resolved = file.canonicalFile
                if (!resolved.path.startsWith(prefix)) throw Refused(MusicModuleProblem.UNSAFE_ZIP)
                // the same name twice is a trick to swap a file after it was checked
                if (resolved.exists()) throw Refused(MusicModuleProblem.UNSAFE_ZIP)
                resolved.parentFile?.let { parent ->
                    if (parent.exists() && !parent.isDirectory) throw Refused(MusicModuleProblem.UNSAFE_ZIP)
                    parent.mkdirs()
                }
                val isManifest = path.substringAfterLast('/') == "manifest.json"
                val limit = minOf(
                    if (isManifest) MusicModuleSecurity.MAX_MANIFEST_BYTES.toLong() else MusicModuleSecurity.MAX_FILE_BYTES,
                    MusicModuleSecurity.MAX_TOTAL_BYTES - total,
                )
                val written = copyCapped(zip, resolved, limit, entry.compressedSize)
                if (written < 0) {
                    resolved.delete()
                    throw Refused(if (isManifest) MusicModuleProblem.MANIFEST_TOO_BIG else MusicModuleProblem.ZIP_TOO_BIG)
                }
                total += written
                files++
            }
        }
        if (entries == 0) throw Refused(MusicModuleProblem.NOT_A_ZIP)
        if (files == 0) throw Refused(MusicModuleProblem.NO_MANIFEST)
        return skipped
    }

    private fun locateManifest(staging: File): Pair<File, MusicModuleManifest> {
        val atRoot = File(staging, "manifest.json")
        val dir = when {
            atRoot.isFile -> staging
            else -> {
                val children = staging.listFiles().orEmpty()
                val only = children.singleOrNull()?.takeIf { it.isDirectory }
                only?.takeIf { File(it, "manifest.json").isFile } ?: throw Refused(MusicModuleProblem.NO_MANIFEST)
            }
        }
        val text = File(dir, "manifest.json").readText(Charsets.UTF_8)
        return when (val parsed = MusicModuleManifestParser.parse(text)) {
            is MusicModuleManifestResult.Ok -> dir to parsed.manifest
            is MusicModuleManifestResult.Invalid -> throw Refused(parsed.problem)
        }
    }

    /** Copies one entry, returning -1 once it passes [limit] or unpacks far past its packed size. */
    private fun copyCapped(input: InputStream, file: File, limit: Long, compressedSize: Long): Long {
        var written = 0L
        val buffer = ByteArray(16 * 1024)
        file.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                if (written > limit) return -1
                if (MusicModuleSecurity.exceedsCompressionRatio(written, compressedSize)) return -1
                out.write(buffer, 0, read)
            }
        }
        return written
    }

    /** Reads at most [limit] bytes; null when there is more. */
    fun readCapped(input: InputStream, limit: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return out.toByteArray()
            total += read
            if (total > limit) return null
            out.write(buffer, 0, read)
        }
    }
}
