package com.nuvio.app.music

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Turns a finished download into an audio-only file, reading every byte from the download cache.
 *
 * A YouTube download stores the DASH manifest plus the audio as cache spans, so the only way to
 * read it back is to let the player parse that manifest again against the same cache. Nothing is
 * fetched: a re-resolved stream URL is answered with 403 even though the original download
 * succeeded.
 */
internal object CacheRemuxer {
    suspend fun remuxToM4a(
        context: Context,
        request: DownloadRequest,
        output: File,
        expectedBytes: Long = 0L,
        onProgress: (Float) -> Unit = {},
    ): String = withContext(Dispatchers.Main.immediate) {
        val cacheStats = CacheStats()
        val cacheFactory = MusicDownloads.exportCacheFactory(cacheStats)
            ?: error("download cache is not available")

        probeManifest(cacheFactory, request)

        val mediaItem = MediaItem.Builder()
            .setUri(request.uri)
            .setMimeType(request.mimeType ?: MimeTypes.APPLICATION_MPD)
            .build()

        val sourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(cacheFactory)

        val edited = EditedMediaItem.Builder(mediaItem)
            .setRemoveVideo(true)
            .build()

        // The transformer needs the cache-backed media source injected here; Transformer.Builder
        // has no data-source setter of its own.
        val assetLoaderFactory = DefaultAssetLoaderFactory(
            context,
            DefaultDecoderFactory(context),
            Clock.DEFAULT,
            sourceFactory,
            NoArtworkLoader,
        )
        val transformer = Transformer.Builder(context)
            .setAssetLoaderFactory(assetLoaderFactory)
            .build()

        return@withContext suspendCancellableCoroutine { continuation ->
            val holder = ProgressHolder()
            val poller = android.os.Handler(android.os.Looper.getMainLooper())
            var lastState = Int.MIN_VALUE
            var lastValue = Int.MIN_VALUE
            val poll = object : Runnable {
                override fun run() {
                    if (!continuation.isActive) return
                    val state = transformer.getProgress(holder)
                    if (state != lastState) {
                        lastState = state
                        MusicExporter.ExportAttempt.note("transformer progress state=$state")
                    }
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE && holder.progress != lastValue) {
                        lastValue = holder.progress
                        MusicExporter.ExportAttempt.note("transformer progress value=${holder.progress}")
                    }
                    // Transformer only reports a few steps for a copy, so the bar also follows the
                    // output file's growth against the bytes the download stored. Capped below 100%
                    // so the last step only happens when the export really finishes.
                    val reported = if (state == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress / 100f else 0f
                    val byBytes = if (expectedBytes > 0) {
                        (output.length().toFloat() / expectedBytes).coerceIn(0f, 0.95f)
                    } else {
                        0f
                    }
                    onProgress(maxOf(reported, byBytes))
                    poller.postDelayed(this, 250)
                }
            }
            transformer.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, result: ExportResult) {
                    poller.removeCallbacks(poll)
                    // Says whether audio was copied (transmuxed) or decoded and re-encoded.
                    MusicExporter.ExportAttempt.note(
                        "audio conversion=${result.audioConversionProcess} " +
                            "video conversion=${result.videoConversionProcess}"
                    )
                    MusicExporter.ExportAttempt.note(
                        "cache: ${cacheStats.cachedBytes} bytes served from cache, " +
                            "${cacheStats.ignoredCount} cache bypasses (last reason ${cacheStats.lastIgnoredReason})"
                    )
                    onProgress(1f)
                    continuation.resume(audioMime(output))
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    result: ExportResult,
                    exception: ExportException,
                ) {
                    poller.removeCallbacks(poll)
                    if (continuation.isActive) continuation.resumeWithException(exception)
                }
            })
            continuation.invokeOnCancellation {
                poller.removeCallbacks(poll)
                transformer.cancel()
            }
            poller.post(poll)
            runCatching {
                transformer.start(edited, output.absolutePath)
            }.onFailure {
                poller.removeCallbacks(poll)
                if (continuation.isActive) continuation.resumeWithException(it)
            }
        }
    }

    /** Which container the remuxed file ended up in, for naming and the MediaStore entry. */
    private fun audioMime(file: File): String {
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).firstNotNullOfOrNull { index ->
                extractor.getTrackFormat(index).getString(android.media.MediaFormat.KEY_MIME)
                    ?.takeIf { it.startsWith("audio/") }
            } ?: "audio/mp4"
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Read-only diagnostic: reads the download's manifest from the cache and records how its audio
     * is laid out (one file with byte ranges, or many segments). Nothing here changes the export.
     */
    private fun probeManifest(factory: DataSource.Factory, request: DownloadRequest) {
        runCatching {
            val source = factory.createDataSource()
            try {
                val key = request.customCacheKey ?: request.uri.toString()
                source.open(DataSpec.Builder().setUri(request.uri).setKey(key).build())
                val out = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val read = source.read(chunk, 0, chunk.size)
                    if (read == C.RESULT_END_OF_INPUT || read <= 0) break
                    out.write(chunk, 0, read)
                }
                val xml = out.toString(Charsets.UTF_8.name())
                MusicExporter.ExportAttempt.note("manifest ${xml.length} chars")
                Regex("""<Representation\b[^>]*>""").findAll(xml).take(30).forEach {
                    MusicExporter.ExportAttempt.note("rep ${it.value.take(220)}")
                }
                Regex("""<(SegmentBase|SegmentList|SegmentTemplate|Initialization|BaseURL)\b[^>]*>""")
                    .findAll(xml).take(12).forEach {
                        MusicExporter.ExportAttempt.note("seg ${it.value.take(120)}")
                    }
            } finally {
                runCatching { source.close() }
            }
        }.onFailure {
            MusicExporter.ExportAttempt.note("manifest probe failed: ${it::class.simpleName}: ${it.message}")
        }
    }

    /** Counts how much of the remux came from the download cache, for the export log. */
    private class CacheStats : CacheDataSource.EventListener {
        private val servedFromCache = AtomicLong()
        private val bypasses = AtomicInteger()
        @Volatile var lastIgnoredReason: Int = -1
            private set

        val cachedBytes: Long get() = servedFromCache.get()
        val ignoredCount: Int get() = bypasses.get()

        override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
            servedFromCache.addAndGet(cachedBytesRead)
        }

        override fun onCacheIgnored(reason: Int) {
            bypasses.incrementAndGet()
            lastIgnoredReason = reason
        }
    }

    /** Audio export never needs cover art, so nothing is ever decoded. */
    private object NoArtworkLoader : BitmapLoader {
        override fun supportsMimeType(mimeType: String): Boolean = false

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
            Futures.immediateFailedFuture(UnsupportedOperationException("no artwork"))

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
            Futures.immediateFailedFuture(UnsupportedOperationException("no artwork"))
    }

    /** Kept for callers that only have a URI. */
    fun mediaItemFor(uri: String, mimeType: String?): MediaItem =
        MediaItem.Builder()
            .setUri(Uri.parse(uri))
            .setMimeType(mimeType ?: MimeTypes.APPLICATION_MPD)
            .build()
}
