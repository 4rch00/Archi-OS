package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import android.os.Build
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** How fast the Music section's own animations run. Off makes every one of them a straight cut. */
enum class MotionSpeed(val factor: Float) {
    OFF(0f),
    HALF(0.5f),
    NORMAL(1f),
    DOUBLE(2f)
}

/**
 * How strong the soft focus on arriving pages is. [pageRadius] is the blur a page starts with while it
 * slides in; [glassDp] is the matching strength for frosted surfaces such as the dock and sheets.
 */
enum class MotionBlur(val pageRadius: Float, val glassDp: Int) {
    OFF(0f, 0),
    LOW(6f, 10),
    FULL(14f, 24)
}

/**
 * The blur level from what is stored. A saved level wins. Without one, the old on/off switch maps to
 * Full and Off, and a fresh install starts at Full, as the switch did.
 */
internal fun blurLevelFromStored(level: String?, legacyOn: Boolean?): MotionBlur {
    level?.let { name -> MotionBlur.entries.firstOrNull { it.name == name } }?.let { return it }
    return if (legacyOn == false) MotionBlur.OFF else MotionBlur.FULL
}

/**
 * Animation preferences for the Music section: one speed for screens, sheets, the mini player and
 * lyrics, a soft-focus level for pages as they arrive, and whether Android's own animation scale
 * also applies. Kept apart from [MusicSettings] because they are about looks, not playback.
 */
object MusicMotion {
    private const val PREFS_NAME = "nuvio_music_motion"
    private const val KEY_SPEED = "speed"
    private const val KEY_BLUR = "blur_while_moving"
    private const val KEY_BLUR_LEVEL = "blur_level"
    private const val KEY_FOLLOW_SYSTEM = "follow_system"

    private var prefs: SharedPreferences? = null

    private val _speed = MutableStateFlow(MotionSpeed.NORMAL)
    val speed: StateFlow<MotionSpeed> = _speed.asStateFlow()

    private val _blurLevel = MutableStateFlow(MotionBlur.FULL)
    val blurLevel: StateFlow<MotionBlur> = _blurLevel.asStateFlow()

    /** True for Low and Full. Kept for callers that only need to know whether blur is on. */
    private val _blurWhileMoving = MutableStateFlow(true)
    val blurWhileMoving: StateFlow<Boolean> = _blurWhileMoving.asStateFlow()

    /** On by default, so a phone set to "remove animations" starts with Music's animations off. */
    private val _followSystem = MutableStateFlow(true)
    val followSystem: StateFlow<Boolean> = _followSystem.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        _speed.value = runCatching {
            MotionSpeed.valueOf(store.getString(KEY_SPEED, null).orEmpty())
        }.getOrDefault(MotionSpeed.NORMAL)
        val legacy = if (store.contains(KEY_BLUR)) store.getBoolean(KEY_BLUR, true) else null
        val level = blurLevelFromStored(store.getString(KEY_BLUR_LEVEL, null), legacy)
        _blurLevel.value = level
        _blurWhileMoving.value = level != MotionBlur.OFF
        _followSystem.value = store.getBoolean(KEY_FOLLOW_SYSTEM, true)
    }

    fun setSpeed(value: MotionSpeed) {
        _speed.value = value
        prefs?.edit()?.putString(KEY_SPEED, value.name)?.apply()
    }

    fun setBlurLevel(value: MotionBlur) {
        _blurLevel.value = value
        _blurWhileMoving.value = value != MotionBlur.OFF
        // the old on/off key is kept in step so a downgrade still finds a sensible value
        prefs?.edit()?.putString(KEY_BLUR_LEVEL, value.name)?.putBoolean(KEY_BLUR, value != MotionBlur.OFF)?.apply()
    }

    /** The old on/off switch: on is Full, off is Off. */
    fun setBlurWhileMoving(value: Boolean) {
        setBlurLevel(if (value) MotionBlur.FULL else MotionBlur.OFF)
    }

    fun setFollowSystem(value: Boolean) {
        _followSystem.value = value
        prefs?.edit()?.putBoolean(KEY_FOLLOW_SYSTEM, value)?.apply()
    }

    /** The speed to animate at: the chosen speed, times Android's animation scale when following it. */
    fun scaleFor(context: Context, speed: MotionSpeed, followSystem: Boolean): Float =
        scaleForFactor(context, speed.factor, followSystem)

    /** The same for a speed given as a multiplier (0 is off), which is how a look module may set it. */
    fun scaleForFactor(context: Context, factor: Float, followSystem: Boolean): Float {
        val system = if (followSystem) {
            runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                )
            }.getOrDefault(1f)
        } else {
            1f
        }
        return (factor * system).coerceAtLeast(0f)
    }
}

