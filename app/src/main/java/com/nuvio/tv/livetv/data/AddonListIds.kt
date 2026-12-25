package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.PlaylistSource
import java.security.MessageDigest

private const val MANIFEST_SUFFIX = "/manifest.json"

/**
 * An add-on's address as its list is saved: without "/manifest.json" (in any letter case) and
 * without a trailing slash, keeping any "?…" part. The phone and desktop apps write it the same way.
 */
internal fun addonListBase(addonUrl: String): String {
    val clean = addonUrl.trim().trimEnd('/')
    val q = clean.indexOf('?')
    var path = (if (q >= 0) clean.substring(0, q) else clean).trimEnd('/')
    if (path.endsWith(MANIFEST_SUFFIX, ignoreCase = true)) path = path.dropLast(MANIFEST_SUFFIX.length).trimEnd('/')
    return if (q >= 0) path + clean.substring(q) else path
}

/**
 * The id of an add-on's list for one catalog: "addon_" and the first 32 hex characters of the
 * SHA-256 of "<base>|<catalogId>|<type>". The same on the TV, phone and desktop, so two devices
 * that add the same list merge into one, and safe to use as a file name.
 */
internal fun addonListId(addonUrl: String, catalogId: String, type: String?): String {
    val key = "${addonListBase(addonUrl)}|$catalogId|${liveCatalogType(type)}"
    val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
    return "addon_" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(32)
}

/** Whether [source] is the add-on catalog list for this add-on URL/type and catalog id. */
internal fun isSameAddonCatalog(
    source: PlaylistSource,
    addonUrl: String,
    type: String?,
    catalogId: String
): Boolean = source.isAddon &&
    addonListBase(source.url) == addonListBase(addonUrl) &&
    liveCatalogType(source.addonType) == liveCatalogType(type) &&
    source.addonCatalog == catalogId

/**
 * A playlist or guide id as a file name. Ids saved by earlier versions (or synced from another
 * device) can hold "/" or be very long ("addon|https://…|catalog"), which made folders or names
 * too long to save. Those are written under a hash of the id; every other id is used as it is,
 * so files saved before stay where they are.
 */
internal fun fileNameForId(id: String): String {
    val safe = id.length <= 100 && id.none { it == '/' || it == '\\' || it == '\u0000' }
    if (safe) return id
    val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
    return "id_" + digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(32)
}
