package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.nuvio.app.music.engine.data.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** GitHub project and release links, and picking the module zip from a release. The parts without network are pure. */
internal object MusicModuleGitHub {
    /** A project, and the release [tag] when the link named one; null means the newest release. */
    data class Link(val owner: String, val repo: String, val tag: String?)

    /** A release's module zip as GitHub lists it; [stamp] changes whenever the file is uploaded again. */
    data class Release(val tag: String, val asset: String, val url: String, val stamp: String, val size: Long)

    sealed interface Found {
        data class Newest(val release: Release) : Found
        data object NoRelease : Found
        data object NoModule : Found
        data object Unreachable : Found
    }

    /** The words a release file's name may carry to mark it as a module zip. */
    val MARKERS = listOf("mochyymodule", "nuviomodule", "nuvio-module")

    private val Name = Regex("[A-Za-z0-9._-]{1,100}")
    private val FileViews = setOf("blob", "raw", "issues", "pulls", "actions", "wiki")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** github.com/owner/repo, with /releases, /releases/latest, /releases/tag/v1 or /tree/… after it; `owner/repo` alone works too. */
    fun parse(link: String): Link? {
        val trimmed = link.trim().removeSuffix("/")
        if (trimmed.isEmpty()) return null
        val bare = Regex("^([A-Za-z0-9._-]{1,100})/([A-Za-z0-9._-]{1,100})$").matchEntire(trimmed)
        if (bare != null && !trimmed.contains("://") && !trimmed.contains("github.com", ignoreCase = true)) {
            val (owner, repo) = bare.destructured
            if (owner == "." || owner == ".." || repo == "." || repo == "..") return null
            return Link(owner, repo.removeSuffix(".git"), null)
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) return null
        val rest = trimmed.removePrefix("https://").removePrefix("www.")
        if (!rest.startsWith("github.com/", ignoreCase = true)) return null
        val parts = rest.substringAfter('/').substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (!Name.matches(owner) || !Name.matches(repo) || owner == ".." || repo == ".." || owner == "." || repo == ".") return null
        if (parts.getOrNull(2) in FileViews) return null
        val tag = if (parts.getOrNull(2) == "releases" && parts.getOrNull(3) == "tag") {
            parts.getOrNull(4)?.takeIf { Name.matches(it) && it != "." && it != ".." }
        } else null
        return Link(owner, repo, tag)
    }

    fun apiUrl(link: Link): String =
        "https://api.github.com/repos/${link.owner}/${link.repo}/releases/" + (link.tag?.let { "tags/$it" } ?: "latest")

