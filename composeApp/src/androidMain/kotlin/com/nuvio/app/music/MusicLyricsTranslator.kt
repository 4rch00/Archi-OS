// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.

package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.music.engine.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Which service translates the lyrics. Google needs no key; the rest use the listener's own key. */
internal enum class LyricsTranslationProvider(
    val id: String,
    val label: String,
    val chatUrl: String = "",
    val defaultModel: String = "",
    val needsKey: Boolean = true,
    /** An AI model: the translate, romanize and sounds-like modes and extra instructions apply. */
    val isAi: Boolean = true,
    /** The listener types the address of the server, for Ollama and a custom endpoint. */
    val editableEndpoint: Boolean = false,
) {
    GOOGLE("google", "Google Translate", needsKey = false, isAi = false),
    DEEPL("deepl", "DeepL", isAi = false),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "openrouter/auto"),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
    GEMINI("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash"),
    CLAUDE("claude", "Anthropic Claude", "https://api.anthropic.com/v1/messages", "claude-haiku-5-5"),
    GROQ("groq", "Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile"),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com/chat/completions", "deepseek-chat"),
    MISTRAL("mistral", "Mistral", "https://api.mistral.ai/v1/chat/completions", "mistral-small-latest"),
    OLLAMA("ollama", "Ollama", "http://localhost:11434/v1/chat/completions", "llama3.2", needsKey = false, editableEndpoint = true),
    CUSTOM("custom", "Custom endpoint", "", "", needsKey = false, editableEndpoint = true);

    companion object {
        fun fromId(id: String?): LyricsTranslationProvider = entries.firstOrNull { it.id == id } ?: GOOGLE
    }
}

/** What the service is asked to produce for each line. */
internal enum class LyricsTranslationMode(val id: String) {
    TRANSLATE("translate"),
    ROMANIZE("romanize"),
    /** The sound of each line, written in the target language's own script. */
    TRANSCRIBE("transcribe");

    companion object {
        fun fromId(id: String?): LyricsTranslationMode = entries.firstOrNull { it.id == id } ?: TRANSLATE
    }
}

internal data class LyricsLanguage(val code: String, val name: String)

internal object LyricsTranslationLanguages {
    val all: List<LyricsLanguage> = listOf(
        LyricsLanguage("en", "English"),
        LyricsLanguage("es", "Spanish"),
        LyricsLanguage("fr", "French"),
        LyricsLanguage("de", "German"),
        LyricsLanguage("it", "Italian"),
        LyricsLanguage("pt", "Portuguese"),
        LyricsLanguage("nl", "Dutch"),
        LyricsLanguage("sv", "Swedish"),
        LyricsLanguage("pl", "Polish"),
        LyricsLanguage("ru", "Russian"),
        LyricsLanguage("uk", "Ukrainian"),
        LyricsLanguage("tr", "Turkish"),
        LyricsLanguage("ar", "Arabic"),
        LyricsLanguage("hi", "Hindi"),
        LyricsLanguage("id", "Indonesian"),
        LyricsLanguage("vi", "Vietnamese"),
        LyricsLanguage("th", "Thai"),
        LyricsLanguage("ja", "Japanese"),
        LyricsLanguage("ko", "Korean"),
        LyricsLanguage("zh-CN", "Chinese (Simplified)"),
        LyricsLanguage("zh-TW", "Chinese (Traditional)"),
    )

    fun nameOf(code: String): String =
        all.firstOrNull { it.code.equals(code, ignoreCase = true) }?.name ?: code

    /** The listener's own language when it is one of the list, otherwise English. */
    fun defaultFor(locale: Locale): String {
        val language = locale.language.lowercase(Locale.ROOT)
        if (language == "zh") return "zh-CN"
        return all.firstOrNull { it.code == language }?.code ?: "en"
    }
}

internal data class LyricsTranslationRequest(
    val provider: LyricsTranslationProvider,
    val apiKey: String,
    val model: String,
    val endpoint: String,
    val targetLanguage: String,
    val mode: LyricsTranslationMode,
    val customPrompt: String,
)

