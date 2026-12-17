package com.nuvio.app.livetv.platform

import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Lenient JSON reader shared by the Live TV source files (forgiving reads of missing/null values). */
internal val liveTvJson: Json = Json { isLenient = true; ignoreUnknownKeys = true }

/** Missing, null or non-scalar values read as "". */
internal fun JsonObject.jsonString(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

/** Missing/null/non-scalar values read as null. */
internal fun JsonObject.jsonStringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.jsonObject(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.jsonArray(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.jsonInt(key: String, default: Int = 0): Int =
    (this[key] as? JsonPrimitive)?.intOrNull ?: default

internal fun JsonObject.jsonLong(key: String, default: Long = 0L): Long =
    (this[key] as? JsonPrimitive)?.longOrNull ?: default

internal fun JsonObject.jsonDouble(key: String, default: Double = 0.0): Double =
    (this[key] as? JsonPrimitive)?.doubleOrNull ?: default

internal fun JsonObject.jsonBoolean(key: String, default: Boolean = false): Boolean {
    val primitive = this[key] as? JsonPrimitive ?: return default
    val content = primitive.contentOrNull ?: return default
    return when {
        content.equals("true", ignoreCase = true) -> true
        content.equals("false", ignoreCase = true) -> false
        else -> default
    }
}

/** A missing key and a JSON null both count as null (as the Android reader treated them). */
internal fun JsonObject.jsonIsNull(key: String): Boolean {
    val value = this[key]
    return value == null || value is JsonNull
}

/** Reads a value that already is a JsonElement, or parses its JSON text (e.g. Android JSONObject values). */
internal fun toLiveTvJsonElement(value: Any?): JsonElement? = when (value) {
    null -> null
    is JsonElement -> value
    else -> runCatching { liveTvJson.parseToJsonElement(value.toString()) }.getOrNull()
}

/** XMLTV timestamps are UTC, written "yyyyMMddHHmmss +0000". */
internal fun xmltvUtcTimestamp(epochMs: Long): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.UTC)
    fun two(value: Int): String = if (value in 0..9) "0$value" else value.toString()
    val year = dt.year.toString().padStart(4, '0')
    return "$year${two(dt.month.ordinal + 1)}${two(dt.day)}${two(dt.hour)}${two(dt.minute)}${two(dt.second)} +0000"
}
