package com.nuvio.app.core.storage

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal actual object AppFileCache {
    private val root: Path by lazy { DesktopStorage.cacheDir.resolve("app-files") }

    actual fun read(path: String): String? =
        root.resolve(path).takeIf(Files::isRegularFile)?.let { runCatching { Files.readString(it) }.getOrNull() }

    actual fun write(path: String, payload: String) {
        val target = root.resolve(path)
        Files.createDirectories(target.parent)
        val pending = Files.createTempFile(target.parent, target.fileName.toString(), ".part")
        try {
            Files.writeString(pending, payload)
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    actual fun clear() {
        root.toFile().deleteRecursively()
    }
}