internal enum class LyricsTranslationFailure {
    NO_LYRICS,
    MISSING_TARGET,
    MISSING_KEY,
    INVALID_ENDPOINT,
    NETWORK,
    SERVICE_ERROR,
    BAD_RESPONSE,
    LINE_COUNT_MISMATCH,
}

/** A failure shown in plain words. [detail] is the service's own message, already shortened; never a key. */
internal data class LyricsTranslationError(
    val failure: LyricsTranslationFailure,
    val detail: String? = null,
)

internal sealed interface LyricsTranslationOutcome {
    data class Translated(val lines: List<String>) : LyricsTranslationOutcome
    data class Failed(val error: LyricsTranslationError) : LyricsTranslationOutcome
}

/** The state the lyrics view reads: idle, working, done, or the last failure. */
internal sealed interface LyricsTranslationStatus {
    data object Idle : LyricsTranslationStatus
    data object Translating : LyricsTranslationStatus
    data object Done : LyricsTranslationStatus
    data class Failed(val error: LyricsTranslationError) : LyricsTranslationStatus
}

/** One translation service. Each call takes one batch of lines and gives back the same number of lines, or a failure. */
internal interface LyricsTranslationEngine {
    val provider: LyricsTranslationProvider

    /** The most characters one request may carry. */
    val charBudget: Int get() = 6_000

    /** The most lines one request may carry. */
    val maxLinesPerRequest: Int get() = 60

    suspend fun translateBatch(lines: List<String>, request: LyricsTranslationRequest): LyricsTranslationOutcome
}

internal fun engineFor(provider: LyricsTranslationProvider): LyricsTranslationEngine = when (provider) {
    LyricsTranslationProvider.GOOGLE -> GoogleLyricsEngine
    LyricsTranslationProvider.DEEPL -> DeepLLyricsEngine
    LyricsTranslationProvider.CLAUDE -> AnthropicLyricsEngine
    else -> OpenAiCompatibleLyricsEngine(provider)
}

/**
 * Translates lyric lines with the chosen service, in batches, and keeps the result on disk per
 * song, service, model and language so the same song does not cost another request.
 */
internal object MusicLyricsTranslator {

    suspend fun translate(
        songId: String,
        lines: List<String>,
        request: LyricsTranslationRequest,
    ): LyricsTranslationOutcome {
        if (lines.isEmpty()) return fail(LyricsTranslationFailure.NO_LYRICS)
        if (request.targetLanguage.isBlank()) return fail(LyricsTranslationFailure.MISSING_TARGET)
        val sourceHash = sha256Hex(lines.joinToString("\n"))
        val cacheKey = LyricsTranslationCache.keyFor(songId, request, sourceHash)
        LyricsTranslationCache.read(cacheKey, sourceHash, lines.size)?.let {
            return LyricsTranslationOutcome.Translated(it)
        }
        if (request.provider.needsKey && request.apiKey.isBlank()) return fail(LyricsTranslationFailure.MISSING_KEY)

        val engine = engineFor(request.provider)
        val translated = ArrayList<String>(lines.size)
        for (range in LyricsTranslationBatches.plan(lines, engine.charBudget, engine.maxLinesPerRequest)) {
            val batch = lines.subList(range.first, range.last + 1)
            when (val outcome = engine.translateBatch(batch, request)) {
                is LyricsTranslationOutcome.Translated -> translated += outcome.lines
                is LyricsTranslationOutcome.Failed -> return outcome
            }
        }
        if (translated.size != lines.size) return fail(LyricsTranslationFailure.LINE_COUNT_MISMATCH)
        LyricsTranslationCache.write(cacheKey, sourceHash, translated)
        return LyricsTranslationOutcome.Translated(translated)
    }

    private fun fail(failure: LyricsTranslationFailure, detail: String? = null) =
        LyricsTranslationOutcome.Failed(LyricsTranslationError(failure, detail))
}

