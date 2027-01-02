package com.nuvio.app.features.games

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/** One song of the household's own collection. */
internal data class QuizSong(val source: String, val id: String, val title: String, val artist: String, val album: String, val year: Int?, val seconds: Int)

/** One film or series of the own collection that has a picture. */
@kotlinx.serialization.Serializable
internal data class QuizFilm(val source: String, val id: String, val title: String, val year: Int?, val series: Boolean, val cast: List<QuizActor> = emptyList(), val directors: List<String> = emptyList(), val plot: String = "", val imdb: String = "", /** The name the server gave it, where the German one is another. */ val english: String = "", val places: List<String> = emptyList())

/** [picture]: under which id the server has a photo. */
@kotlinx.serialization.Serializable
internal data class QuizActor(val name: String, val role: String, val picture: String?)

/**
 * What the big screen plays or shows for a question. Never goes to the phones: it would give the answer away.
 * [speed]: 1 is normal. [picture]: a still, nothing to hear; it is
 * uncovered bit by bit, or with [speed] 2 seen from very near first.
 */
internal data class SongClip(val source: String, val id: String, val from: Int, val seconds: Int, val speed: Float = 1f, val picture: Boolean = false)

/** Where the songs come from; every app brings its own. */
internal interface QuizSongSource {
    /** [progress]: how far it is, in percent. [some]: whatever was found, as soon as it is there. [known]: artists nobody has to look for again. */
    suspend fun songs(known: Set<String>, progress: (Int) -> Unit, some: suspend (List<QuizSong>) -> Unit)
    suspend fun films(progress: (Int) -> Unit): List<QuizFilm>
    /** The whole piece, or null when the server does not deliver it. Everything is there before the question stands on the screen. */
    suspend fun fetch(clip: SongClip): ByteArray?
    fun play(sound: ByteArray, clip: SongClip)
    fun stop()
    /** Why there is nothing to play, for people to read. */
    val noSongs: String? get() = null
    val noFilms: String? get() = null
}

/**
 * Music and film rounds: questions about songs and films of the household's own Jellyfin or Emby. The app
 * brings none itself; without enough of them, or with a server that does not deliver, nothing of this can be seen.
 */
internal object QuizSongs {
    const val TITLE = "🎵 Eure Musik"
    private const val ENOUGH = 20

    const val FILMS = "🎬 Eure Filme"
    /** More than are ever waiting to be asked. */
    private const val KEPT = 12
    private const val ENOUGH_SONGS = 15
    /** From here on it can be played, the rest comes in meanwhile. */
    private const val START = 30
    /** So many are remembered; then the collection is exchanged bit by bit. */
    private const val FULL = 600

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

    /** What plays right now, for the phones that want to hear it too: only the sound, never what it is. */
    internal class OnAir(val no: Int, val sound: ByteArray, val speed: Float, val seconds: Int)
    @Volatile var onAir: OnAir? = null
        private set
    private var aired = 0

    fun play(sound: ByteArray, clip: SongClip) {
        onAir = OnAir(++aired, nameless(sound), clip.speed, clip.seconds)
        source?.play(sound, clip)
    }

    fun stop() {
        onAir = null
        source?.stop()
    }

    /** Title and singer may stand inside the file as well, in front of the music and behind it. */
    internal fun nameless(sound: ByteArray): ByteArray {
        var from = 0
        while (sound.size > from + 10 && sound[from] == 'I'.code.toByte() && sound[from + 1] == 'D'.code.toByte() && sound[from + 2] == '3'.code.toByte()) {
            from += 10 + (sound[from + 6].toInt() shl 21) + (sound[from + 7].toInt() shl 14) + (sound[from + 8].toInt() shl 7) + sound[from + 9].toInt()
        }
        val to = if (sound.size - 128 > from && sound[sound.size - 128] == 'T'.code.toByte() && sound[sound.size - 127] == 'A'.code.toByte() && sound[sound.size - 126] == 'G'.code.toByte()) sound.size - 128 else sound.size
        return if (from in 1..<to || to < sound.size) sound.copyOfRange(from.coerceAtMost(to), to) else sound
    }

    /** Somebody asks for the music again: everything is looked for once more. */
    fun again(memory: QuizMemory?) {
        at = 0
        missing = null
        missingFilms = null
        // Not only after the pause between two tries.
        synchronized(this) { work?.cancel(); work = null }
        scope.launch { load(memory) }
    }

