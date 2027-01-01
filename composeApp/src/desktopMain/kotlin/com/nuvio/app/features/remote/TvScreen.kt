package com.nuvio.app.features.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.player.desktop.isDesktopAppFullscreen
import com.nuvio.app.features.player.desktop.toggleDesktopAppFullscreen
import com.nuvio.app.features.youtube.MusicQrCode
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment
import java.awt.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The app on a television: by cable or with Windows' own wireless display, and the phone as its remote. */
internal object TvScreen {
    fun screens(): List<GraphicsDevice> = runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.toList() }.getOrDefault(emptyList())

    /** Another screen than the one the app is on. */
    fun other(window: Window): GraphicsDevice? = window.graphicsConfiguration?.device?.let { own -> screens().firstOrNull { it.iDstring != own.iDstring } }

    /** Moves the window over and fills that screen. */
    suspend fun showOn(window: Window, screen: GraphicsDevice) {
        if (isDesktopAppFullscreen(window)) {
            toggleDesktopAppFullscreen(window)
            delay(500)
        }
        val b = screen.defaultConfiguration.bounds
        (window as? java.awt.Frame)?.extendedState = java.awt.Frame.NORMAL
        window.setBounds(b.x + b.width / 10, b.y + b.height / 10, b.width * 8 / 10, b.height * 8 / 10)
        delay(400)
        if (!isDesktopAppFullscreen(window)) toggleDesktopAppFullscreen(window)
    }

    /** Windows' own list of wireless screens. */
    fun search() {
        runCatching { ProcessBuilder("explorer.exe", "ms-settings-connectabledevices:devicediscovery").start() }
    }
}

private val Plain = Color(0xFFF5F5F7)
private val Quiet = Color(0xFFA6A6AE)

@Composable
private fun Pill(text: String, strong: Boolean = false, onClick: () -> Unit) {
    Text(
        text, Modifier.clip(RoundedCornerShape(999.dp)).background(if (strong) Plain else Color(0xFF2A2A2F)).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        color = if (strong) Color(0xFF101012) else Plain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun Part(title: String, text: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF17171A)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = Plain, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        if (text.isNotEmpty()) Text(text, color = Quiet, fontSize = 14.sp, lineHeight = 20.sp)
        content()
    }
}

@Composable
private fun RemoteCode() {
    val address = PhoneRemote.address
    if (address == null) return Pill(tr("Switch on"), true) { PhoneRemote.setOn(true) }
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        MusicQrCode(address, Modifier.size(190.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(tr("Scan the code with the phone's camera. Both have to be in the same Wi-Fi."), Modifier.widthIn(max = 320.dp), color = Quiet, fontSize = 14.sp, lineHeight = 20.sp)
            Pill(tr("Switch off and disconnect all phones")) { PhoneRemote.setOn(false) }
        }
    }
}

/** The three ways to a television, the best one first, and the phone beside it. */
@Composable
private fun Ways(window: Window, onShown: () -> Unit) {
    val scope = rememberCoroutineScope()
    var canSend by remember { mutableStateOf<Boolean?>(true) }
    var links by remember { mutableStateOf(1) }
    LaunchedEffect(Unit) {
        // The phone's code is there at once, nobody has to look for a switch.
        PhoneRemote.setOn(true)
        launch(Dispatchers.IO) { canSend = WindowsScreens.canSend() }
        while (true) {
            links = withContext(Dispatchers.IO) { WindowsScreens.count() }
            delay(2_000)
        }
    }
    Part("1.  " + tr("Phone as remote"), tr("Scan once and control 4R0S with the phone. Text can be typed there too.")) { RemoteCode() }
    Part("2.  " + tr("Bring the picture to the TV"), "") {
        if (links > 1) {
            Text("✅  " + tr("A TV is connected."), color = Plain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Pill(tr("Full screen on the TV"), true) {
                val other = TvScreen.other(window)
                onShown()
                scope.launch { if (other != null) TvScreen.showOn(window, other) else if (!isDesktopAppFullscreen(window)) toggleDesktopAppFullscreen(window) }
            }
        }
        Way(tr("With an HDMI cable"), tr("The safest way: best picture, sound included, no delay. Just plug it in, 4R0S notices by itself."))
        Way(tr("Without a cable"), tr(if (canSend == false) tr("This PC cannot send its picture wirelessly, its Wi-Fi or graphics driver does not allow it. Take the cable or the TV's browser.") else tr("Opens the Windows list of TVs nearby (Miracast). Many from Samsung, LG and Sony can do it, but not all. A cable always works."))) {
            if (canSend != false) Pill(tr("Search for TVs"), links < 2) { TvScreen.search() }
        }
        Way(tr("With the TV's own browser"), tr("Works on almost every smart TV in the same Wi-Fi. Good for the games; the sound stays on the PC.")) {
            val at = TvBrowser.address
            if (at == null) Pill(tr("Show the address")) { TvBrowser.start(window) } else {
                Text(at.removePrefix("http://"), color = Plain, fontSize = 26.sp, fontWeight = FontWeight.Black)
                Text(tr("Type this address into the TV's browser."), color = Quiet, fontSize = 14.sp)
                Pill(tr("Stop")) { TvBrowser.stop() }
            }
        }
        Text(tr("For films: the TV symbol in the player sends the film itself to Chromecast and most smart TVs, sharper than any mirrored picture."), color = Quiet, fontSize = 13.sp, lineHeight = 19.sp)
    }
}

@Composable
private fun Way(title: String, text: String, content: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF202024)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Plain, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Text(text, color = Quiet, fontSize = 13.sp, lineHeight = 19.sp)
        content()
    }
}

/** Settings: everything about television and phone on one page. */
@Composable
internal fun TvScreenPage(modifier: Modifier) {
    val window = remember { Window.getWindows().firstOrNull { it.isActive } ?: Window.getWindows().firstOrNull { it.isShowing } } ?: return
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) { Ways(window) {} }
}

/**
 * Stands above everything: the page behind "To the TV" in the menu. It also comes by itself when a
 * television was just plugged in or joined wirelessly, and when the connection is lost.
 */
@Composable
internal fun TvScreenWatcher(window: Window, open: Boolean, onOpen: (Boolean) -> Unit) {
    var lost by remember { mutableStateOf(false) }
    LaunchedEffect(window) {
        PhoneRemote.startIfOn()
        var before = withContext(Dispatchers.IO) { WindowsScreens.count() }
        var turn = 0
        while (true) {
            delay(3_000)
            val now = withContext(Dispatchers.IO) { WindowsScreens.count() }
            if (now > before) {
                lost = false
                onOpen(true)
            } else if (now < before) {
                lost = true
                onOpen(true)
            }
            before = now
            if (++turn % 10 == 0 && (now > 1 && window.isActive || TvBrowser.watched)) WindowsScreens.stayAwake()
        }
    }
    if (!open) return
    com.nuvio.app.core.ui.CoverNativeVideo(covering = true)
    Box(Modifier.fillMaxSize().background(Color(0xC4000000)).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { onOpen(false) }, contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 720.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF101012))
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}.verticalScroll(rememberScrollState()).padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr(if (lost) tr("The TV is gone") else tr("To the TV")), color = Plain, fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = com.nuvio.app.core.ui.headingFont)
                Pill(tr("Done")) { lost = false; onOpen(false) }
            }
            if (lost) Text(tr("The connection to the TV was lost. Plug the cable in again or search for the TV once more, then it goes on where it was."), color = Quiet, fontSize = 15.sp, lineHeight = 21.sp)
            Ways(window) { lost = false; onOpen(false) }
        }
    }
}
