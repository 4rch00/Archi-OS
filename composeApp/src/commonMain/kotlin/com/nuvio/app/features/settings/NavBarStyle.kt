package com.nuvio.app.features.settings

import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.settings_nav_bar_style_adaptive
import nuvio.composeapp.generated.resources.settings_nav_bar_style_expanded
import nuvio.composeapp.generated.resources.settings_nav_bar_style_compact
import nuvio.composeapp.generated.resources.settings_nav_bar_style_classic
import nuvio.composeapp.generated.resources.settings_nav_bar_style_orb
import nuvio.composeapp.generated.resources.settings_nav_bar_style_autohide
import nuvio.composeapp.generated.resources.settings_nav_bar_position_bottom
import nuvio.composeapp.generated.resources.settings_nav_bar_position_top
import org.jetbrains.compose.resources.StringResource

enum class NavBarStyle(
    val key: String,
    val labelRes: StringResource,
) {
    ADAPTIVE("adaptive", Res.string.settings_nav_bar_style_adaptive),
    EXPANDED("expanded", Res.string.settings_nav_bar_style_expanded),
    COMPACT("compact", Res.string.settings_nav_bar_style_compact),
    /** A small glass circle in the thumb corner that opens into the full bar. Shows every section; no More. */
    ORB("orb", Res.string.settings_nav_bar_style_orb),
    /** The full bar slides away on scroll down and comes back on scroll up. Shows every section; no More. */
    AUTO_HIDE("autohide", Res.string.settings_nav_bar_style_autohide),
    CLASSIC("classic", Res.string.settings_nav_bar_style_classic),
    ;

    /** The two styles that show every section with no More button and are edited in place. */
    val isNewBar: Boolean get() = this == ORB || this == AUTO_HIDE

    companion object {
        /** What a user who never chose a style gets. Anyone who picked a style keeps it.
         *  CLASSIC is a plain Material bar in our colours (no glass), the calm default. */
        val DEFAULT: NavBarStyle = CLASSIC

        /** There is one bar, also for whoever had picked one of the glass ones before. */
        fun fromKey(@Suppress("UNUSED_PARAMETER") key: String?): NavBarStyle = CLASSIC
    }
}

/** Where the floating pill sits. CLASSIC ignores it. */
enum class NavBarPosition(
    val key: String,
    val labelRes: StringResource,
) {
    BOTTOM("bottom", Res.string.settings_nav_bar_position_bottom),
    TOP("top", Res.string.settings_nav_bar_position_top),
    ;

    companion object {
        fun fromKey(key: String?): NavBarPosition =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BOTTOM
    }
}
