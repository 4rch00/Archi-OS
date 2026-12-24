package com.liskovsoft.youtubeapi.app

import com.liskovsoft.youtubeapi.app.potokennp2.WebPoTokenProvider

/** What the app may ask of the engine's proof-of-origin token web view. */
object PoTokenBridge {
    @JvmStatic
    fun isSupported(): Boolean = WebPoTokenProvider.isPotSupported()

    /** A token for [identifier] (a visitor id or a video id), or null. Blocking: never call it on the main thread. */
    @JvmStatic
    fun mint(identifier: String): String? = WebPoTokenProvider.mint(identifier)
}
