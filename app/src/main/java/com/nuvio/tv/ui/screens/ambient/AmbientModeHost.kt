package com.nuvio.tv.ui.screens.ambient

import android.content.Context
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun AmbientModeHost(
    controller: AmbientIdleController,
    allowed: Boolean,
    musicActive: Boolean = false,
    onShown: () -> Unit,
    viewModel: AmbientModeViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isShowing by controller.isShowing.collectAsStateWithLifecycle()
    val slides by viewModel.slides.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Music playing in the background blocks the screensaver unless the viewer has allowed it.
    val active = settings.enabled && allowed &&
        !(musicActive && !settings.showDuringMusic) &&
        lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val timeoutMs = settings.timeoutMinutes * 60_000L

    LaunchedEffect(active, timeoutMs, settings.catalogKeys) {
        if (!active) {
            if (controller.isShowing.value) controller.dismiss()
            return@LaunchedEffect
        }
        controller.lastInteractionAt.collectLatest { interactedAt ->
            val deadline = interactedAt + timeoutMs
            delay(ambientPreloadDelay(deadline - SystemClock.uptimeMillis()))
            try {
                viewModel.preload()
                delay(deadline - SystemClock.uptimeMillis())
                if (controller.lastInteractionAt.value == interactedAt) controller.show()
                // Keep ownership through the show so a dismissal cancels outstanding reads.
                kotlinx.coroutines.awaitCancellation()
            } finally {
                viewModel.cancelLoad()
            }
        }
    }

    val keyboardController = LocalSoftwareKeyboardController.current
    val localView = LocalView.current
    LaunchedEffect(isShowing) {
        if (isShowing) {
            keyboardController?.hide()
            (localView.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(localView.windowToken, 0)
            onShown()
            viewModel.onShown()
        }
    }

    if (isShowing) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
    }

    AnimatedVisibility(
        visible = isShowing,
        enter = fadeIn(tween(900)),
        exit = fadeOut(tween(400))
    ) {
        AmbientSlideshow(
            slides = slides,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { controller.dismiss() } }
        )
    }
}