/** Cuts lines into batches that stay within the character budget and the line limit. Batches are contiguous and cover every line. */
internal object LyricsTranslationBatches {
    fun plan(lines: List<String>, charBudget: Int, maxLines: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        var budget = 0
        for (i in lines.indices) {
            val cost = lines[i].length + 1
            val count = i - start
            if (count > 0 && (count >= maxLines || budget + cost > charBudget)) {
                out += start until i
                start = i
                budget = 0
            }
            budget += cost
        }
        if (lines.isNotEmpty()) out += start until lines.size
        return out
    }
}

internal data class LyricsPrompt(val system: String, val user: String)

internal object LyricsTranslationPrompts {

    fun build(
        mode: LyricsTranslationMode,
        targetLanguageName: String,
        lines: List<String>,
        customPrompt: String,
    ): LyricsPrompt {
        val count = lines.size
        val text = lines.joinToString("\n")
        val task = when (mode) {
            LyricsTranslationMode.TRANSLATE ->
                "Translate the following $count lyric lines into $targetLanguageName. Keep the meaning, prefer natural phrasing, and keep it singable."
            LyricsTranslationMode.ROMANIZE ->
                "Romanize the following $count lyric lines into Latin letters a-z only, with no accents. Japanese becomes romaji, Chinese becomes pinyin without tone marks, Korean becomes Revised Romanization, and other scripts get their usual transliteration. Do not translate the meaning. A line already in Latin letters stays the same."
            LyricsTranslationMode.TRANSCRIBE ->
                "Write how the following $count lyric lines sound, phonetically, in $targetLanguageName's own writing system. Do not translate the meaning. A line already in $targetLanguageName's writing system stays the same."
        }
        val system = "You are a precise lyrics assistant. Reply with only a JSON array of strings: one string for each input line, in the same order, with exactly $count items. An empty input line is an empty string. No explanations."
        val wishes = customPrompt.trim().takeIf { it.isNotEmpty() }
            ?.let { "\n\nExtra instructions from the listener (follow them, but keep the JSON array and the line count):\n$it" }
            .orEmpty()
        return LyricsPrompt(
            system = system,
            user = "$task\n\nLines ($count):\n$text\n\nOutput exactly $count strings in a JSON array.$wishes",
        )
    }
}

internal val translationJson = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * Reads the JSON array of lines out of a model's reply. Code fences and text around the array are
 * tolerated. Null when the array is missing or its length is not [expected], since a shifted
 * translation would sit under the wrong lyric.
 */
internal fun parseLineArray(content: String, expected: Int): List<String>? {
    val unfenced = content.trim()
        .removePrefix("```json")
        .removePrefix("```")
        .removeSuffix("```")
        .trim()
    val start = unfenced.indexOf('[')
    val end = unfenced.lastIndexOf(']')
    if (start < 0 || end <= start) return null
    val array = runCatching { translationJson.parseToJsonElement(unfenced.substring(start, end + 1)) as? JsonArray }
        .getOrNull() ?: return null
    if (array.size != expected) return null
    return array.map { element ->
        when (element) {
            is JsonNull -> ""
            is JsonPrimitive -> element.contentOrNull.orEmpty()
            else -> ""
        }
    }
}

/**
 * Reads the lines out of a Google Translate reply. The reply is split into pieces that are joined
 * back before being cut on the line marker. Null when the marker count does not match [expected].
 */
internal fun parseGoogleResponse(body: String, expected: Int): List<String>? {
    val root = runCatching { translationJson.parseToJsonElement(body).jsonArray }.getOrNull() ?: return null
    val segments = root.getOrNull(0) as? JsonArray ?: return null
    val joined = buildString {
        for (segment in segments) {
            val piece = (segment as? JsonArray)?.getOrNull(0) as? JsonPrimitive ?: continue
            append(piece.content)
        }
    }
    val parts = joined.split(Regex("\\s*@@@\\s*")).map { it.trim() }
    return parts.takeIf { it.size == expected }
}

