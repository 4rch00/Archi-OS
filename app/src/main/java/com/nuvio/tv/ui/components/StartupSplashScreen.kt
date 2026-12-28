package com.nuvio.tv.ui.components

import android.content.Context
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
import android.provider.Settings as AndroidSettings
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.nuvio.tv.R
import com.nuvio.tv.livetv.branding.LiveTvBranding
import kotlinx.coroutines.delay

/** The system's own splash uses the same black, so there is no flash between the two. */
private val SplashBlack = Color(0xFF0D0D0D)

// Limit jumps during a busy startup. The frame clock pauses when the window stops drawing.
internal fun splashFrameStep(previous: Long, frame: Long): Long =
    (frame - previous).coerceIn(0L, 50_000_000L)

/** How long the chosen profile takes to cover the profile page: the work of switching starts after it. */
internal const val PROFILE_COVER_MS = 260L

/**
 * Until the page underneath is put together and frames come evenly again, but never longer than a moment.
 * Fading it in while it still builds is what made a change of profile stutter.
 */
internal suspend fun awaitCalmFrames(atMostMs: Long = 700L) {
    kotlinx.coroutines.withTimeoutOrNull(atMostMs) {
        var calm = 0
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (calm < 4) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            calm = if (now - last < 34_000_000L) calm + 1 else 0
            last = now
        }
    }
}

internal fun splashReducedMotionOn(context: Context): Boolean =
    runCatching {
        AndroidSettings.Global.getFloat(context.contentResolver, AndroidSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

/** Who was chosen on the profile page. */
data class EnteringProfile(val name: String, val colorHex: String, val imageUrl: String?)

/**
 * The logo while the app starts. With [animate] it is drawn in once, by Android's own drawing
 * thread: a busy app cannot make it stutter. A ring appears only when loading takes longer.
 */
@Composable
fun StartupSplashScreen(
    profileBackgroundUrl: String?,
    backgroundCacheKey: String?,
    animate: Boolean,
    onAnimationFinished: () -> Unit,
    modifier: Modifier = Modifier,
    /** Somebody was chosen: they are shown while their things are fetched, not the logo once more. */
    entering: EnteringProfile? = null
) {
    val context = LocalContext.current
    val moving = remember { animate && !splashReducedMotionOn(context) }
    val finished by rememberUpdatedState(onAnimationFinished)
    var ring by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!moving) finished()
        delay(if (moving) 2_000L else 700L)
        ring = true
    }
    Box(modifier.fillMaxSize().background(SplashBlack), contentAlignment = Alignment.Center) {
        if (!profileBackgroundUrl.isNullOrBlank()) ProfileBackgroundImage(profileBackgroundUrl, backgroundCacheKey)
        if (entering != null && !moving) {
            ProfileStageLight(entering.name)
            ProfilePortrait(entering.name, entering.colorHex, entering.imageUrl, light = { 1f }, width = 176.dp, peeking = true)
        } else AndroidView(
            modifier = Modifier.size(width = 440.dp, height = 99.dp).semantics { contentDescription = LiveTvBranding.APP_NAME },
            factory = { host ->
                ImageView(host).apply {
                    setImageResource(if (moving) R.drawable.archi_intro else R.drawable.archi_logo)
                    val intro = drawable as? AnimatedVectorDrawable ?: return@apply
                    intro.registerAnimationCallback(object : Animatable2.AnimationCallback() {
                        override fun onAnimationEnd(drawable: Drawable?) = finished()
                    })
                    // From the first frame that is really on the screen.
                    post { intro.start() }
                }
            }
        )
        if (ring) LoadingIndicator(Modifier.offset(y = if (entering != null && !moving) 172.dp else 130.dp).size(36.dp))
    }
}

@Composable
private fun ProfileBackgroundImage(backgroundUrl: String, backgroundCacheKey: String?) {
    val imageData: Any = if (backgroundUrl.startsWith("file:")) java.io.File(java.net.URI(backgroundUrl)) else backgroundUrl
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
