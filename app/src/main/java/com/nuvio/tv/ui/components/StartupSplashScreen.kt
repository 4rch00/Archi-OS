package com.nuvio.tv.ui.components

import android.content.Context
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.Canvas
import androidx.compose.ui.viewinterop.AndroidView
import com.nuvio.tv.ui.components.fourcorners.FourCornersSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.domain.model.AppIconOption
import com.nuvio.tv.livetv.branding.LiveTvBranding
import com.nuvio.tv.ui.components.fourcorners.FourCornersSplashAssets
import com.nuvio.tv.ui.components.fourcorners.FourCornersTimeline
import com.nuvio.tv.ui.components.fourcorners.createFourCornersSplashAudioController
import com.nuvio.tv.ui.theme.NuvioPrimitives
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.theme.brandWordmarkResource
import kotlinx.coroutines.delay
import kotlin.math.min

// Limit jumps during a busy startup. The frame clock pauses when the window stops drawing.
internal fun splashFrameStep(previous: Long, frame: Long): Long =
    (frame - previous).coerceIn(0L, 50_000_000L)

internal fun splashReducedMotionOn(context: Context): Boolean =
    runCatching {
        AndroidSettings.Global.getFloat(
            context.contentResolver,
            AndroidSettings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }.getOrDefault(false)

@Composable
fun StartupSplashScreen(
    profileColorHex: String?,
    profileBackgroundUrl: String?,
    backgroundCacheKey: String? = null,
    skipGradient: Boolean = false,
    brandWordmarkRes: Int? = null,
    iconOption: AppIconOption = AppIconOption.ORIGINAL,
    renderInWindow: Boolean = false,
    animationStartNanos: Long = 0L,
    onFirstFrame: (Long) -> Unit = {},
    onAnimationFinished: () -> Unit = {},
    animationActive: Boolean = true,
    playAudio: Boolean = true,
    onAudioConsumed: () -> Unit = {},
    soundPreferencesLoaded: () -> Boolean = { true },
    externalPlaybackActive: () -> Boolean = { false },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val avatarColor = remember(profileColorHex) {
        profileColorHex?.let {
            runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull()
        } ?: NuvioPrimitives.blue500
    }
    val reducedMotion = remember(context) { splashReducedMotionOn(context) }
    val configuration = LocalConfiguration.current
    val constrainedRendering = LocalInspectionMode.current ||
        configuration.screenWidthDp < 320 ||
        configuration.screenHeightDp < 180
    val canAnimate = !reducedMotion && !constrainedRendering
    val assets by androidx.compose.runtime.produceState<Result<com.nuvio.tv.ui.components.fourcorners.FourCornersSplashRenderer?>?>(
        null, context, iconOption, canAnimate
    ) {
        if (canAnimate) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { FourCornersSplashAssets.renderer(context.applicationContext, iconOption) }
        }
    }
    val splashRenderer = assets?.getOrNull()
    val useAnimatedSplash = canAnimate && splashRenderer != null
    // Static fallbacks have no timeline. Release only the branding hold.
    LaunchedEffect(canAnimate, assets) {
        if (!canAnimate || (assets != null && assets?.getOrNull() == null)) onAnimationFinished()
    }
    val hasProfileBackground = !profileBackgroundUrl.isNullOrBlank()

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (hasProfileBackground) {
            ProfileBackgroundImage(
                backgroundUrl = profileBackgroundUrl.orEmpty(),
                backgroundCacheKey = backgroundCacheKey
            )
        }

        if (canAnimate && assets == null) {
            // Keep the backdrop during preparation. Never block the UI thread on the prewarm lock.
            if (!hasProfileBackground) Box(Modifier.fillMaxSize().background(Color(0xFF07091B)))
        } else if (useAnimatedSplash) {
            val renderer = splashRenderer
            val elapsedSeconds = androidx.compose.runtime.saveable.rememberSaveable {
                mutableFloatStateOf(0f)
            }
            // A SurfaceView punches through the window. Keep composited profile
            // artwork on the existing transparent Canvas path.
            var surfaceActive by remember(renderer) {
                mutableStateOf(!renderInWindow && !hasProfileBackground && animationActive && animationStartNanos == 0L)
            }
            // Keep one rendering path for this entrance even if the profile resolves
            // while the worker is active. Switch only at the final frame or on failure.
            val useSurface = surfaceActive && animationActive
            val surfaceBackdrop = remember(renderer) { !hasProfileBackground && surfaceActive }
            val fallbackBudget = remember(renderer) {
                com.nuvio.tv.ui.components.fourcorners.IntroFrameBudget()
            }
            val lastDrawn = remember(renderer) { floatArrayOf(-1f) }
            val currentFirst by rememberUpdatedState(onFirstFrame)
            val currentFinish by rememberUpdatedState(onAnimationFinished)
            var surfaceView by remember(renderer) { mutableStateOf<FourCornersSurface?>(null) }
            var transferring by remember(renderer) { mutableStateOf(false) }
            // Leave the completed buffer attached until the opaque full-resolution
            // Compose layer above it has actually drawn, including on older Fire TVs.
            LaunchedEffect(transferring, useSurface) {
                if (!transferring || !useSurface) return@LaunchedEffect
                kotlinx.coroutines.withTimeoutOrNull(750L) {
                    while (lastDrawn[0] < FourCornersTimeline.DURATION_SECONDS) withFrameNanos { }
                    withFrameNanos { }
                }
                android.util.Log.i("FourCornersSurface", "handoffDrawn=" +
                    (lastDrawn[0] >= FourCornersTimeline.DURATION_SECONDS))
                surfaceActive = false
                surfaceView = null
            }
            var loadingRing by remember(renderer) { mutableStateOf(false) }
            val angle = remember(renderer) { mutableFloatStateOf(0f) }
            val lifecycleOwner = LocalLifecycleOwner.current
            var paused by remember { mutableStateOf(false) }
            DisposableEffect(surfaceView, lifecycleOwner) {
                val view = surfaceView
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> paused = true
                        Lifecycle.Event.ON_RESUME -> paused = false
                        else -> return@LifecycleEventObserver
                    }
                    view?.setPaused(paused)
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    view?.stopAtCurrentFrame()
                }
            }
            LaunchedEffect(useSurface, surfaceView, paused) {
                if (paused) return@LaunchedEffect
                if (!useSurface) return@LaunchedEffect
                val view = surfaceView ?: return@LaunchedEffect
                // Do not let a lost surface hold navigation indefinitely.
                val created = System.nanoTime()
                while (true) {
                    delay(500L)
                    if (System.nanoTime() - maxOf(created, view.lastPostNanos) > 6_000_000_000L) {
                        elapsedSeconds.floatValue = view.stopAtCurrentFrame()
                        surfaceActive = false
                        surfaceView = null
                        break
                    }
                }
            }
            LaunchedEffect(animationActive, animationStartNanos, renderer, useSurface) {
                if (!animationActive || useSurface) return@LaunchedEffect
                surfaceActive = false
                if (animationStartNanos == 0L) {
                    while (lastDrawn[0] < 0f) withFrameNanos { }
                    withFrameNanos { currentFirst(it) }
                    return@LaunchedEffect
                }
                var previous = withFrameNanos { it }
                val fallbackStart = previous
                var worstGap = 0L
                var advances = 0
                var motionEnd = 0L
                var movingFrames = 0
                var lastProgress = previous
                while (lastDrawn[0] < FourCornersTimeline.DURATION_SECONDS) {
                    val frame = withFrameNanos { it }
                    worstGap = maxOf(worstGap, frame - previous)
                    fallbackBudget.record(frame - previous)
                    val step = splashFrameStep(previous, frame) / 1_000_000_000f
                    previous = frame
                    // Do not consume the intro while Home is blocking actual draws.
                    if (lastDrawn[0] < elapsedSeconds.floatValue) {
                        // Escape only if the surface stops drawing despite continued vsync.
                        if (frame - lastProgress > 6_000_000_000L) break
                        continue
                    }
                    lastProgress = frame
                    if (elapsedSeconds.floatValue >= FourCornersTimeline.DURATION_SECONDS) break
                    advances++
                    if (elapsedSeconds.floatValue >= FourCornersTimeline.FINAL_POSE_SECONDS) {
                        // Hold the sharp final frame without invalidating the whole drawing layer.
                        if (motionEnd == 0L) motionEnd = frame
                        if (frame - motionEnd < 490_000_000L) continue
                        elapsedSeconds.floatValue = FourCornersTimeline.DURATION_SECONDS
                    } else {
                        movingFrames++
                        elapsedSeconds.floatValue = min(FourCornersTimeline.FINAL_POSE_SECONDS,
                            elapsedSeconds.floatValue + step)
                    }
                }
                if (advances > 0) android.util.Log.i("FourCornersCompose",
                    "path=window movingFrames=" + movingFrames + " motionMs=" +
                        (if (motionEnd == 0L) 0L else (motionEnd - fallbackStart) / 1_000_000) +
                        " advances=" + advances + " durationMs=" + (previous - fallbackStart) / 1_000_000 +
                        " worstGapMs=" + worstGap / 1_000_000 + " lighterTrails=" + fallbackBudget.lighterTrails)
                loadingRing = elapsedSeconds.floatValue >= FourCornersTimeline.DURATION_SECONDS
                withFrameNanos { currentFinish() }
            }
            // Read the angle only in the ring layer. Keep Home and the static artwork
            // out of the frame loop, and coast to a stop during the existing dissolve.
            LaunchedEffect(loadingRing, paused, animationActive, renderer) {
                if (!loadingRing || paused) return@LaunchedEffect
                var previous = withFrameNanos { it }
                var fadeMs = 0f
                while (animationActive || fadeMs < 380f) {
                    val frame = withFrameNanos { it }
                    val stepMs = splashFrameStep(previous, frame) / 1_000_000f
                    previous = frame
                    if (!animationActive) fadeMs += stepMs
                    val speed = (1f - fadeMs / 380f).coerceAtLeast(0f)
                    angle.floatValue = (angle.floatValue + stepMs * 0.1f * speed) % 360f
                }
            }

            // One shared Horizon.m4a cue, prepared once and synchronized to the visual clock.
            val audioController = remember(context) {
                createFourCornersSplashAudioController(context)
            }
            val playAudioNow = rememberUpdatedState(playAudio)
            var earlyAudio by remember(audioController) { mutableStateOf(false) }
            val firstPost = rememberUpdatedState<(Long) -> Unit> { origin ->
                // Begin preparing the cue on the first main-thread callback. Waiting for
                // the next Home recomposition can cost a second on older Fire TVs.
                currentFirst(origin)
                if (animationStartNanos == 0L && playAudio && soundPreferencesLoaded() &&
                    !externalPlaybackActive() && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    earlyAudio = true
                    onAudioConsumed()
                    audioController.startOnce(origin)
                }
            }
            val onAudioConsumedNow = rememberUpdatedState(onAudioConsumed)
            val soundPrefsLoadedNow = rememberUpdatedState(soundPreferencesLoaded)
            LaunchedEffect(useAnimatedSplash, animationActive, animationStartNanos) {
                if (!useAnimatedSplash || !animationActive || animationStartNanos == 0L) {
                    return@LaunchedEffect
                }
                if (!earlyAudio) {
                    if (!playAudioNow.value || externalPlaybackActive()) return@LaunchedEffect
                    // Let MainActivity's existing sound-settings observer seed the shared
                    // UiSoundPlayer once (bounded so silent-by-default is never held up).
                    var waitedMs = 0L
                    while (!soundPrefsLoadedNow.value() && waitedMs < 1_200L) {
                        delay(20L)
                        waitedMs += 20L
                    }
                    if (!soundPrefsLoadedNow.value() || externalPlaybackActive() ||
                        !playAudioNow.value || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        android.util.Log.i("FourCornersSplashAudio", "Skipped: settings unavailable or splash inactive")
                        return@LaunchedEffect
                    }
                    onAudioConsumedNow.value()
                    audioController.startOnce(animationStartNanos)
                }
                // Cancel if app playback (music/trailer/live TV) starts during the cue.
                val deadlineNanos = animationStartNanos + 4_200_000_000L
                while (System.nanoTime() < deadlineNanos) {
                    delay(100L)
                    if (externalPlaybackActive() || !com.nuvio.tv.core.sound.UiSoundPlayer.enabled ||
                        com.nuvio.tv.core.sound.UiSoundPlayer.volume <= 0f) {
                        audioController.fadeOutAndCancel(80L)
                        break
                    }
                }
            }
            LaunchedEffect(useAnimatedSplash, animationActive) {
                if (useAnimatedSplash && !animationActive) {
                    audioController.fadeOutAndCancel(120L)
                }
            }
            DisposableEffect(lifecycleOwner, audioController) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                        audioController.cancel()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    audioController.cancel()
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val widthPx = with(density) { maxWidth.toPx() }
                val heightPx = with(density) { maxHeight.toPx() }
                val scale = if (widthPx > 0f && heightPx > 0f) {
                    min(widthPx / FourCornersTimeline.DESIGN_WIDTH, heightPx / FourCornersTimeline.DESIGN_HEIGHT)
                } else {
                    1f
                }
                val offsetX = (widthPx - FourCornersTimeline.DESIGN_WIDTH * scale) / 2f
                val offsetY = (heightPx - FourCornersTimeline.DESIGN_HEIGHT * scale) / 2f
                if (useSurface) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize()
                            .semantics { contentDescription = LiveTvBranding.APP_NAME },
                        factory = { host ->
                            FourCornersSurface(host, renderer, elapsedSeconds.floatValue,
                                first = { firstPost.value(it) },
                                finish = { seconds ->
                                    // Draw the identical pose in the window before starting
                                    // the dissolve. Old Android surfaces ignore parent alpha.
                                    elapsedSeconds.floatValue = seconds
                                    if (seconds >= FourCornersTimeline.DURATION_SECONDS) {
                                        transferring = true
                                    } else {
                                        surfaceActive = false
                                        surfaceView = null
                                    }
                                }
                            ).also { surfaceView = it }
                        }
                    )
                }
                if (!useSurface || transferring) {
                    if (renderInWindow) {
                        Canvas(Modifier.fillMaxSize().graphicsLayer { }) {
                            drawIntoCanvas { canvas ->
                                renderer.drawWindowBackground(
                                    canvas.nativeCanvas, size.width.toInt(), size.height.toInt(), !hasProfileBackground
                                )
                            }
                        }
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (renderInWindow) Modifier.graphicsLayer { } else Modifier)
                            .semantics { contentDescription = LiveTvBranding.APP_NAME }
                    ) {
                        if (size.width <= 0f || size.height <= 0f) return@Canvas
                        drawIntoCanvas { canvas ->
                            val seconds = elapsedSeconds.floatValue
                            renderer.draw(
                                canvas = canvas.nativeCanvas,
                                widthPx = size.width.toInt(),
                                heightPx = size.height.toInt(),
                                timeSeconds = seconds,
                                drawBackdrop = surfaceBackdrop || !hasProfileBackground,
                                lighterTrails = fallbackBudget.lighterTrails,
                                separateBackground = renderInWindow,
                                separateRing = loadingRing
                            )
                            lastDrawn[0] = seconds
                        }
                    }
                }
                if (loadingRing) {
                    val centerX = FourCornersTimeline.markCenterX(FourCornersTimeline.DURATION_SECONDS)
                    val pivot = TransformOrigin(
                        (offsetX + centerX * scale) / widthPx.coerceAtLeast(1f),
                        (offsetY + FourCornersTimeline.markCenterY() * scale) / heightPx.coerceAtLeast(1f)
                    )
                    Canvas(Modifier.fillMaxSize().graphicsLayer {
                        transformOrigin = pivot
                        rotationZ = angle.floatValue
                    }) {
                        drawIntoCanvas { canvas ->
                            renderer.drawLoadingRing(canvas.nativeCanvas, size.width.toInt(), size.height.toInt())
                        }
                    }
                }
            }
        } else {
            // Clean static plain-logo fallback for reduced motion, resource failure or constrained
            // rendering.
            if (!hasProfileBackground && !skipGradient) {
                val baseBg = Color(0xFF121212)
                val baseBgElevated = NuvioPrimitives.neutral875
                val gradientTop = lerp(baseBgElevated, avatarColor, 0.3f)
                val gradientMid = lerp(baseBg, avatarColor, 0.14f)
                val halfFadeStrong = avatarColor.copy(alpha = 0.26f)
                val halfFadeSoft = avatarColor.copy(alpha = 0.08f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .background(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0f to gradientTop,
                                    0.42f to gradientMid,
                                    1f to baseBg
                                )
                            )
                        )
                        .background(
                            brush = Brush.horizontalGradient(
                                colorStops = arrayOf(
                                    0f to halfFadeStrong,
                                    0.45f to halfFadeSoft,
                                    0.72f to Color.Transparent,
                                    1f to Color.Transparent
                                )
                            )
                        )
                )
            }
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
            ) {
                BrandWordmark(
                    modifier = Modifier.height(88.dp),
                    contentDescription = LiveTvBranding.APP_NAME,
                    drawableOverride = brandWordmarkRes ?: NuvioTheme.currentTheme.brandWordmarkResource
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = LiveTvBranding.TAGLINE,
                    color = Color(0xFFC8CDD7).copy(alpha = 0.85f),
                    fontSize = 16.sp
                )
                Spacer(modifier = Modifier.height(56.dp))
                LoadingIndicator(modifier = Modifier.size(NuvioTheme.spacing.xxxl))
            }
        }
    }
}

@Composable
private fun ProfileBackgroundImage(
    backgroundUrl: String,
    backgroundCacheKey: String?
) {
    val imageData: Any = if (backgroundUrl.startsWith("file:")) {
        java.io.File(java.net.URI(backgroundUrl))
    } else {
        backgroundUrl
    }
    val request = ImageRequest.Builder(LocalContext.current)
        .data(imageData)
        .crossfade(false)
    if (backgroundCacheKey != null) {
        request.memoryCacheKey(backgroundCacheKey)
            .diskCacheKey(backgroundCacheKey)
            .placeholderMemoryCacheKey(backgroundCacheKey)
    }
    AsyncImage(
        model = request.build(),
        contentDescription = null,
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop
    )
}
