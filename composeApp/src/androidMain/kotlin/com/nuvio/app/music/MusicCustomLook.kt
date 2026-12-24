package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The typeface the listener picks for Music. [DEFAULT] is Music's own, [IMPORTED] is a font file they added. */
enum class MusicCustomFont { DEFAULT, SYSTEM, SERIF, MONO, IMPORTED }

/** A saved set of look values: a built-in one or one the listener made from the current look. */
data class MusicLookPreset(
    val id: String,
    /** A name for a saved preset; blank for a built-in one, which is named by a string resource. */
    val name: String,
    /** Opaque colour as 0xFFRRGGBB; null is Music's own accent. */
    val accent: Int?,
    val cornerScale: Float,
    /** Cover rounding in percent, 0 is square. 25 is Music's own. */
    val coverRounding: Int,
    val font: MusicCustomFont,
    val builtIn: Boolean,
)

/**
 * The listener's own look: accent colour, corner scale, cover rounding and font. These are the "own values" the look
 * system reads ([MusicLook]); a look module that is switched on still wins per field, and switching it off gives
 * these back. Values are saved on this phone and every one is held to a safe range on the way in.
 */
object MusicCustomLook {
    private const val PREFS_NAME = "nuvio_music_custom_look"
    private const val KEY_ACCENT = "accent"
    private const val KEY_CORNER = "corner_scale"
    private const val KEY_COVER = "cover_rounding"
    private const val KEY_FONT = "font"
    private const val KEY_PRESETS = "presets"
    private const val FONT_FILE = "music-custom-font.ttf"
    private const val MAX_SAVED_PRESETS = 12

    const val CORNER_MIN = 0.6f
    const val CORNER_MAX = 1.4f
    const val COVER_MAX = 50
    const val COVER_DEFAULT = 25

    /** The accents offered as swatches. A song's own colour is the default and has no swatch. */
    val swatches: List<Int> = listOf(
        0xFFA78BFA.toInt(), 0xFF22D3EE.toInt(), 0xFF5EEAD4.toInt(), 0xFF86EFAC.toInt(),
        0xFFFDE047.toInt(), 0xFFFB923C.toInt(), 0xFFFB7185.toInt(), 0xFFF472B6.toInt(),
    )

    val builtInPresets: List<MusicLookPreset> = listOf(
        MusicLookPreset("classic", "", null, 1f, COVER_DEFAULT, MusicCustomFont.DEFAULT, true),
        MusicLookPreset("neon", "", 0xFF22E6FF.toInt(), 1.25f, 38, MusicCustomFont.DEFAULT, true),
        MusicLookPreset("paper", "", 0xFFE7D3B0.toInt(), 0.7f, 8, MusicCustomFont.SERIF, true),
    )

    private var prefs: SharedPreferences? = null
    private var fileDir: File? = null

    private val _accent = MutableStateFlow<Int?>(null)

    /** The listener's accent, or null for Music's own. */
    val accent: StateFlow<Int?> = _accent.asStateFlow()

    private val _cornerScale = MutableStateFlow(1f)

    /** Multiplies the corner radius of cards, panels and buttons. 1 is Music's own. */
    val cornerScale: StateFlow<Float> = _cornerScale.asStateFlow()

    private val _coverRounding = MutableStateFlow(COVER_DEFAULT)

    /** How round covers are, in percent: 0 is square, 25 is Music's own. */
    val coverRounding: StateFlow<Int> = _coverRounding.asStateFlow()

    private val _font = MutableStateFlow(MusicCustomFont.DEFAULT)
    val font: StateFlow<MusicCustomFont> = _font.asStateFlow()

    private val _fontFamily = MutableStateFlow<FontFamily?>(null)

    /** The font family to draw with, or null for Music's own. */
    val fontFamily: StateFlow<FontFamily?> = _fontFamily.asStateFlow()

    private val _saved = MutableStateFlow<List<MusicLookPreset>>(emptyList())

    /** The presets the listener saved, newest last. */
    val savedPresets: StateFlow<List<MusicLookPreset>> = _saved.asStateFlow()

    /** Cover rounding as a multiplier of Music's own radius. */
    fun coverScale(rounding: Int = _coverRounding.value): Float = rounding.coerceIn(0, COVER_MAX) / COVER_DEFAULT.toFloat()

