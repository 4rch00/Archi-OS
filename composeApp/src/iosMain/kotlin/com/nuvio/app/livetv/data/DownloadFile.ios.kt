package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvPlatform

internal actual fun openDownloadFile(path: String): DownloadFile = object : DownloadFile {
    init { LiveTvPlatform.deleteFile(path) }
    override fun write(bytes: ByteArray, count: Int) {
        if (!LiveTvPlatform.appendBytesFile(path, bytes, 0, count)) error("Couldn't save the download")
    }
    override fun close() {}
}

private fun unzipped(path: String): ByteArray? {
    val bytes = LiveTvPlatform.readBytesFile(path) ?: return null
    val zipped = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
    return if (zipped) LiveTvPlatform.gunzipBytes(bytes) else bytes
}

internal actual fun sameUnzipped(a: String, b: String): Boolean {
    val left = unzipped(a) ?: return false
    return unzipped(b)?.contentEquals(left) == true
}

internal actual fun unzippedPrefix(path: String, most: Int): ByteArray? =
    unzipped(path)?.let { it.copyOf(minOf(it.size, most)) }
