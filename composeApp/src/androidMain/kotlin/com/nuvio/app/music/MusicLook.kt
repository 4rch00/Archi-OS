package com.nuvio.app.music

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * What look modules change that Compose reads directly: the accent, the corner scale and the font. They are snapshot
 * state, so everything that reads them while composing or drawing updates when a look is switched on, off or
 * reordered. Null (accent, font) and 1 (corner scale) mean Nuvio's own.
 */
internal object MusicLookCompose {
    private val accentState = mutableStateOf<Color?>(null)
    private val cornerState = mutableStateOf(1f)
    private val coverState = mutableStateOf(1f)
    private val pureBlackState = mutableStateOf(false)
    private val dynamicState = mutableStateOf(false)
    private val songColorState = mutableStateOf<Color?>(null)
    private val fontState = mutableStateOf<FontFamily?>(null)

    /** The accent in use: a look's or the listener's own, else the song's colour while a theme asks for a dynamic theme. */
    val accent: Color? get() = accentState.value ?: if (dynamicState.value) songColorState.value else null

    /** True while a theme asks for near-black surfaces instead of charcoal. */
    val pureBlack: Boolean get() = pureBlackState.value

    /** A deep tint of the accent, the way Nuvio's own soft accent is a deep tint of its own accent. */
    val accentSoft: Color? get() = accentState.value?.let { lerp(Color(0xFF0A0A0C), it, 0.15f) }

    val cornerScale: Float get() = cornerState.value

    /** How round covers are, as a multiple of Music's own radius; the listener's cover rounding setting. */
    val coverScale: Float get() = coverState.value

    val font: FontFamily? get() = fontState.value

    /**
     * Makes sure the state above exists. It has to be created outside any composition (the app calls this at
     * start-up): state created while a screen is composing belongs to that composition's snapshot and cannot be
     * read from another one until it is applied, which crashed when switching to Music.
     */
    fun touch() = Unit

    fun set(accent: Color?, cornerScale: Float) {
        accentState.value = accent
        cornerState.value = cornerScale
    }

    fun setFont(family: FontFamily?) {
        fontState.value = family
    }

    fun setCover(scale: Float) {
        coverState.value = scale
    }

    /** The extra keys a theme sets: near-black surfaces, and an accent that follows the song. */
    fun setExtras(pureBlack: Boolean, dynamicTheme: Boolean) {
        pureBlackState.value = pureBlack
        dynamicState.value = dynamicTheme
    }

    /** The colour taken from the cover of the song playing, used as the accent while a dynamic theme is on. */
    fun setSongColor(color: Color?) {
        songColorState.value = color
    }
}

/** [base] corner radius, scaled by the corner scale a look module asks for (1 is Nuvio's own). */
internal fun musicCorner(base: Dp): Dp = base * MusicLookCompose.cornerScale

/** [base] corner radius of a cover, scaled by the listener's cover rounding (1 is Music's own, 0 is square). */
internal fun musicCoverCorner(base: Dp): Dp = base * MusicLookCompose.coverScale * MusicLookCompose.cornerScale

/** Theme and look modules are switched off in Music: no installed module changes how the app looks. */
internal const val ThemeModulesOn = false

/**
 * Look modules, applied. Enabled modules of the look kind are read in module order, each manifest's look parts are
 * parsed and checked ([MusicLookParser]), the later module wins per field ([MusicLookResolver]), and the result is an
 * overlay on top of the listener's own settings. The listener's saved values are never written to: they are read
 * from [MusicSettings] and [MusicMotion] as they are, and the value in use is computed from them plus the overlay.
 * Switching a look off, reordering, or [MusicModuleHost.disableAll] only changes the overlay, so the listener's own
 * values come straight back and nothing can be left stuck.
 *
 * The parts of Music that draw read [playerStyle], [playerSpacing], [blurLevel] and [speedFactor] from here, and
 * [MusicPalette], [musicCorner] and the Music font follow [MusicLookCompose].
 */
object MusicLook {
    private const val FONT_DIR = "music-look-fonts"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val started = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private val overlay = MutableStateFlow(MusicLookOverlay.EMPTY)

