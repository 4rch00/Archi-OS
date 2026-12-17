package com.nuvio.app.music

import androidx.compose.runtime.staticCompositionLocalOf

/** The device's LAN IPv4 address, shown by the Music Party and Share servers. */
expect object DeviceIpAddress {
    fun get(): String?
}

/** Nuvio's side menu does not exist on the phone shell; the Music menu action is a no-op. */
val LocalOpenSidebar = staticCompositionLocalOf<() -> Unit> { {} }

/** The phone shell always has its own navigation visible, so this stays false. */
val LocalSidebarExpanded = staticCompositionLocalOf { false }
