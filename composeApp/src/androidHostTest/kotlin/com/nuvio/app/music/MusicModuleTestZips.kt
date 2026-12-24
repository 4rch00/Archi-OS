package com.nuvio.app.music

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Builds module zips in memory, friendly or hostile, for the module tests. */
internal object MusicModuleTestZips {
    fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    fun text(name: String, body: String): Pair<String, ByteArray> = name to body.toByteArray(Charsets.UTF_8)

    fun manifest(id: String = "test.look", version: String = "1.0", extra: String = "\"look\": {\"accent\": \"#ff0000\"}"): String =
        """{"id": "$id", "name": "Test $id", "version": "$version", "author": "Someone", $extra}"""

    fun lookZip(id: String = "test.look", version: String = "1.0", extraFiles: Array<Pair<String, ByteArray>> = emptyArray()): ByteArray =
        zip(text("manifest.json", manifest(id, version)), "art/cover.png" to byteArrayOf(1, 2, 3, 4), *extraFiles)
}
