package com.nuvio.app.features.player

import platform.Foundation.NSProcessInfo

internal actual object PlaybackMemoryInfo {
    actual fun deviceMemoryMb(): Int =
        (NSProcessInfo.processInfo.physicalMemory / 1_048_576uL).toInt().coerceAtLeast(512)

    actual fun javaHeapBufferLimitMb(): Int =
        (deviceMemoryMb() / 4).coerceAtLeast(32)
}