/** 0 means "no animation", 1 is the designed speed. Read it through [motionTween] and [motionSpring]. */
internal val LocalMotionScale = compositionLocalOf { 1f }

/** Whether pages may blur while they move. Only true when animation is on at all. */
internal val LocalMotionBlur = compositionLocalOf { false }

/** The blur a page starts with as it slides in, 0 for none. Zero whenever animation is off. */
internal val LocalMotionBlurRadius = compositionLocalOf { 0f }

/** Provides the motion scale and blur choice to everything under it. */
@Composable
internal fun ProvideMusicMotion(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) { MusicMotion.init(context); MusicLook.init(context); true }
    // the speed and blur in use: the listener's own, or a look module's while one is on
    val speedFactor by MusicLook.speedFactor.collectAsState()
    val follow by MusicMotion.followSystem.collectAsState()
    val blur by MusicLook.blurLevel.collectAsState()
    val scale = MusicMotion.scaleForFactor(context, speedFactor, follow)
    val radius = if (scale > 0f) blur.pageRadius else 0f
    CompositionLocalProvider(
        LocalMotionScale provides scale,
        LocalMotionBlur provides (radius > 0f),
        LocalMotionBlurRadius provides radius,
        content = content
    )
}

/** Which side a full-screen page arrives from. */
internal enum class EnterEdge { BOTTOM, RIGHT, NONE }

/**
 * Slides a full-screen page in from [edge] on a spring, softening it while it moves when "Blur while
 * moving" is on (Android 12 and up). With animations off the page is simply there.
 */
@Composable
internal fun Modifier.musicEnter(edge: EnterEdge, active: Boolean = true): Modifier {
    val scale = LocalMotionScale.current
    val blurRadius = LocalMotionBlurRadius.current
    var shown by remember { mutableStateOf(scale <= 0f) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown && active) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 300f),
        label = "overlayEnter"
    )
    var size by remember { mutableStateOf(IntSize.Zero) }
    return this
        .onSizeChanged { size = it }
        .graphicsLayer {
            when (edge) {
                EnterEdge.BOTTOM -> translationY = (1f - progress) * size.height
                EnterEdge.RIGHT -> translationX = (1f - progress) * size.width
                EnterEdge.NONE -> Unit
            }
            val radius = (1f - progress) * blurRadius
            renderEffect = if (blurRadius > 0f && radius > 0.5f && Build.VERSION.SDK_INT >= 31) {
                BlurEffect(radius, radius, TileMode.Decal)
            } else {
                null
            }
        }
}

/** What a grey or colourless cover gets, instead of a made-up colour. */
private val MusicNeutralSongColor = Color(0xFF8A8F98)

/**
 * The playing song's colour. For a cover image it is the cover's real dominant colour (a grey cover gets a
 * neutral grey, not an invented hue; while the colour is still being read the last one stays). With no
 * artwork it falls back to the fixed colour pair worked out from the title. Null when nothing is playing.
 */
@Composable
internal fun rememberSongColor(seed: String?): Color? {
    if (seed == null) return null
    val isImage = seed.startsWith("http", ignoreCase = true) ||
        seed.startsWith("content:") || seed.startsWith("file:")
    if (!isImage) return musicAuroraColors(seed).first
    val tint = com.nuvio.app.core.ui.rememberArtworkTint(seed)
    var last by remember { mutableStateOf<Color?>(null) }
    androidx.compose.runtime.SideEffect {
        if (tint is com.nuvio.app.core.ui.ArtworkTint.Tinted) last = tint.value
    }
    return when (tint) {
        is com.nuvio.app.core.ui.ArtworkTint.Tinted -> tint.value
        com.nuvio.app.core.ui.ArtworkTint.Pending -> last ?: musicAuroraColors(seed).first
        com.nuvio.app.core.ui.ArtworkTint.None -> MusicNeutralSongColor
    }
}

