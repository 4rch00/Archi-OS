package com.nuvio.app.features.servers

import com.nuvio.app.features.servers.mediabrowser.MediaBrowserProvider
import com.nuvio.app.features.servers.mediabrowser.QuizItem
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nuvio.app.features.games.QuizActor
import com.nuvio.app.features.games.QuizFilm
import com.nuvio.app.features.games.QuizSong
import com.nuvio.app.features.games.QuizSongSource
import com.nuvio.app.features.games.SongClip
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import kotlin.concurrent.thread

/** Songs, stills and faces for the quiz, straight from the household's own Jellyfin or Emby. */
internal class ServerQuiz() : QuizSongSource {
    private fun servers(): List<Pair<MediaBrowserProvider, ServerSession>> {
        val all = ServerRepository
        all.ensureLoaded()
        return all.enabledConnections().mapNotNull { c ->
            val provider = all.provider(c) as? MediaBrowserProvider ?: return@mapNotNull null
            all.session(c.id)?.let { provider to it }
        }
    }

    private suspend fun items(kinds: String, limit: Int, fields: String?): List<Pair<String, QuizItem>> = withContext(Dispatchers.IO) {
        servers().flatMap { (provider, session) ->
            runCatching {
                provider.quizItems(
                    session,
                    mapOf("includeItemTypes" to kinds, "recursive" to "true", "sortBy" to "Random", "limit" to "$limit", "fields" to fields, "enableTotalRecordCount" to "false"),
                )
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyList()).map { session.connection.id to it }
        }
    }

    override suspend fun songs(): List<QuizSong> = items("Audio", 250, null).map { (server, song) ->
        QuizSong(server, song.id, song.name, song.artists.firstOrNull() ?: song.albumArtist.orEmpty(), song.album.orEmpty(), song.year, ((song.ticks ?: 0L) / 10_000_000L).toInt())
    }

    override suspend fun films(): List<QuizFilm> = items("Movie,Series", 200, "People").filter { it.second.backdrops.isNotEmpty() }.map { (server, film) ->
        QuizFilm(
            server, film.id, film.name, film.year, film.type == "Series",
            film.people.filter { it.type == "Actor" && !it.name.isNullOrBlank() }.take(8).map { QuizActor(it.name.orEmpty(), it.role.orEmpty(), it.id.takeIf { _ -> it.image != null }) },
        )
    }

    override suspend fun fetch(clip: SongClip): ByteArray? = withContext(Dispatchers.IO) {
        val (provider, session) = servers().firstOrNull { it.second.connection.id == clip.source } ?: return@withContext null
        val tries = if (clip.picture) {
            // A film has a wide still, a person only a portrait.
            listOf("/Items/${clip.id}/Images/Backdrop/0", "/Items/${clip.id}/Images/Primary").map { it to mapOf("maxWidth" to "1280", "quality" to "85") }
        } else {
            listOf(
                "/Audio/${clip.id}/stream.mp3" to mapOf(
                    "static" to "false", "audioCodec" to "mp3", "audioBitRate" to "128000", "maxAudioChannels" to "2",
                    "startTimeTicks" to "${clip.from * 10_000_000L}", "playSessionId" to "quiz${System.nanoTime()}",
                ),
            )
        }
        tries.firstNotNullOfOrNull { (path, query) ->
            val (address, signIn) = provider.quizFile(session, path, query)
            read(address, signIn, clip)
        }
    }

    private fun read(address: String, signIn: Pair<String, String>, clip: SongClip): ByteArray? = runCatching {
        val http = URL(address).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 4_000
            http.readTimeout = 6_000
            http.setRequestProperty(signIn.first, signIn.second)
            if (http.responseCode != 200) return null
            // Only the piece that is played; closing ends the work of the server too.
            val most = if (clip.picture) 4_000_000 else ((clip.seconds * clip.speed + 3) * 16_000).toInt()
            val out = java.io.ByteArrayOutputStream()
            val part = ByteArray(16_384)
            http.inputStream.use { input ->
                while (out.size() < most) {
                    val n = input.read(part)
                    if (n < 0) break
                    out.write(part, 0, n)
                }
            }
            out.toByteArray().takeIf { it.size > if (clip.picture) 2_000 else minOf(most / 2, 40_000) }
        } finally {
            http.disconnect()
        }
    }.getOrNull()

    @Volatile private var turn = 0

    override fun play(sound: ByteArray, clip: SongClip) {
        val mine = ++turn
        thread(isDaemon = true, name = "quiz-song") {
            runCatching {
                val stream = Bitstream(sound.inputStream())
                val decoder = Decoder()
                var line: SourceDataLine? = null
                var left = 0L
                try {
                    while (turn == mine) {
                        val header = stream.readFrame() ?: break
                        val frame = decoder.decodeFrame(header, stream) as SampleBuffer
                        val out = line ?: open(frame, clip.speed).also {
                            line = it
                            left = (clip.seconds * it.format.sampleRate).toLong() * frame.channelCount
                        }
                        val n = minOf(frame.bufferLength.toLong(), left).toInt()
                        val bytes = ByteArray(n * 2)
                        for (i in 0 until n) {
                            val v = (frame.buffer[i] * 0.8f).toInt()
                            bytes[2 * i] = v.toByte()
                            bytes[2 * i + 1] = (v shr 8).toByte()
                        }
                        out.write(bytes, 0, bytes.size)
                        left -= n
                        stream.closeFrame()
                        if (left <= 0) break
                    }
                    if (turn == mine) line?.drain()
                } finally {
                    line?.run { stop(); flush(); close() }
                    stream.close()
                }
            }
        }
    }

    /** Another speed is simply another rate; a sound card that cannot do it plays at the normal one. */
    private fun open(frame: SampleBuffer, speed: Float): SourceDataLine {
        fun at(rate: Float): SourceDataLine {
            val format = AudioFormat(rate, 16, frame.channelCount, true, false)
            return AudioSystem.getSourceDataLine(format).apply { open(format, (rate / 4).toInt() * format.frameSize); start() }
        }
        return runCatching { at(frame.sampleFrequency * speed) }.getOrElse { at(frame.sampleFrequency.toFloat()) }
    }

    override fun stop() {
        turn++
    }
}
