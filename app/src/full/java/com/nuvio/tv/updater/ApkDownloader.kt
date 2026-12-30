package com.nuvio.tv.updater

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ApkDownloader @Inject constructor(
    private val okHttpClient: OkHttpClient
) {

    suspend fun download(
        url: String,
        destinationFile: File,
        expectedSha256: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit
    ): Result<File> = runCatching {
        destinationFile.parentFile?.mkdirs()
        if (destinationFile.exists()) destinationFile.delete()
        try {
            FileOutputStream(destinationFile).use { stream(url, it, expectedSha256, onProgress) }
        } catch (e: Exception) {
            // Half a file only takes up room.
            destinationFile.delete()
            throw e
        }
        destinationFile
    }

    /** Loads the file into [output] and throws unless it is what the release says it should be. */
    fun stream(url: String, output: OutputStream, expectedSha256: String?, onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit) {
            val request = Request.Builder()
                .url(url)
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("Download failed: HTTP ${response.code}")
                }

                val body = response.body ?: error("Empty download body")
                val total = body.contentLength().takeIf { it > 0 }
                val digest = MessageDigest.getInstance("SHA-256")

                body.byteStream().use { input ->
                    run {
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        // Progress is passed on a few times a second, not per chunk: redrawing the banner
                        // thousands of times a download starved the app on slower boxes.
                        var lastReportAt = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastReportAt >= 250L) {
                                lastReportAt = now
                                onProgress(downloaded, total)
                            }
                        }
                        onProgress(downloaded, total)
                        output.flush()
                    }
                }

                // The release says what the file should be; a damaged or swapped download is never installed.
                if (!Checksum.matches(expectedSha256, Checksum.toHex(digest.digest()))) {
                    error("The downloaded update didn't pass its safety check, so it was not installed. Please try again.")
                }
            }
    }
}
