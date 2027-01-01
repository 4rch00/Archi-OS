package com.nuvio.app.core.ui

import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.nuvio.app.core.storage.DesktopStorage
import okio.Path.Companion.toOkioPath

private const val ImageMemoryCacheBytes = 256L * 1024 * 1024
private const val ImageDiskCacheBytes = 512L * 1024 * 1024

internal actual val platformProvidesImageLoader: Boolean = false

internal actual fun ImageLoader.Builder.configurePlatformImageLoader(): ImageLoader.Builder {
    return memoryCache {
        MemoryCache.Builder()
            .maxSizeBytes(if (com.nuvio.app.core.device.DevicePower.fades) ImageMemoryCacheBytes else ImageMemoryCacheBytes / 2)
            .build()
    }.diskCache {
        DiskCache.Builder()
            .directory(DesktopStorage.cacheDir.resolve("images").toOkioPath())
            .maxSizeBytes(ImageDiskCacheBytes)
            .build()
    }
}

internal actual fun ComponentRegistry.Builder.addPlatformDecoders() {
    add(SkiaGifDecoder.Factory())
    add(SvgEmbeddedImageDecoder.Factory())
}
