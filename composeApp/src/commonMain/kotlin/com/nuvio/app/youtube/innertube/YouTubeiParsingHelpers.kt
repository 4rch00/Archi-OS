package com.nuvio.app.youtube.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Small, null-safe JSON navigation helpers shared by [YouTubeiParser] and [YouTubeiClient].
 * None of these throw on unexpected shapes; missing paths simply read as null.
 */

internal fun JsonElement?.o(key: String): JsonObject? =
    (this as? JsonObject)?.get(key) as? JsonObject

internal fun JsonElement?.a(key: String): JsonArray? =
    (this as? JsonObject)?.get(key) as? JsonArray

internal fun JsonElement?.s(key: String): String? =
    ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull

internal fun JsonElement?.boolVal(key: String): Boolean? =
    ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.booleanOrNull

internal fun JsonElement?.intVal(key: String): Int? {
    val primitive = (this as? JsonObject)?.get(key) as? JsonPrimitive ?: return null
    return primitive.intOrNull ?: primitive.doubleOrNull?.toInt()
}

/**
 * Best-effort readable text from any of YouTube's text wrappers:
 * - `{"simpleText": "..."}`
 * - `{"runs": [{"text": "..."}, ...]}` (runs are joined without separator)
 * - `{"content": "..."}` (newer ViewModel shapes, e.g. lockup titles, attributedDescription)
 * - a bare JSON string primitive
 */
internal fun JsonElement?.ytText(): String? {
    if (this == null || this is JsonNull) return null
    if (this is JsonPrimitive) return this.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    val obj = this as? JsonObject ?: return null
    obj.s("simpleText")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    obj.a("runs")?.let { runs ->
        val joined = buildString {
            for (run in runs) {
                val text = (run as? JsonObject)?.s("text") ?: continue
                append(text)
            }
        }.trim()
        if (joined.isNotEmpty()) return joined
    }
    obj.s("content")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return null
}

/** Last thumbnail URL in a `thumbnails` array (YouTube orders them smallest to largest). */
internal fun JsonArray?.lastThumbnailUrl(): String? {
    val arr = this ?: return null
    for (i in arr.indices.reversed()) {
        val url = (arr[i] as? JsonObject)?.s("url")?.trim()
        if (!url.isNullOrEmpty()) return url
    }
    return null
}

/**
 * Thumbnail URL under the common wrappers:
 * `thumbnail.thumbnails[]`, `thumbnails[].thumbnails[]`, `image.sources[]`, `sources[]`.
 */
internal fun JsonElement?.ytThumbnailUrl(): String? {
    val obj = this as? JsonObject ?: return null
    obj.o("thumbnail")?.a("thumbnails").lastThumbnailUrl()?.let { return it }
    obj.a("thumbnails")?.let { arr ->
        arr.lastThumbnailUrl()?.let { return it }
        for (i in arr.indices.reversed()) {
            val nested = (arr[i] as? JsonObject)?.a("thumbnails").lastThumbnailUrl()
            if (!nested.isNullOrEmpty()) return nested
        }
    }
    obj.o("image")?.a("sources").lastThumbnailUrl()?.let { return it }
    obj.a("sources").lastThumbnailUrl()?.let { return it }
    return null
}

/** Depth-first collection of every object stored under [key], preserving document order. */
internal fun collectObjects(root: JsonElement?, key: String): List<JsonObject> {
    val out = mutableListOf<JsonObject>()

    fun walk(node: JsonElement?) {
        when (node) {
            is JsonObject -> {
                (node[key] as? JsonObject)?.let(out::add)
                for (value in node.values) walk(value)
            }
            is JsonArray -> for (item in node) walk(item)
            else -> Unit
        }
    }

    walk(root)
    return out
}

/** Depth-first first string stored directly under [key] anywhere in the tree. */
internal fun findStringDeep(root: JsonElement?, key: String): String? = when (root) {
    is JsonObject -> (root[key] as? JsonPrimitive)?.contentOrNull
        ?: root.values.firstNotNullOfOrNull { findStringDeep(it, key) }
    is JsonArray -> root.firstNotNullOfOrNull { findStringDeep(it, key) }
    else -> null
}

/** Normalized view of a `metadataBadgeRenderer` or a thumbnail time-status overlay badge. */
internal data class BadgeInfo(
    val label: String?,
    val style: String?,
    val iconType: String?,
)

/**
 * Reads both `badges` / `ownerBadges` metadata badges and `thumbnailOverlays` time-status
 * badges (LIVE / UPCOMING live on the thumbnail overlay of classic videoRenderer rows).
 */
internal fun collectBadges(obj: JsonElement?): List<BadgeInfo> {
    val o = obj as? JsonObject ?: return emptyList()
    val out = mutableListOf<BadgeInfo>()

    for (key in arrayOf("badges", "ownerBadges")) {
        val arr = o.a(key) ?: continue
        for (item in arr) {
            val badge = (item as? JsonObject)?.o("metadataBadgeRenderer") ?: continue
            out += BadgeInfo(
                label = badge.s("label")?.trim()?.takeIf { it.isNotEmpty() },
                style = badge.s("style")?.takeIf { it.isNotEmpty() },
                iconType = badge.o("icon")?.s("iconType")?.takeIf { it.isNotEmpty() },
            )
        }
    }
    val overlays = o.a("thumbnailOverlays") ?: return out
    for (item in overlays) {
        val status = (item as? JsonObject)?.o("thumbnailOverlayTimeStatusRenderer") ?: continue
        out += BadgeInfo(
            label = status.o("text").ytText(),
            style = status.s("style")?.takeIf { it.isNotEmpty() },
            iconType = status.o("icon")?.s("iconType")?.takeIf { it.isNotEmpty() },
        )
    }
    return out
}

internal fun isLiveBadge(badge: BadgeInfo): Boolean {
    val style = badge.style.orEmpty().uppercase()
    val icon = badge.iconType.orEmpty().uppercase()
    val label = badge.label.orEmpty().trim().uppercase()
    return style.contains("LIVE") || icon == "LIVE" || label == "LIVE" || label.startsWith("LIVE ")
}

internal fun isUpcomingBadge(badge: BadgeInfo): Boolean {
    val style = badge.style.orEmpty().uppercase()
    val icon = badge.iconType.orEmpty().uppercase()
    val label = badge.label.orEmpty().trim().uppercase()
    return style.contains("UPCOMING") || style.contains("SCHEDULED") || style.contains("PREMIERE") ||
        icon.contains("UPCOMING") ||
        label.contains("UPCOMING") || label.contains("SCHEDULED") || label.contains("PREMIERE")
}

private val DURATION_PATTERN = Regex("""^\d{1,3}(?::\d{2}){1,2}$""")

/** True for "mm:ss" / "h:mm:ss" style duration labels. */
internal fun isDurationText(text: String?): Boolean {
    val t = text?.trim() ?: return false
    return DURATION_PATTERN.matches(t)
}

/** Non-blank trimmed string or null. */
internal fun String?.cleanOrNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