/** DeepL's own code for a language, or the code as typed when DeepL is not known to need another. */
internal fun deepLTargetCode(code: String): String = when (code.lowercase(Locale.ROOT)) {
    "en" -> "EN-US"
    "pt" -> "PT-BR"
    "zh-cn", "zh" -> "ZH"
    "zh-tw" -> "ZH-HANT"
    else -> code.uppercase(Locale.ROOT)
}

internal object LyricsEndpoints {

    private val PrivateIpv4 = Regex("^(?:10\\.\\d{1,3}|192\\.168|172\\.(?:1[6-9]|2\\d|3[01]))\\.\\d{1,3}\\.\\d{1,3}$")

    /** Plain http only for this phone or the home network, for a model on your own computer. Anything else must be https. */
    fun allowsUrl(url: HttpUrl): Boolean {
        if (url.isHttps) return true
        val host = url.host
        return host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local") ||
            PrivateIpv4.matches(host)
    }

    /** The chat address a request goes to. Null when the address is missing or not allowed. */
    fun chatUrl(provider: LyricsTranslationProvider, typed: String): HttpUrl? {
        val trimmed = typed.trim()
        val base = if (provider.editableEndpoint && trimmed.isNotBlank()) trimmed else provider.chatUrl
        if (base.isBlank()) return null
        val full = if (provider.editableEndpoint && trimmed.isNotBlank() && !base.endsWith("/chat/completions")) {
            base.trimEnd('/') + "/chat/completions"
        } else {
            base
        }
        val url = full.toHttpUrlOrNull() ?: return null
        return url.takeIf { allowsUrl(it) }
    }
}

private val llmClient: OkHttpClient by lazy {
    Http.client.newBuilder()
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()
}

private val shortClient: OkHttpClient by lazy {
    Http.client.newBuilder()
        .callTimeout(15, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()
}

private val formType = "application/json; charset=utf-8".toMediaType()

private class TranslationReply(val code: Int, val body: String)

/** One POST, with the body read in full. Null when the request itself failed (no connection, timeout). */
private suspend fun postTranslation(
    client: OkHttpClient,
    url: HttpUrl,
    headers: Map<String, String>,
    body: okhttp3.RequestBody,
): TranslationReply? = withContext(Dispatchers.IO) {
    runCatching {
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.post(body).build()
        client.newCall(request).execute().use { response ->
            TranslationReply(response.code, response.body?.string().orEmpty())
        }
    }.getOrNull()
}

private fun serviceFailure(reply: TranslationReply): LyricsTranslationOutcome.Failed {
    val detail = runCatching {
        val error = translationJson.parseToJsonElement(reply.body).jsonObject["error"]
        when (error) {
            is JsonObject -> error["message"]?.jsonPrimitive?.contentOrNull
            is JsonPrimitive -> error.contentOrNull
            else -> null
        }
    }.getOrNull()?.take(200)
    return LyricsTranslationOutcome.Failed(
        LyricsTranslationError(
            LyricsTranslationFailure.SERVICE_ERROR,
            detail ?: "HTTP ${reply.code}",
        ),
    )
}

private val networkFailure = LyricsTranslationOutcome.Failed(
    LyricsTranslationError(LyricsTranslationFailure.NETWORK),
)

/** Google's own web endpoint: no key, undocumented, so every failure degrades to a plain error. */
private object GoogleLyricsEngine : LyricsTranslationEngine {
    override val provider = LyricsTranslationProvider.GOOGLE
    override val charBudget = 1_500
    override val maxLinesPerRequest = 100

    // lines are joined with this marker: a plain newline is re-flowed by the service and every translation lands on the wrong line
    private const val LINE_MARKER = "\n@@@\n"

    override suspend fun translateBatch(
        lines: List<String>,
        request: LyricsTranslationRequest,
    ): LyricsTranslationOutcome {
        requestBatch(lines, request.targetLanguage)?.let { return LyricsTranslationOutcome.Translated(it) }
        // a batch that comes back with its markers mangled is asked line by line so nothing can misalign
        val results = lines.map { line -> requestBatch(listOf(line), request.targetLanguage)?.singleOrNull() }
        if (results.all { it == null }) return networkFailure
        return LyricsTranslationOutcome.Translated(results.mapIndexed { index, value -> value ?: lines[index] })
    }

    private suspend fun requestBatch(lines: List<String>, target: String): List<String>? {
        val base = "https://translate.googleapis.com/translate_a/single".toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addQueryParameter("client", "gtx")
            .addQueryParameter("sl", "auto")
            .addQueryParameter("tl", target)
            .addQueryParameter("dt", "t")
            .addQueryParameter("q", lines.joinToString(LINE_MARKER))
            .build()
        val reply = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder().url(url).header("Accept", "application/json").get().build()
                shortClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) response.body?.string() else null
                }
            }.getOrNull()
        } ?: return null
        return parseGoogleResponse(reply, lines.size)
    }
}

