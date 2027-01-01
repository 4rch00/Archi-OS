package com.nuvio.tv.games

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.livetv.ui.KeepScreenAwake

/** Party games: the TV shows the game, everyone's phone is the controller. The same show as on the PC. */
@Composable
fun GamesScreen() {
    // People look at their phones for minutes; the screen saver must not start meanwhile.
    KeepScreenAwake(on = true)
    // No power saving on the Wi-Fi: every phone talks to this TV all the time.
    val context = LocalContext.current.applicationContext
    DisposableEffect(context) {
        val lock = runCatching {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifi.createWifiLock(mode, "archi-games").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        onDispose { runCatching { lock?.release() } }
    }
    GamesStage()
}
