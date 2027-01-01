package com.nuvio.app.core.device

import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.features.home.PosterServices
import com.nuvio.app.features.seerr.SeerrStorage
import java.awt.EventQueue
import java.awt.KeyboardFocusManager
import java.util.concurrent.atomic.AtomicLong

private const val KEY = "device_power"
private const val SIGNS = "poster_signs"

/**
 * Looks at the computer once. Afterwards it asks the window four times a second how long it takes to answer:
 * a window that answers late is one that stutters. Only while the app is in front.
 */
internal fun watchDevice() {
    val memory = runCatching { (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize / (1024 * 1024) }.getOrDefault(0L)
    DevicePower.start(
        memoryMb = memory, cores = Runtime.getRuntime().availableProcessors(), version = AppVersionConfig.VERSION_NAME,
        saved = runCatching { SeerrStorage.loadShared(KEY) }.getOrNull(), save = { SeerrStorage.saveShared(KEY, it) },
    )
    com.nuvio.app.core.sync.SetupLeader.start(System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("PC"), "desktop")
    com.nuvio.app.features.home.components.HomeStreamingChoice.start(java.util.Locale.getDefault().country)
    PosterServices.start(java.util.Locale.getDefault().country, runCatching { SeerrStorage.loadShared(SIGNS) }.getOrNull(), System.currentTimeMillis() / 86_400_000) { SeerrStorage.saveShared(SIGNS, it) }
    kotlin.concurrent.thread(isDaemon = true, name = "device-watch") {
        val waiting = AtomicLong(0)
        // The start itself is always busy.
        Thread.sleep(30_000)
        while (DevicePower.level != DevicePower.Level.WEAK) {
            Thread.sleep(250)
            if (KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow == null || !waiting.compareAndSet(0, System.nanoTime())) continue
            EventQueue.invokeLater { DevicePower.drew(System.nanoTime() - waiting.getAndSet(0) > LATE_NS) }
        }
    }
}

private const val LATE_NS = 90_000_000L
