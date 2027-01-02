package com.nuvio.tv.games

import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerException
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.ServerRepository
import com.nuvio.tv.data.mediaserver.ServerSession
import com.nuvio.tv.data.mediaserver.mediabrowser.MediaBrowserProvider
import com.nuvio.tv.data.mediaserver.mediabrowser.QuizItem
import com.nuvio.tv.music.MusicNavidrome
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

    /**
     * One question to one server, by way of the list of servers: a sign-in that was renewed on another device is taken
     * from the account then. Null: no answer, and why stands in [trouble].
     */
    private suspend fun <T> ask(connection: ServerConnection, question: suspend (MediaBrowserProvider, ServerSession) -> T): T? = withContext(Dispatchers.IO) {
        runCatching { repository().call(connection.id) { provider, now -> question(provider as MediaBrowserProvider, now) }.also { trouble.remove(connection.id) } }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            trouble[connection.id] = when ((it as? ServerException)?.failure) {
                ServerFailure.AUTH_REQUIRED -> "Die Anmeldung bei „${connection.name}“ ist abgelaufen. Melde dich dort einmal neu an."
                ServerFailure.FORBIDDEN -> "Dein Zugang darf das auf „${connection.name}“ nicht sehen."
                else -> "„${connection.name}“ antwortet gerade nicht."
            }
        }.getOrNull()
    }

    private fun query(kinds: String, limit: Int, fields: String?, more: Map<String, String?> = emptyMap()): Map<String, String?> =
        mapOf("includeItemTypes" to kinds, "recursive" to "true", "limit" to "$limit", "fields" to fields, "enableTotalRecordCount" to "false") + more

    /** What is wrong with which server; one that works is enough. */
    private val trouble = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Why there is no music round, in words for the page of the games. */
    @Volatile override var noSongs: String? = null
        private set
    @Volatile override var noFilms: String? = null
        private set

    /**
     * Only what nearly everybody knows is looked for, and artist by artist: a huge collection is never gone through as a
     * whole. What one artist has is handed on at once, so the round can start long before everything is there.
     */
    override suspend fun songs(known: Set<String>, progress: (Int) -> Unit, some: suspend (List<QuizSong>) -> Unit) {
        noSongs = null
        val more = withContext(Dispatchers.IO) { runCatching { otherSongs() }.getOrDefault(emptyList()) }
        if (more.isNotEmpty()) some(more)
        val all = servers().map { it.second.connection }
        if (all.isEmpty()) {
            if (more.isEmpty()) noSongs = "Es ist noch kein Jellyfin, Emby oder Navidrome verbunden."
            return
        }
        val musical = all.filter { c -> withTimeoutOrNull(20_000) { ask(c) { provider, now -> provider.hasMusic(now) } } == true }
        if (musical.isEmpty()) {
            if (more.isEmpty()) noSongs = all.firstNotNullOfOrNull { trouble[it.id] } ?: "Auf deinem Server liegt keine Musik, oder dein Zugang darf sie nicht sehen."
            return
        }
        progress(5)
        val names = QuizHits.artists.filter { it !in known }.shuffled().take(60)
        var there = 0
        for ((round, two) in names.chunked(2).withIndex()) {
            // Two dozen famous names and nobody of them: a collection of another kind.
            if (round == 12 && there == 0) break
            val found = coroutineScope { two.map { name -> async { musical.flatMap { songsOf(it, name) } } }.awaitAll().flatten() }
            there += found.size
            if (found.isNotEmpty()) some(found)
            progress(5 + (round + 1) * 2 * 95 / names.size)
        }
        if (there > 0) return
        // No famous names, or a server that does not know them that way: simply a part of it, without any order.
        musical.forEach { c ->
            withTimeoutOrNull(30_000) { ask(c) { provider, now -> provider.quizItems(now, query("Audio", 800, null)) } }?.let { list -> there += list.size; if (list.isNotEmpty()) some(list.map { song(c, it) }) }
        }
        if (there == 0 && more.isEmpty()) noSongs = musical.firstNotNullOfOrNull { trouble[it.id] } ?: "Dein Server hat Musik, liefert sie aber zu langsam."
    }

    private suspend fun songsOf(server: ServerConnection, artist: String): List<QuizSong> = withTimeoutOrNull(20_000) {
        val id = ask(server) { provider, now -> provider.artist(now, artist) } ?: return@withTimeoutOrNull null
        ask(server) { provider, now -> provider.quizItems(now, query("Audio", 300, null, mapOf("artistIds" to id, "enableImages" to "false", "enableUserData" to "false"))) }?.map { song(server, it) }
    }.orEmpty()

    private fun song(server: ServerConnection, song: QuizItem) =
        QuizSong(server.id, song.id, song.name, song.artists.firstOrNull() ?: song.albumArtist.orEmpty(), song.album.orEmpty(), song.year, ((song.ticks ?: 0L) / 10_000_000L).toInt())

    /** In four smaller pieces: that is easier for the server, and one can see how far it is. */
    override suspend fun films(progress: (Int) -> Unit): List<QuizFilm> {
        noFilms = null
        val all = servers().map { it.second.connection }
        val found = ArrayList<Pair<String, QuizItem>>()
        for (part in 1..4) {
            all.forEach { c ->
                withTimeoutOrNull(40_000) { ask(c) { provider, now -> provider.quizItems(now, query("Movie,Series", 50, "People,Overview,ProviderIds", mapOf("sortBy" to "Random"))) } }?.forEach { found += c.id to it }
            }
            progress(part * 25)
        }
        if (found.isEmpty()) noFilms = if (all.isEmpty()) "Es ist noch kein Jellyfin oder Emby verbunden." else all.firstNotNullOfOrNull { trouble[it.id] }
        return found.distinctBy { it.first + it.second.id }.filter { it.second.backdrops.isNotEmpty() }.map { (server, film) ->
            QuizFilm(
                server, film.id, film.name, film.year, film.type == "Series",
                film.people.filter { it.type == "Actor" && !it.name.isNullOrBlank() }.take(8).map { QuizActor(it.name.orEmpty(), it.role.orEmpty(), it.id.takeIf { _ -> it.image != null }) },
                film.people.filter { it.type == "Director" }.mapNotNull { it.name }, film.overview.orEmpty(),
                imdb = film.ids.orEmpty().entries.firstOrNull { it.key.equals("Imdb", ignoreCase = true) }?.value.orEmpty(),
            )
        }
    }

    override suspend fun fetch(clip: SongClip): ByteArray? = withContext(Dispatchers.IO) {
        if (clip.source == NAVIDROME) return@withContext navidromeClip(clip)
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
                // The way every player asks for music; some servers only know this one.
                "/Audio/${clip.id}/universal" to mapOf(
                    "container" to "mp3", "audioCodec" to "mp3", "transcodingContainer" to "mp3", "transcodingProtocol" to "http",
                    "maxStreamingBitrate" to "140000", "startTimeTicks" to "${clip.from * 10_000_000L}", "deviceId" to "quiz", "playSessionId" to "quiz${System.nanoTime()}",
                ),
                "/Audio/${clip.id}/stream" to mapOf("static" to "true"),
            )
        }
        tries.firstNotNullOfOrNull { (path, query) ->
            val (address, signIn) = provider.quizFile(session, path, query)
            read(address, signIn, clip, whole = !clip.picture && "static" in query && query["static"] == "true")
        }
    }

    /** The own Navidrome is as good as a Jellyfin for this. */
    private fun otherSongs(): List<QuizSong> = (1..3).flatMap { MusicNavidrome.randomSongs(context) }.distinctBy { it.id }.map { it.copy(source = NAVIDROME) }

    private fun navidromeClip(clip: SongClip): ByteArray? =
        MusicNavidrome.pieceUrl(context, clip.id, clip.from)?.let { read(it, "Accept" to "*/*", clip, whole = false) }

    private companion object { const val NAVIDROME = "navidrome" }

    private fun read(address: String, signIn: Pair<String, String>, clip: SongClip, whole: Boolean): ByteArray? = runCatching {
        val http = URL(address).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 6_000
            http.readTimeout = 10_000
            http.setRequestProperty(signIn.first, signIn.second)
            if (http.responseCode != 200) {
                if (!clip.picture) noSongs = if (http.responseCode in 401..403) "Dein Zugang darf auf diesem Server keine Musik abspielen." else "Dein Server gibt die Musik nicht heraus (Antwort ${http.responseCode}). Der Betreiber muss das Umwandeln von Musik erlauben."
                return null
            }
            // Only the piece that is played; closing ends the work of the server too.
            var most = if (clip.picture) 4_000_000 else ((clip.seconds * clip.speed + 3) * 16_000).toInt()
            val needed = most
            // The file as it is: larger for the same time, and often with a cover in front of the music.
            if (whole) most = ((clip.seconds * clip.speed + 3) * 40_000).toInt()
            val out = java.io.ByteArrayOutputStream()
            val part = ByteArray(16_384)
            var cover = -1
            http.inputStream.use { input ->
                while (out.size() < most) {
                    val n = input.read(part)
                    if (n < 0) break
                    out.write(part, 0, n)
                    if (whole && cover < 0 && out.size() >= 10) {
                        cover = out.toByteArray().let { if (it[0] == 'I'.code.toByte() && it[1] == 'D'.code.toByte()) 10 + (it[6].toInt() shl 21) + (it[7].toInt() shl 14) + (it[8].toInt() shl 7) + it[9].toInt() else 0 }.coerceIn(0, 10_000_000)
                        most += cover
                    }
                }
            }
            out.toByteArray().let { if (cover in 1..<it.size) it.copyOfRange(cover, it.size) else it }.takeIf {
                if (clip.picture) it.size > 2_000
                // A piece that broke off on the way would stop in the middle of the question.
                else it.size > needed * 7 / 10 && (it[0] == 'I'.code.toByte() && it[1] == 'D'.code.toByte() || it[0] == 0xFF.toByte() && it[1].toInt() and 0xE0 == 0xE0)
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
            // A short taste ends, everything else goes round until the next question.
            if (clip.seconds <= 10) hand.postDelayed(::stop, clip.seconds * 1_000L) else now.isLooping = true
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
