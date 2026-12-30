package com.nuvio.app.features.games

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

/** One song of the household's own collection. */
internal data class QuizSong(val source: String, val id: String, val title: String, val artist: String, val album: String, val year: Int?, val seconds: Int)

/** One film or series of the own collection that has a picture. */
internal data class QuizFilm(val source: String, val id: String, val title: String, val year: Int?, val series: Boolean, val cast: List<QuizActor> = emptyList(), val directors: List<String> = emptyList(), val plot: String = "")

/** [picture]: under which id the server has a photo. */
internal data class QuizActor(val name: String, val role: String, val picture: String?)

/**
 * What the big screen plays or shows for a question. Never goes to the phones: it would give the answer away.
 * [speed]: 1 is normal. [picture]: a still, nothing to hear; it is
 * uncovered bit by bit, or with [speed] 2 seen from very near first.
 */
internal data class SongClip(val source: String, val id: String, val from: Int, val seconds: Int, val speed: Float = 1f, val picture: Boolean = false)

/** Where the songs come from; every app brings its own. */
internal interface QuizSongSource {
    suspend fun songs(): List<QuizSong>
    suspend fun films(): List<QuizFilm>
    /** The whole piece, or null when the server does not deliver it. Everything is there before the question stands on the screen. */
    suspend fun fetch(clip: SongClip): ByteArray?
    fun play(sound: ByteArray, clip: SongClip)
    fun stop()
}

/**
 * Music and film rounds: questions about songs and films of the household's own Jellyfin or Emby. The app
 * brings none itself; without enough of them, or with a server that does not deliver, nothing of this can be seen.
 */
internal object QuizSongs {
    const val TITLE = "🎵 Eure Musik"
    private const val ENOUGH = 20

    const val FILMS = "🎬 Eure Filme"
    private const val KEPT = 6

    @Volatile var source: QuizSongSource? = null
    private var songs by mutableStateOf<List<QuizQuestion>>(emptyList())
    private var films by mutableStateOf<List<QuizQuestion>>(emptyList())
    val questions: List<QuizQuestion> get() = songs + films

    /** What can be played now, each also as a game of its own. */
    val modes: List<String> get() = listOfNotNull(TITLE.takeIf { songs.isNotEmpty() }, FILMS.takeIf { films.isNotEmpty() })

    /** All categories that can be chosen now. */
    val categories: List<String> get() = modes + QuizQuestions.categories

    /** The ordinary themes for the finale and the special rounds when only music or only films are played. */
    val related = mapOf(TITLE to setOf("Musik", "Rap & Pop"), FILMS to setOf("Film & Serien", "Kultserien", "Superhelden", "Märchen & Zeichentrick"))

    /** Which of them was opened from the page of the games; the next quiz starts with it. */
    var wanted: String? = null
    private var at = 0L

    private val kept = LinkedHashMap<SongClip, ByteArray>()

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var work: kotlinx.coroutines.Job? = null

    /** Goes on when the page is left. What was found last time is there at once, and a server that is busy is asked again. */
    suspend fun load(memory: QuizMemory? = null) {
        val from = source ?: return
        // What works is kept for a while, what is missing is looked for again.
        if (modes.size == 2 && System.currentTimeMillis() - at < 30 * 60_000L) return
        val job = synchronized(this) {
            work?.takeIf { it.isActive } ?: scope.launch {
                at = System.currentTimeMillis()
                val waits = if (memory == null) listOf(0L) else listOf(0L, 10_000L, 30_000L, 60_000L, 120_000L)
                for (wait in waits) {
                    kotlinx.coroutines.delay(wait)
                    kotlinx.coroutines.coroutineScope {
                        launch { findSongs(from, memory) }
                        launch { findFilms(from) }
                    }
                    if (modes.size == 2) break
                }
            }.also { work = it }
        }
        job.join()
    }

    private suspend fun findFilms(from: QuizSongSource) {
        if (films.isEmpty()) films = runCatching { from.films() }.getOrNull()?.let { askFilms(it, kotlin.random.Random.Default, java.time.Year.now().value) }.orEmpty().delivered()
    }

