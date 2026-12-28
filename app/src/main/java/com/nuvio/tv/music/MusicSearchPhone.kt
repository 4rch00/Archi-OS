package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.nuvio.tv.core.server.DeviceIpAddress
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.util.UUID

/** The last few searches, newest first, kept on this device for each account. */
object MusicSearchHistory {
    private const val PREFS = "nuvio_music_search_history"
    private const val KEY = "items"
    private const val LIMIT = 6

    private var prefs: SharedPreferences? = null
    /** Whose these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT
    private val _items = MutableStateFlow<List<String>>(emptyList())
    val items: StateFlow<List<String>> = _items.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read(store)
    }

    /** Shows [next]'s searches; the ones here stay saved. */
    @Synchronized
    internal fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        read(store)
    }

    private fun read(store: SharedPreferences) {
        _items.value = store.getString(MusicAccountData.name(KEY, slot), "").orEmpty()
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(LIMIT)
    }

    @Synchronized
    fun add(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val next = (listOf(q) + _items.value.filterNot { it.equals(q, ignoreCase = true) }).take(LIMIT)
        _items.value = next
        prefs?.edit()?.putString(MusicAccountData.name(KEY, slot), next.joinToString("\n"))?.apply()
    }
}

data class MusicSearchPhoneState(
    val running: Boolean = false,
    val url: String? = null,
    val query: String = "",
    /** Counts what the phone has sent, so the same words typed twice still register. */
    val seq: Int = 0,
    val error: String? = null
)

/**
 * A short-lived page on the local network where a phone can type a search. What it types is sent
 * to the TV as it goes, so the words appear in the search box. Nothing leaves the network.
 */
object MusicSearchPhone {
    private val _state = MutableStateFlow(MusicSearchPhoneState())
    val state: StateFlow<MusicSearchPhoneState> = _state.asStateFlow()

    private var server: PageServer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { stop() }

    @Synchronized
    fun start(context: Context) {
        if (server != null) return
        val app = context.applicationContext
        val token = UUID.randomUUID().toString().replace("-", "").take(12)
        val candidate = PageServer(token) { text ->
            _state.update { it.copy(query = text, seq = it.seq + 1) }
        }
        runCatching {
            candidate.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
            val ip = DeviceIpAddress.get(app)
            if (ip.isNullOrBlank()) {
                candidate.stop()
                _state.value = MusicSearchPhoneState(error = "Connect the TV to Wi-Fi or Ethernet.")
            } else {
                server = candidate
                _state.value = MusicSearchPhoneState(
                    running = true,
                    url = "http://$ip:${candidate.listeningPort}/s/$token/"
                )
                handler.removeCallbacks(timeout)
                handler.postDelayed(timeout, 10 * 60 * 1000L)
            }
        }.onFailure {
            runCatching { candidate.stop() }
            _state.value = MusicSearchPhoneState(error = it.message ?: "Couldn't start the link.")
        }
    }

    @Synchronized
    fun stop() {
        handler.removeCallbacks(timeout)
        runCatching { server?.stop() }
        server = null
        _state.value = MusicSearchPhoneState()
    }

    private class PageServer(
        private val token: String,
        private val onText: (String) -> Unit
    ) : NanoHTTPD(0) {
        override fun serve(session: IHTTPSession): Response {
            val prefix = "/s/$token"
            if (!session.uri.startsWith(prefix)) return text(Response.Status.FORBIDDEN, "This link is not valid.")
            val path = session.uri.removePrefix(prefix).trim('/')
            return when {
                path.isEmpty() -> newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", PAGE).apply {
                    addHeader("Cache-Control", "no-store")
                    addHeader("X-Content-Type-Options", "nosniff")
                }
                path == "q" && session.method == Method.POST -> {
                    val body = runCatching {
                        val files = HashMap<String, String>()
                        session.parseBody(files)
                        files["postData"].orEmpty()
                    }.getOrDefault("")
                    val query = runCatching { JSONObject(body).optString("q") }.getOrDefault("").take(120)
                    onText(query)
                    text(Response.Status.OK, "ok")
                }
                else -> text(Response.Status.NOT_FOUND, "Not found.")
            }
        }

        private fun text(status: Response.IStatus, body: String): Response =
            newFixedLengthResponse(status, "text/plain; charset=utf-8", body)
    }

    private const val PAGE = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Search on the TV</title>
<style>body{margin:0;font-family:system-ui,sans-serif;background:#0d0d10;color:#f4f4f6;display:flex;flex-direction:column;min-height:100vh;padding:28px;box-sizing:border-box}
h1{font-size:24px;margin:0 0 6px}p{color:#a8a8b0;margin:0 0 22px}input{font-size:22px;padding:16px 18px;border-radius:14px;border:2px solid #34343c;background:#1a1a20;color:#fff;outline:none}
input:focus{border-color:#9d7bff}</style></head><body><h1>Search on the TV</h1><p>Type here. The words appear on your TV as you type.</p>
<input id="q" type="search" autocomplete="off" autocapitalize="none" autofocus placeholder="Songs, albums, artists">
<script>var q=document.getElementById('q'),t=null;function send(){fetch('q',{method:'POST',body:JSON.stringify({q:q.value})}).catch(function(){})}
q.addEventListener('input',function(){clearTimeout(t);t=setTimeout(send,120)});</script>${com.nuvio.tv.games.ArchiTouch.html}</body></html>"""
}
