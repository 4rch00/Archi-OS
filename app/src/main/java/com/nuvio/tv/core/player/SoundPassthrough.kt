package com.nuvio.tv.core.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether Dolby and DTS go to the television or amplifier as they are. Off unless somebody wants it: many
 * devices say they can play them and then stay silent, while sound the app has converted itself is heard
 * everywhere. It belongs to this device and what is plugged into it, so it is never synced.
 */
object SoundPassthrough {
    private var known by mutableStateOf<Boolean?>(null)

    private fun store(context: Context) = context.applicationContext.getSharedPreferences("sound_output", Context.MODE_PRIVATE)

    fun isOn(context: Context): Boolean = known ?: store(context).getBoolean("passthrough", false).also { known = it }

    fun set(context: Context, on: Boolean) {
        known = on
        store(context).edit().putBoolean("passthrough", on).apply()
    }
}
