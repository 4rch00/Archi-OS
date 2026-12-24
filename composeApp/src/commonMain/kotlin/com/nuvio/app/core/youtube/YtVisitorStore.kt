package com.nuvio.app.core.youtube

/** Small persistent key/value store for OneTube visitor credentials (SharedPreferences / NSUserDefaults). */
internal expect object YtVisitorStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}