    private fun userValues(): MusicLookUserValues = MusicLookUserValues(
        playerStyle = MusicSettings.playerStyle.value.toLook(),
        playerSpacing = MusicSettings.playerSpacing.value.toLook(),
        blur = MusicMotion.blurLevel.value.toLook(),
        speed = MusicMotion.speed.value.factor,
        accent = MusicCustomLook.accent.value,
        cornerScale = MusicCustomLook.cornerScale.value,
    )

    private val customLook = combine(MusicCustomLook.accent, MusicCustomLook.cornerScale) { accent, corner ->
        accent to corner
    }

    private val userValueFlow = combine(
        MusicSettings.playerStyle,
        MusicSettings.playerSpacing,
        MusicMotion.blurLevel,
        MusicMotion.speed,
        customLook,
    ) { style, spacing, blur, speed, custom ->
        MusicLookUserValues(
            playerStyle = style.toLook(),
            playerSpacing = spacing.toLook(),
            blur = blur.toLook(),
            speed = speed.factor,
            accent = custom.first,
            cornerScale = custom.second,
        )
    }

    /** The value in use for every field a look can change. */
    internal val effective: StateFlow<MusicLookEffectiveValues> = combine(userValueFlow, overlay) { user, o ->
        MusicLookResolver.effective(user, o)
    }.stateIn(scope, SharingStarted.Eagerly, MusicLookResolver.effective(userValues(), MusicLookOverlay.EMPTY))

    /** The fields some look module is changing right now, in the listed order. Empty when none is. */
    val changedFields: StateFlow<List<MusicLookField>> =
        overlay.map { it.changed }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The player style in use: the listener's own, or a look's. */
    val playerStyle: StateFlow<MusicPlayerStyle> =
        effective.map { it.playerStyle.toApp() }.stateIn(scope, SharingStarted.Eagerly, effective.value.playerStyle.toApp())

    /** The player spacing in use. */
    val playerSpacing: StateFlow<MusicPlayerSpacing> =
        effective.map { it.playerSpacing.toApp() }.stateIn(scope, SharingStarted.Eagerly, effective.value.playerSpacing.toApp())

    /** The blur level in use. */
    val blurLevel: StateFlow<MotionBlur> =
        effective.map { it.blur.toApp() }.stateIn(scope, SharingStarted.Eagerly, effective.value.blur.toApp())

    /** The animation speed multiplier in use; 0 is animations off. Android's own animation scale still applies on top. */
    val speedFactor: StateFlow<Float> =
        effective.map { it.speed }.stateIn(scope, SharingStarted.Eagerly, effective.value.speed)

    private val parsed = HashMap<String, Pair<Long, MusicLookValues>>()
    private var fontKey: String? = null

    init {
        scope.launch {
            effective.collect { MusicLookCompose.set(it.accent?.let { argb -> Color(argb) }, it.cornerScale) }
        }
        scope.launch {
            MusicSkinHost.extras.collect { MusicLookCompose.setExtras(it.pureBlack, it.dynamicTheme) }
        }
        scope.launch {
            MusicCustomLook.fontFamily.collect { family ->
                // a look's own font wins; the listener's is used only while none is on
                if (overlay.value.font == null) MusicLookCompose.setFont(family)
            }
        }
    }

    /**
     * Registers the look kind and the settings keys looks may touch, then follows the modules. Safe to call from any
     * thread and any number of times; the work happens on a background thread. [MusicModuleHost.init] calls this too.
     */
    fun init(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app
        scope.launch {
            runCatching { MusicModulePermissions.registerSettingsKeys(MusicLookKeys.OWNER, MusicLookKeys.ALL) }
            runCatching { MusicModuleHost.registerKinds(setOf(MusicModuleKinds.LOOK)) }
            runCatching { MusicSettings.init(app) }
            runCatching { MusicMotion.init(app) }
            runCatching { MusicCustomLook.init(app) }
            runCatching { MusicSkinHost.init(app) }
            runCatching { MusicMainWatchdog.start(app) }
            runCatching { MusicModuleHost.init(app) }
            MusicModuleHost.revision.collect {
                runCatching { withContext(Dispatchers.IO) { recompute() } }
            }
        }
    }

    /** Reads the look modules again, for a change of theirs that the module list does not show (a module's own setting). */
    internal fun refresh() {
        scope.launch { runCatching { withContext(Dispatchers.IO) { recompute() } } }
    }

