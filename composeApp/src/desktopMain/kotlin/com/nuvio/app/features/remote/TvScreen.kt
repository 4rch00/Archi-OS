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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        Text(text, color = Quiet, fontSize = 14.sp, lineHeight = 20.sp)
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

/** Settings: everything about television and phone on one page. */
@Composable
internal fun TvScreenPage(modifier: Modifier) {
    val scope = rememberCoroutineScope()
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Part(tr("Phone as remote"), tr("Scan once and control 4RCHI0S with the phone. Text can be typed there too.")) { RemoteCode() }
        Part(tr("Without a cable"), tr("Opens the Windows list of TVs nearby (Miracast). Many from Samsung, LG and Sony can do it, but not all. A cable always works.")) {
            Pill(tr("Search for TVs"), true) { TvScreen.search() }
        }
        val window = remember { Window.getWindows().firstOrNull { it.isActive } ?: Window.getWindows().firstOrNull { it.isShowing } }
        val other = window?.let(TvScreen::other)
        if (window != null && other != null) Part(tr("A second screen is connected"), tr("Show 4RCHI0S there in full screen?")) {
            Pill(tr("Show it there"), true) { scope.launch { TvScreen.showOn(window, other) } }
        }
    }
}

/** Notices a television that was just plugged in or joined wirelessly, and offers to go over there. */
@Composable
internal fun TvScreenWatcher(window: Window) {
    var found by remember { mutableStateOf<GraphicsDevice?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(window) {
        PhoneRemote.startIfOn()
        var before = TvScreen.screens().size
        while (true) {
            delay(4_000)
            val now = TvScreen.screens().size
            if (now > before) found = TvScreen.other(window) else if (now < before) found = null
            before = now
        }
    }
    val screen = found ?: return
    com.nuvio.app.core.ui.CoverNativeVideo(covering = true)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(enabled = true, onClick = {}), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 620.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF101012)).padding(28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(tr("A second screen is connected"), color = Plain, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(tr("Show 4RCHI0S there in full screen?"), color = Quiet, fontSize = 15.sp)
            RemoteCode()
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Pill(tr("Show it there"), true) { found = null; scope.launch { TvScreen.showOn(window, screen) } }
                Pill(tr("Not now")) { found = null }
            }
        }
    }
}
