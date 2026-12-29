package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.livetv.model.LiveSubtitleAppearance
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import com.nuvio.tv.ui.navigation.Screen
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.delay

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface LiveWindowEntryPoint {
    fun playback(): LiveTvPlaybackController
}

private val LiveScreens = setOf(
    Screen.LiveTv.route, Screen.LiveTvPlayer.route, Screen.LiveTvSettings.route, Screen.Recordings.route,
)

/** Screens with a picture or sound of their own: there the channel ends. */
private fun hasOwnSound(route: String) = listOf("player", "multiview", "sport", "music", "youtube", "onetube", "game", "quiz").any { route.contains(it, ignoreCase = true) }

private enum class Leaving { NO, ASKING, SMALL }

/** Leaving Live TV with a channel on: asks whether it goes on in a small window or ends. */
@Composable
internal fun LiveWindowHost(navController: NavController) {
    val context = LocalContext.current
    val playback = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, LiveWindowEntryPoint::class.java).playback() }.getOrNull()
    } ?: return
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    var before by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(Leaving.NO) }
    LaunchedEffect(route) {
        if (route == null) return@LaunchedEffect
        val from = before
        before = route
        when {
            route in LiveScreens -> leaving = Leaving.NO
            hasOwnSound(route) -> { if (leaving != Leaving.NO) playback.stop(); leaving = Leaving.NO }
            leaving == Leaving.NO && (from == Screen.LiveTv.route || from == Screen.LiveTvPlayer.route) -> {
                val now = playback.state.value
                if (now.channelKey != null && (now.isPlaying || now.isBuffering) && !now.userPaused) leaving = Leaving.ASKING
            }
        }
    }
    if (leaving == Leaving.NO) return

    // Held here, or the player would be put away shortly after the guide is gone.
    DisposableEffect(playback) {
        playback.attach()
        onDispose { playback.detach() }
    }
    PauseLiveTvInBackground(playback)
    val state by playback.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.channelKey) { if (state.channelKey == null) leaving = Leaving.NO }
    fun end() { playback.stop(); leaving = Leaving.NO }

    if (leaving == Leaving.SMALL) {
        KeepScreenAwake(state.isPlaying)
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.BottomEnd) {
            LivePlayerSurface(
                player = playback.player,
                subtitleAppearance = LiveSubtitleAppearance(),
                modifier = Modifier.width(264.dp).aspectRatio(16f / 9f).clip(shape).background(Color.Black).border(1.dp, Color.White.copy(alpha = 0.25f), shape),
                useSurfaceView = false,
            )
        }
        return
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
    LiveDialog(onDismiss = ::end, width = 460.dp) {
        LiveText(tr("Keep watching in a small window?"), size = 22.sp, weight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        LiveText(tr("Open Live TV again and it is back in full."), color = NuvioTheme.colors.TextSecondary, size = 14.sp, maxLines = 3)
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MenuItem(tr("Small window"), Modifier.focusRequester(first)) { leaving = Leaving.SMALL }
            MenuItem(tr("Stop"), onClick = ::end)
        }
    }
}
