package com.nuvio.tv.launcher

import com.nuvio.tv.MainActivity

class AppIconDefault : MainActivity()

class AppIconArcticBlue : MainActivity()

class AppIconEmerald : MainActivity()

class AppIconRoseGold : MainActivity()

class AppIconCopper : MainActivity()

class AppIconGraphite : MainActivity()

/** "4RCHI0S Live TV": something of its own to put on the remote's Live TV key. */
class LiveTvStart : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val app = packageManager.getLeanbackLaunchIntentForPackage(packageName) ?: packageManager.getLaunchIntentForPackage(packageName)
        app?.let { startActivity(it.putExtra("launchMode", "live")) }
        finish()
    }
}
