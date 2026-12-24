// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
// A site's own bot check run in a real web view: out of sight while the site passes it on its own, a small card when it wants a tap, and the token read off the page's hidden form field.

package com.nuvio.app.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs a site's check page in a web view. [run] blocks until the check gives its token, fails or
 * runs out of time, so it must never be called on the main thread, which the web view runs on.
 */
object MusicWebCheck {
    private const val Tag = "MusicWebCheck"
    private const val SiteName = "Monochrome"
    private const val HttpsPrefix = "https://"
    // the webview's own name with this added, so the site can tell which app is asking
    private const val UserAgentSuffix = "NuvioOne/1.0"

    // long enough to open the card and tap once it shows; the caller only waits a few seconds for the token
    private const val TimeoutMs = 90_000L
    // with no screen to show the card on, a check that hasn't passed by now won't, so it gives up instead of holding a web view
    private const val QuietTimeoutMs = 20_000L
    private const val PollMs = 400L
    private const val DestroyDelayMs = 300L
    // the page is empty while the check runs quietly; anything taller is the check showing itself for a tap
    private const val ShownHeightPx = 8

    // the size of the check box, so the page lays out the same with or without a screen showing it
    const val CardWidthDp = 300
    const val CardHeightDp = 65

    /** The check running now. The card shows its [view] while [needsTap]. */
    class Running internal constructor(
        val pageUrl: String,
        val tokenField: String,
        val site: String,
        val view: WebView,
    ) {
        var needsTap by mutableStateOf(false)
            internal set
    }

    private val current = MutableStateFlow<Running?>(null)

    /** The check running now, or null when none is. */
    val running: StateFlow<Running?> = current.asStateFlow()

    // how many screens can show the card right now, counted by the card's host while it is started
    private val screens = AtomicInteger(0)

    private val main = Handler(Looper.getMainLooper())
    private val oneAtATime = Any()

    /** Called by the card's host while its screen is visible. */
    fun screenShowing(showing: Boolean) {
        screens.updateAndGet { screenCount(it, showing) }
    }

    /**
     * Returns the token of [tokenField] on [pageUrl] once the check passes, or null when it fails,
     * times out or the URL isn't https. Blocking; never call it on the main thread.
     */
    fun run(context: Context, pageUrl: String, tokenField: String, site: String = SiteName): String? {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Log.w(Tag, "check called on the main thread; refusing")
            return null
        }
        if (!isAllowedPage(pageUrl)) return null
        synchronized(oneAtATime) {
            val token = CompletableFuture<String?>()
            val app = context.applicationContext
            main.post { start(app, pageUrl, tokenField, site, token) }
            val result = runCatching { token.get(TimeoutMs, TimeUnit.MILLISECONDS) }.getOrNull()
            main.post(::finish)
            Log.i(Tag, "$site check ${if (result != null) "passed" else "did not pass"}")
            return result
        }
    }

    /**
     * The provider for [MusicMonochrome.challenge]: runs the check off the main thread and gives
     * back its token.
     */
    fun challengeFor(context: Context): MonochromeChallenge {
        val app = context.applicationContext
        return MonochromeChallenge { pageUrl, tokenField ->
            withContext(Dispatchers.IO) { run(app, pageUrl, tokenField) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun start(
        context: Context,
        pageUrl: String,
        tokenField: String,
        site: String,
        token: CompletableFuture<String?>,
    ) {
        val view = runCatching { WebView(context) }.getOrNull()
        if (view == null) {
            token.complete(null)
            return
        }
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.userAgentString = "${view.settings.userAgentString} $UserAgentSuffix"
        view.setBackgroundColor(Color.TRANSPARENT)
        // the check is a frame from its own site, which keeps its cookie the way a browser would
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        // a link on the check stays out of this small view
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(webView: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame
        }
        // laid out at the card's size before any screen shows it, so the check can run with no screen open
        val density = context.resources.displayMetrics.density
        val width = (CardWidthDp * density).toInt()
        val height = (CardHeightDp * density).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)

        val running = Running(pageUrl, tokenField, site, view)
        current.value = running
        view.loadUrl(pageUrl)
        poll(running, token, SystemClock.elapsedRealtime())
    }

    private fun poll(running: Running, token: CompletableFuture<String?>, startedAt: Long) {
        if (token.isDone || current.value !== running) return
        running.view.evaluateJavascript(readScript(running.tokenField)) { result ->
            val reading = parseReading(result)
            val found = reading?.first.orEmpty()
            if (found.isNotEmpty()) {
                token.complete(found)
                return@evaluateJavascript
            }
            running.needsTap = isShownHeight(reading?.second ?: 0)
            val waited = SystemClock.elapsedRealtime() - startedAt
            if (shouldGiveUp(screens.get(), running.needsTap, waited, QuietTimeoutMs)) {
                token.complete(null)
                return@evaluateJavascript
            }
            main.postDelayed({ poll(running, token, startedAt) }, PollMs)
        }
    }

    // the card lets go of the view first, then the view is destroyed; a web view kept around costs tens of megabytes
    private fun finish() {
        val running = current.value ?: return
        current.value = null
        main.postDelayed({
            (running.view.parent as? ViewGroup)?.removeView(running.view)
            running.view.destroy()
        }, DestroyDelayMs)
    }

    // ---- pure parts --------------------------------------------------------------------------

    /** Only https pages are checked. */
    internal fun isAllowedPage(url: String): Boolean =
        url.startsWith(HttpsPrefix) && url.length > HttpsPrefix.length

    /** Counts a screen in or out, never below zero. */
    internal fun screenCount(current: Int, showing: Boolean): Int =
        (current + if (showing) 1 else -1).coerceAtLeast(0)

    /** Whether the page is tall enough to be the check showing itself for a tap. */
    internal fun isShownHeight(heightPx: Int): Boolean = heightPx > ShownHeightPx

    /** Gives up with no screen to show the card, when it needs a tap or when it has waited too long. */
    internal fun shouldGiveUp(screens: Int, needsTap: Boolean, waitedMs: Long, quietTimeoutMs: Long): Boolean =
        screens == 0 && (needsTap || waitedMs > quietTimeoutMs)

    /** A JavaScript string literal for [value], with the characters that would end it escaped. */
    internal fun jsString(value: String): String {
        val out = StringBuilder("'")
        for (c in value) {
            when {
                c == '\\' -> out.append("\\\\")
                c == '\'' -> out.append("\\'")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == ' ' -> out.append("\\u2028")
                c == ' ' -> out.append("\\u2029")
                c < ' ' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        return out.append('\'').toString()
    }

    /** Reads the token field's value and the page height, as [token, height]. */
    internal fun readScript(field: String): String =
        "(function(){var f=document.getElementsByName(" + jsString(field) +
            ")[0];return [f?f.value:'',document.body?document.body.scrollHeight:0];})()"

    /** Parses what [readScript] returned (a JSON array as a string) into its token and height. */
    internal fun parseReading(json: String?): Pair<String, Int>? =
        runCatching { JSONArray(json) }.getOrNull()?.let { array ->
            Pair(array.optString(0), array.optInt(1))
        }
}
