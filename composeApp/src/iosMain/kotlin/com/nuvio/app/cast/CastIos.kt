package com.nuvio.app.cast

/**
 * Installs the Cast host hooks for iOS.
 *
 * Deliberately leaves `CastHost` empty for now: DLNA discovery is still stubbed on iOS
 * (see DlnaCast.ios.kt) and Google Cast's iOS SDK is not integrated, so there is no device to
 * pick and no picker UI to show. Keeping `CastHost.chooser` null means the shared player shows no
 * Cast button. Once discovery and a picker exist, this is where `CastHost.chooser`, `load` and the
 * playback controls should be wired up, mirroring `CastController.install` on Android.
 */
fun installIosCastHost() {
    // Intentionally empty: CastHost stays unwired until iOS discovery and a picker exist.
}
