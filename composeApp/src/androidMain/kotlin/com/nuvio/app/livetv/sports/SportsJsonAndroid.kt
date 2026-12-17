package com.nuvio.app.livetv.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

/**
 * org.json bridges for the Android-only sports code still using org.json (feeds, repository).
 * The shared models/parsers live in commonMain.
 */

/** Strings in an org.json array (blanks dropped), matching the old shared helper. */
internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).ifBlank { null } }

/** org.json entry point for [SportsExtras.parse]; the parsing itself is shared. */
internal fun SportsExtras.parse(root: JSONObject, ev: SportsEvent, sport: Sport): GameExtras =
    this.parse(Json.parseToJsonElement(root.toString()) as JsonObject, ev, sport)