    /**
     * The module zip in a release's JSON: a `.zip` with one of [MARKERS] in its name; with none marked, the only
     * `.zip` the release has. Only https files from GitHub's own download host, within the download cap.
     */
    fun pickRelease(releaseJson: String): Release? {
        val release = runCatching { json.parseToJsonElement(releaseJson) }.getOrNull() as? JsonObject ?: return null
        val assets = release["assets"] as? JsonArray ?: return null
        val zips = assets.mapNotNull { element ->
            val asset = element as? JsonObject ?: return@mapNotNull null
            val name = asset["name"].text() ?: return@mapNotNull null
            val url = asset["browser_download_url"].text() ?: return@mapNotNull null
            val size = (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0L
            if (!name.endsWith(".zip", ignoreCase = true)) return@mapNotNull null
            if (!url.startsWith("https://github.com/") || size > MusicModuleSecurity.MAX_DOWNLOAD_BYTES) return@mapNotNull null
            val stamp = "${asset["id"].text().orEmpty()}:${asset["updated_at"].text().orEmpty()}:$size"
            Release(tag = "", asset = name, url = url, stamp = stamp, size = size)
        }
        val marked = zips.filter { z -> MARKERS.any { z.asset.contains(it, ignoreCase = true) } }
        val pick = marked.firstOrNull() ?: zips.singleOrNull() ?: return null
        val tag = release["tag_name"].text() ?: release["name"].text() ?: pick.asset
        return pick.copy(tag = tag.take(60))
    }

    /** Asks GitHub for the release, without downloading the zip. Blocking. */
    fun release(client: OkHttpClient, link: Link): Found {
        val text = try {
            val request = Request.Builder().url(apiUrl(link))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Nuvio")
                .build()
            client.newCall(request).execute().use { response ->
                // latest skips drafts and pre-releases, so a project with only those reads as having none
                if (response.code == 404) return Found.NoRelease
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                (response.body ?: throw IOException("empty")).byteStream().use { MusicModuleZip.readCapped(it, 2L * 1024 * 1024) }
                    ?.toString(Charsets.UTF_8) ?: throw IOException("too big")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Found.Unreachable
        }
        return pickRelease(text)?.let { Found.Newest(it) } ?: Found.NoModule
    }
}

/**
 * Adds and updates modules from a link, a GitHub project, a file on the phone, a catalog entry or an essentials
 * pack. All work runs off the main thread; zip downloads wait while Data saver is saving.
 */
object MusicModuleInstaller {
    private val mutex = Mutex()
    private var counter = 0

    private val client: OkHttpClient by lazy {
        Http.client.newBuilder()
            .followSslRedirects(false)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    /** A link the listener typed: a GitHub project or release, `owner/repo`, or an https zip. */
    suspend fun installFromLink(context: Context, link: String): MusicModuleInstallResult {
        val text = link.trim()
        if (text.isEmpty()) return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_LINK)
        MusicModuleGitHub.parse(text)?.let { return installFromGitHub(context, it, catalogId = null) }
        if (!text.contains("://")) return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_LINK)
        if (!MusicModuleCatalogParser.isHttpsLink(text)) return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_HTTPS)
        return downloadAndInstall(context, text, MusicModuleSource(MusicModuleSourceType.LINK, url = text), updateId = null)
    }

