// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Keeps crossmix analyses of songs: a few in memory, every complete one on disk, one file per
 * song. A failed read is never kept, since a stream address that has expired may work next time.
 *
 * Files saved before keys were read still load, with the key unknown. They are used as they are,
 * so the blend keeps working, and each is read again once in the background the next time its song
 * is asked for, which saves it with a key.
 */
class MusicCrossmixStore(private val directory: File) {
    private val memory = object : LinkedHashMap<String, MusicCrossmixTrackAnalysis>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicCrossmixTrackAnalysis>?): Boolean =
            size > MaxInMemory
    }

    /** at most two songs are read at once, so the playing song and the next one never queue behind a long decode */
    private val slots = Semaphore(MaxConcurrentReads)

    /** songs whose saved analysis has no key field and have not been read again yet in this run */
    private val awaitingKey = HashSet<String>()

    private val upgrades = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** the analysis of [key] from memory only: cheap enough to call from the playback ticker */
    fun inMemory(key: String): MusicCrossmixTrackAnalysis? = synchronized(memory) { memory[key] }

    /**
     * The analysis of the song [key], from memory, then disk, else read now from [uri]. [headers]
     * are sent with the request for a remote stream. Returns null when the audio cannot be read or
     * analysed in time; the caller then falls back to a plain crossfade.
     */
    suspend fun analyze(
        key: String,
        context: Context,
        uri: Uri,
        headers: Map<String, String>,
    ): MusicCrossmixTrackAnalysis? = withContext(Dispatchers.IO) {
        inMemory(key)?.let {
            upgradeInBackground(key, context, uri, headers)
            return@withContext it
        }
        readFile(key)?.let { loaded ->
            remember(key, loaded.analysis)
            if (loaded.legacy) {
                synchronized(awaitingKey) { awaitingKey += key }
                upgradeInBackground(key, context, uri, headers)
            }
            return@withContext loaded.analysis
        }
        slots.withPermit {
            decodeAtLowPriority(key, context, uri, headers)?.also {
                remember(key, it)
                writeFile(key, it)
            }
        }
    }

    /** reads a song saved without a key once more, off the caller's path, and keeps the result */
    private fun upgradeInBackground(key: String, context: Context, uri: Uri, headers: Map<String, String>) {
        if (!synchronized(awaitingKey) { awaitingKey.remove(key) }) return
        val appContext = context.applicationContext ?: context
        upgrades.launch {
            slots.withPermit {
                decodeAtLowPriority(key, appContext, uri, headers)?.let {
                    remember(key, it)
                    writeFile(key, it)
                }
            }
        }
    }

    private fun decodeAtLowPriority(
        key: String,
        context: Context,
        uri: Uri,
        headers: Map<String, String>,
    ): MusicCrossmixTrackAnalysis? {
        val previousPriority = Process.getThreadPriority(Process.myTid())
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        try {
            return runCatching { decode(context, uri, headers) }
                .onFailure { Log.w(LogTag, "crossmix analysis of $key failed: ${it.message}") }
                .getOrNull()
        } finally {
            runCatching { Process.setThreadPriority(previousPriority) }
        }
    }

    private fun decode(context: Context, uri: Uri, headers: Map<String, String>): MusicCrossmixTrackAnalysis? {
        val analyzer = MusicCrossmixAnalyzer()
        val deadline = System.currentTimeMillis() + DecodeBudgetMs
        val outcome = MusicCrossmixDecoder.decodeInto(context, uri, headers, analyzer, deadline)
        val wholeStream = outcome.reachedEnd &&
            (outcome.durationUs <= 0L || outcome.lastPresentationUs >= outcome.durationUs - WholeStreamSlackUs)
        val complete = wholeStream || outcome.lastPresentationUs >= MusicCrossmixDecoder.MaxTrackUs
        // a partial read cannot say where a song ends, so only whole songs are planned around
        if (!complete) return null
        return analyzer.finish(complete = true)
    }

    private fun remember(key: String, analysis: MusicCrossmixTrackAnalysis) {
        synchronized(memory) { memory[key] = analysis }
    }

    private fun fileFor(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
        return File(directory, digest.joinToString("") { "%02x".format(it) })
    }

    private fun readFile(key: String): MusicCrossmixFormat.Loaded? = runCatching {
        val file = fileFor(key)
        if (!file.exists()) return null
        DataInputStream(BufferedInputStream(file.inputStream())).use { MusicCrossmixFormat.read(it) }
    }.getOrNull()

    private fun writeFile(key: String, analysis: MusicCrossmixTrackAnalysis) {
        runCatching {
            directory.mkdirs()
            val target = fileFor(key)
            val temp = File(directory, target.name + ".tmp")
            DataOutputStream(BufferedOutputStream(temp.outputStream())).use { MusicCrossmixFormat.write(it, analysis) }
            // written whole, then swapped in: a crash mid-write can't leave a half file to misread
            temp.renameTo(target)
            pruneFiles()
        }
    }

    /** keeps the number of analysis files bounded, dropping the least recently written */
    private fun pruneFiles() {
        val files = directory.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
        if (files.size <= MaxFiles) return
        files.sortBy { it.lastModified() }
        for (i in 0 until files.size - MaxFiles + PruneBatch) files[i].delete()
    }

    private companion object {
        const val LogTag = "Crossmix"
        const val MaxInMemory = 8
        const val MaxConcurrentReads = 2
        const val MaxFiles = 400
        const val PruneBatch = 50
        // a whole song over a slow connection can take a while; past this the plain crossfade is used
        const val DecodeBudgetMs = 60_000L
        const val WholeStreamSlackUs = 3_000_000L
    }
}