    /** True when every value is Music's own. */
    val isDefault: Boolean
        get() = _accent.value == null && _cornerScale.value == 1f && _coverRounding.value == COVER_DEFAULT &&
            _font.value == MusicCustomFont.DEFAULT

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        val store = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        fileDir = app.filesDir
        _accent.value = if (store.contains(KEY_ACCENT)) MusicLookParser.readableAccent(store.getInt(KEY_ACCENT, 0)) else null
        _cornerScale.value = store.getFloat(KEY_CORNER, 1f).takeIf { it.isFinite() }?.coerceIn(CORNER_MIN, CORNER_MAX) ?: 1f
        _coverRounding.value = store.getInt(KEY_COVER, COVER_DEFAULT).coerceIn(0, COVER_MAX)
        _font.value = runCatching { MusicCustomFont.valueOf(store.getString(KEY_FONT, null).orEmpty()) }
            .getOrDefault(MusicCustomFont.DEFAULT)
        _saved.value = readSaved(store.getString(KEY_PRESETS, null))
        refreshFont()
        MusicLookCompose.setCover(coverScale())
    }

    fun setAccent(argb: Int?) {
        val safe = argb?.let { MusicLookParser.readableAccent(it) }
        _accent.value = safe
        edit { if (safe == null) remove(KEY_ACCENT) else putInt(KEY_ACCENT, safe) }
    }

    fun setCornerScale(value: Float) {
        val safe = value.takeIf { it.isFinite() }?.coerceIn(CORNER_MIN, CORNER_MAX) ?: 1f
        _cornerScale.value = safe
        edit { putFloat(KEY_CORNER, safe) }
    }

    fun setCoverRounding(percent: Int) {
        val safe = percent.coerceIn(0, COVER_MAX)
        _coverRounding.value = safe
        MusicLookCompose.setCover(coverScale(safe))
        edit { putInt(KEY_COVER, safe) }
    }

    fun setFont(choice: MusicCustomFont) {
        // an imported font can only be chosen once a font file is in place
        val safe = if (choice == MusicCustomFont.IMPORTED && !hasImportedFont()) MusicCustomFont.DEFAULT else choice
        _font.value = safe
        edit { putString(KEY_FONT, safe.name) }
        refreshFont()
    }

    fun hasImportedFont(): Boolean = fontFile()?.isFile == true

    /**
     * Copies a font file the listener picked into the app's own storage and switches to it. A file that is too large
     * or that Android cannot read as a font is refused and nothing changes. Returns true when the font is in use.
     */
    suspend fun importFont(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = fileDir ?: context.applicationContext.filesDir
            val bytes = context.applicationContext.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MusicLookLimits.MAX_FONT_BYTES) return@runCatching false
                }
                out.toByteArray()
            } ?: return@runCatching false
            if (bytes.size < 64) return@runCatching false
            val temporary = File(dir, "$FONT_FILE.tmp")
            temporary.writeBytes(bytes)
            val typeface = runCatching { Typeface.createFromFile(temporary) }.getOrNull()
            if (typeface == null || typeface == Typeface.DEFAULT) {
                temporary.delete()
                return@runCatching false
            }
            val target = File(dir, FONT_FILE)
            target.delete()
            if (!temporary.renameTo(target)) {
                temporary.delete()
                return@runCatching false
            }
            true
        }.getOrDefault(false).also { done ->
            if (done) setFont(MusicCustomFont.IMPORTED)
        }
    }

    /** Puts every value back to Music's own. A saved preset and an imported font file are left alone. */
    fun reset() {
        setAccent(null)
        setCornerScale(1f)
        setCoverRounding(COVER_DEFAULT)
        setFont(MusicCustomFont.DEFAULT)
    }

    fun apply(preset: MusicLookPreset) {
        setAccent(preset.accent)
        setCornerScale(preset.cornerScale)
        setCoverRounding(preset.coverRounding)
        setFont(preset.font)
    }

    /** Saves the current values under [name]. Returns false when the name is blank or twelve are saved already. */
    fun saveCurrent(name: String): Boolean {
        val clean = name.trim().take(24)
        if (clean.isEmpty() || _saved.value.size >= MAX_SAVED_PRESETS) return false
        val preset = MusicLookPreset(
            id = "saved-${System.currentTimeMillis()}",
            name = clean,
            accent = _accent.value,
            cornerScale = _cornerScale.value,
            coverRounding = _coverRounding.value,
            font = _font.value,
            builtIn = false,
        )
        _saved.value = _saved.value + preset
        persistSaved()
        return true
    }

    fun deleteSaved(id: String) {
        _saved.value = _saved.value.filterNot { it.id == id }
        persistSaved()
    }

    /** The preset whose values match the current look, if any. */
    fun matching(): MusicLookPreset? = (builtInPresets + _saved.value).firstOrNull { p ->
        p.accent == _accent.value && p.cornerScale == _cornerScale.value &&
            p.coverRounding == _coverRounding.value && p.font == _font.value
    }

    private fun fontFile(): File? = fileDir?.let { File(it, FONT_FILE) }

    private fun refreshFont() {
        _fontFamily.value = when (_font.value) {
            MusicCustomFont.DEFAULT -> null
            MusicCustomFont.SYSTEM -> FontFamily.Default
            MusicCustomFont.SERIF -> FontFamily.Serif
            MusicCustomFont.MONO -> FontFamily.Monospace
            MusicCustomFont.IMPORTED -> fontFile()?.takeIf { it.isFile }?.let { file ->
                runCatching { Typeface.createFromFile(file) }.getOrNull()
                    ?.takeIf { it != Typeface.DEFAULT }
                    ?.let { FontFamily(it) }
            }
        }
    }

    private fun edit(block: SharedPreferences.Editor.() -> Unit) {
        prefs?.edit()?.apply(block)?.apply()
    }

    private fun persistSaved() {
        val array = JSONArray()
        _saved.value.forEach { p ->
            array.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("accent", p.accent ?: JSONObject.NULL)
                    .put("corner", p.cornerScale.toDouble())
                    .put("cover", p.coverRounding)
                    .put("font", p.font.name)
            )
        }
        edit { putString(KEY_PRESETS, array.toString()) }
    }

    private fun readSaved(text: String?): List<MusicLookPreset> {
        if (text.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(text)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim().take(24)
                if (name.isEmpty()) return@mapNotNull null
                MusicLookPreset(
                    id = o.optString("id").ifBlank { "saved-$i" },
                    name = name,
                    accent = if (o.isNull("accent")) null else MusicLookParser.readableAccent(o.optInt("accent")),
                    cornerScale = o.optDouble("corner", 1.0).toFloat().takeIf { it.isFinite() }
                        ?.coerceIn(CORNER_MIN, CORNER_MAX) ?: 1f,
                    coverRounding = o.optInt("cover", COVER_DEFAULT).coerceIn(0, COVER_MAX),
                    font = runCatching { MusicCustomFont.valueOf(o.optString("font")) }.getOrDefault(MusicCustomFont.DEFAULT),
                    builtIn = false,
                )
            }.take(MAX_SAVED_PRESETS)
        }.getOrDefault(emptyList())
    }
}
