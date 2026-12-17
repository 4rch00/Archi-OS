package com.nuvio.app.music

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/** Android output probe: HDMI, USB audio, wired/line-out and docks count as lossless-capable. */
private object AndroidLosslessOutputProbe {
    private var audioManager: AudioManager? = null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }

    fun ensureWatcher() {
        if (audioManager != null) return
        val context = MusicPrefs.applicationContext() ?: return
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = manager
        manager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    }

    fun refresh() {
        MusicLosslessOutput.publish(currentState())
    }

    fun currentState(): MusicLosslessOutput.State {
        val types = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .orEmpty()
            .filter { it.isSink }
            .map { it.type }
            .toSet()
        return decide(types)
    }

    internal fun decide(outputTypes: Set<Int>): MusicLosslessOutput.State {
        val via = when {
            outputTypes.any { it in HDMI } -> MusicLosslessOutput.Kind.HDMI
            outputTypes.any { it in USB } -> MusicLosslessOutput.Kind.USB
            outputTypes.any { it in WIRED } -> MusicLosslessOutput.Kind.WIRED
            outputTypes.any { it in DOCK } -> MusicLosslessOutput.Kind.DOCK
            else -> null
        }
        if (via != null) return MusicLosslessOutput.State(capable = true, via = via)
        // Without the Nearby-devices permission Android does not name the A2DP codec. On a TV,
        // treat plain Bluetooth as lossy rather than guessing it can carry a lossless stream.
        if (AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in outputTypes) {
            return MusicLosslessOutput.State(capable = false, via = MusicLosslessOutput.Kind.BLUETOOTH)
        }
        return MusicLosslessOutput.State()
    }

    private val WIRED = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_LINE_ANALOG,
        AudioDeviceInfo.TYPE_LINE_DIGITAL,
        AudioDeviceInfo.TYPE_AUX_LINE
    )
    private val USB = setOf(
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_ACCESSORY
    )
    private val HDMI = setOf(
        AudioDeviceInfo.TYPE_HDMI,
        AudioDeviceInfo.TYPE_HDMI_ARC,
        29 // TYPE_HDMI_EARC, API 31
    )
    private val DOCK = setOf(
        AudioDeviceInfo.TYPE_DOCK,
        31 // TYPE_DOCK_ANALOG, API 34
    )
}

internal actual fun ensureLosslessOutputWatcher() = AndroidLosslessOutputProbe.ensureWatcher()

internal actual fun currentLosslessOutputState(): MusicLosslessOutput.State =
    AndroidLosslessOutputProbe.currentState()
