package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.createMusicHttpClientEngine
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import nuvio.composeapp.generated.resources.*

data class GeminiSuggestion(
    val type: String,
    val title: String,
    val artist: String,
    val year: Int?,
    val reason: String,
)

data class GeminiAvailableModel(
    val id: String,
    val displayName: String,
)

/**
 * A small direct client for the user's own Gemini API key. Gemini only proposes titles; the app
 * verifies them against YouTube Music before they appear and never lets Gemini choose a stream.
 */
internal object MusicGeminiClient {
    private const val HOST = "https://generativelanguage.googleapis.com"
    private const val TAG = "MusicGeminiClient"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val http by lazy {
        HttpClient(createMusicHttpClientEngine()) {
            install(HttpTimeout) {
                requestTimeoutMillis = 45_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 35_000
            }
        }
    }

    suspend fun generate(apiKey: String, model: String, prompt: String): Result<List<GeminiSuggestion>> = runCatching {
        val key = apiKey.trim()
        if (key.isBlank()) throw MusicTextException(MusicText.Localized(Res.string.music_gemini_error_add_key))
        val modelId = model.trim().ifBlank { GeminiSettings.DEFAULT_MODEL }
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray { add(buildJsonObject { put("text", prompt) }) },
                            )
                        },
                    )
                },
            )
            val generationConfig = buildJsonObject {
                put("temperature", 0.65)
                put("responseMimeType", "application/json")
                if (modelId.startsWith("gemini-3")) {
                    put("thinkingConfig", buildJsonObject { put("thinkingLevel", "low") })
                }
            }
            put("generationConfig", generationConfig)
        }
        val response = http.post("$HOST/v1beta/models/$modelId:generateContent") {
            header("x-goog-api-key", key)
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val raw = response.bodyAsText()
        if (response.status.value !in 200..299) {
            val detail = errorDetail(raw)
            InAppLogger.warn(TAG, "Gemini returned HTTP ${response.status.value} for model=$modelId; detail=$detail")
            throw MusicTextException(friendlyError(response.status.value, raw))
        }
        val root = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            ?: throw MusicTextException(MusicText.Localized(Res.string.music_gemini_error_unusable_response))
        val text = firstCandidateText(root) ?: throw MusicTextException(
            MusicText.Localized(Res.string.music_gemini_error_no_suggestions),
        )
        parseSuggestions(text)
    }

    private fun firstCandidateText(root: JsonObject): String? {
        val candidates = root["candidates"] as? JsonArray
        val content = (candidates?.firstOrNull() as? JsonObject)?.get("content") as? JsonObject
        val parts = content?.get("parts") as? JsonArray
        val text = (parts?.firstOrNull() as? JsonObject)?.get("text") as? JsonPrimitive ?: return null
        return text.contentOrNull
            ?.trim()
            ?.removePrefix("```json")
            ?.removePrefix("```")
            ?.removeSuffix("```")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    suspend fun listModels(apiKey: String): Result<List<GeminiAvailableModel>> = runCatching {
        val key = apiKey.trim()
        require(key.isNotBlank()) { "No saved Gemini API key." }

        buildList {
            var pageToken: String? = null
            var pages = 0
            do {
                val url = buildString {
                    append("$HOST/v1beta/models")
                    pageToken?.let { append("?pageToken=").append(it.encodeURLParam()) }
                }
                val response = http.get(url) {
                    header("x-goog-api-key", key)
                }
                val responseBody = response.bodyAsText()
                if (response.status.value !in 200..299) {
                    throw IllegalStateException("Couldn't load Gemini models (HTTP ${response.status.value}).")
                }
                val root = json.parseToJsonElement(responseBody) as? JsonObject ?: JsonObject(emptyMap())
                val models = root["models"] as? JsonArray ?: JsonArray(emptyList())
                for (element in models) {
                    val model = element as? JsonObject ?: continue
                    val methods = model["supportedGenerationMethods"] as? JsonArray ?: continue
                    if (methods.none { (it as? JsonPrimitive)?.contentOrNull == "generateContent" }) continue
                    val id = model.str("name").removePrefix("models/").trim()
                    if (id.isBlank()) continue
                    add(
                        GeminiAvailableModel(
                            id = id,
                            displayName = model.str("displayName").trim().ifBlank { id },
                        ),
                    )
                }
                pageToken = root.str("nextPageToken").takeIf { it.isNotBlank() && it != "null" }
                pages++
            } while (pageToken != null && pages < 20)
        }.distinctBy { it.id }.sortedBy { it.displayName.lowercase() }
    }

    private fun errorDetail(raw: String): String = runCatching {
        val root = json.parseToJsonElement(raw) as? JsonObject
        (root?.get("error") as? JsonObject)?.str("message").orEmpty()
    }.getOrDefault("")
        .replace(Regex("(?i)AIza[0-9A-Za-z_-]{20,}"), "[redacted]")
        .replace(Regex("(?i)(key\\s*[=:]\\s*)[^\\s,;]+"), "$1[redacted]")
        .replace(Regex("\\s+"), " ")
        .take(240)

    /**
     * Reads the JSON Gemini was asked for. Anything malformed or incomplete is dropped rather
     * than shown, so a partial answer can never become a broken row.
     */
    internal fun parseSuggestions(text: String): List<GeminiSuggestion> {
        val payload = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw MusicTextException(MusicText.Localized(Res.string.music_gemini_error_format))
        val items = payload["items"] as? JsonArray
            ?: throw MusicTextException(MusicText.Localized(Res.string.music_gemini_error_no_suggestions))
        return buildList {
            for (element in items) {
                val item = element as? JsonObject ?: continue
                val type = item.str("type").lowercase().ifBlank { "track" }
                val title = item.str("title").trim()
                val artist = item.str("artist").trim()
                if (title.isBlank() || artist.isBlank()) continue
                if (type != "track" && type != "album") continue
                add(
                    GeminiSuggestion(
                        type = type,
                        title = title,
                        artist = artist,
                        year = item.int("year").takeIf { it > 1900 },
                        reason = item.str("reason").trim(),
                    ),
                )
            }
        }.distinctBy { "${it.type}|${it.title.lowercase()}|${it.artist.lowercase()}" }
    }

    private fun friendlyError(code: Int, raw: String): MusicText {
        val detail = runCatching {
            val root = json.parseToJsonElement(raw) as? JsonObject
            (root?.get("error") as? JsonObject)?.str("message").orEmpty()
        }.getOrDefault("")
        return when (code) {
            400 -> if (detail.contains("API key", ignoreCase = true)) {
                MusicText.Localized(Res.string.music_gemini_error_rejected_key)
            } else {
                MusicText.Localized(Res.string.music_gemini_error_bad_request)
            }
            401, 403 -> MusicText.Localized(Res.string.music_gemini_error_forbidden)
            404 -> MusicText.Localized(Res.string.music_gemini_error_model_missing)
            429 -> MusicText.Localized(Res.string.music_gemini_error_quota)
            in 500..599 -> MusicText.Localized(Res.string.music_gemini_error_unavailable)
            else -> detail.takeIf { it.isNotBlank() }?.let { MusicText.Raw(it) }
                ?: MusicText.Localized(Res.string.music_gemini_error_http, listOf(code))
        }
    }

    private fun JsonObject.str(key: String): String =
        (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String): Int =
        (get(key) as? JsonPrimitive)?.intOrNull ?: 0

    private fun String.encodeURLParam(): String = buildString {
        for (byte in this@encodeURLParam.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() || ch in "-_.~") {
                append(ch)
            } else {
                append('%')
                append(HEX_DIGITS[c ushr 4])
                append(HEX_DIGITS[c and 0x0F])
            }
        }
    }

    private const val HEX_DIGITS = "0123456789ABCDEF"
}
