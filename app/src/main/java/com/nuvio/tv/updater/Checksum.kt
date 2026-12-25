package com.nuvio.tv.updater

/** SHA-256 helpers for checking a downloaded update before it is installed. */
internal object Checksum {
    private const val HEX_LENGTH = 64

    /** Accepts GitHub's "sha256:<hex>" (or a bare hex string) and returns lower-case hex, or null if it isn't a SHA-256. */
    fun fromDigest(digest: String?): String? {
        val value = digest?.trim()?.lowercase().orEmpty()
        val hex = if (value.startsWith("sha256:")) value.removePrefix("sha256:") else value
        return hex.takeIf { it.length == HEX_LENGTH && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    fun toHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        bytes.forEach { b -> append("%02x".format(b.toInt() and 0xff)) }
    }

    /** Checks the file's hash without ever accepting a missing or malformed expected digest. */
    fun matches(expected: String?, actualHex: String): Boolean {
        val wanted = fromDigest(expected) ?: return false
        return wanted.equals(actualHex.trim(), ignoreCase = true)
    }

    /** SHA-256 of [file] as lower-case hex, or null when it can't be read. */
    fun sha256(file: java.io.File): String? = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        toHex(digest.digest())
    }.getOrNull()
}
