@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.features.discord

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitViewController
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.UIKit.UIViewController
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject

internal actual object DiscordRpcPlatform {
    actual val isSupported: Boolean = true

    actual fun clearLoginSession() {
        runCatching {
            WKWebsiteDataStore.defaultDataStore().removeDataOfTypes(
                WKWebsiteDataStore.allWebsiteDataTypes(),
                modifiedSince = NSDate.dateWithTimeIntervalSince1970(0.0),
                completionHandler = {},
            )
        }
    }
}

internal actual fun createDiscordGatewayHttpClient(): HttpClient = HttpClient(Darwin) {
    install(WebSockets)
}

private const val TOKEN_READER_SCRIPT =
    "(function(){try{var i=document.createElement('iframe');i.style.display='none';document.body.appendChild(i);var t=i.contentWindow.localStorage.getItem('token');i.remove();return t?JSON.parse(t):null;}catch(e){return null;}})()"

@Composable
internal actual fun DiscordLoginWebView(
    modifier: Modifier,
    onLoginCompleted: (String) -> Unit,
) {
    val currentOnLoginCompleted = rememberUpdatedState(onLoginCompleted)
    val controller = remember { DiscordLoginController { token -> currentOnLoginCompleted.value(token) } }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    UIKitViewController(
        factory = { controller.createViewController() },
        modifier = modifier,
    )
}

private class DiscordLoginController(
    private val onToken: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var webView: WKWebView? = null
    private var pollJob: Job? = null
    private var delivered = false
    private var disposed = false
    private val delegate = DiscordNavigationDelegate { startPolling() }

    fun createViewController(): UIViewController {
        val root = UIViewController(nibName = null, bundle = null)
        val config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.defaultDataStore()
        val web = WKWebView(
            frame = CGRectMake(0.0, 0.0, 320.0, 480.0),
            configuration = config,
        )
        web.navigationDelegate = delegate
        webView = web
        root.view = web
        val url = NSURL(string = DiscordRpcConfig.LOGIN_URL)
        if (url != null) web.loadRequest(NSURLRequest(uRL = url))
        return root
    }

    private fun startPolling() {
        if (delivered || disposed) return
        pollJob?.cancel()
        pollJob = scope.launch {
            repeat(300) {
                if (!isActive || delivered || disposed) return@launch
                readToken()
                delay(1000L)
            }
        }
    }

    private fun readToken() {
        val web = webView ?: return
        if (delivered || disposed) return
        runCatching {
            web.evaluateJavaScript(TOKEN_READER_SCRIPT) { result, _ ->
                val raw = result as? String
                scope.launch { deliver(raw) }
            }
        }
    }

    private fun deliver(raw: String?) {
        if (delivered || disposed) return
        val token = raw
            ?.trim()
            ?.removeSurrounding("\"")
            ?.takeIf { it.isNotBlank() && it != "null" && it != "undefined" }
            ?: return
        delivered = true
        pollJob?.cancel()
        webView?.let { it.alpha = 0.0 }
        onToken(token)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        pollJob?.cancel()
        scope.cancel()
        webView?.stopLoading()
        webView?.let { it.navigationDelegate = null }
        webView = null
    }
}

private class DiscordNavigationDelegate(
    private val onFinished: () -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onFinished()
    }
}
