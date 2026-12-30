package com.nuvio.tv.games

import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSession
import com.nuvio.tv.data.mediaserver.mediabrowser.MediaBrowserProvider
import com.nuvio.tv.data.mediaserver.mediabrowser.QuizItem
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer

/** Songs, stills and faces for the quiz, straight from the household's own Jellyfin or Emby. */
internal class ServerQuiz(private val context: Context, private val repository: () -> ServerRepository) : QuizSongSource {
    private fun servers(): List<Pair<MediaBrowserProvider, ServerSession>> {
        val all = repository()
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

    private var player: MediaPlayer? = null
    private val hand = android.os.Handler(android.os.Looper.getMainLooper())

    override fun play(sound: ByteArray, clip: SongClip) {
        stop()
        runCatching {
            val file = java.io.File(context.cacheDir, "quiz-song.mp3").apply { writeBytes(sound) }
            val now = MediaPlayer()
            player = now
            now.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            now.setDataSource(file.path)
            now.prepare()
            if (clip.speed != 1f) runCatching { now.playbackParams = now.playbackParams.setSpeed(clip.speed).setPitch(clip.speed) }
            now.start()
            hand.postDelayed(::stop, clip.seconds * 1_000L)
        }.onFailure { stop() }
    }

    override fun stop() {
        hand.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.release() } }
        player = null
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
internal interface ServerQuizEntryPoint {
    fun serverRepository(): ServerRepository
}