    /** Switches off every look module that is on. The listener's own values were never changed, so they are simply back. */
    fun reset() {
        MusicModuleHost.enabledOfKind(MusicModuleKinds.LOOK).forEach { MusicModuleHost.setEnabled(it.id, false) }
    }

    private fun recompute() {
        val modules = if (ThemeModulesOn) MusicModuleHost.enabledOfKind(MusicModuleKinds.LOOK) else emptyList()
        val layers = modules.map { module ->
            val hit = parsed[module.id]
            val values = if (hit != null && hit.first == module.updatedAt) {
                hit.second
            } else {
                val text = MusicModuleHost.readFile(module.id, "manifest.json")?.let { String(it, Charsets.UTF_8) }
                val read = if (text == null) MusicLookValues() else MusicLookParser.parse(text)
                parsed[module.id] = module.updatedAt to read
                read
            }
            MusicLookLayer(module.id, MusicSkinHost.lookFromSettings(module.id, values))
        }
        parsed.keys.retainAll(modules.map { it.id }.toSet())
        val next = MusicLookResolver.resolve(layers) { key -> MusicModuleHost.mayTouchSetting(key) }
        val stamp = next.font?.let { ref -> modules.firstOrNull { it.id == ref.moduleId }?.updatedAt ?: 0L }
        applyFont(next.font, stamp)
        overlay.value = next
    }

    /** Loads the font a look asks for, once; any problem leaves Nuvio's own font in place. */
    private fun applyFont(ref: MusicLookFontRef?, stamp: Long?) {
        val key = ref?.let { "${it.moduleId}|${it.path}|$stamp" }
        if (key == fontKey) return
        fontKey = key
        MusicLookCompose.setFont(ref?.let { loadFont(it) } ?: MusicCustomLook.fontFamily.value)
    }

    private fun loadFont(ref: MusicLookFontRef): FontFamily? {
        val context = appContext ?: return null
        return try {
            val bytes = MusicModuleHost.readFile(ref.moduleId, ref.path) ?: return null
            if (bytes.size < 64 || bytes.size > MusicLookLimits.MAX_FONT_BYTES) return null
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hash = digest.take(8).joinToString("") { "%02x".format(it) }
            val dir = File(context.cacheDir, FONT_DIR)
            dir.mkdirs()
            val file = File(dir, "${ref.moduleId}-$hash.font")
            if (!file.isFile || file.length() != bytes.size.toLong()) {
                val temporary = File(dir, file.name + ".tmp")
                temporary.writeBytes(bytes)
                if (!temporary.renameTo(file)) {
                    file.delete()
                    if (!temporary.renameTo(file)) {
                        temporary.delete()
                        return null
                    }
                }
            }
            // an unreadable font comes back as the system default; that is not what the look asked for, so it is dropped
            val typeface = Typeface.createFromFile(file)
            val family = if (typeface == null || typeface == Typeface.DEFAULT) null else FontFamily(typeface)
            dir.listFiles().orEmpty().filter { it.name != file.name }.forEach { it.delete() }
            family
        } catch (e: Exception) {
            null
        }
    }

    private fun MusicPlayerStyle.toLook(): LookPlayerStyle =
        LookPlayerStyle.entries.firstOrNull { it.name == name } ?: LookPlayerStyle.COVER

    private fun LookPlayerStyle.toApp(): MusicPlayerStyle =
        MusicPlayerStyle.entries.firstOrNull { it.name == name } ?: MusicPlayerStyle.COVER

    private fun MusicPlayerSpacing.toLook(): LookSpacing =
        LookSpacing.entries.firstOrNull { it.name == name } ?: LookSpacing.COMFORTABLE

    private fun LookSpacing.toApp(): MusicPlayerSpacing =
        MusicPlayerSpacing.entries.firstOrNull { it.name == name } ?: MusicPlayerSpacing.COMFORTABLE

    private fun MotionBlur.toLook(): LookBlur =
        LookBlur.entries.firstOrNull { it.name == name } ?: LookBlur.FULL

    private fun LookBlur.toApp(): MotionBlur =
        MotionBlur.entries.firstOrNull { it.name == name } ?: MotionBlur.FULL
}
