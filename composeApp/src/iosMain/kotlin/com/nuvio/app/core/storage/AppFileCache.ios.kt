package com.nuvio.app.core.storage

import platform.Foundation.NSUserDefaults

// Test-build backing: payloads live in defaults instead of cache files.
internal actual object AppFileCache {
    actual fun read(path: String): String? =
        NSUserDefaults.standardUserDefaults.stringForKey("app_file_cache:$path")

    actual fun write(path: String, payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = "app_file_cache:$path")
    }

    actual fun clear() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.dictionaryRepresentation().keys
            .mapNotNull { it as? String }
            .filter { it.startsWith("app_file_cache:") }
            .forEach(defaults::removeObjectForKey)
    }
}
