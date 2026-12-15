package com.nuvio.app.features.player.desktop

import java.awt.event.KeyEvent

// Media-key codes arrive from the OS with their Windows virtual-key values; java.awt.event.KeyEvent
// has no named constants for them on this JDK, so name the raw codes here.
private const val VK_MEDIA_NEXT_TRACK = 0xB0
private const val VK_MEDIA_PREVIOUS_TRACK = 0xB1
private const val VK_MEDIA_STOP = 0xB2
private const val VK_MEDIA_PLAY_PAUSE = 0xB3
private const val VK_VOLUME_MUTE = 0xAD
private const val VK_VOLUME_DOWN = 0xAE
private const val VK_VOLUME_UP = 0xAF

/**
 * Routes the keyboard's media keys (play/pause, stop, next/previous, volume) to whichever
 * native player most recently attached a source. When nothing is playing in the app the
 * keys are left alone, so other apps keep their default media behaviour.
 */
internal object MediaKeyRouter {
    @Volatile private var active: NativePlayerController? = null

    @Volatile private var lastVolume = 0.5f

    fun register(controller: NativePlayerController) {
        active = controller
    }

    fun unregister(controller: NativePlayerController) {
        if (active === controller) active = null
    }

    /** Returns true when the key was handled (and should be consumed). */
    fun handle(keyCode: Int): Boolean {
        val controller = active ?: return false
        when (keyCode) {
            VK_MEDIA_PLAY_PAUSE -> if (controller.mediaIsPlaying) controller.pause() else controller.play()
            VK_MEDIA_STOP -> controller.pause()
            VK_MEDIA_NEXT_TRACK -> controller.seekBy(60_000L)
            VK_MEDIA_PREVIOUS_TRACK -> controller.seekBy(-60_000L)
            VK_VOLUME_UP -> controller.setVolume((controller.mediaVolumeLevel + 0.1f).coerceIn(0f, 1f))
            VK_VOLUME_DOWN -> controller.setVolume((controller.mediaVolumeLevel - 0.1f).coerceIn(0f, 1f))
            VK_VOLUME_MUTE -> {
                val level = controller.mediaVolumeLevel
                if (level > 0f) {
                    lastVolume = level
                    controller.setVolume(0f)
                } else {
                    controller.setVolume(lastVolume)
                }
            }
            else -> return false
        }
        return true
    }
}