/** DeepL's text endpoint: one translation per line, in the order sent. */
private object DeepLLyricsEngine : LyricsTranslationEngine {
    override val provider = LyricsTranslationProvider.DEEPL
    override val charBudget = 1_000_000
    override val maxLinesPerRequest = 50

    override suspend fun translateBatch(
        lines: List<String>,
        request: LyricsTranslationRequest,
    ): LyricsTranslationOutcome {
        // keys ending in :fx belong to the free plan, which has its own address
        val address = if (request.apiKey.endsWith(":fx")) {
            "https://api-free.deepl.com/v2/translate"
        } else {
            "https://api.deepl.com/v2/translate"
        }
        val url = address.toHttpUrlOrNull() ?: return LyricsTranslationOutcome.Failed(
            LyricsTranslationError(LyricsTranslationFailure.INVALID_ENDPOINT),
        )
        val form = FormBody.Builder().apply {
            lines.forEach { add("text", it) }
            add("target_lang", deepLTargetCode(request.targetLanguage))
        }.build()
        val reply = postTranslation(
            shortClient,
            url,
            mapOf("Authorization" to "DeepL-Auth-Key ${request.apiKey}"),
            form,
        ) ?: return networkFailure
        if (reply.code !in 200..299) return serviceFailure(reply)
        val texts = runCatching {
            translationJson.parseToJsonElement(reply.body).jsonObject["translations"]?.jsonArray
                ?.map { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
        }.getOrNull() ?: return LyricsTranslationOutcome.Failed(
            LyricsTranslationError(LyricsTranslationFailure.BAD_RESPONSE),
        )
        if (texts.size != lines.size) return LyricsTranslationOutcome.Failed(
            LyricsTranslationError(LyricsTranslationFailure.LINE_COUNT_MISMATCH),
        )
        return LyricsTranslationOutcome.Translated(texts)
    }
}

/** OpenAI's chat format, which OpenRouter, OpenAI, Gemini, Groq, DeepSeek, Mistral, Ollama and a custom server all speak. */
private class OpenAiCompatibleLyricsEngine(
    override val provider: LyricsTranslationProvider,
) : LyricsTranslationEngine {

    override suspend fun translateBatch(
        lines: List<String>,
        request: LyricsTranslationRequest,
    ): LyricsTranslationOutcome {
        val url = LyricsEndpoints.chatUrl(provider, request.endpoint)
            ?: return LyricsTranslationOutcome.Failed(LyricsTranslationError(LyricsTranslationFailure.INVALID_ENDPOINT))
        val prompt = LyricsTranslationPrompts.build(
            request.mode,
            LyricsTranslationLanguages.nameOf(request.targetLanguage),
            lines,
            request.customPrompt,
        )
        val body = buildJsonObject {
            if (request.model.isNotBlank()) put("model", request.model)
            put("temperature", 0.3)
            put("max_tokens", maxOf(1024, lines.size * 100))
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", prompt.system) })
                add(buildJsonObject { put("role", "user"); put("content", prompt.user) })
            })
        }.toString()
        val headers = buildMap {
            if (request.apiKey.isNotBlank()) put("Authorization", "Bearer ${request.apiKey}")
        }
        val reply = sendWithRetry {
            postTranslation(llmClient, url, headers, body.toRequestBody(formType))
        } ?: return networkFailure
        if (reply.code !in 200..299) return serviceFailure(reply)
        val content = runCatching {
            translationJson.parseToJsonElement(reply.body).jsonObject["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return LyricsTranslationOutcome.Failed(
            LyricsTranslationError(LyricsTranslationFailure.BAD_RESPONSE),
        )
        return parsedOutcome(content, lines.size)
    }
}

