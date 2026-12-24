package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Installing a module that lives on a server instead of in a zip. The link (a catalog entry, or one the listener
 * typed) points at the service or at its `manifest.json`; the manifest is fetched through the same locked-down
 * fetcher the module's later calls use, checked, and stored as an ordinary installed module: a one-file zip, so
 * every rule the store applies to zips (ids, sizes, no code, no protected capabilities) applies here too.
 */
internal object MusicModuleServiceInstall {

    /** Where to look for a service manifest: [definite] when the link itself names a `.json` file. */
    data class Plan(val manifestUrl: String, val definite: Boolean)

    sealed interface Built {
        class Ok(val id: String, val base: String, val zip: ByteArray) : Built
        class Failed(val problem: MusicModuleProblem) : Built
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * What to fetch for a link. A link naming a `.json` file is the manifest itself. A plain link (no query, no
     * `.zip`) is a service whose manifest sits at `manifest.json` below it, tried first; if it is not one, the link
     * is treated as a zip as before. Null for a link that can only be a zip.
     */
    fun plan(link: String): Plan? {
        val url = link.trim().toHttpUrlOrNull() ?: return null
        if (!url.isHttps) return null
        val last = url.pathSegments.lastOrNull { it.isNotEmpty() }.orEmpty()
        return when {
            last.endsWith(".json", ignoreCase = true) -> Plan(url.newBuilder().fragment(null).build().toString(), definite = true)
            last.endsWith(".zip", ignoreCase = true) -> null
            url.encodedQuery != null || url.encodedFragment != null -> null
            else -> {
                val segments = url.pathSegments.filter { it.isNotEmpty() }
                val builder = url.newBuilder().encodedPath("/")
                segments.forEach { builder.addPathSegment(it) }
                builder.addPathSegment("manifest.json")
                Plan(builder.build().toString(), definite = false)
            }
        }
    }

    /** True for a body that is a zip: it starts with the local file header or an empty archive's end record. */
    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte())

    /**
     * Turns a fetched manifest into the one-file zip the store installs. The module is given the id `web.<id>` so it
     * can never take the place of a zip module, and its `url` is set to the service's link: the manifest's own when
     * it names one, otherwise the place it was fetched from. Every site is checked on the way.
     */
    fun build(manifestText: String, manifestUrl: String): Built {
        if (manifestText.toByteArray(Charsets.UTF_8).size > MusicModuleSecurity.MAX_MANIFEST_BYTES) {
            return Built.Failed(MusicModuleProblem.MANIFEST_TOO_BIG)
        }
        val root = runCatching { json.parseToJsonElement(manifestText.removePrefix("﻿")) }.getOrNull() as? JsonObject
            ?: return Built.Failed(MusicModuleProblem.BAD_MANIFEST)
        if (MusicSourceManifestParser.isWebsiteManifest(root)) return Built.Failed(MusicModuleProblem.NOT_A_MODULE)

        val declared = root["url"].text()
        val serviceLink = declared ?: manifestUrl
        val base = when (val b = MusicSourceManifestParser.normalizeBase(serviceLink)) {
            is MusicSourceManifestParser.BaseResult.Ok -> b.base
            is MusicSourceManifestParser.BaseResult.Bad -> return Built.Failed(problemOf(b.reason))
        }
        val host = base.toHttpUrlOrNull()?.host.orEmpty()
        val named = root["id"].text() ?: root["name"].text() ?: host
        val prefixed = if (named.trim().lowercase().startsWith("web.")) named else "web.$named"
        val id = MusicModuleSecurity.sanitizeId(prefixed) ?: return Built.Failed(MusicModuleProblem.BAD_MANIFEST)

        val fields = LinkedHashMap(root)
        fields["id"] = JsonPrimitive(id)
        fields["url"] = JsonPrimitive(base)
        val text = JsonObject(fields).toString()

        // the same reading the store will do: kinds, code, protected capabilities, listed files
        val manifest = when (val parsed = MusicModuleManifestParser.parse(text)) {
            is MusicModuleManifestResult.Ok -> parsed.manifest
            is MusicModuleManifestResult.Invalid -> return Built.Failed(parsed.problem)
        }
        if (manifest.runsCode) return Built.Failed(MusicModuleProblem.RUNS_CODE)
        if (MusicModulePermissions.deniedCapabilities(manifest.capabilities).isNotEmpty()) return Built.Failed(MusicModuleProblem.TOUCHES_PROTECTED)
        if (manifest.files.isNotEmpty()) return Built.Failed(MusicModuleProblem.MISSING_FILES)
        // the sites it lists: all of them must be plain public names
        when (val service = MusicSourceManifestParser.parse(id, manifest.name, manifest.kinds, text)) {
            is MusicSourceParse.Invalid -> return Built.Failed(problemOf(service.reason))
            is MusicSourceParse.Ok -> Unit
        }
        return Built.Ok(id, base, zipOf(text))
    }

