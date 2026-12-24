package com.nuvio.app.music

// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0: the index parsing, the
// on-disk index cache and the RBJ biquad design follow its AutoEq and equalizer code.
// Correction profiles come from the AutoEq project (https://github.com/jaakkopasanen/AutoEq).

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The sample rate AutoEq designs its filters for. */
private const val DesignSampleRateHz = 48_000.0

internal enum class MusicAutoEqFilterType { PEAK, LOW_SHELF, HIGH_SHELF }

internal data class MusicAutoEqFilter(
    val type: MusicAutoEqFilterType,
    val frequencyHz: Double,
    val gainDb: Double,
    val q: Double,
)

/** A headphone correction as AutoEq writes it: a preamp plus parametric filters. */
internal class MusicAutoEqProfile(
    val preampDb: Double,
    val filters: List<MusicAutoEqFilter>,
) {
    private val sections = filters.map(::designSection)

    /** Total response in dB at [frequencyHz], preamp included. */
    fun gainDbAt(frequencyHz: Double): Double {
        val omega = 2.0 * PI * frequencyHz.coerceIn(1.0, DesignSampleRateHz / 2) / DesignSampleRateHz
        return sections.fold(preampDb) { sum, section -> sum + section.magnitudeDb(omega) }
    }

    /** Mean response in dB across [lowHz, highHz], sampled evenly on a log scale. */
    fun averageGainDb(lowHz: Double, highHz: Double): Double {
        val low = lowHz.coerceAtLeast(1.0)
        val high = highHz.coerceAtLeast(low)
        val samples = 8
        var total = 0.0
        for (i in 0 until samples) {
            val fraction = (i + 0.5) / samples
            total += gainDbAt(low * (high / low).pow(fraction))
        }
        return total / samples
    }
}

/** One second-order section, normalised so that a0 is 1. */
private class MusicAutoEqBiquad(
    private val b0: Double,
    private val b1: Double,
    private val b2: Double,
    private val a1: Double,
    private val a2: Double,
) {
    /** Magnitude in dB at the digital frequency [omega], in radians per sample. */
    fun magnitudeDb(omega: Double): Double {
        val cos1 = cos(omega)
        val sin1 = sin(omega)
        val cos2 = cos(2.0 * omega)
        val sin2 = sin(2.0 * omega)
        val numRe = b0 + b1 * cos1 + b2 * cos2
        val numIm = -(b1 * sin1 + b2 * sin2)
        val denRe = 1.0 + a1 * cos1 + a2 * cos2
        val denIm = -(a1 * sin1 + a2 * sin2)
        val ratio = (numRe * numRe + numIm * numIm) / max(denRe * denRe + denIm * denIm, 1e-20)
        return 10.0 * log10(max(ratio, 1e-20))
    }
}

/** RBJ cookbook design for the three filter types AutoEq writes. */
private fun designSection(filter: MusicAutoEqFilter): MusicAutoEqBiquad {
    val frequency = filter.frequencyHz.coerceIn(10.0, DesignSampleRateHz * 0.49)
    val omega = 2.0 * PI * frequency / DesignSampleRateHz
    val cosW = cos(omega)
    val sinW = sin(omega)
    val q = filter.q.coerceIn(0.05, 30.0)
    val alpha = sinW / (2.0 * q)
    val a = 10.0.pow(filter.gainDb / 40.0)
    return when (filter.type) {
        MusicAutoEqFilterType.PEAK -> normalised(
            1 + alpha * a, -2 * cosW, 1 - alpha * a,
            1 + alpha / a, -2 * cosW, 1 - alpha / a,
        )
        MusicAutoEqFilterType.LOW_SHELF -> {
            val t = 2 * sqrt(a) * alpha
            normalised(
                a * ((a + 1) - (a - 1) * cosW + t),
                2 * a * ((a - 1) - (a + 1) * cosW),
                a * ((a + 1) - (a - 1) * cosW - t),
                (a + 1) + (a - 1) * cosW + t,
                -2 * ((a - 1) + (a + 1) * cosW),
                (a + 1) + (a - 1) * cosW - t,
            )
        }
        MusicAutoEqFilterType.HIGH_SHELF -> {
            val t = 2 * sqrt(a) * alpha
            normalised(
                a * ((a + 1) + (a - 1) * cosW + t),
                -2 * a * ((a - 1) + (a + 1) * cosW),
                a * ((a + 1) + (a - 1) * cosW - t),
                (a + 1) - (a - 1) * cosW + t,
                2 * ((a - 1) - (a + 1) * cosW),
                (a + 1) - (a - 1) * cosW - t,
            )
        }
    }
}

private fun normalised(
    b0: Double, b1: Double, b2: Double,
    a0: Double, a1: Double, a2: Double,
) = MusicAutoEqBiquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

