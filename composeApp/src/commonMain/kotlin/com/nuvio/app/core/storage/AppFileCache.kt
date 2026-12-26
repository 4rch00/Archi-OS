package com.nuvio.app.core.storage

/** Small text files that may be lost at any time and only save waiting. */
internal expect object AppFileCache {
    fun read(path: String): String?
    fun write(path: String, payload: String)
    fun clear()
}
