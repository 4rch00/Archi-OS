package com.nuvio.app.livetv.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Small kotlinx.serialization JSON helpers used by the shared sports models/parsers. They keep
 * the same "missing or wrong type gives the fallback" behaviour the org.json calls had.
 */

/** Parses [raw] as a JSON object; throws on malformed JSON or a non-object value (like JSONObject(raw)). */
internal fun jsonObjectOf(raw: String): JsonObject =
    Json.parseToJsonElement(raw) as? JsonObject ?: error("Expected a JSON object")

internal fun JsonObject.obj(name: String): JsonObject? = this[name] as? JsonObject
internal fun JsonObject.arr(name: String): JsonArray? = this[name] as? JsonArray
internal fun JsonArray.objAt(index: Int): JsonObject? = getOrNull(index) as? JsonObject

/** String value of [name], or [fallback] when missing/null (org.json optString). */
internal fun JsonObject.str(name: String, fallback: String = ""): String {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content
}

/** Like [str] but blank values and the literal "null" count as absent. */
internal fun JsonObject.strOrNull(name: String): String? =
    this.str(name).takeIf { it.isNotBlank() && it != "null" }

internal fun JsonObject.bool(name: String, fallback: Boolean = false): Boolean {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return when (p.content.lowercase()) {
        "true" -> true
        "false" -> false
        else -> fallback
    }
}

internal fun JsonObject.int(name: String, fallback: Int = 0): Int {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content.toIntOrNull() ?: p.content.toDoubleOrNull()?.toInt() ?: fallback
}

internal fun JsonObject.long(name: String, fallback: Long = 0L): Long {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content.toLongOrNull() ?: p.content.toDoubleOrNull()?.toLong() ?: fallback
}

internal fun JsonObject.double(name: String, fallback: Double = Double.NaN): Double {
    val p = this[name] as? JsonPrimitive ?: return fallback
    if (p is JsonNull) return fallback
    return p.content.toDoubleOrNull() ?: fallback
}

/** A raw value as text (org.json opt(name)?.toString()): primitives give their content, JSON null "null". */
internal fun JsonObject.text(name: String): String? {
    val el = this[name] ?: return null
    return when (el) {
        is JsonNull -> "null"
        is JsonPrimitive -> el.content
        else -> el.toString()
    }
}

/** A number stored as a JSON number or numeric string, or null. */
internal fun JsonObject.numberOrNull(name: String): Double? {
    val p = this[name] as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.content.toDoubleOrNull()
}

internal fun JsonArray?.objs(): List<JsonObject> =
    this?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonArray?.strs(): List<String> =
    this?.mapNotNull { el ->
        val p = el as? JsonPrimitive ?: return@mapNotNull null
        if (p is JsonNull) null else p.content.ifBlank { null }
    }.orEmpty()

internal fun JsonObject?.strMap(): Map<String, String> {
    val o = this ?: return emptyMap()
    return o.keys.associateWith { key -> o.str(key) }
}
