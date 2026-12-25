package com.nuvio.tv.data.local

import java.io.File

/** Serialize profile removal with AtomicFile writes, including writes queued before deletion. */
internal object HomeSnapshotFiles {
    private val tokens = mutableMapOf<Int, Any>()
    private val filePattern = Regex("""profile-([0-9]+)\.json(?:\.(?:new|bak))?""")

    @Synchronized fun token(profile: Int): Any = tokens.getOrPut(profile) { Any() }

    @Synchronized fun clear(cacheDir: File, profile: Int? = null) {
        if (profile == null) tokens.clear() else tokens.remove(profile)
        File(cacheDir, "home-opening").listFiles()?.forEach { file ->
            val id = filePattern.matchEntire(file.name)?.groupValues?.get(1)?.toIntOrNull()
            if (id != null && (profile == null || id == profile)) file.delete()
        }
    }
}
