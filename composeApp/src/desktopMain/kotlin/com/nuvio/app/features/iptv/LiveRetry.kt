package com.nuvio.app.features.iptv

/** How long to wait before a channel that dropped is opened again. */
internal object LiveRetry {
    /** After this many tries it is no short trouble any more; from then on it only looks now and then. */
    const val QUICK_TRIES = 8
    /** From this drop in a row on, another copy of the channel is looked for. */
    const val TRIES_BEFORE_COPY = 3
    const val SLOW_MS = 60_000L
    /** Half an hour of looking now and then. */
    const val MAX_TRIES = QUICK_TRIES + 30

    /** From this drop in a row on, the reason is on the screen. */
    const val TRIES_BEFORE_REASON = 4

    enum class Trouble { OFFLINE, REFUSED, BUSY, GONE, SERVER, CODE, UNREACHABLE, BROKEN }

    fun trouble(status: Int): Trouble = when (status) {
        in 200..399 -> Trouble.BROKEN
        401, 403 -> Trouble.REFUSED
        404, 410 -> Trouble.GONE
        429, 456, 458, 509 -> Trouble.BUSY
        in 500..599 -> Trouble.SERVER
        else -> Trouble.CODE
    }

    /** Asks the provider once why nothing comes; the answer itself is not read. With the code, if there is one. */
    fun why(url: String, headers: Map<String, String>): Pair<Trouble, Int?> {
        if (!hasNetwork()) return Trouble.OFFLINE to null
        if (!url.startsWith("http")) return Trouble.BROKEN to null
        val connection = runCatching { java.net.URL(url).openConnection() as java.net.HttpURLConnection }.getOrNull() ?: return Trouble.UNREACHABLE to null
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            headers.forEach(connection::setRequestProperty)
            val status = connection.responseCode
            trouble(status) to status
        } catch (_: java.io.IOException) {
            Trouble.UNREACHABLE to null
        } finally {
            connection.disconnect()
        }
    }

    /** False only when this computer has no network at all; then no channel is at fault. */
    fun hasNetwork(): Boolean = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().asSequence().any { card ->
            card.isUp && !card.isLoopback && !card.isVirtual && card.inetAddresses.asSequence().any { !it.isLinkLocalAddress && !it.isLoopbackAddress }
        }
    }.getOrDefault(true)

    /**
     * 1, 2, 4, 8, 15, 15 ... seconds, then once a minute. [spread] (0 to 1) moves it by up to a fifth, so
     * that not every device in the house knocks at the same moment when a provider comes back.
     */
    fun delayMs(attempt: Int, spread: Double = kotlin.random.Random.nextDouble()): Long {
        val base = if (attempt > QUICK_TRIES) SLOW_MS else minOf(15_000L, 1_000L shl (attempt - 1).coerceIn(0, 4))
        return (base * (0.8 + 0.4 * spread.coerceIn(0.0, 1.0))).toLong()
    }

    /** Waits that long, or until the network is back if it was gone: then the channel is back at once, too. */
    suspend fun pause(attempt: Int) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val until = System.currentTimeMillis() + delayMs(attempt)
        var gone = false
        while (System.currentTimeMillis() < until) {
            kotlinx.coroutines.delay(1_000)
            if (!hasNetwork()) gone = true else if (gone) break
        }
    }
}