/**
 * The saved form of one analysis. The version is bumped whenever the saved fields change.
 * Version 1 had no key; it still loads, with the key unknown. Anything else is dropped, and the
 * song is simply analysed again.
 */
internal object MusicCrossmixFormat {
    const val Version = 2
    const val VersionWithoutKey = 1
    private const val MaxCachedArray = 200_000
    private const val NoKey = -1

    /** an analysis read back; [legacy] is true for one saved before keys were read */
    class Loaded(val analysis: MusicCrossmixTrackAnalysis, val legacy: Boolean)

    fun write(out: DataOutputStream, analysis: MusicCrossmixTrackAnalysis) {
        out.writeInt(Version)
        out.writeLong(analysis.analyzedMs)
        out.writeBoolean(analysis.complete)
        out.writeFloat(analysis.bpm ?: Float.NaN)
        out.writeFloat(analysis.bpmConfidence)
        out.writeLongArray(analysis.beatsMs)
        out.writeIntArray(analysis.barBeats)
        out.writeIntArray(analysis.sectionBars)
        out.writeLong(analysis.leadingSilenceEndMs)
        out.writeLong(analysis.trailingSilenceStartMs)
        out.writeFloatArray(analysis.energy)
        val key = analysis.key
        out.writeInt(key?.tonic ?: NoKey)
        out.writeBoolean(key?.minor ?: false)
        out.writeFloat(key?.strength ?: 0f)
    }

    /** the analysis in [input], or null when its version is not one this build reads or its contents do not add up */
    fun read(input: DataInputStream): Loaded? {
        val version = input.readInt()
        if (version != Version && version != VersionWithoutKey) return null
        val analysisWithoutKey = MusicCrossmixTrackAnalysis(
            analyzedMs = input.readLong(),
            complete = input.readBoolean(),
            bpm = input.readFloat().takeUnless { it.isNaN() },
            bpmConfidence = input.readFloat(),
            beatsMs = input.readLongArray(),
            barBeats = input.readIntArray(),
            sectionBars = input.readIntArray(),
            leadingSilenceEndMs = input.readLong(),
            trailingSilenceStartMs = input.readLong(),
            energy = input.readFloatArray(),
        )
        if (!analysisWithoutKey.barBeats.all { it in analysisWithoutKey.beatsMs.indices }) return null
        if (version == VersionWithoutKey) return Loaded(analysisWithoutKey, legacy = true)

        val tonic = input.readInt()
        val minor = input.readBoolean()
        val strength = input.readFloat()
        val key = if (tonic in 0..11 && !strength.isNaN()) MusicKey(tonic, minor, strength) else null
        return Loaded(analysisWithoutKey.copy(key = key), legacy = false)
    }

    private fun DataInputStream.readLongArray(): LongArray = LongArray(readInt().coerceIn(0, MaxCachedArray)) { readLong() }
    private fun DataInputStream.readFloatArray(): FloatArray = FloatArray(readInt().coerceIn(0, MaxCachedArray)) { readFloat() }
    private fun DataInputStream.readIntArray(): IntArray = IntArray(readInt().coerceIn(0, MaxCachedArray)) { readInt() }

    private fun DataOutputStream.writeLongArray(values: LongArray) {
        writeInt(values.size)
        values.forEach(::writeLong)
    }

    private fun DataOutputStream.writeFloatArray(values: FloatArray) {
        writeInt(values.size)
        values.forEach(::writeFloat)
    }

    private fun DataOutputStream.writeIntArray(values: IntArray) {
        writeInt(values.size)
        values.forEach(::writeInt)
    }
}