/** Anthropic's own messages API, which takes the key in its own header. */
private object AnthropicLyricsEngine : LyricsTranslationEngine {
    override val provider = LyricsTranslationProvider.CLAUDE

    override suspend fun translateBatch(
        lines: List<String>,
        request: LyricsTranslationRequest,
    ): LyricsTranslationOutcome {
        val url = LyricsTranslationProvider.CLAUDE.chatUrl.toHttpUrlOrNull()
            ?: return LyricsTranslationOutcome.Failed(LyricsTranslationError(LyricsTranslationFailure.INVALID_ENDPOINT))
        val prompt = LyricsTranslationPrompts.build(
            request.mode,
            LyricsTranslationLanguages.nameOf(request.targetLanguage),
            lines,
            request.customPrompt,
        )
        val body = buildJsonObject {
            put("model", request.model.ifBlank { provider.defaultModel })
            put("max_tokens", maxOf(1024, lines.size * 100))
            put("temperature", 0.3)
            put("system", prompt.system)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "user"); put("content", prompt.user) })
            })
        }.toString()
        val headers = mapOf(
            "x-api-key" to request.apiKey,
            "anthropic-version" to "2023-06-01",
        )
        val reply = sendWithRetry {
            postTranslation(llmClient, url, headers, body.toRequestBody(formType))
        } ?: return networkFailure
        if (reply.code !in 200..299) return serviceFailure(reply)
        val content = runCatching {
            translationJson.parseToJsonElement(reply.body).jsonObject["content"]?.jsonArray
                ?.mapNotNull { block -> block.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
                ?.joinToString("")
        }.getOrNull() ?: return LyricsTranslationOutcome.Failed(
            LyricsTranslationError(LyricsTranslationFailure.BAD_RESPONSE),
        )
        return parsedOutcome(content, lines.size)
    }
}

private fun parsedOutcome(content: String, expected: Int): LyricsTranslationOutcome {
    if (content.isBlank()) return LyricsTranslationOutcome.Failed(LyricsTranslationError(LyricsTranslationFailure.BAD_RESPONSE))
    val lines = parseLineArray(content, expected)
    return if (lines != null) {
        LyricsTranslationOutcome.Translated(lines)
    } else {
        LyricsTranslationOutcome.Failed(LyricsTranslationError(LyricsTranslationFailure.LINE_COUNT_MISMATCH))
    }
}

/** Retries a failed connection or a server error once more; a client error is not retried. */
private suspend fun sendWithRetry(send: suspend () -> TranslationReply?): TranslationReply? {
    var reply = send()
    if (reply == null || reply.code >= 500) reply = send() ?: reply
    return reply
}

/** Translated lines kept on disk. The file name is a hash of the song, service, model, mode and language. */
internal object LyricsTranslationCache {
    @Volatile
    private var directory: File? = null

    fun attach(directory: File) {
        runCatching { directory.mkdirs() }
        this.directory = directory
    }

    fun keyFor(songId: String, request: LyricsTranslationRequest, sourceHash: String): String =
        sha256Hex(
            listOf(songId, request.provider.id, request.model, request.mode.id, request.targetLanguage, sourceHash)
                .joinToString("|"),
        )

    fun read(key: String, sourceHash: String, expected: Int): List<String>? {
        val file = directory?.let { File(it, "$key.json") } ?: return null
        if (!file.isFile) return null
        return runCatching {
            val root = translationJson.parseToJsonElement(file.readText()).jsonObject
            if (root["source"]?.jsonPrimitive?.contentOrNull != sourceHash) return null
            val lines = root["lines"]?.jsonArray?.map { it.jsonPrimitive.contentOrNull.orEmpty() } ?: return null
            lines.takeIf { it.size == expected }
        }.getOrNull()
    }

