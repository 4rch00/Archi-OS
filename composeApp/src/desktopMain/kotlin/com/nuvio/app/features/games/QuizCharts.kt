package com.nuvio.app.features.games

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * The big hits from Sinatra until today, with the half minute Deezer lets everybody listen to. Which songs of a singer
 * are the big ones is known from how often they are played there. Nothing of the sound is ever stored.
 */
internal object QuizCharts {
    const val DEEZER = "deezer"
    /** Half a minute, less a little: the last beat is never there as a whole. */
    const val SECONDS = 29

    /** Before the seventies: only what really everybody has heard. */
    private val old = """
        Frank Sinatra;Dean Martin;Elvis Presley;Louis Armstrong;Chuck Berry;Ray Charles;Nat King Cole;Ben E. King;Roy Orbison;The Beach Boys;The Beatles;The Rolling Stones
        The Doors;Simon & Garfunkel;Aretha Franklin;James Brown;Otis Redding;The Mamas & The Papas;Nancy Sinatra;Sam Cooke;Johnny Cash;Jimi Hendrix;Creedence Clearwater Revival;The Supremes;The Animals
        Marvin Gaye;Dusty Springfield;Edith Piaf;Tom Jones;Chubby Checker
    """.trim().split(';', '\n').map(String::trim)

    /** From the seventies on, beside those of [QuizHits]. */
    private val more = """
        Stevie Wonder;Earth, Wind & Fire;Fleetwood Mac;Eagles;Led Zeppelin;Deep Purple;Donna Summer;KC & The Sunshine Band;Kool & The Gang;Supertramp;Electric Light Orchestra;Boston;Kansas;Blondie;Smokie
        Rod Stewart;Billy Joel;Cher;Chic;Sister Sledge;Barry White;Lynyrd Skynyrd;The Jackson 5;Suzi Quatro;Slade;T. Rex;Aerosmith;KISS;Black Sabbath;ZZ Top;The Clash;Ramones
        Phil Collins;Genesis;Duran Duran;Culture Club;Pet Shop Boys;Simple Minds;Tears for Fears;INXS;The Cure;Foreigner;Def Leppard;Van Halen;Dire Straits;Kenny Loggins;Irene Cara;Laura Branigan;Kim Wilde;Kate Bush
        Bananarama;Spandau Ballet;Soft Cell;The Human League;Ultravox;Starship;The Bangles;Belinda Carlisle;Sade;Chris de Burgh;Whitesnake;Joan Jett & the Blackhearts;Bobby McFerrin;Ray Parker Jr.;Salt-N-Pepa;Run–D.M.C.
        Celine Dion;TLC;Destiny's Child;No Doubt;Ace of Base;2 Unlimited;Corona;La Bouche;Dr. Alban;Faithless;The Prodigy;Fatboy Slim;Robert Miles;ATB;Roxette;R.E.M.;Radiohead;The Cranberries;Alanis Morissette;4 Non Blondes
        Blur;The Verve;Natalie Imbruglia;Shania Twain;Santana;Take That;*NSYNC;Jennifer Lopez;Ricky Martin;Will Smith;The Notorious B.I.G.;MC Hammer;Vanilla Ice;Seal;Enigma;Foo Fighters;The Offspring;blink-182;Rage Against the Machine;Robin S;Crystal Waters
        The Killers;Evanescence;Nickelback;System of a Down;Muse;Kings of Leon;Arctic Monkeys;The Black Keys;Franz Ferdinand;James Blunt;Amy Winehouse;Duffy;Norah Jones;Nelly Furtado;Timbaland;Fergie;Gwen Stefani;Kylie Minogue;Sugababes;Las Ketchup;O-Zone;Eric Prydz;Bob Sinclar;Alexandra Stan;Inna;Cascada;Missy Elliott;Ne-Yo;Sean Kingston;T.I.;Lil Wayne;Plain White T's;Snow Patrol
        Macklemore & Ryan Lewis;Swedish House Mafia;Martin Garrix;Kygo;Robin Schulz;Major Lazer;The Chainsmokers;Clean Bandit;Ellie Goulding;Jason Derulo;Ariana Grande;Selena Gomez;Shawn Mendes;Sam Smith;John Legend;Pharrell Williams;Meghan Trainor;Passenger;Of Monsters and Men;Twenty One Pilots;Lorde;Lana Del Rey;Charlie Puth;Wiz Khalifa;Kendrick Lamar;Travis Scott;Cardi B;Camila Cabello
        Harry Styles;One Direction;Olivia Rodrigo;Doja Cat;Lil Nas X;Tones And I;Glass Animals;Måneskin;Miley Cyrus;Sabrina Carpenter;Chappell Roan;Benson Boone;Teddy Swims;Hozier;Tate McRae;SZA;Rema;Gayle;Dean Lewis;ROSÉ;Alex Warren
        Wolfgang Petry;Münchener Freiheit;Peter Schilling;Trio;Die Fantastischen Vier;Fettes Brot;Deichkind;Sportfreunde Stiller;Wir sind Helden;Juli;Silbermond;Rosenstolz;Marius Müller-Westernhagen;Die Prinzen;Nik P.;Christina Stürmer;Ina Regen;Josh.;Pizzera & Jaus;AnnenMayKantereit;Cro;Apache 207;Nina Chuba;Udo Lindenberg;Peter Maffay;Matthias Reim;Andrea Berg;Peter Cornelius;Wilfried;Hubert von Goisern;Parov Stelar;Ayliva
    """.trim().split(';', '\n').map(String::trim)

