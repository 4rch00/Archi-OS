package com.nuvio.app.core.youtube

import platform.Foundation.NSUserDefaults

internal actual object YtVisitorStore {
    private const val PREFIX = "nuvio_youtube_visitors."

    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults

    actual fun get(key: String): String? = defaults().stringForKey(PREFIX + key)

    actual fun put(key: String, value: String) {
        defaults().setObject(value, PREFIX + key)
    }

    actual fun remove(key: String) {
        defaults().removeObjectForKey(PREFIX + key)
    }
}
