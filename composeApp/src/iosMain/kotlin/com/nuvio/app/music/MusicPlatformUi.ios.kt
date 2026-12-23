package com.nuvio.app.music

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.uikit.LocalUIViewController
import androidx.compose.ui.unit.IntSize
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.spotifyweb.SpotifyWebClient
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.Image as SkiaImage
import platform.CoreGraphics.CGAffineTransformMakeScale
import platform.CoreGraphics.CGRectMake
import platform.CoreImage.CIContext
import platform.CoreImage.CIFilter
import platform.CoreImage.createCGImage
import platform.CoreImage.filterWithName
import platform.Foundation.NSData
import platform.Foundation.create
import platform.Foundation.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.UIKit.UIAction
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIPasteboard
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UIKit.UIBarButtonItem
import platform.UIKit.UIButton
import platform.UIKit.UIButtonTypeSystem
import platform.UIKit.UIColor
import platform.UIKit.UIControlEventTouchUpInside
import platform.UIKit.UIControlStateNormal
import platform.UIKit.UIFont
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UILabel
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UINavigationController
import platform.UIKit.UIScreen
import platform.UIKit.NSTextAlignmentCenter
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@Composable
actual fun KeepMusicScreenAwake(enabled: Boolean) {
    DisposableEffect(enabled) {
        UIApplication.sharedApplication.setIdleTimerDisabled(enabled)
        onDispose { UIApplication.sharedApplication.setIdleTimerDisabled(false) }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual fun shareMusicText(text: String, chooserTitle: String) {
    val present = {
        runCatching {
            val presenter = topMostViewController()
            if (presenter == null) {
                // No window to present from: keep the text available rather than losing it.
                UIPasteboard.generalPasteboard.string = text
                return@runCatching
            }
            val sheet = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
            // Required on iPad: an unanchored UIActivityViewController popover raises an
            // Objective-C exception and terminates the app.
            sheet.popoverPresentationController?.let { popover ->
                popover.sourceView = presenter.view
                popover.sourceRect = presenter.view.bounds.useContents {
                    CGRectMake(size.width / 2.0, size.height / 2.0, 1.0, 1.0)
                }
                popover.permittedArrowDirections = 0uL
            }
            presenter.presentViewController(sheet, animated = true, completion = null)
        }
    }
    if (NSThread.isMainThread) {
        present()
    } else {
        dispatch_async(dispatch_get_main_queue()) { present() }
    }
}

private fun topMostViewController(): UIViewController? {
    val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
    val window = scenes
        .firstOrNull { it.activationState == UISceneActivationStateForegroundActive && it.keyWindow != null }
        ?.keyWindow
        ?: scenes.firstOrNull()?.keyWindow
        ?: UIApplication.sharedApplication.keyWindow
    var controller = window?.rootViewController ?: return null
    while (true) {
        controller = controller.presentedViewController ?: break
    }
    return controller
}

actual fun openYouTubeActivatePage(link: String) {
    val url = NSURL.URLWithString(link) ?: return
    UIApplication.sharedApplication.openURL(url)
}

/** Generates a QR code PNG with CoreImage and decodes it into a Compose bitmap. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
@Composable
actual fun rememberMusicQrImage(content: String?): ImageBitmap? {
    val value = content?.trim().orEmpty()
    return remember(value) {
        if (value.isEmpty()) null else generateMusicQrBitmap(value)
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun generateMusicQrBitmap(value: String): ImageBitmap? = runCatching {
    val filter = CIFilter.filterWithName("CIQRCodeGenerator") ?: return null
    val messageBytes = value.encodeToByteArray()
    val message = messageBytes.usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = messageBytes.size.toULong())
    }
    filter.setValue(message, forKey = "inputMessage")
    filter.setValue("M", forKey = "inputCorrectionLevel")
    val output = filter.outputImage ?: return null
    val scaled = output.imageByApplyingTransform(CGAffineTransformMakeScale(10.0, 10.0))
    val cgImage = CIContext().createCGImage(scaled, fromRect = scaled.extent) ?: return null
    val uiImage = UIImage.imageWithCGImage(cgImage)
    val data = UIImagePNGRepresentation(uiImage) ?: return null
    val length = data.length.toInt()
    if (length <= 0) return null
    val bytes = data.bytes?.reinterpret<ByteVar>()?.readBytes(length) ?: return null
    SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
}.onFailure {
    InAppLogger.warn("MusicQr", "QR generation failed: ${it.message}")
}.getOrNull()

/**
 * Presents Spotify's real web sign-in page in a native modal `WKWebView`. Once a signed-in
 * `sp_dc` cookie appears it is validated with [SpotifyWebClient], the account name (when
 * available) and cookie are saved through [MusicSpotifyWebSession.save], the sheet is dismissed
 * and [onResult] is called with `true`; cancelling or a page-load failure reports `false`.
 */
@Composable
actual fun rememberMusicSpotifyLoginLauncher(onResult: (Boolean) -> Unit): () -> Unit {
    val host = LocalUIViewController.current
    val latestOnResult = rememberUpdatedState(onResult)
    val holder = remember(host) {
        SpotifyLoginHolder(host) { connected -> latestOnResult.value(connected) }
    }
    DisposableEffect(holder) {
        onDispose { holder.dispose() }
    }
    return remember(holder) { { holder.launch() } }
}

/** The local library stub needs no runtime permission on iOS. */
@Composable
actual fun rememberMusicPermissionLauncher(onResult: (Boolean) -> Unit): (String) -> Unit =
    remember { { _ -> onResult(true) } }

actual fun musicDownloadsFreeBytes(): Long = 0L

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberMusicScreenSizeDp(): IntSize {
    val bounds = UIScreen.mainScreen.bounds
    return bounds.useContents { IntSize(size.width.toInt(), size.height.toInt()) }
}

private const val SPOTIFY_LOGIN_TAG = "MusicSpotifyLogin"
private const val SPOTIFY_LOGIN_URL =
    "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
private const val SPOTIFY_STATUS_WAITING =
    "Sign in to Spotify. This window closes by itself when you're signed in."
private const val SPOTIFY_STATUS_CHECKING = "Checking the Spotify session."
private const val SPOTIFY_STATUS_TIMEOUT =
    "Spotify sign-in timed out. Close this window and try again."

/**
 * Owns the presented login controller for one composition, refuses to stack a second sheet, and
 * tears the sheet down if the screen leaves composition.
 */
@OptIn(ExperimentalForeignApi::class)
private class SpotifyLoginHolder(
    private val host: UIViewController,
    private val onResult: (Boolean) -> Unit,
) {
    private var active: SpotifyLoginController? = null

    fun launch() {
        dispatch_async(dispatch_get_main_queue()) {
            if (active != null) {
                onResult(false)
                return@dispatch_async
            }
            var top: UIViewController = host
            while (true) {
                top = top.presentedViewController ?: break
            }
            if (top !== host) {
                onResult(false)
                return@dispatch_async
            }
            val controller = runCatching { SpotifyLoginController() }.getOrNull()
            if (controller == null) {
                onResult(false)
                return@dispatch_async
            }
            active = controller
            controller.onFinished = { connected ->
                if (active === controller) active = null
                onResult(connected)
            }
            runCatching {
                host.presentViewController(controller.navigation, animated = true, completion = null)
                controller.begin()
            }.onFailure { error ->
                InAppLogger.warn(SPOTIFY_LOGIN_TAG, "Couldn't open Spotify sign-in: ${error.message}")
                active = null
                controller.dispose()
                onResult(false)
            }
        }
    }

    fun dispose() {
        dispatch_async(dispatch_get_main_queue()) {
            val controller = active
            active = null
            controller?.dispose()
        }
    }
}

/** Presents Spotify's login page, captures the `sp_dc` cookie and validates it. */
@OptIn(ExperimentalForeignApi::class)
private class SpotifyLoginController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val webDelegate = SpotifyLoginNavigationDelegate(
        onFinished = { checkSession() },
        onFailed = { error -> handleLoadError(error) },
    )

    private lateinit var webView: WKWebView
    private lateinit var statusLabel: UILabel
    lateinit var navigation: UINavigationController
        private set

    var onFinished: (Boolean) -> Unit = {}

    private var finished = false
    private var checking = false
    private var validating = false
    private var lastTriedCookie = ""

    init {
        val (width, height) = UIScreen.mainScreen.bounds.useContents { size.width to size.height }
        val headerHeight = 56.0

        val config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore.defaultDataStore()
        val web = WKWebView(
            frame = CGRectMake(0.0, headerHeight, width, (height - headerHeight).coerceAtLeast(1.0)),
            configuration = config,
        )
        web.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        web.navigationDelegate = webDelegate
        webView = web

        val label = UILabel()
        label.setFrame(CGRectMake(16.0, 6.0, (width - 108.0).coerceAtLeast(1.0), 44.0))
        label.autoresizingMask = UIViewAutoresizingFlexibleWidth
        label.numberOfLines = 2
        label.textAlignment = NSTextAlignmentCenter
        label.font = UIFont.systemFontOfSize(13.0)
        label.textColor = UIColor.darkGrayColor
        label.text = SPOTIFY_STATUS_WAITING
        statusLabel = label

        val container = UIView(frame = CGRectMake(0.0, 0.0, width, height))
        container.backgroundColor = UIColor.whiteColor
        container.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        container.addSubview(label)
        container.addSubview(web)

        val root = UIViewController(nibName = null, bundle = null)
        root.view = container
        root.title = "Spotify"

        val cancelButton = UIButton.buttonWithType(UIButtonTypeSystem)
        cancelButton.setTitle("Cancel", forState = UIControlStateNormal)
        cancelButton.titleLabel?.font = UIFont.systemFontOfSize(16.0)
        cancelButton.addAction(
            UIAction.actionWithHandler { _ -> cancel() },
            forControlEvents = UIControlEventTouchUpInside,
        )
        cancelButton.sizeToFit()
        cancelButton.setFrame(CGRectMake((width - 86.0).coerceAtLeast(0.0), 8.0, 70.0, 36.0))
        container.addSubview(cancelButton)

        val nav = UINavigationController(rootViewController = root)
        nav.modalPresentationStyle = UIModalPresentationFullScreen
        navigation = nav
    }

    fun begin() {
        statusLabel.text = SPOTIFY_STATUS_WAITING
        val url = NSURL(string = SPOTIFY_LOGIN_URL)
        val request = NSMutableURLRequest(
            uRL = url,
            cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
            timeoutInterval = 60.0,
        )
        webView.loadRequest(request)
        checkSession()
        scope.launch {
            while (isActive && !finished) {
                delay(1_500L)
                checkSession()
            }
        }
        scope.launch {
            delay(5 * 60 * 1000L)
            if (!finished) statusLabel.text = SPOTIFY_STATUS_TIMEOUT
        }
    }

    private fun checkSession() {
        if (finished || checking || validating) return
        checking = true
        WKWebsiteDataStore.defaultDataStore().httpCookieStore.getAllCookies { cookies ->
            val cookie = cookies
                .orEmpty()
                .filterIsInstance<NSHTTPCookie>()
                .firstOrNull { item ->
                    val value = item.value
                    item.name == "sp_dc" &&
                        !value.isNullOrBlank() &&
                        item.domain.orEmpty().endsWith("spotify.com", ignoreCase = true)
                }
                ?.value
            dispatch_async(dispatch_get_main_queue()) {
                checking = false
                if (finished || cookie.isNullOrBlank()) return@dispatch_async
                validateCookie(cookie)
            }
        }
    }

    private fun validateCookie(cookie: String) {
        if (finished || validating) return
        if (cookie == lastTriedCookie) return
        lastTriedCookie = cookie
        validating = true
        statusLabel.text = SPOTIFY_STATUS_CHECKING
        scope.launch {
            val result = runCatching {
                SpotifyWebClient.connect(cookie, requireSignedIn = true).getOrThrow()
            }
            if (finished) {
                runCatching { result.getOrNull()?.close() }
                return@launch
            }
            val client = result.getOrNull()
            if (client?.isSignedIn == true) {
                val account = runCatching { client.account().getOrNull() }.getOrNull()
                runCatching { client.close() }
                if (finished) return@launch
                MusicSpotifyWebSession.save(cookie, account?.name)
                finish(true)
            } else {
                runCatching { client?.close() }
                validating = false
                val message = result.exceptionOrNull()?.message
                statusLabel.text = if (message.isNullOrBlank()) {
                    SPOTIFY_STATUS_WAITING
                } else {
                    "Spotify check failed: $message"
                }
            }
        }
    }

    private fun handleLoadError(error: NSError) {
        if (finished) return
        // -999 / NSURLErrorCancelled: navigation was replaced (for example a redirect), not a failure.
        if (error.code.toInt() == -999) return
        InAppLogger.warn(SPOTIFY_LOGIN_TAG, "Spotify sign-in page failed to load: ${error.localizedDescription}")
        finish(false)
    }

    private fun cancel() {
        finish(false)
    }

    fun finish(success: Boolean) {
        if (finished) return
        finished = true
        scope.cancel()
        val callback = onFinished
        if (navigation.presentingViewController != null) {
            navigation.dismissViewControllerAnimated(flag = true, completion = {
                callback(success)
            })
        } else {
            callback(success)
        }
    }

    fun dispose() {
        if (finished) return
        finished = true
        scope.cancel()
        webView.stopLoading()
        webView.navigationDelegate = null
        if (navigation.presentingViewController != null) {
            navigation.dismissViewControllerAnimated(flag = false, completion = null)
        }
    }
}

private class SpotifyLoginNavigationDelegate(
    private val onFinished: () -> Unit,
    private val onFailed: (NSError) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onFinished()
    }

    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) {
        onFailed(withError)
    }
}
