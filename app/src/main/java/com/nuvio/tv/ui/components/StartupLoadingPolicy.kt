package com.nuvio.tv.ui.components

import com.nuvio.tv.ui.navigation.Screen

enum class StartupDestination {
    Loading,
    ProfileSelection,
    Setup,
    Home,
    Content
}

fun startupDestinationForRoute(route: String?): StartupDestination = when (route) {
    null -> StartupDestination.Loading
    Screen.ExperienceModeSelection.route, Screen.LayoutSelection.route -> StartupDestination.Setup
    Screen.Home.route -> StartupDestination.Home
    else -> StartupDestination.Content
}

fun shouldShowStartupSplash(
    enabled: Boolean,
    complete: Boolean,
    destination: StartupDestination,
    launchAnimationPending: Boolean = false
): Boolean = enabled && (launchAnimationPending || (!complete &&
    (destination == StartupDestination.Loading || destination == StartupDestination.Home)))

fun shouldShowHomeStartupLoader(
    loading: Boolean,
    sharedSplashEnabled: Boolean,
    startupComplete: Boolean
): Boolean = loading && (!sharedSplashEnabled || startupComplete)

// On older and memory-constrained TVs render the vector intro directly in the
// application window. Keep the heavy navigation tree off its animation clock.
internal fun windowIntro(api: Int, lowRam: Boolean): Boolean = api <= 28 || lowRam

internal fun deferLaunchContent(
    window: Boolean, enabled: Boolean, pending: Boolean, reducedMotion: Boolean
): Boolean = window && enabled && pending && !reducedMotion
