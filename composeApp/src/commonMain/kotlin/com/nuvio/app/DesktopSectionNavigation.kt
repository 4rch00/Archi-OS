package com.nuvio.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.nuvio.app.features.home.HomeYouTubeContinueWatchingItem
import com.nuvio.app.features.home.MetaPreview

/** Desktop-only sections that live outside the phone/tablet tab bar. */
internal enum class DesktopSection {
    LIVE_TV,
    SPORTS,
    YOUTUBE,
    MUSIC,
    GAMES,
    CALENDAR,
}

/**
 * The sections offered in the sidebar.
 *
 * [DesktopSection.CALENDAR] is deliberately absent: its screen and data layer are in the tree, but
 * its layout is still being matched to the TV app, so it is not shipped yet. Adding it here is all
 * that is needed to expose it again.
 */
internal val DesktopShippedSections: Set<DesktopSection> = setOf(
    DesktopSection.LIVE_TV,
    DesktopSection.SPORTS,
    DesktopSection.YOUTUBE,
    DesktopSection.MUSIC,
    DesktopSection.GAMES,
)

internal class DesktopSectionNavigation(
    val active: DesktopSection?,
    val open: (DesktopSection) -> Unit,
    val close: () -> Unit,
    val content: @Composable (DesktopSection) -> Unit,
    val openYouTubeVideo: (HomeYouTubeContinueWatchingItem) -> Unit,
    val playLiveTvFavorite: (String) -> Unit,
    /** The sections in the menu, in your order; hidden ones are missing. */
    val menu: List<DesktopSection> = DesktopShippedSections.toList(),
    /** Opens the window for sorting and hiding them. */
    val editMenu: () -> Unit = {},
    /** Everything about putting the picture on a television. */
    val showOnTv: () -> Unit = {},
)

internal val LocalDesktopSectionNavigation = compositionLocalOf<DesktopSectionNavigation?> { null }

/**
 * Opens a title's standard details page from a desktop section (Live TV's On Demand titles,
 * matched to addon metadata). Set by the app content that owns navigation, like the desktop
 * fullscreen toggle registration; null on other platforms.
 */
internal object DesktopMetaNavigation {
    @Volatile
    var openMetaHandler: ((MetaPreview) -> Unit)? = null
}
