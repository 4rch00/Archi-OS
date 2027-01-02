package com.nuvio.app.livetv.data

/** A download written to its file as it comes in, so a big guide is never in memory whole. */
internal interface DownloadFile : AutoCloseable {
    fun write(bytes: ByteArray, count: Int)
    /** Throws when the last of it couldn't be saved. Closing again does nothing. */
    override fun close()
}

/** Starts [path] over. Android zips what doesn't already arrive zipped. */
internal expect fun openDownloadFile(path: String): DownloadFile

/** Whether two files hold the same once unzipped. False when either can't be read. */
internal expect fun sameUnzipped(a: String, b: String): Boolean

/** The first [most] bytes of a file once unzipped, null when it can't be read. */
internal expect fun unzippedPrefix(path: String, most: Int): ByteArray?