    /** One file, `manifest.json`, in a zip. */
    fun zipOf(manifestText: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestText.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /**
     * A zip that names a service gets the same site checks before it is installed. Reads only the zip's own
     * `manifest.json` (at the root or in the one folder zip tools wrap things in), capped. Null when the zip has no
     * service to check, or is not readable (the install itself reports that).
     */
    fun zipProblem(file: File): MusicModuleProblem? {
        val text = runCatching { manifestTextOf(file) }.getOrNull() ?: return null
        return manifestProblem(text)
    }

    /** The problem with the service a manifest names, or null when it names none or names a good one. */
    fun manifestProblem(text: String): MusicModuleProblem? {
        val root = runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject ?: return null
        if (root["url"].text() == null && root["domains"] == null) return null
        val manifest = (MusicModuleManifestParser.parse(text) as? MusicModuleManifestResult.Ok)?.manifest ?: return null
        // a look that happens to carry a link is not a service
        if (manifest.kinds.none { it in MusicSourceManifestParser.SERVICE_KINDS }) return null
        return when (val parsed = MusicSourceManifestParser.parse(manifest.id, manifest.name, manifest.kinds, text)) {
            is MusicSourceParse.Ok -> null
            is MusicSourceParse.Invalid -> {
                // a manifest with domains but no link of its own is not a service; the store reads it as it is
                if (parsed.reason == MusicSourceInvalid.NO_SERVICE_LINK) null else problemOf(parsed.reason)
            }
        }
    }

    private fun manifestTextOf(file: File): String? {
        try {
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                var entries = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > MusicModuleSecurity.MAX_ENTRIES) return null
                    val name = entry.name
                    val atRoot = name == "manifest.json"
                    val inOneFolder = name.endsWith("/manifest.json") && name.count { it == '/' } == 1
                    if (entry.isDirectory || !(atRoot || inOneFolder)) continue
                    val bytes = MusicModuleZip.readCapped(zip, MusicModuleSecurity.MAX_MANIFEST_BYTES.toLong()) ?: return null
                    return bytes.toString(Charsets.UTF_8)
                }
            }
        } catch (e: ZipException) {
            return null
        } catch (e: IOException) {
            return null
        } catch (e: IllegalArgumentException) {
            return null
        }
        return null
    }

    fun problemOf(reason: MusicSourceInvalid): MusicModuleProblem = when (reason) {
        MusicSourceInvalid.NOT_HTTPS -> MusicModuleProblem.NOT_HTTPS
        MusicSourceInvalid.NOT_JSON -> MusicModuleProblem.BAD_MANIFEST
        MusicSourceInvalid.NO_SERVICE_LINK -> MusicModuleProblem.BAD_MANIFEST
        MusicSourceInvalid.BAD_HOST -> MusicModuleProblem.BAD_MANIFEST
        MusicSourceInvalid.BAD_DOMAIN -> MusicModuleProblem.BAD_MANIFEST
        MusicSourceInvalid.TOO_MANY_DOMAINS -> MusicModuleProblem.BAD_MANIFEST
    }

    /** What a failed fetch of a service manifest means for the listener. */
    fun problemOf(failed: MusicFetchResult.Failed): MusicModuleProblem = when (failed.failure) {
        MusicSourceFailure.TOO_BIG -> MusicModuleProblem.MANIFEST_TOO_BIG
        MusicSourceFailure.BLOCKED_REQUEST, MusicSourceFailure.REDIRECT_REFUSED -> MusicModuleProblem.BAD_MANIFEST
        else -> MusicModuleProblem.UNREACHABLE
    }
}