/**
 * A soft wash of the playing song's colour behind the page, fading to black by the middle of the
 * screen. The colour glides to the next song's over 800 ms, and is fixed when animation is off.
 */
@Composable
internal fun Modifier.songWash(seed: String?): Modifier {
    val target = rememberSongColor(seed)?.copy(alpha = 0.34f) ?: Color.Transparent
    val color by animateColorAsState(target, motionTween(800), label = "songWash")
    return this.drawBehind {
        if (color.alpha > 0f) {
            drawRect(
                Brush.verticalGradient(
                    colors = listOf(color, Color.Transparent),
                    endY = size.height * 0.55f
                )
            )
        }
    }
}

/**
 * Grows a full-screen page out of [from] (a rectangle in the page's own coordinates, like the mini
 * player's) to fill the screen, and shrinks it back on exit. The whole page grows with its frame, so what is shown in
 * the small frame is the page itself, smaller. With animations off it is just there. A [reveal] lets a finger set how
 * far it has grown (a swipe up on the mini player, a swipe down on the page); without one it runs by itself.
 */
@Composable
internal fun Modifier.musicExpand(from: Rect, active: Boolean, reveal: NpReveal? = null): Modifier {
    val scale = LocalMotionScale.current
    var shown by remember { mutableStateOf(scale <= 0f) }
    LaunchedEffect(Unit) { shown = true }
    val anim = reveal?.progress ?: remember { Animatable(0f) }
    val dragging = reveal?.dragging == true
    val spec = motionSpring<Float>(dampingRatio = 1f, stiffness = 300f)
    LaunchedEffect(shown && active, dragging) {
        if (!dragging) anim.animateTo(if (shown && active) 1f else 0f, spec)
    }
    androidx.compose.runtime.DisposableEffect(reveal) {
        reveal?.attached = true
        onDispose { reveal?.attached = false }
    }
    return this.graphicsLayer {
        val t = anim.value.coerceIn(0f, 1f)
        val s = (from.width + (size.width - from.width) * t) / size.width
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = s
        scaleY = s
        translationX = from.left * (1f - t)
        translationY = from.top * (1f - t)
        clip = true
        shape = ExpandShape(from, t)
        // The page fades in as it grows, so the mini player is still readable at the start.
        alpha = (t * 2.5f).coerceAtMost(1f)
    }
}

/** The page's frame, drawn in the page's own (scaled) coordinates so that on screen it runs from [from] to the whole screen. */
private class ExpandShape(private val from: Rect, private val t: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val s = ((from.width + (size.width - from.width) * t) / size.width).coerceAtLeast(0.01f)
        val height = (from.height + (size.height - from.height) * t) / s
        val corner = with(density) { 26.dp.toPx() } * (1f - t) / s
        return Outline.Rounded(RoundRect(0f, 0f, size.width, height, CornerRadius(corner)))
    }
}

internal fun motionDuration(baseMs: Int, scale: Float): Int =
    if (scale <= 0f) 0 else (baseMs / scale).roundToInt().coerceAtLeast(1)

/** A timed animation that follows the Music animation speed, and cuts straight over when it is off. */
@Composable
internal fun <T> motionTween(
    baseMs: Int,
    easing: Easing = FastOutSlowInEasing
): FiniteAnimationSpec<T> {
    val scale = LocalMotionScale.current
    return if (scale <= 0f) snap() else tween(motionDuration(baseMs, scale), easing = easing)
}

/** A spring that follows the Music animation speed (stiffness grows with the square of it). */
@Composable
internal fun <T> motionSpring(
    dampingRatio: Float = 0.8f,
    stiffness: Float = 400f
): FiniteAnimationSpec<T> {
    val scale = LocalMotionScale.current
    return if (scale <= 0f) snap() else spring(dampingRatio, stiffness * scale * scale)
}