/** One AutoEq result: a headphone as one reviewer measured it. */
internal data class MusicAutoEqEntry(
    val name: String,
    val source: String,
    val rig: String?,
    /** The result's folder under AutoEq's results/ directory, one decoded name per level. */
    val folderSegments: List<String>,
) {
    val key: String get() = folderSegments.joinToString("/")
    val folderName: String get() = folderSegments.last()
    val sourceLabel: String get() = if (rig != null) "$source on $rig" else source
}

/** The headphone whose correction is applied, shown in the Music settings. */
internal data class MusicAutoEqSelection(
    val name: String,
    val sourceLabel: String,
)

internal enum class MusicAutoEqError { OFFLINE, NOT_FOUND, UNAVAILABLE }

internal class MusicAutoEqException(
    val error: MusicAutoEqError,
    cause: Throwable? = null,
) : IOException(error.name, cause)

/** Reads AutoEq's ParametricEQ.txt files and its results index. */
internal object MusicAutoEqParser {
    private val preampPattern = Regex("""^Preamp:\s*([-+]?\d+(?:\.\d+)?)\s*dB""", RegexOption.IGNORE_CASE)
    private val filterPattern = Regex(
        """^Filter\s*\d*\s*:\s*(ON|OFF)\s+(\S+)\s+Fc\s+([-+]?\d+(?:\.\d+)?)\s*Hz\s+Gain\s+([-+]?\d+(?:\.\d+)?)\s*dB\s+Q\s+([-+]?\d+(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val nonAlphanumeric = Regex("[^\\p{L}\\p{N}]+")

    /**
     * Reads a ParametricEQ.txt. Disabled filters and types the equalizer cannot model (LPQ, HPQ)
     * are skipped. Returns null when no usable filter is left.
     */
    fun parse(text: String): MusicAutoEqProfile? {
        var preampDb = 0.0
        val filters = mutableListOf<MusicAutoEqFilter>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            val preamp = preampPattern.find(line)
            if (preamp != null) {
                preampDb = preamp.groupValues[1].toDoubleOrNull() ?: 0.0
                continue
            }
            val match = filterPattern.find(line) ?: continue
            if (!match.groupValues[1].equals("ON", ignoreCase = true)) continue
            val type = filterType(match.groupValues[2]) ?: continue
            val frequency = match.groupValues[3].toDoubleOrNull() ?: continue
            val gain = match.groupValues[4].toDoubleOrNull() ?: continue
            val q = match.groupValues[5].toDoubleOrNull() ?: continue
            if (frequency <= 0.0 || q <= 0.0) continue
            filters += MusicAutoEqFilter(type, frequency, gain, q)
        }
        if (filters.isEmpty()) return null
        return MusicAutoEqProfile(preampDb, filters)
    }

    /** One index line per result, for example "- [Name](./source/rig/folder) by source on rig". */
    fun parseIndex(text: String): List<MusicAutoEqEntry> {
        val entries = ArrayList<MusicAutoEqEntry>()
        for (line in text.lineSequence()) {
            if (!line.startsWith("- [")) continue
            val nameEnd = line.indexOf("](./")
            if (nameEnd < 0) continue
            val pathEnd = line.indexOf(") by ", nameEnd)
            if (pathEnd < 0) continue
            val name = line.substring(3, nameEnd)
            val folderSegments = line.substring(nameEnd + 4, pathEnd).split('/').map(::decodeSegment)
            if (folderSegments.isEmpty() || folderSegments.any { it.isEmpty() }) continue
            val by = line.substring(pathEnd + 5).trim()
            val on = by.indexOf(" on ")
            val source = if (on >= 0) by.substring(0, on) else by
            val rig = if (on >= 0) by.substring(on + 4) else null
            entries += MusicAutoEqEntry(name, source, rig, folderSegments)
        }
        return entries
    }

    /** Lower-case words of [query] that every match must contain, as [MusicAutoEq.search] uses them. */
    internal fun queryWords(query: String): List<String> =
        query.lowercase().split(nonAlphanumeric).filter { it.isNotEmpty() }

    private fun filterType(code: String): MusicAutoEqFilterType? = when (code.uppercase()) {
        "PK" -> MusicAutoEqFilterType.PEAK
        "LSC", "LS" -> MusicAutoEqFilterType.LOW_SHELF
        "HSC", "HS" -> MusicAutoEqFilterType.HIGH_SHELF
        else -> null
    }

    /** Percent escapes back to text; a literal plus stays a plus. */
    private fun decodeSegment(text: String): String =
        runCatching { URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault(text)
}

/**
 * Headphone correction from the AutoEq database. The results index is cached on disk for a week so
 * search keeps working offline; each applied profile is cached and kept in preferences, so the
 * correction survives restarts without a connection.
 */
internal object MusicAutoEq {
    private const val PrefsName = "nuvio_music_autoeq"
    private const val KeyName = "name"
    private const val KeySource = "source"
    private const val KeyProfile = "profile"
    private const val ResultsBase = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"
    private const val IndexUrl = ResultsBase + "INDEX.md"
    private const val IndexMaxAgeMs = 7L * 24 * 60 * 60 * 1000

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null

    @Volatile
    private var index: List<MusicAutoEqEntry>? = null

    private val _active = MutableStateFlow<MusicAutoEqSelection?>(null)

    /** The headphone whose correction is applied, or null. */
    val active: StateFlow<MusicAutoEqSelection?> = _active.asStateFlow()

    /** Safe to call more than once. Restores a saved correction before playback starts. */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        val store = app.getSharedPreferences(PrefsName, Context.MODE_PRIVATE)
        prefs = store
        val text = store.getString(KeyProfile, null) ?: return
        val profile = MusicAutoEqParser.parse(text) ?: return
        _active.value = MusicAutoEqSelection(
            name = store.getString(KeyName, null).orEmpty(),
            sourceLabel = store.getString(KeySource, null).orEmpty(),
        )
        MusicEqualizer.setAutoEqCurve(profile)
    }

    /** Headphones whose names contain every word of [query], with names that start with it first. */
    suspend fun search(query: String): Result<List<MusicAutoEqEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val words = MusicAutoEqParser.queryWords(query)
            if (words.isEmpty()) {
                emptyList<MusicAutoEqEntry>()
            } else {
                val compact = words.joinToString("")
                loadIndex()
                    .filter { entry ->
                        val name = entry.name.lowercase()
                        words.all { name.contains(it) } || name.filter(Char::isLetterOrDigit).contains(compact)
                    }
                    .sortedBy { entry -> if (entry.name.lowercase().startsWith(words.first())) 0 else 1 }
            }
        }
    }

    /** Downloads (or reads the cached) profile for [entry], then applies it to the equalizer. */
    suspend fun applyProfile(entry: MusicAutoEqEntry): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val text = profileText(entry)
            val profile = MusicAutoEqParser.parse(text)
                ?: throw MusicAutoEqException(MusicAutoEqError.UNAVAILABLE)
            prefs?.edit()
                ?.putString(KeyName, entry.name)
                ?.putString(KeySource, entry.sourceLabel)
                ?.putString(KeyProfile, text)
                ?.apply()
            _active.value = MusicAutoEqSelection(entry.name, entry.sourceLabel)
            MusicEqualizer.setAutoEqCurve(profile)
        }
    }

    /** Removes the correction; the equalizer goes back to the preset chosen in Music settings. */
    @Synchronized
    fun removeProfile() {
        _active.value = null
        prefs?.edit()?.clear()?.apply()
        MusicEqualizer.setAutoEqCurve(null)
    }

    @Synchronized
    private fun loadIndex(): List<MusicAutoEqEntry> {
        index?.let { return it }
        val context = appContext ?: throw MusicAutoEqException(MusicAutoEqError.UNAVAILABLE)
        val file = File(context.cacheDir, "autoeq/INDEX.md")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < IndexMaxAgeMs
        val text = if (fresh) {
            file.readText()
        } else {
            try {
                download(IndexUrl).also {
                    file.parentFile?.mkdirs()
                    file.writeText(it)
                }
            } catch (error: MusicAutoEqException) {
                // A stale copy is still better than no search when the network is down.
                if (file.exists()) file.readText() else throw error
            }
        }
        return MusicAutoEqParser.parseIndex(text).also { index = it }
    }

    private fun profileText(entry: MusicAutoEqEntry): String {
        val context = appContext ?: throw MusicAutoEqException(MusicAutoEqError.UNAVAILABLE)
        val file = File(context.cacheDir, "autoeq/profiles/${sha256(entry.key)}.txt")
        if (file.exists() && file.length() > 0) return file.readText()
        val text = download(profileUrl(entry))
        file.parentFile?.mkdirs()
        file.writeText(text)
        return text
    }

    private fun profileUrl(entry: MusicAutoEqEntry): String =
        ResultsBase.toHttpUrl().newBuilder().apply {
            entry.folderSegments.forEach { addPathSegment(it) }
            addPathSegment("${entry.folderName} ParametricEQ.txt")
        }.build().toString()

    private fun download(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "Nuvio").build()
        val body = try {
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> throw MusicAutoEqException(MusicAutoEqError.NOT_FOUND)
                    !response.isSuccessful -> throw MusicAutoEqException(MusicAutoEqError.UNAVAILABLE)
                    else -> response.body?.string()
                        ?: throw MusicAutoEqException(MusicAutoEqError.UNAVAILABLE)
                }
            }
        } catch (error: MusicAutoEqException) {
            throw error
        } catch (error: IOException) {
            throw MusicAutoEqException(MusicAutoEqError.OFFLINE, error)
        }
        return body
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