    private suspend fun findSongs(from: QuizSongSource, memory: QuizMemory?) {
        if (songs.isNotEmpty()) return
        val year = java.time.Year.now().value
        val random = kotlin.random.Random.Default
        val before = memory?.get("songs").orEmpty().lines().mapNotNull(::unpack)
        if (before.size >= ENOUGH) songs = ask(before, random, year).delivered()
        val found = runCatching { from.songs() }.getOrNull().orEmpty()
        if (found.size >= ENOUGH) memory?.put("songs", (found + before).distinctBy { it.source + it.id }.take(500).joinToString("\n", transform = ::pack))
        // Nothing is exchanged while it may already be played.
        if (songs.isEmpty()) songs = ask(found, random, year).delivered()
    }

    private fun pack(song: QuizSong): String = listOf(song.source, song.id, song.title, song.artist, song.album, "${song.year ?: ""}", "${song.seconds}").joinToString("\t") { it.replace(Regex("[\\t\\r\\n]"), " ") }

    private fun unpack(line: String): QuizSong? = line.split('\t').takeIf { it.size == 7 }?.let { p -> p[6].toIntOrNull()?.let { QuizSong(p[0], p[1], p[2], p[3], p[4], p[5].toIntOrNull(), it) } }

    /** Two out of eight really have to arrive, or there is no such round at all. */
    private suspend fun List<QuizQuestion>.delivered(): List<QuizQuestion> {
        var arrived = 0
        for (clip in mapNotNull { it.clip }.take(8)) if (bytes(clip) != null && ++arrived == 2) return this
        return emptyList()
    }

    /** From the memory, or fetched now; null: it does not come. */
    suspend fun bytes(clip: SongClip): ByteArray? {
        synchronized(kept) { kept[clip] }?.let { return it }
        val found = runCatching { source?.fetch(clip) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull() ?: return null
        synchronized(kept) {
            kept[clip] = found
            while (kept.size > KEPT) kept.remove(kept.keys.first())
        }
        return found
    }

    /** Every film is asked about once, each time in another way: stills, close-ups, the story, the cast, the director, the years. */
    internal fun askFilms(found: List<QuizFilm>, random: kotlin.random.Random, thisYear: Int): List<QuizQuestion> {
        val all = found.filter { readable(it.title) }.map { film ->
            film.copy(title = clean(film.title), cast = film.cast.filter { readable(it.name) }.map { it.copy(name = clean(it.name), role = role(it.role)) }, directors = film.directors.filter(::readable).map(::clean))
        }.distinctBy { it.title.lowercase() }
        if (all.size < ENOUGH) return emptyList()
        val actors = all.flatMap { film -> film.cast.map { it.name } }.distinct()
        val directors = all.flatMap { it.directors }.distinct()
        return all.shuffled(random).mapNotNull { film ->
            val name = "„${film.title}“"
            fun clip(near: Boolean = false) = SongClip(film.source, film.id, 0, 0, if (near) 2f else 1f, picture = true)
            fun ask(text: String, right: String, wrong: List<String>, level: Int, family: String, clip: SongClip? = clip()) = QuizQuestion(FILMS, text, right, wrong, level, family, clip)
            // Films of the same time are harder to tell apart.
            val wrong = all.filter { it.series == film.series && it.title != film.title }.shuffled(random)
                .sortedBy { if (film.year != null && it.year != null) kotlin.math.abs(it.year - film.year) / 10 else 9 }.take(8).shuffled(random).take(3).map { it.title }
            if (wrong.size < 3) return@mapNotNull null
            val what = if (film.series) "Welche Serie" else "Welcher Film"
            val here = film.cast.map { it.name }.distinct()
            val strangers = (actors - here.toSet()).shuffled(random).take(3)
            val star = film.cast.take(4).randomOrNull(random)
            val face = star?.picture?.let { SongClip(film.source, it, 0, 0, picture = true) }
            val roles = film.cast.filter { it.name != star?.name }.map { it.role }.filter { it.isNotBlank() && !it.equals(star?.role, true) }.distinct().shuffled(random).take(3)
            val without = all.filter { other -> other.cast.isNotEmpty() && other.title != film.title && other.cast.none { it.name == star?.name } }.shuffled(random).take(3).map { it.title }
            val year = film.year?.takeIf { !film.series && it in 1920..thisYear }
            val later = all.filter { !it.series && it.year != null && year != null && it.year > year }.shuffled(random).take(3).map { it.title }
            val story = story(film)
            val other = (directors - film.directors.toSet()).shuffled(random).take(3)
            val kinds = buildList {
                repeat(2) { add(ask("$what ist das?", film.title, wrong, 1, "still")) }
                repeat(2) { add(ask("Ganz nah dran! $what ist das?", film.title, wrong, 2, "near", clip(near = true))) }
                if (story != null) repeat(3) { add(ask("$what ist das? $story", film.title, wrong, 2, "story", null)) }
                if (strangers.size == 3 && star != null) {
                    add(ask("Wer spielt in $name mit?", star.name, strangers, 2, "cast"))
                    if (face != null) repeat(2) { add(ask("Wer ist das?", star.name, strangers, 2, "face", face)) }
                }
                if (strangers.isNotEmpty() && here.size >= 3) add(ask("Wer spielt in $name NICHT mit?", strangers.first(), here.take(6).shuffled(random).take(3), 3, "missing"))
                if (star != null && star.role.isNotBlank() && roles.size == 3) add(ask("Wen spielt ${star.name} in $name?", star.role, roles, 3, "role"))
                if (star != null && without.size == 3) add(ask("Wo spielt ${star.name} mit?", film.title, without, 2, "where", face))
                if (film.directors.isNotEmpty() && other.size == 3) add(ask("Wer führte bei $name Regie?", film.directors.first(), other, 3, "director"))
                if (year != null) add(ask("Aus welchem Jahr ist $name?", "$year", (-12..12).filter { kotlin.math.abs(it) >= 3 && year + it <= thisYear }.shuffled(random).take(3).map { "${year + it}" }, 3, "filmyear"))
                if (later.size == 3) add(ask("Welcher dieser Filme ist der älteste?", film.title, later, 3, "oldest", null))
            }
            // A kind first, then the question: what is there more often is not asked more often.
            kinds.map { it.family }.distinct().random(random).let { kind -> kinds.first { it.family == kind } }
        }.filter { it.wrong.size == 3 && (it.wrong + it.right).distinctBy(String::lowercase).size == 4 }
    }

    /** What it is about, short, and without giving the title away. */
    private fun story(film: QuizFilm): String? {
        val text = film.plot.replace(Regex("\\s+"), " ").trim()
        if (text.length < 60 || !readable(text)) return null
        // Some servers have the story only in English: nobody has to translate in a quiz.
        val said = text.lowercase().split(Regex("[^\\p{L}]+"))
        if (said.count { it in German } < 2 || said.count { it in English } >= said.count { it in German }) return null
        val words = film.title.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 3 }
        var short = if (text.length <= 190) text else text.take(190).substringBeforeLast(' ') + " …"
        (listOf(film.title) + words).forEach { short = short.replace(it, "…", ignoreCase = true) }
        return "„$short“"
    }

