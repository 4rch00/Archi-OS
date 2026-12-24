package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** A theme module that is on, with the values its settings hold right now. */
internal data class ActiveSkin(
    val module: SkinModule,
    val values: Map<String, String>,
) {
    val moduleId: String get() = module.moduleId
}

/**
 * The theme layouts of the look modules that are on: the player layout, the app background layers and each module's
 * own settings. It reads each enabled look module's manifest through [MusicModuleHost] (which has already checked the
 * module's files), parses the skin parts once per version, and keeps the listener's choice for every module setting.
 * Later modules in the module order win, one part at a time: the last module with a player is the player in use, and
 * the last with app background layers sets the backdrop.
 */
internal object MusicSkinHost {
    private const val PREFS_NAME = "nuvio_music_skin_settings"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null

    private val parsed = HashMap<String, Pair<Long, SkinModule?>>()

    private val _modules = MutableStateFlow<List<SkinModule>>(emptyList())

    /** Every enabled look module that has skin parts, in module order. */
    val modules: StateFlow<List<SkinModule>> = _modules.asStateFlow()

    private val _values = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())

    /** The module settings values in use: for each module id, setting key to value. */
    val values: StateFlow<Map<String, Map<String, String>>> = _values.asStateFlow()

    private val _player = MutableStateFlow<ActiveSkin?>(null)

    /** The theme whose player layout is in use, or null for Music's own player. */
    val player: StateFlow<ActiveSkin?> = _player.asStateFlow()

    private val _background = MutableStateFlow<ActiveSkin?>(null)

    /** The theme whose app background layers are in use, or null for none. */
    val background: StateFlow<ActiveSkin?> = _background.asStateFlow()

    private val _extras = MutableStateFlow(SkinLookExtras())

    /** The extra look keys of the last theme that sets any (pure black, dynamic theme, lyrics motion). */
    val extras: StateFlow<SkinLookExtras> = _extras.asStateFlow()

    private val _theme = MutableStateFlow(SkinTheme())

    /** The whole-app theme in use (corners, colours, outlines, motion, blur), or the default when no look sets one. */
    val theme: StateFlow<SkinTheme> = _theme.asStateFlow()

    private val _mini = MutableStateFlow<ActiveSkin?>(null)

    /** The theme whose mini player is in use, or null for Music's own mini player. */
    val mini: StateFlow<ActiveSkin?> = _mini.asStateFlow()

    private val _sheet = MutableStateFlow<ActiveSkin?>(null)

    /** The theme whose sheet colours and shape are in use for the More and song menus, or null for Music's own. */
    val sheet: StateFlow<ActiveSkin?> = _sheet.asStateFlow()

    private val _menu = MutableStateFlow<ActiveSkin?>(null)

    /** The theme whose menu tile colours and shape are in use on the More sheet, or null for Music's own. */
    val menu: StateFlow<ActiveSkin?> = _menu.asStateFlow()

    /** Starts following the modules. Safe to call more than once. */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        scope.launch {
            MusicModuleHost.revision.collect {
                runCatching { withContext(Dispatchers.IO) { recompute() } }
                // a module's setting choices can carry look values, so the look system reads the modules again
                runCatching { MusicLook.refresh() }
            }
        }
    }

    /** The current value of a module setting: the listener's choice, or the module's default. */
    fun valueOf(moduleId: String, key: String): String? = _values.value[moduleId]?.get(key)

    /** Saves the listener's choice for a module setting, and applies it (including any look the choice asks for). */
    fun setValue(moduleId: String, key: String, value: String) {
        val clean = value.take(80)
        prefs?.edit()?.putString("$moduleId/$key", clean)?.apply()
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { recompute() } }
            // choices can carry look values (an accent, say), so the look system reads the modules again
            runCatching { MusicLook.refresh() }
        }
    }

    /** The look values the module's own setting choices add on top of its basic look. */
    fun lookFromSettings(moduleId: String, base: MusicLookValues): MusicLookValues {
        val module = _modules.value.firstOrNull { it.moduleId == moduleId } ?: return base
        var out = base
        for (setting in module.settings) {
            val chosen = _values.value[moduleId]?.get(setting.key) ?: setting.default
            val look = setting.options.firstOrNull { it.value == chosen }?.look ?: continue
            out = out.copy(
                accent = look.accent ?: out.accent,
                cornerScale = look.cornerScale ?: out.cornerScale,
                blur = look.blur ?: out.blur,
                speed = look.speed ?: out.speed,
                playerStyle = look.playerStyle ?: out.playerStyle,
                playerSpacing = look.playerSpacing ?: out.playerSpacing,
                fontPath = look.fontPath ?: out.fontPath,
            )
        }
        return out
    }

    /** A picture inside a module's own folder, as a file Coil can load; null when the path is not a plain relative one. */
    fun file(moduleId: String, path: String): File? {
        val context = appContext ?: return null
        val safe = MusicModuleSecurity.safeRelativePath(path) ?: return null
        val file = File(File(context.filesDir, "music-modules/$moduleId"), safe)
        return file.takeIf { it.isFile }
    }

    private fun recompute() {
        val store = prefs ?: return
        val enabled = if (ThemeModulesOn) MusicModuleHost.enabledOfKind(MusicModuleKinds.LOOK) else emptyList()
        val skins = enabled.mapNotNull { module ->
            val hit = parsed[module.id]
            val skin = if (hit != null && hit.first == module.updatedAt) {
                hit.second
            } else {
                val text = MusicModuleHost.readFile(module.id, "manifest.json")?.let { String(it, Charsets.UTF_8) }
                val read = text?.let { MusicSkinParser.parse(module.id, it) }
                parsed[module.id] = module.updatedAt to read
                read
            }
            skin
        }
        parsed.keys.retainAll(enabled.map { it.id }.toSet())
        val values = skins.associate { skin ->
            skin.moduleId to skin.settings.associate { s ->
                val saved = store.getString("${skin.moduleId}/${s.key}", null)
                s.key to (saved ?: s.default)
            }
        }
        _values.value = values
        _modules.value = skins
        fun active(skin: SkinModule?) = skin?.let { ActiveSkin(it, values[it.moduleId].orEmpty()) }
        _player.value = active(skins.lastOrNull { it.player != null })
        _background.value = active(skins.lastOrNull { it.appBackground.isNotEmpty() })
        _mini.value = active(skins.lastOrNull { it.mini != null })
        _sheet.value = active(skins.lastOrNull { it.sheet != null })
        _menu.value = active(skins.lastOrNull { it.menu != null })
        _extras.value = skins.lastOrNull { it.extras != SkinLookExtras() }?.extras ?: SkinLookExtras()
        _theme.value = skins.lastOrNull { it.theme.isSet }?.theme ?: SkinTheme()
    }
}