    val artists: List<String> by lazy { (old + more + QuizHits.artists).filter(String::isNotBlank).distinctBy(QuizHits::short) }

    /** The best known songs of [names], a few singers at a time; an answer that does not come costs only that singer. */
    suspend fun songs(names: List<String>, progress: (Int) -> Unit, some: suspend (List<QuizSong>) -> Unit) {
        var silent = 0
        for ((at, name) in names.withIndex()) {
            val found = withContext(Dispatchers.IO) { runCatching { of(name) }.getOrNull() }
            if (found == null) { if (++silent == 3) return } else { silent = 0; if (found.isNotEmpty()) some(found) }
            progress((at + 1) * 100 / names.size)
            // They allow fifty questions in five seconds, and other apps of this house may ask as well.
            delay(250)
        }
    }

    private fun of(name: String): List<QuizSong> {
        val who = list("https://api.deezer.com/search/artist?limit=5&q=" + URLEncoder.encode(name, "UTF-8"))
            .filter { QuizHits.short(text(it, "name")) == QuizHits.short(name) }.maxByOrNull { number(it, "nb_fan") } ?: return emptyList()
        return pick(name, list("https://api.deezer.com/artist/${text(who, "id")}/top?limit=25"))
    }

    /** The originals only, and of them what is played about as often as the biggest one. */
    internal fun pick(name: String, top: List<JsonObject>): List<QuizSong> {
        val songs = top.filter { text(it, "preview").isNotBlank() && !Other.containsMatchIn(text(it, "title")) }
            .mapNotNull { song ->
                val title = QuizSongs.plain(text(song, "title_short").ifBlank { text(song, "title") })
                if (title.length !in 1..45 || !QuizSongs.readable(title)) null else number(song, "rank") to QuizSong(DEEZER, text(song, "id"), title, name, "", null, 30)
            }.sortedByDescending { it.first }.distinctBy { QuizHits.short(it.second.title) }
        val best = songs.firstOrNull()?.first ?: return emptyList()
        return songs.filter { (rank, song) -> rank >= maxOf(best / 5 * 3, 150_000) || QuizHits.has(name, song.title) }.take(if (name in old) 4 else 8).map { it.second }
    }
    private val Other = Regex("karaoke|remix|\\bmix\\b|\\blive\\b|instrumental|acoustic|sped up|slowed|nightcore|tribute|\\bcover\\b|medley|interlude|\\bdemo\\b|\\bintro\\b", RegexOption.IGNORE_CASE)

    /** The address of a sound is only good for a few minutes, so it is asked for anew every time. */
    suspend fun fetch(id: String): ByteArray? = withContext(Dispatchers.IO) {
        val song = read("https://api.deezer.com/track/$id")?.decodeToString()?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return@withContext null
        text(song, "preview").takeIf { it.startsWith("https://") }?.let(::read)?.takeIf { it.size > 100_000 }
    }

    private fun list(address: String): List<JsonObject> {
        val answer = Json.parseToJsonElement(read(address)?.decodeToString() ?: error("no answer")) as JsonObject
        return (answer["data"] as? JsonArray ?: error("no list")).filterIsInstance<JsonObject>()
    }

    private fun read(address: String): ByteArray? {
        val line = URL(address).openConnection() as HttpURLConnection
        return try {
            line.connectTimeout = 8_000
            line.readTimeout = 10_000
            if (line.responseCode == 200) line.inputStream.use { it.readBytes() } else null
        } finally {
            line.disconnect()
        }
    }

    private fun text(from: JsonObject, key: String): String = runCatching { from[key]?.jsonPrimitive?.contentOrNull }.getOrNull().orEmpty()
    private fun number(from: JsonObject, key: String): Int = text(from, key).toIntOrNull() ?: 0
}
