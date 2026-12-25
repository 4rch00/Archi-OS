package com.nuvio.tv.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class StartupLoadingState {
    var complete by mutableStateOf(false)
    var awaitingArtwork by mutableStateOf(false)
}

val LocalStartupLoadingState = compositionLocalOf<StartupLoadingState?> { null }
val LocalStartupSplashEnabled = compositionLocalOf { false }
internal val LocalIntroPending = compositionLocalOf { false }

// The intro has its own completion/fallback policy. Do not spend the reveal
// budget while a SurfaceView still owns the logo and Home is composing.
internal fun deferArtworkDeadline(waitForArtwork: Boolean, introPending: Boolean) =
    waitForArtwork && introPending

// Only Home provides this signal. No network requests or image references are retained.
internal class HomeArtworkReady {
    val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
    private var firstCard: Any? = null
    var timedOut = false
    var source = "none"
        private set

    fun loaded(hero: Boolean, card: Any) {
        if (ready.isCompleted) return
        if (!hero) {
            if (firstCard === card) return
            if (firstCard == null) {
                firstCard = card
                source = "oneCard"
                return
            }
        }
        firstCard = null
        source = if (hero) "hero" else "twoCards"
        if (timedOut) android.util.Log.i("HomeGate", "lateArtwork=$source")
        ready.complete(Unit)
    }
}

internal val LocalHomeArtworkReady = compositionLocalOf<HomeArtworkReady?> { null }

@androidx.compose.runtime.Composable
internal fun homeArtworkListener(hero: Boolean = false):
    ((coil3.compose.AsyncImagePainter.State.Success) -> Unit)? {
    val signal = LocalHomeArtworkReady.current ?: return null
    return androidx.compose.runtime.remember(signal, hero) {
        val card = Any()
        val callback: (coil3.compose.AsyncImagePainter.State.Success) -> Unit = { signal.loaded(hero, card) }
        callback
    }
}
