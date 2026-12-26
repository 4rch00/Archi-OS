package com.nuvio.app.features.addons

import com.nuvio.app.core.storage.AppFileCache

/** Keeps the last answer of each add-on, so nothing has to wait for the network at the start. */
internal object ManifestMemory {
    private fun path(manifestUrl: String) =
        "addons/${manifestUrl.length}_${manifestUrl.hashCode().toUInt()}.json"

    fun load(manifestUrl: String): AddonManifest? = runCatching {
        AppFileCache.read(path(manifestUrl))
            ?.takeIf(String::isNotBlank)
            ?.let { payload -> AddonManifestParser.parse(manifestUrl = manifestUrl, payload = payload) }
    }.getOrNull()

    fun save(manifestUrl: String, payload: String) {
        runCatching { AppFileCache.write(path(manifestUrl), payload) }
    }
}