    private val German = setOf("der", "die", "das", "und", "ein", "eine", "einer", "einem", "einen", "ist", "mit", "von", "sich", "den", "dem", "auf", "seine", "ihre", "nicht", "wird", "als", "zu")
    private val English = setOf("the", "and", "of", "his", "her", "with", "is", "to", "a", "an", "their", "who", "from", "for", "on", "by", "he", "she", "they", "when")

    /** An accent that was stored as a character of its own comes together with its letter again. */
    private fun clean(text: String): String = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC).replace(Regex("\\s+"), " ").trim()

    /** Everybody can read it aloud: our letters, digits and ordinary signs. No other alphabets, no ornaments, nothing garbled. */
    internal fun readable(text: String): Boolean {
        val whole = clean(text)
        if (Garbled.containsMatchIn(whole) || whole.none(Char::isLetterOrDigit)) return false
        return whole.codePoints().allMatch { c ->
            if (Character.isLetter(c)) Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN
            else c in 32..126 || c in 0xA0..0xBF || c in 0x2010..0x2026 || c == 0x20AC
        }
    }
    private val Garbled = Regex("[ÃÂ][\u0080-\u00BF]|â€|\uFFFD")

    /** Only a name: "Self", "Nurse #2" or "Narrator (voice)" is no question. */
    private fun role(text: String): String {
        val name = clean(text).replace(Regex("\\s*\\([^)]*\\)"), "").substringBefore(" / ").trim()
        return name.takeIf { readable(it) && '#' !in it && !NoRole.containsMatchIn(it) }.orEmpty()
    }
    private val NoRole = Regex("\\b(self|himself|herself|narrator|various|additional|voices?|man|woman|boy|girl|nurse|guard|cop|officer|waiter|waitress|driver|soldier)\\b", RegexOption.IGNORE_CASE)

    /** Every song is asked about once, each time in another way. */
    internal fun ask(found: List<QuizSong>, random: kotlin.random.Random, thisYear: Int): List<QuizQuestion> {
        val songs = found.map { it.copy(title = plain(clean(it.title)), artist = clean(it.artist), album = clean(it.album).takeIf(::readable).orEmpty()) }
            .filter { readable(it.title) && readable(it.artist) }
            .filter { it.title.isNotBlank() && it.artist.isNotBlank() && it.seconds >= 25 }
            .distinctBy { (it.title + it.artist).lowercase() }
        val artists = songs.map { it.artist }.distinctBy(String::lowercase)
        val albums = songs.map { it.album }.filter(String::isNotBlank).distinctBy(String::lowercase)
        if (songs.size < ENOUGH || artists.size < 4) return emptyList()
        fun others(all: List<String>, right: String) = all.filter { !it.equals(right, true) }.shuffled(random).distinctBy(String::lowercase).take(3)
        return songs.shuffled(random).map { song ->
            // Not the beginning: that is often quiet. Somewhere in the first half there is singing.
            fun clip(seconds: Int, speed: Float = 1f) = SongClip(song.source, song.id, if (song.seconds < 60) 0 else (song.seconds * (0.22 + random.nextDouble() * 0.23)).toInt(), seconds, speed)
            val near = songs.filter { it.artist.equals(song.artist, true) }.map { it.title }
            val titles = (others(near, song.title).take(1) + others(songs.map { it.title }, song.title)).distinctBy(String::lowercase).filter { !it.equals(song.title, true) }.take(3)
            fun title(text: String, level: Int, seconds: Int, speed: Float = 1f) = QuizQuestion(TITLE, text, song.title, titles, level, "song$seconds$speed", clip(seconds, speed))
            val kinds = buildList {
                repeat(4) { add { title("Welcher Song ist das?", 1, LONG) } }
                repeat(3) { add { QuizQuestion(TITLE, "Von wem ist dieser Song?", song.artist, others(artists, song.artist), 1, "artist", clip(LONG)) } }
                repeat(2) { add { title("Nur drei Sekunden! Welcher Song ist das?", 2, 3) } }
                val more = near.distinctBy(String::lowercase).filter { !it.equals(song.title, true) }
                val stranger = songs.filter { s -> !s.artist.equals(song.artist, true) && near.none { it.equals(s.title, true) } }.randomOrNull(random)
                if (more.size >= 3 && stranger != null) add {
                    QuizQuestion(TITLE, "Hier läuft ${song.artist}. Welcher Song ist NICHT davon?", stranger.title, more.shuffled(random).take(3), 3, "stranger", clip(LONG))
                }
                add { title("🐿️ Viel zu schnell! Welcher Song ist das?", 2, LONG, 1.45f) }
                add { title("🐌 In Zeitlupe! Welcher Song ist das?", 3, LONG, 0.72f) }
                val year = song.year?.takeIf { it in 1930..thisYear }
                if (year != null) add {
                    val wrong = (-12..12).filter { kotlin.math.abs(it) >= 3 && year + it <= thisYear }.shuffled(random).take(3).map { "${year + it}" }
                    QuizQuestion(TITLE, "Aus welchem Jahr ist diese Aufnahme?", "$year", wrong, 3, "year", clip(LONG))
                }
                if (albums.size >= 4 && song.album.isNotBlank() && !song.album.contains(song.title, true)) add {
                    QuizQuestion(TITLE, "Auf welchem Album ist dieser Song?", song.album, others(albums, song.album), 3, "album", clip(LONG))
                }
            }
            kinds.random(random)()
        }.filter { it.wrong.size == 3 }
    }

    /** "Song (Remastered 2011) [feat. Somebody]" is just "Song". */
    internal fun plain(title: String): String = title
        .replace(Regex("\\s*[\\[(][^\\])]*(remaster|feat|ft\\.|version|edit|mono|stereo|live|bonus|deluxe|explicit)[^\\])]*[\\])]", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+-\\s+.*(remaster|version|edit|mono|stereo|live).*$", RegexOption.IGNORE_CASE), "")
        .trim()

    private const val LONG = 24
}