    fun write(key: String, sourceHash: String, lines: List<String>) {
        val dir = directory ?: return
        runCatching {
            val body = buildJsonObject {
                put("source", sourceHash)
                put("lines", buildJsonArray { lines.forEach { add(JsonPrimitive(it)) } })
            }.toString()
            val target = File(dir, "$key.json")
            val temp = File(dir, "$key.tmp")
            temp.writeText(body)
            if (!temp.renameTo(target)) {
                target.writeText(body)
                temp.delete()
            }
        }
    }
}

private fun sha256Hex(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** What the lyrics translation and readings are set to. The keys are not in here; see [MusicLyricsTranslationSettings.readKey]. */
internal data class LyricsTranslationSettings(
    val readingsEnabled: Boolean,
    val readingStyle: ReadingStyle,
    val provider: LyricsTranslationProvider,
    val targetLanguage: String,
    val mode: LyricsTranslationMode,
    val customPrompt: String,
    val models: Map<LyricsTranslationProvider, String>,
    val endpoints: Map<LyricsTranslationProvider, String>,
) {
    fun modelFor(provider: LyricsTranslationProvider): String =
        models[provider].orEmpty().ifBlank { provider.defaultModel }

    fun endpointFor(provider: LyricsTranslationProvider): String = endpoints[provider].orEmpty()

    /** Changes when a setting that alters the translation changes, so the lyrics can translate again. */
    fun translationSignature(): String = listOf(
        provider.id,
        targetLanguage,
        mode.id,
        modelFor(provider),
        endpointFor(provider),
        customPrompt,
    ).joinToString("|")

    companion object {
        fun defaults(locale: Locale = Locale.getDefault()) = LyricsTranslationSettings(
            // Mochy turns readings on for Korean listeners only
            readingsEnabled = locale.language.equals("ko", ignoreCase = true),
            readingStyle = ReadingStyle.LATIN,
            provider = LyricsTranslationProvider.GOOGLE,
            targetLanguage = LyricsTranslationLanguages.defaultFor(locale),
            mode = LyricsTranslationMode.TRANSLATE,
            customPrompt = "",
            models = emptyMap(),
            endpoints = emptyMap(),
        )
    }
}

/**
 * Lyrics translation and reading settings, kept per device. The service keys and the server
 * addresses are kept in [MusicSecurePreferences]; nothing else in here is a secret.
 */
internal object MusicLyricsTranslationSettings {
    private const val PLAIN_FILE = "nuvio_music_lyrics_translation"
    private const val SECURE_FILE = "nuvio_music_lyrics_translation_secure"
    private const val SECURE_PLAIN_FALLBACK = "nuvio_music_lyrics_translation_secure_plain"
    private const val CACHE_DIRECTORY = "music_lyrics_translations"

    private const val READINGS = "readings_enabled"
    private const val STYLE = "reading_style"
    private const val PROVIDER = "provider"
    private const val TARGET = "target_language"
    private const val MODE = "mode"
    private const val PROMPT = "custom_prompt"
    private const val MODEL_PREFIX = "model."
    private const val KEY_PREFIX = "key."
    private const val ENDPOINT_PREFIX = "endpoint."

    private val _state = MutableStateFlow(LyricsTranslationSettings.defaults())
    val state: StateFlow<LyricsTranslationSettings> = _state.asStateFlow()

    private var plain: SharedPreferences? = null
    private var secure: SharedPreferences? = null

    @Synchronized
    fun init(context: Context) {
        if (plain != null) return
        val app = context.applicationContext
        val plainStore = app.getSharedPreferences(PLAIN_FILE, Context.MODE_PRIVATE)
        val secureStore = MusicSecurePreferences.open(app, SECURE_FILE, SECURE_PLAIN_FALLBACK)
        LyricsTranslationCache.attach(File(app.filesDir, CACHE_DIRECTORY))
        plain = plainStore
        secure = secureStore
        _state.value = load(plainStore, secureStore)
    }

    /** Changes the settings and keeps them. Before [init] only the in-memory copy changes. */
    fun update(change: (LyricsTranslationSettings) -> LyricsTranslationSettings) {
        synchronized(this) {
            val next = change(_state.value)
            _state.value = next
            val plainStore = plain ?: return
            val secureStore = secure ?: return
            plainStore.edit().apply {
                putBoolean(READINGS, next.readingsEnabled)
                putString(STYLE, next.readingStyle.name)
                putString(PROVIDER, next.provider.id)
                putString(TARGET, next.targetLanguage)
                putString(MODE, next.mode.id)
                putString(PROMPT, next.customPrompt)
                LyricsTranslationProvider.entries.forEach { provider ->
                    val model = next.models[provider]
                    if (model.isNullOrBlank()) remove(MODEL_PREFIX + provider.id)
                    else putString(MODEL_PREFIX + provider.id, model)
                }
            }.apply()
            secureStore.edit().apply {
                LyricsTranslationProvider.entries.forEach { provider ->
                    val endpoint = next.endpoints[provider]?.trim()
                    if (endpoint.isNullOrBlank()) remove(ENDPOINT_PREFIX + provider.id)
                    else putString(ENDPOINT_PREFIX + provider.id, endpoint)
                }
            }.apply()
        }
    }

    /** The service key for [provider], or null when none is saved. Never log this value. */
    fun readKey(provider: LyricsTranslationProvider): String? =
        secure?.getString(KEY_PREFIX + provider.id, null)?.trim()?.takeIf { it.isNotBlank() }

    fun hasKey(provider: LyricsTranslationProvider): Boolean = readKey(provider) != null

    /** Saves a key, or removes it when [key] is null or blank. */
    fun saveKey(provider: LyricsTranslationProvider, key: String?) {
        val store = secure ?: return
        val value = key?.trim()?.takeIf { it.isNotBlank() }
        store.edit().apply {
            if (value == null) remove(KEY_PREFIX + provider.id) else putString(KEY_PREFIX + provider.id, value)
        }.apply()
    }

    /** The request for the current settings, with the saved key for the chosen service. Only AI services take the modes, so others always translate. */
    fun currentRequest(): LyricsTranslationRequest {
        val settings = _state.value
        val provider = settings.provider
        return LyricsTranslationRequest(
            provider = provider,
            apiKey = readKey(provider).orEmpty(),
            model = settings.modelFor(provider),
            endpoint = settings.endpointFor(provider),
            targetLanguage = settings.targetLanguage,
            mode = if (provider.isAi) settings.mode else LyricsTranslationMode.TRANSLATE,
            customPrompt = settings.customPrompt,
        )
    }

    private fun load(plainStore: SharedPreferences, secureStore: SharedPreferences): LyricsTranslationSettings {
        val defaults = LyricsTranslationSettings.defaults()
        return LyricsTranslationSettings(
            readingsEnabled = plainStore.getBoolean(READINGS, defaults.readingsEnabled),
            readingStyle = ReadingStyle.entries.firstOrNull { it.name == plainStore.getString(STYLE, null) }
                ?: defaults.readingStyle,
            provider = LyricsTranslationProvider.fromId(plainStore.getString(PROVIDER, null)),
            targetLanguage = plainStore.getString(TARGET, null)?.takeIf { it.isNotBlank() } ?: defaults.targetLanguage,
            mode = LyricsTranslationMode.fromId(plainStore.getString(MODE, null)),
            customPrompt = plainStore.getString(PROMPT, "").orEmpty(),
            models = LyricsTranslationProvider.entries.mapNotNull { provider ->
                plainStore.getString(MODEL_PREFIX + provider.id, null)?.takeIf { it.isNotBlank() }?.let { provider to it }
            }.toMap(),
            endpoints = LyricsTranslationProvider.entries.mapNotNull { provider ->
                secureStore.getString(ENDPOINT_PREFIX + provider.id, null)?.takeIf { it.isNotBlank() }?.let { provider to it }
            }.toMap(),
        )
    }
}
