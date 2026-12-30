package com.nuvio.tv.games

import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSession
import com.nuvio.tv.data.mediaserver.mediabrowser.MediaBrowserProvider
import com.nuvio.tv.data.mediaserver.mediabrowser.QuizItem
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

    private suspend fun items(kinds: String, limit: Int, fields: String?, more: Map<String, String> = emptyMap()): List<Pair<String, QuizItem>> = withContext(Dispatchers.IO) {
        servers().flatMap { (provider, session) ->
            runCatching {
                provider.quizItems(
                    session,
                    mapOf("includeItemTypes" to kinds, "recursive" to "true", "sortBy" to "Random", "limit" to "$limit", "fields" to fields, "enableTotalRecordCount" to "false") + more,
                )
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrDefault(emptyList()).map { session.connection.id to it }
        }
    }

    /** Well-known names first: in a huge collection a song by chance is one nobody has ever heard, and asking for one takes the server far too long. */
    override suspend fun songs(): List<QuizSong> {
        val found = java.util.Collections.synchronizedList(ArrayList<Pair<String, QuizItem>>())
        for (some in Known.shuffled().take(36).chunked(6)) {
            coroutineScope {
                some.map { artist -> async { withTimeoutOrNull(9_000) { items("Audio", 14, null, mapOf("artists" to artist)) }?.let(found::addAll) } }.awaitAll()
            }
            if (found.size >= 220) break
        }
        // A small collection: simply all of it.
        if (found.size < 60) withTimeoutOrNull(15_000) { items("Audio", 250, null) }?.let(found::addAll)
        return found.toList().distinctBy { it.second.id }.map { (server, song) ->
            QuizSong(server, song.id, song.name, song.artists.firstOrNull() ?: song.albumArtist.orEmpty(), song.album.orEmpty(), song.year, ((song.ticks ?: 0L) / 10_000_000L).toInt())
        }
    }

    private companion object {
        val Known = (
            "Queen|ABBA|Michael Jackson|Madonna|The Beatles|Elton John|AC/DC|Metallica|Nirvana|Guns N' Roses|Bon Jovi|Eminem|50 Cent|2Pac|Snoop Dogg|Dr. Dre|Drake|Kanye West|JAY-Z|Rihanna|" +
                "Beyoncé|Lady Gaga|Britney Spears|Christina Aguilera|Shakira|Katy Perry|Taylor Swift|Adele|Ed Sheeran|Bruno Mars|Coldplay|Linkin Park|Red Hot Chili Peppers|Green Day|The Weeknd|Billie Eilish|" +
                "Dua Lipa|Justin Timberlake|Justin Bieber|David Guetta|Avicii|Calvin Harris|Daft Punk|Depeche Mode|Falco|Rammstein|Die Ärzte|Die Toten Hosen|Peter Fox|Seeed|Sido|Bushido|Cro|Wanda|" +
                "Bilderbuch|Seiler und Speer|EAV|Rainhard Fendrich|Wolfgang Ambros|STS|Nena|Herbert Grönemeyer|Udo Jürgens|Helene Fischer|Andreas Gabalier|Scooter|Backstreet Boys|Spice Girls|" +
                "Black Eyed Peas|OutKast|Gorillaz|Robbie Williams|Whitney Houston|Mariah Carey|Prince|David Bowie|The Rolling Stones|Pink Floyd|Bob Marley & The Wailers|U2|The Police|Toto|a-ha|" +
                "Eurythmics|Bee Gees|Boney M.|Modern Talking|Snap!|Culture Beat|Eiffel 65|Usher|Alicia Keys|P!nk|Avril Lavigne|Kesha|Pitbull|Maroon 5|OneRepublic|Imagine Dragons|Miley Cyrus|Post Malone"
            ).split('|')
    }

    override suspend fun films(): List<QuizFilm> = items("Movie,Series", 200, "People,Overview").filter { it.second.backdrops.isNotEmpty() }.map { (server, film) ->
        QuizFilm(
            server, film.id, film.name, film.year, film.type == "Series",
            film.people.filter { it.type == "Actor" && !it.name.isNullOrBlank() }.take(8).map { QuizActor(it.name.orEmpty(), it.role.orEmpty(), it.id.takeIf { _ -> it.image != null }) },
            film.people.filter { it.type == "Director" }.mapNotNull { it.name }, film.overview.orEmpty(),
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
                "/Audio/${clip.id}/stream" to mapOf("static" to "true"),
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
            http.connectTimeout = 6_000
            http.readTimeout = 10_000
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
            out.toByteArray().takeIf {
                if (clip.picture) it.size > 2_000
                else it.size > minOf(most / 2, 40_000) && (it[0] == 'I'.code.toByte() && it[1] == 'D'.code.toByte() || it[0] == 0xFF.toByte() && it[1].toInt() and 0xE0 == 0xE0)
            }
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
