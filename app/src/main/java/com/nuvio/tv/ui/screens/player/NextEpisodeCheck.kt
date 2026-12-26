package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.net.ConnectivityManager
import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.core.player.LanguageMarks
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.livetv.ondemand.OnDemandStreams
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Makes sure of the next episode while the current one still plays: the sources it would use are
 * tried with a tiny request, and whatever does not answer is left out when the episode starts.
 */
internal object NextEpisodeCheck {
    private const val REMEMBERED = 40
    private val dead = ArrayDeque<String>()
    private val http by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }

    fun forget() = dead.clear()

    fun markDead(stream: Stream) {
        dead += stream.sourceFallbackKey()
        while (dead.size > REMEMBERED) dead.removeFirst()
    }

    fun knownDead(stream: Stream): Boolean = stream.sourceFallbackKey() in dead

    /**
     * What may be picked, best first: working sources that may have the language you are listening to.
     * Sources that clearly have another language come second, and unreachable ones only if nothing
     * else is left ([onlyGood]: neither of the two).
     */
    fun pick(
        streams: List<Stream>,
        language: String?,
        title: String?,
        onlyGood: Boolean = false,
        select: (List<Stream>) -> Stream?
    ): Stream? {
        val alive = streams.filterNot(::knownDead)
        val fitting = alive.filterNot { LanguageMarks.contradicts(DirectDebridStreamFilter.languageMarks(it, title), language) }
        val good = select(fitting)
        if (good != null || onlyGood) return good
        return alive.takeIf { it.size != fitting.size }?.let(select)
            ?: streams.takeIf { it.size != alive.size }?.let(select)
    }

    /** Asks for the first two bytes. Only a clear "no" counts; without a network nobody is to blame. */
    suspend fun reachable(context: Context, stream: Stream): Boolean {
        val url = stream.getStreamUrl() ?: return true
        if (!url.startsWith("http", ignoreCase = true) || "://127.0.0.1" in url || "://localhost" in url) return true
        // Many TV providers allow one connection, and the running episode has it.
        if (stream.addonName == OnDemandStreams.GROUP_NAME || stream.serverTarget != null) return true
        val request = runCatching {
            Request.Builder().url(url).apply {
                stream.behaviorHints?.proxyHeaders?.request?.forEach { (name, value) -> header(name, value) }
                header("Range", "bytes=0-1")
            }.build()
        }.getOrNull() ?: return false
        repeat(2) { attempt ->
            if (attempt > 0) delay(2_000)
            try {
                val (status, contentType) = ask(request)
                return works(status, contentType)
            } catch (_: SSLException) {
                // The players accept certificates this request does not.
                return true
            } catch (_: IOException) {
                if (offline(context)) return true
            }
        }
        return false
    }

    private suspend fun ask(request: Request): Pair<Int, String?> = suspendCancellableCoroutine { waiting ->
        val call = http.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWith(Result.failure(e))

            // Only the answer's head is read: closing it drops the rest.
            override fun onResponse(call: Call, response: Response) =
                waiting.resumeWith(Result.success(response.use { it.code to it.header("Content-Type") }))
        })
    }

    fun works(status: Int, contentType: String?): Boolean = when (status) {
        // Too busy, or it does not like the short question: that says nothing about the film.
        405, 416, 429 -> true
        in 200..399 -> contentType?.startsWith("text/html", ignoreCase = true) != true
        else -> false
    }

    private fun offline(context: Context): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.activeNetwork == null
}