    /** A GitHub project link, `owner/repo`, or a release link. */
    suspend fun installFromGitHub(context: Context, link: String): MusicModuleInstallResult {
        val parsed = MusicModuleGitHub.parse(link) ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_LINK)
        return installFromGitHub(context, parsed, catalogId = null)
    }

    /** A zip the listener picked with the system file picker. */
    suspend fun installFromUri(context: Context, uri: Uri): MusicModuleInstallResult = withContext(Dispatchers.IO) {
        MusicModuleHost.init(context)
        val store = MusicModuleHost.store ?: return@withContext MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
        val name = fileNameOf(context, uri)
        mutex.withLock {
            val file = tempFile(context)
            try {
                val copied = context.contentResolver.openInputStream(uri)?.use { input -> copyCapped(input, file, null) }
                    ?: return@withLock MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_ZIP)
                if (!copied) return@withLock MusicModuleInstallResult.Failed(MusicModuleProblem.DOWNLOAD_TOO_BIG)
                // a zip that names a service gets the same site checks as one added from a link
                MusicModuleServiceInstall.zipProblem(file)?.let { return@withLock MusicModuleInstallResult.Failed(it) }
                file.inputStream().use { store.install(it, MusicModuleSource(MusicModuleSourceType.FILE, fileName = name.take(120))) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_ZIP)
            } finally {
                file.delete()
            }
        }
    }

    /** An entry from a store catalog. */
    suspend fun installFromCatalog(context: Context, entry: MusicModuleCatalogEntry): MusicModuleInstallResult {
        MusicModuleGitHub.parse(entry.url)?.let { return installFromGitHub(context, it, catalogId = entry.sourceId, catalogUrl = entry.url) }
        if (!MusicModuleCatalogParser.isHttpsLink(entry.url)) return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_HTTPS)
        val source = MusicModuleSource(MusicModuleSourceType.CATALOG, url = entry.url, catalogId = entry.sourceId)
        return downloadAndInstall(context, entry.url, source, updateId = null)
    }

    /** An essentials pack: its GitHub release, refused when the file does not match the list's sha-256 pin. Starts off like every module. */
    suspend fun installEssential(context: Context, pack: MusicModuleEssential): MusicModuleInstallResult {
        val link = MusicModuleGitHub.parse(pack.link) ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_LINK)
        return installFromGitHub(context, link, catalogId = pack.sourceId, pin = pack.sha256)
    }

    private suspend fun installFromGitHub(
        context: Context,
        link: MusicModuleGitHub.Link,
        catalogId: String?,
        catalogUrl: String? = null,
        pin: String? = null,
        updateId: String? = null,
    ): MusicModuleInstallResult {
        val found = withContext(Dispatchers.IO) { MusicModuleGitHub.release(client, link) }
        val release = when (found) {
            is MusicModuleGitHub.Found.Newest -> found.release
            MusicModuleGitHub.Found.NoRelease -> return MusicModuleInstallResult.Failed(MusicModuleProblem.NO_RELEASE)
            MusicModuleGitHub.Found.NoModule -> return MusicModuleInstallResult.Failed(MusicModuleProblem.NO_MODULE_IN_RELEASE)
            MusicModuleGitHub.Found.Unreachable -> return MusicModuleInstallResult.Failed(MusicModuleProblem.UNREACHABLE)
        }
        val source = MusicModuleSource(
            type = MusicModuleSourceType.GITHUB,
            url = catalogUrl ?: "https://github.com/${link.owner}/${link.repo}",
            owner = link.owner,
            repo = link.repo,
            tag = release.tag,
            stamp = release.stamp,
            catalogId = catalogId,
        )
        return downloadAndInstall(context, release.url, source, updateId, pin)
    }

    private suspend fun downloadAndInstall(
        context: Context,
        url: String,
        source: MusicModuleSource,
        updateId: String?,
        pin: String? = null,
    ): MusicModuleInstallResult = withContext(Dispatchers.IO) {
        MusicModuleHost.init(context)
        val store = MusicModuleHost.store ?: return@withContext MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
        if (!MusicDataSaver.allowsTransfers()) return@withContext MusicModuleInstallResult.Failed(MusicModuleProblem.DATA_SAVER)
        mutex.withLock {
            // a link to a service (or to its manifest.json) installs as a web-service module, not a zip
            if (pin == null) {
                installService(store, url, source, updateId)?.let { return@withLock it }
            }
            val file = tempFile(context)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val ok = try {
                    val request = Request.Builder().url(url).header("User-Agent", "Nuvio").build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        if (!response.request.url.isHttps) throw IOException("not https")
                        val body = response.body ?: throw IOException("empty")
                        if (body.contentLength() > MusicModuleSecurity.MAX_DOWNLOAD_BYTES) return@use false
                        body.byteStream().use { copyCapped(it, file, digest) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return@withLock MusicModuleInstallResult.Failed(MusicModuleProblem.UNREACHABLE)
                }
                if (!ok) return@withLock MusicModuleInstallResult.Failed(MusicModuleProblem.DOWNLOAD_TOO_BIG)
                if (pin != null) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(pin, ignoreCase = true)) return@withLock MusicModuleInstallResult.Failed(MusicModuleProblem.CHANGED_FILE)
                }
                MusicModuleServiceInstall.zipProblem(file)?.let { return@withLock MusicModuleInstallResult.Failed(it) }
                file.inputStream().use { input ->
                    if (updateId != null) store.update(updateId, input, source) else store.install(input, source)
                }
            } finally {
                file.delete()
            }
        }
    }

    /**
     * Installs the service a link points at, when it points at one: the link names a `manifest.json`, or is a plain
     * address with a `manifest.json` below it. Returns null when the link is not a service (the caller then tries it
     * as a zip). The manifest is fetched by the same locked-down fetcher module calls use: https only, a public
     * website name, no private address, no redirect to another host, size capped. Blocking-free: runs on the caller's
     * IO thread under the installer's lock.
     */
    private suspend fun installService(
        store: MusicModuleStore,
        link: String,
        source: MusicModuleSource,
        updateId: String?,
    ): MusicModuleInstallResult? {
        val plan = MusicModuleServiceInstall.plan(link) ?: return null
        val host = plan.manifestUrl.toHttpUrlOrNull()?.host ?: return null
        val fetched = MusicSafeFetcher(MusicModuleSourceHttp).get(
            plan.manifestUrl, setOf(host), MusicModuleSecurity.MAX_MANIFEST_BYTES,
        )
        val body = when (fetched) {
            is MusicFetchResult.Failed ->
                return if (plan.definite) MusicModuleInstallResult.Failed(MusicModuleServiceInstall.problemOf(fetched)) else null
            is MusicFetchResult.Ok -> fetched.body
        }
        // a plain address that answers with something that is not a manifest is left to the zip route
        if (!plan.definite && !looksLikeJsonObject(body)) return null
        return when (val built = MusicModuleServiceInstall.build(body.toString(Charsets.UTF_8), plan.manifestUrl)) {
            is MusicModuleServiceInstall.Built.Failed -> MusicModuleInstallResult.Failed(built.problem)
            is MusicModuleServiceInstall.Built.Ok -> {
                val input = ByteArrayInputStream(built.zip)
                if (updateId != null) store.update(updateId, input, source) else store.install(input, source)
            }
        }
    }

    private fun looksLikeJsonObject(bytes: ByteArray): Boolean {
        if (MusicModuleServiceInstall.isZip(bytes)) return false
        val head = bytes.toString(Charsets.UTF_8).removePrefix("﻿").trimStart()
        return head.startsWith("{")
    }

    /**
     * Asks each module's source whether a newer copy waits and sets the Update flag. GitHub modules compare the
     * release tag and file stamp; catalog modules compare the catalog's version. Plain links and files are not
     * checked (nothing to compare without downloading). Skipped while Data saver is saving unless [force].
     */
    suspend fun checkUpdates(context: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        MusicModuleHost.init(context)
        val store = MusicModuleHost.store ?: return@withContext
        if (!force && MusicDataSaver.saving()) return@withContext
        for (module in store.modules.value) {
            val source = module.source
            when {
                source.type == MusicModuleSourceType.GITHUB && source.owner != null && source.repo != null -> {
                    val found = MusicModuleGitHub.release(client, MusicModuleGitHub.Link(source.owner, source.repo, null))
                    val release = (found as? MusicModuleGitHub.Found.Newest)?.release ?: continue
                    val changed = release.tag != source.tag || release.stamp != source.stamp
                    store.markUpdate(module.id, if (changed) release.tag else null)
                }
                source.type == MusicModuleSourceType.CATALOG -> {
                    val offered = MusicModuleCatalogs.entries().firstOrNull { it.url == source.url || (it.id != null && it.id == module.id) }
                    val version = offered?.version ?: continue
                    store.markUpdate(module.id, if (MusicModuleVersions.isNewer(version, module.version)) version else null)
                }
            }
        }
    }

    /** Fetches the newer copy from where the module came from and swaps it in; the old copy stays on any failure. */
    suspend fun update(context: Context, id: String): MusicModuleInstallResult {
        MusicModuleHost.init(context)
        val module = MusicModuleHost.store?.find(id) ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_INSTALLED)
        val source = module.source
        return when (source.type) {
            MusicModuleSourceType.GITHUB -> {
                val owner = source.owner ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NO_UPDATE_SOURCE)
                val repo = source.repo ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NO_UPDATE_SOURCE)
                installFromGitHub(
                    context, MusicModuleGitHub.Link(owner, repo, null), source.catalogId,
                    catalogUrl = source.url, updateId = id,
                )
            }
            MusicModuleSourceType.LINK, MusicModuleSourceType.CATALOG -> {
                val url = source.url?.takeIf(MusicModuleCatalogParser::isHttpsLink)
                    ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.NO_UPDATE_SOURCE)
                downloadAndInstall(context, url, source, updateId = id)
            }
            MusicModuleSourceType.FILE -> MusicModuleInstallResult.Failed(MusicModuleProblem.NO_UPDATE_SOURCE)
        }
    }

    private fun tempFile(context: Context): File {
        val dir = File(context.cacheDir, "music-module-downloads").apply { mkdirs() }
        return File(dir, "module-${System.currentTimeMillis()}-${counter++}.zip")
    }

    /** Copies at most the download cap; false when there was more. */
    private fun copyCapped(input: InputStream, file: File, digest: MessageDigest?): Boolean {
        var written = 0L
        val buffer = ByteArray(16 * 1024)
        file.outputStream().use { out ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                written += read
                if (written > MusicModuleSecurity.MAX_DOWNLOAD_BYTES) return false
                digest?.update(buffer, 0, read)
                out.write(buffer, 0, read)
            }
        }
        return true
    }

    private fun fileNameOf(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
}