    /** Why the music round is missing; null while it is there or still being looked for. */
    var missing by mutableStateOf<String?>(null)
        private set
    /** The same for the films. */
    var missingFilms by mutableStateOf<String?>(null)
        private set
    /** How far the songs and the films are, in percent; null: nothing is being loaded right now. */
    var songsAt by mutableStateOf<Int?>(null)
        private set
    var filmsAt by mutableStateOf<Int?>(null)
        private set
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
                        launch { try { findSongs(from, memory) } finally { songsAt = null } }
                        launch { try { findFilms(from, memory) } finally { filmsAt = null } }
                    }
                    if (modes.size == 2) break
                }
            }.also { work = it }
        }
        job.join()
    }

    /** The films of the last time are there at once; the server is asked for others at most twice a day. */
    private suspend fun findFilms(from: QuizSongSource, memory: QuizMemory?) {
        if (films.isNotEmpty()) return
        filmsAt = 0
        val store = memory?.folder?.resolve("quiz-filme.json")
        val before = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Json.decodeFromString(Films, store!!.readText()) }.getOrDefault(emptyList()) }
        suspend fun round(some: List<QuizFilm>) = askFilms(some, kotlin.random.Random.Default, java.time.Year.now().value).delivered { filmsAt = maxOf(filmsAt ?: 0, 80 + it / 5) }
        if (before.size >= ENOUGH) films = round(before)
        if (films.isNotEmpty() && fresh(memory, "filmsAt")) return
        val found = runCatching { from.films { filmsAt = 5 + it * 65 / 100 } }.getOrNull().orEmpty().let { some -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { QuizTitles.german(some) } }
        val all = (found + before).distinctBy { it.source + it.id }.take(400)
        if (found.size >= ENOUGH && store != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { store.parentFile?.mkdirs(); store.writeText(Json.encodeToString(Films, all)) }.onSuccess { memory.put("filmsAt", "${System.currentTimeMillis()}") }
        }
        if (films.isEmpty()) films = round(all)
        missingFilms = when {
            films.isNotEmpty() -> null
            all.size < ENOUGH -> from.noFilms ?: "Auf deinem Server sind zu wenige Filme mit Bild."
            else -> "Dein Server liefert die Bilder gerade zu langsam. Die App versucht es weiter."
        }
    }
    private val Json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val Films = kotlinx.serialization.builtins.ListSerializer(QuizFilm.serializer())

    private fun fresh(memory: QuizMemory?, key: String) = System.currentTimeMillis() - (memory?.get(key)?.toLongOrNull() ?: 0) in 0..12 * 3_600_000L

    private suspend fun findSongs(from: QuizSongSource, memory: QuizMemory?) {
        if (songs.isNotEmpty()) return
        songsAt = 0
        val random = kotlin.random.Random.Default
        val before = memory?.get("hits").orEmpty().lines().mapNotNull(::unpack)
        if (before.size >= ENOUGH_SONGS) songs = ask(before, random).delivered { songsAt = it }
        if (songs.isNotEmpty()) { songsAt = null; missing = null }
        if (songs.isNotEmpty() && fresh(memory, "hitsAt")) return
        val all = ArrayList<QuizSong>()
        // Every time a few other artists: the collection of the quiz grows, and the server never has much to do.
        val artists = if (before.size >= FULL) emptySet() else before.map { it.artist }.toSet()
        runCatching {
            from.songs(artists, { if (songs.isEmpty()) songsAt = it * 80 / 100 }) { some ->
                all += some
                val found = QuizHits.known(all)
                // Kept as it comes in: whoever leaves early has less to wait for the next time.
                if (memory != null && found.isNotEmpty()) memory.put("hits", (found + before).distinctBy { it.source + it.id }.take(FULL).joinToString("\n", transform = ::pack))
                // Nothing is exchanged while it may already be played.
                if (songs.isEmpty() && (found + before).size >= START && found.size / 15 > tried) {
                    tried = found.size / 15
                    songs = ask((found + before).distinctBy { it.source + it.id }, random).delivered { }
                    if (songs.isNotEmpty()) { songsAt = null; missing = null }
                }
            }
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        val known = QuizHits.known(all)
        val found = ((if (known.size >= ENOUGH_SONGS) known else known + favourites(all)) + before).distinctBy { it.source + it.id }
        if (found.size >= ENOUGH_SONGS && memory != null) {
            memory.put("hits", found.take(FULL).joinToString("\n", transform = ::pack))
            memory.put("hitsAt", "${System.currentTimeMillis()}")
        }
        tried = 0
        if (songs.isEmpty()) songs = ask(found, random).delivered { songsAt = 80 + it / 5 }
        missing = when {
            songs.isNotEmpty() -> null
            from.noSongs != null -> from.noSongs
            found.size < ENOUGH_SONGS -> "Auf deinem Server sind zu wenige Songs mit ordentlichem Namen und Interpreten."
            else -> "Dein Server liefert die Songs gerade zu langsam. Die App versucht es weiter."
        }
    }
    private var tried = 0

    /** A collection without the big hits: whoever is in it with several songs is known in this household. */
    internal fun favourites(all: List<QuizSong>): List<QuizSong> = all.filter { it.artist.isNotBlank() && it.title.length in 2..60 && readable(it.title) && readable(it.artist) }
        .groupBy { it.artist.lowercase() }.values.filter { it.size >= 3 }.flatten()

    private fun pack(song: QuizSong): String = listOf(song.source, song.id, song.title, song.artist, song.album, "${song.year ?: ""}", "${song.seconds}").joinToString("\t") { it.replace(Regex("[\\t\\r\\n]"), " ") }

    private fun unpack(line: String): QuizSong? = line.split('\t').takeIf { it.size == 7 }?.let { p -> p[6].toIntOrNull()?.let { QuizSong(p[0], p[1], p[2], p[3], p[4], p[5].toIntOrNull(), it) } }

    /** Two out of nine really have to arrive, or there is no such round at all. Three at a time: one slow answer holds up nobody. */
    private suspend fun List<QuizQuestion>.delivered(progress: (Int) -> Unit): List<QuizQuestion> {
        var arrived = 0
        for (some in mapNotNull { it.clip }.take(9).chunked(3)) {
            arrived += kotlinx.coroutines.coroutineScope { some.map { clip -> async { bytes(clip) != null } }.awaitAll() }.count { it }
            progress((arrived * 50).coerceAtMost(99))
            if (arrived >= 2) return this
        }
        return emptyList()
    }

    /** Here already, so it can be asked without waiting for anybody. */
    fun has(clip: SongClip): Boolean = synchronized(kept) { clip in kept }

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
        val times = HashMap<String, Int>()
        // Who plays in which films: for whoever is in two of them.
        val busy = all.flatMap { film -> film.cast.map { it.name to film.title } }.groupBy({ it.first }, { it.second }).mapValues { it.value.distinct() }
        val everywhere = all.flatMap { it.places }.distinct()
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
                val both = film.cast.map { it.name }.filter { busy[it].orEmpty().size > 1 }.randomOrNull(random)
                if (both != null) {
                    val second = busy.getValue(both).first { it != film.title }
                    val never = actors.filter { it != both && film.title !in busy.getValue(it) && second !in busy.getValue(it) }.shuffled(random).take(3)
                    add(ask("Wer spielt in $name UND in „$second“ mit?", both, never, 3, "both", null))
                }
                if (star != null && star.role.contains(' ') && without.size == 3 && film.title.split(' ').none { it.length > 3 && it in star.role }) add(ask("In welchem Film oder welcher Serie gibt es die Figur „${star.role}“?", film.title, without, 2, "who", null))
                if (film.directors.size == 1 && !film.series) {
                    val others = all.filter { !it.series && it.directors.isNotEmpty() && film.directors.first() !in it.directors }.shuffled(random).take(3).map { it.title }
                    add(ask("Welcher Film ist von ${film.directors.first()}?", film.title, others, 3, "by", null))
                }
                if (year != null) {
                    val apart = all.filter { !it.series && it.year != null && kotlin.math.abs(it.year - year) >= 2 }.shuffled(random).take(3).map { it.title }
                    add(ask("Welcher Film kam $year heraus?", film.title, apart, 3, "ofyear", null))
                }
                if (film.english.isNotBlank() && readable(film.english) && plain(film.english) != plain(film.title)) {
                    val names = all.filter { it.english.isNotBlank() && it.title != film.title && plain(it.english) != plain(it.title) }.shuffled(random).take(3).map { clean(it.english) }
                    add(ask("Wie heißt $name auf Englisch?", clean(film.english), names, 2, "english", null))
                }
                val place = film.places.filter { it !in film.title }.randomOrNull(random)
                if (place != null) add(ask("Wo spielt $name?", place, (everywhere - film.places.toSet()).shuffled(random).take(3), 2, "place", null))
                if (later.size == 3) add(ask("Welcher dieser Filme ist der älteste?", film.title, later, 3, "oldest", null))
            }
            // The kind that was there least so far: the round stays varied, whatever the server knows about its films.
            kinds.filter { it.wrong.size == 3 }.map { it.family }.distinct().shuffled(random).minByOrNull { times[it] ?: 0 }?.let { kind ->
                times.merge(kind, 1, Int::plus)
                kinds.first { it.family == kind }
            }
        }.filter { it.wrong.size == 3 && (it.wrong + it.right).distinctBy(String::lowercase).size == 4 }
    }

    /** Never the same kind twice in a row, and a picture to recognize at most every second time. */
    internal fun mixed(questions: List<QuizQuestion>): List<QuizQuestion> {
        val left = questions.toMutableList()
        val out = ArrayList<QuizQuestion>(left.size)
        while (left.isNotEmpty()) {
            val last = out.lastOrNull()
            val seen = last?.family in Seen
            val next = left.indexOfFirst { it.family != last?.family && !(seen && it.family in Seen) }.takeIf { it >= 0 } ?: left.indexOfFirst { it.family != last?.family }.coerceAtLeast(0)
            out += left.removeAt(next)
        }
        return out
    }
    /** Where the picture itself is the question. */
    private val Seen = setOf("still", "near", "face")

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
    internal fun ask(found: List<QuizSong>, random: kotlin.random.Random): List<QuizQuestion> {
        val songs = found.map { it.copy(title = plain(clean(it.title)), artist = clean(it.artist), album = clean(it.album).takeIf(::readable).orEmpty()) }
            .filter { readable(it.title) && readable(it.artist) }
            .filter { it.title.isNotBlank() && it.artist.isNotBlank() && it.seconds >= 25 }
            .distinctBy { (it.title + it.artist).lowercase() }
        val artists = songs.map { it.artist }.distinctBy(String::lowercase)
        if (songs.size < ENOUGH_SONGS || artists.size < 4) return emptyList()
        fun others(all: List<String>, right: String) = all.filter { !it.equals(right, true) }.shuffled(random).distinctBy(String::lowercase).take(3)
        return songs.shuffled(random).map { song ->
            // Not the beginning: that is often quiet. Somewhere in the first half there is singing.
            fun clip(seconds: Int, speed: Float = 1f) = SongClip(song.source, song.id, if (song.seconds < 60) 0 else (song.seconds * (0.24 + random.nextDouble() * 0.16)).toInt(), seconds, speed)
            val near = songs.filter { it.artist.equals(song.artist, true) }.map { it.title }
            val titles = (others(near, song.title).take(1) + others(songs.map { it.title }, song.title)).distinctBy(String::lowercase).filter { !it.equals(song.title, true) }.take(3)
            fun title(text: String, level: Int, seconds: Int, speed: Float = 1f) = QuizQuestion(TITLE, text, song.title, titles, level, "song$seconds$speed", clip(seconds, speed))
            val kinds = buildList {
                repeat(4) { add { title("Welcher Song ist das?", 1, LONG) } }
                repeat(3) { add { QuizQuestion(TITLE, "Von wem ist dieser Song?", song.artist, others(artists, song.artist), 1, "artist", clip(LONG)) } }
                repeat(2) { add { title("Nur zehn Sekunden! Welcher Song ist das?", 2, SHORT) } }
                val more = near.distinctBy(String::lowercase).filter { !it.equals(song.title, true) }
                val stranger = songs.filter { s -> !s.artist.equals(song.artist, true) && near.none { it.equals(s.title, true) } }.randomOrNull(random)
                if (more.size >= 3 && stranger != null) add {
                    QuizQuestion(TITLE, "Hier läuft ${song.artist}. Welcher Song ist NICHT davon?", stranger.title, more.shuffled(random).take(3), 3, "stranger", clip(LONG))
                }
                add { title("🐿️ Viel zu schnell! Welcher Song ist das?", 2, LONG, 1.45f) }
                add { title("🐌 In Zeitlupe! Welcher Song ist das?", 3, LONG, 0.72f) }
            }
            kinds.random(random)()
        }.filter { it.wrong.size == 3 }
    }

    /** "Song (Remastered 2011) [feat. Somebody]" is just "Song". */
    internal fun plain(title: String): String = title
        .replace(Regex("\\s*[\\[(][^\\])]*(remaster|feat|ft\\.|version|edit|mono|stereo|live|bonus|deluxe|explicit)[^\\])]*[\\])]", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+-\\s+.*(remaster|version|edit|mono|stereo|live).*$", RegexOption.IGNORE_CASE), "")
        .trim()

    private const val LONG = 30
    /** Three were over before anybody had heard what it is. */
    private const val SHORT = 10
}
