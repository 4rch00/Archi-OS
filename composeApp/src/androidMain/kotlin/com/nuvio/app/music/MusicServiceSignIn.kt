package com.nuvio.app.music

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.os.Message
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.gestures.detectTapGestures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import java.util.concurrent.atomic.AtomicReference

/**
 * Reads the tokens a service's web player uses from its own requests. Only requests to the service's own hosts count,
 * and the tokens are only ever checked against, and used with, that service.
 */
internal class ServiceTokenCapture(private val service: MusicService) {
    private val bearer = AtomicReference("")
    private val userToken = AtomicReference("")

    /** Called from the web view's network thread for each request the player makes. */
    fun onRequest(url: String, headers: Map<String, String>) {
        val host = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() ?: return
        if (service.tokenHosts.none { host == it || host.endsWith(".$it") }) return
        headers.forEach { (name, value) ->
            when (name.lowercase()) {
                "authorization" -> if (value.startsWith("Bearer ", ignoreCase = true)) {
                    val token = value.substring(7).trim()
                    val apiHost = when (service) {
                        MusicService.APPLE -> host == "amp-api.music.apple.com"
                        MusicService.TIDAL -> host.endsWith("tidal.com")
                    }
                    if (apiHost && token.isNotBlank()) bearer.set(token)
                }
                "media-user-token" -> if (service == MusicService.APPLE && value.isNotBlank()) userToken.set(value.trim())
            }
        }
    }

    /** The bearer and user token seen so far (Apple's user token is also read from the player's cookie). */
    fun snapshot(): Pair<String, String> {
        var user = userToken.get()
        if (service == MusicService.APPLE && user.isBlank()) {
            val header = CookieManager.getInstance().getCookie("https://music.apple.com").orEmpty()
            user = header.split(';').map { it.trim() }
                .firstOrNull { it.startsWith("media-user-token=") }
                ?.substringAfter('=')?.takeIf { it.isNotBlank() }.orEmpty()
        }
        return bearer.get() to user
    }

    fun ready(bearer: String, user: String): Boolean = when (service) {
        MusicService.APPLE -> user.isNotBlank()
        MusicService.TIDAL -> bearer.isNotBlank()
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun captureWebView(
    context: Context,
    capture: ServiceTokenCapture,
    openPopup: (WebView) -> Unit,
    closePopup: (WebView) -> Unit,
): WebView = WebView(context).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    // a sign-in page has no business reading this app's files
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.javaScriptCanOpenWindowsAutomatically = true
    settings.setSupportMultipleWindows(true)
    // both players serve a phone-sized page that sends people to their app, so ask for the desktop page, zoomed to fit
    settings.userAgentString = MusicServiceConnector.DESKTOP_USER_AGENT
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url?.scheme?.lowercase()
            return scheme != "https" && request.url?.toString() != "about:blank"
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            request.url?.toString()?.let { capture.onRequest(it, request.requestHeaders.orEmpty()) }
            return null
        }
    }
    webChromeClient = object : WebChromeClient() {
        // Apple's authorise step and "continue with" open windows that report back to the page
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val next = captureWebView(view.context, capture, openPopup, closePopup)
            openPopup(next)
            transport.webView = next
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            closePopup(window)
        }
    }
}

/**
 * The service's own sign-in page in a card that slides up over the page, so the Music screen stays behind it. It closes
 * by itself once the sign-in is done and the tokens it gave have been checked against the service.
 */
@Composable
internal fun MusicServiceSignInSheet(
    service: MusicService,
    onSignedIn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scale = LocalMotionScale.current
    var shown by remember { mutableStateOf(scale <= 0f) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 1f, stiffness = 300f),
        label = "serviceSignIn"
    )
    var sheetHeight by remember { mutableIntStateOf(0) }
    val capture = remember(service) { ServiceTokenCapture(service) }
    var main by remember { mutableStateOf<WebView?>(null) }
    var popup by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val pageHeight = (LocalConfiguration.current.screenHeightDp * 0.8f).dp
    val checkingText = stringResource(Res.string.music_svc_signin_checking, service.label)
    val waitingText = stringResource(Res.string.music_svc_signin_wait, service.label)

    BackHandler {
        val top = popup ?: main
        when {
            popup != null && top?.canGoBack() == true -> top.goBack()
            popup != null -> popup = null
            top?.canGoBack() == true -> top.goBack()
            else -> onDismiss()
        }
    }

    // the player signs in without a new page, so the tokens are looked for every second or so
    LaunchedEffect(service) {
        var lastTried = ""
        var retryAt = 0L
        while (true) {
            delay(1_500)
            if (System.currentTimeMillis() < retryAt) continue
            val (bearer, user) = capture.snapshot()
            if (!capture.ready(bearer, user)) continue
            val key = "$bearer|$user"
            if (key == lastTried) continue
            lastTried = key
            status = checkingText
            val result = withContext(Dispatchers.IO) { MusicServiceConnector.connect(service, bearer, user) }
            val library = result.getOrNull()
            if (library != null) {
                MusicServiceSession.save(context, service, bearer, user, library.accountName)
                onSignedIn()
                return@LaunchedEffect
            }
            status = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() } ?: waitingText
            // tried again in a few seconds, in case it was the connection
            lastTried = ""
            retryAt = System.currentTimeMillis() + 8_000L
        }
    }

    DisposableEffect(service) {
        onDispose {
            runCatching { popup?.destroy() }
            runCatching {
                main?.stopLoading()
                main?.destroy()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress }
                .background(Color(0x8C000000))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .height(pageHeight + 86.dp)
                .onSizeChanged { sheetHeight = it.height }
                .graphicsLayer { translationY = (1f - progress) * sheetHeight }
                .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
                .background(Color(0xFF1C1C1C))
                .pointerInput(Unit) { detectTapGestures { } }
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.music_svc_signin_title, service.label),
                        color = MusicPalette.text,
                        fontFamily = MusicDisplay,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1
                    )
                    Text(
                        text = status ?: stringResource(Res.string.music_svc_signin_subtitle, service.label),
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 2
                    )
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2E2E31))
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.action_close), tint = MusicPalette.text)
                }
            }
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.White)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        captureWebView(
                            ctx, capture,
                            openPopup = { next -> popup?.destroy(); popup = next },
                            closePopup = { window -> if (window === popup) popup = null; window.destroy() }
                        ).also {
                            main = it
                            it.loadUrl(service.loginUrl)
                        }
                    }
                )
                popup?.let { window ->
                    androidx.compose.runtime.key(window) {
                        AndroidView(modifier = Modifier.fillMaxSize().background(Color.White), factory = { window })
                    }
                }
            }
        }
    }
}
