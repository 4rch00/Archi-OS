package com.nuvio.app.features.games

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A place somebody has to find on the map. */
internal data class MapSpot(val name: String, val level: Int, val lat: Double, val lon: Double)

/**
 * The maps to put a pin on. The borders are from Natural Earth (public domain), drawn once into a small
 * file with whole numbers, so phones and big screens show exactly the same map without any internet.
 */
internal enum class QuizMap(val file: String, val title: String, private val letter: Char, /** So many kilometres away there is nothing left to win. */ val far: Int) {
    EUROPE("europa", "Europa", 'e', 1_600), HOME("dach", "Österreich, Deutschland und die Schweiz", 'd', 450), WORLD("welt", "Die ganze Welt", 'w', 7_000);

    val bytes: ByteArray? get() = runCatching { QuizMap::class.java.getResourceAsStream("/assets/games/karte_$file.txt")?.use { it.readBytes() } }.getOrNull()
    val spots: List<MapSpot> by lazy { Places.filter { letter in it.first }.map { it.second } }

    /** Size of the drawing, then what it shows: west, east, south, north. */
    private val frame by lazy { bytes!!.decodeToString().lineSequence().first().split(' ').map { it.toDouble() } }
    val width: Int get() = frame[0].toInt()
    val height: Int get() = frame[1].toInt()

    /** Every piece of land: where it starts, and then from point to point. */
    val land: List<IntArray> by lazy { bytes!!.decodeToString().lineSequence().drop(1).filter { it.isNotBlank() }.map { line -> line.split(' ').map { it.toInt() }.toIntArray() }.toList() }

    private fun down(lat: Double) = 1.25 * ln(tan(PI / 4 + 0.4 * lat * PI / 180))

    /** From 0 to 1 across and down. */
    fun place(spot: MapSpot): Pair<Double, Double> = (spot.lon - frame[2]) / (frame[3] - frame[2]) to (down(frame[5]) - down(spot.lat)) / (down(frame[5]) - down(frame[4]))

    /** What lies under a pin: latitude and longitude. */
    fun under(pin: Int): Pair<Double, Double> {
        val (x, y) = open(pin)
        val m = down(frame[5]) - y * (down(frame[5]) - down(frame[4]))
        return (atan(exp(m / 1.25)) - PI / 4) / 0.4 * 180 / PI to frame[2] + x * (frame[3] - frame[2])
    }

    fun kilometres(pin: Int, spot: MapSpot): Int {
        val (lat, lon) = under(pin)
        val r = PI / 180
        val a = sin((spot.lat - lat) * r / 2).pow(2) + cos(lat * r) * cos(spot.lat * r) * sin((spot.lon - lon) * r / 2).pow(2)
        return (2 * 6_371 * asin(sqrt(a.coerceIn(0.0, 1.0)))).roundToInt()
    }

    companion object {
        /** Without its maps a game simply has no map in it. */
        val ready: Boolean by lazy { entries.all { it.bytes != null } }

        const val FINE = 10_000
        const val MOST = FINE * FINE - 1

        /** A pin is one number, so it travels like every other tap. */
        fun pin(x: Double, y: Double): Int = (x * FINE).toInt().coerceIn(0, FINE - 1) * FINE + (y * FINE).toInt().coerceIn(0, FINE - 1)
        fun open(pin: Int): Pair<Double, Double> = (pin / FINE + 0.5) / FINE to (pin % FINE + 0.5) / FINE

        fun of(file: String?): QuizMap? = entries.firstOrNull { it.file == file }

        /** Name, on which maps, how hard, latitude, longitude. */
        private val Places: List<Pair<String, MapSpot>> by lazy {
            Raw.split(';').map { it.split('|') }.map { (name, maps, level, lat, lon) -> maps to MapSpot(name, level.toInt(), lat.toDouble(), lon.toDouble()) }
        }
        private const val Raw = "Wien|ed|1|48.21|16.37;Graz|d|2|47.07|15.45;Linz|d|2|48.31|14.29;Salzburg|d|1|47.80|13.04;Innsbruck|d|1|47.26|11.39;Klagenfurt|d|2|46.62|14.31;Villach|d|3|46.61|13.86;Bregenz|d|2|47.50|9.75;Eisenstadt|d|3|47.85|16.52;St. Pölten|d|2|48.20|15.63;Berlin|ed|1|52.52|13.41;Hamburg|ed|1|53.55|9.99;München|ed|1|48.14|11.58;Köln|d|1|50.93|6.95;Frankfurt am Main|d|1|50.12|8.68;Stuttgart|d|1|48.78|9.18;Dresden|d|1|51.05|13.74;Leipzig|d|2|51.34|12.37;Hannover|d|2|52.37|9.73;Bremen|d|2|53.08|8.81;Nürnberg|d|2|49.45|11.08;Dortmund|d|2|51.51|7.47;Rostock|d|2|54.09|12.14;Kiel|d|2|54.32|10.13;Freiburg im Breisgau|d|2|48.00|7.85;Erfurt|d|3|50.98|11.03;Mannheim|d|3|49.49|8.47;Regensburg|d|2|49.02|12.10;Passau|d|2|48.57|13.43;Zürich|ed|1|47.37|8.55;Bern|d|1|46.95|7.45;Basel|d|2|47.56|7.57;Genf|d|1|46.20|6.15;Lugano|d|3|46.01|8.96;Luzern|d|2|47.05|8.31;Paris|ew|1|48.85|2.35;Marseille|e|1|43.30|5.38;Lyon|e|2|45.75|4.85;Bordeaux|e|2|44.84|-0.58;Nizza|e|1|43.70|7.27;Straßburg|e|2|48.58|7.75;Toulouse|e|2|43.60|1.44;London|ew|1|51.51|-0.13;Manchester|e|1|53.48|-2.24;Liverpool|e|2|53.41|-2.98;Edinburgh|e|1|55.95|-3.20;Glasgow|e|2|55.87|-4.26;Cardiff|e|2|51.48|-3.18;Belfast|e|2|54.60|-5.93;Dublin|e|1|53.33|-6.25;Madrid|ew|1|40.42|-3.70;Barcelona|e|1|41.39|2.16;Valencia|e|1|39.47|-0.38;Sevilla|e|1|37.38|-5.97;Bilbao|e|2|43.26|-2.93;Málaga|e|2|36.72|-4.42;Palma de Mallorca|e|1|39.57|2.65;Lissabon|e|1|38.72|-9.13;Porto|e|1|41.15|-8.61;Rom|ew|1|41.89|12.51;Mailand|e|1|45.46|9.19;Venedig|e|1|45.44|12.33;Turin|e|2|45.07|7.69;Florenz|e|1|43.78|11.25;Palermo|e|1|38.13|13.34;Bari|e|2|41.12|16.87;Triest|e|2|45.65|13.78;Cagliari|e|3|39.23|9.12;Amsterdam|e|1|52.37|4.89;Brüssel|e|1|50.85|4.35;Luxemburg|ed|2|49.61|6.13;Kopenhagen|e|1|55.68|12.57;Oslo|e|1|59.91|10.75;Bergen|e|2|60.39|5.32;Stockholm|e|1|59.33|18.07;Göteborg|e|2|57.71|11.97;Malmö|e|2|55.61|13.00;Helsinki|e|1|60.17|24.94;Tallinn|e|2|59.44|24.75;Riga|e|2|56.95|24.11;Vilnius|e|2|54.69|25.28;Warschau|e|1|52.23|21.01;Krakau|e|1|50.06|19.94;Danzig|e|2|54.35|18.65;Breslau|e|2|51.10|17.03;Prag|ed|1|50.09|14.42;Brünn|e|2|49.20|16.61;Bratislava|e|1|48.15|17.11;Budapest|e|1|47.50|19.04;Ljubljana|ed|1|46.05|14.51;Zagreb|e|1|45.81|15.98;Split|e|1|43.51|16.44;Dubrovnik|e|2|42.64|18.11;Sarajevo|e|2|43.85|18.36;Belgrad|e|1|44.80|20.47;Bukarest|e|1|44.43|26.11;Sofia|e|1|42.70|23.32;Skopje|e|2|42.00|21.43;Tirana|e|2|41.33|19.82;Podgorica|e|3|42.44|19.26;Athen|e|1|37.98|23.73;Thessaloniki|e|2|40.64|22.93;Heraklion|e|2|35.33|25.14;Istanbul|ew|1|41.01|28.95;Ankara|e|2|39.92|32.85;Izmir|e|2|38.41|27.14;Odessa|e|2|46.48|30.73;Lwiw|e|3|49.84|24.02;Minsk|e|2|53.90|27.57;Chișinău|e|3|47.01|28.86;New York|w|1|40.71|-74.01;Los Angeles|w|1|34.05|-118.24;Chicago|w|1|41.85|-87.65;Miami|w|1|25.77|-80.19;San Francisco|w|1|37.77|-122.42;Seattle|w|2|47.61|-122.33;Las Vegas|w|1|36.17|-115.14;Houston|w|2|29.76|-95.36;Honolulu|w|1|21.31|-157.86;Toronto|w|1|43.70|-79.42;Vancouver|w|1|49.25|-123.12;Montréal|w|2|45.51|-73.59;Mexiko-Stadt|w|1|19.43|-99.13;Havanna|w|1|23.13|-82.38;Bogotá|w|2|4.61|-74.08;Lima|w|1|-12.04|-77.03;Quito|w|2|-0.23|-78.52;La Paz|w|2|-16.50|-68.15;Santiago de Chile|w|1|-33.46|-70.65;Buenos Aires|w|1|-34.61|-58.38;Ushuaia|w|3|-54.81|-68.32;Montevideo|w|2|-34.90|-56.19;Rio de Janeiro|w|1|-22.91|-43.18;São Paulo|w|2|-23.55|-46.64;Brasília|w|2|-15.78|-47.93;Manaus|w|3|-3.10|-60.02;Caracas|w|2|10.49|-66.88;Reykjavík|w|1|64.14|-21.90;Casablanca|w|1|33.59|-7.61;Marrakesch|w|2|31.63|-8.00;Algier|w|2|36.73|3.09;Tunis|w|2|36.82|10.17;Kairo|w|1|30.06|31.25;Dakar|w|2|14.69|-17.44;Lagos|w|2|6.45|3.39;Accra|w|3|5.56|-0.20;Addis Abeba|w|2|9.02|38.75;Nairobi|w|1|-1.28|36.82;Kinshasa|w|2|-4.33|15.31;Kapstadt|w|1|-33.93|18.42;Johannesburg|w|2|-26.20|28.04;Antananarivo|w|3|-18.91|47.54;Moskau|w|1|55.75|37.62;Jekaterinburg|w|3|56.85|60.61;Wladiwostok|w|3|43.11|131.87;Dubai|w|1|25.08|55.31;Riad|w|2|24.69|46.72;Teheran|w|2|35.69|51.42;Bagdad|w|2|33.34|44.40;Jerusalem|w|1|31.77|35.22;Kabul|w|2|34.53|69.17;Karatschi|w|3|24.86|67.01;Neu-Delhi|w|1|28.64|77.22;Mumbai|w|1|19.07|72.88;Kathmandu|w|2|27.70|85.32;Dhaka|w|3|23.71|90.41;Colombo|w|3|6.94|79.85;Bangkok|w|1|13.75|100.50;Hanoi|w|2|21.02|105.84;Singapur|w|1|1.29|103.85;Jakarta|w|2|-6.21|106.85;Kuala Lumpur|w|2|3.14|101.69;Manila|w|2|14.60|120.98;Peking|w|1|39.91|116.40;Shanghai|w|1|31.22|121.46;Hongkong|w|1|22.28|114.17;Seoul|w|1|37.57|126.98;Pjöngjang|w|2|39.03|125.75;Tokio|w|1|35.69|139.69;Osaka|w|2|34.69|135.50;Ulaanbaatar|w|3|47.91|106.88;Sydney|w|1|-33.87|151.21;Melbourne|w|1|-37.81|144.96;Perth|w|2|-31.95|115.86;Darwin|w|3|-12.46|130.84;Auckland|w|1|-36.85|174.76;Wellington|w|2|-41.29|174.78;Neapel|e|1|40.85|14.27;Kiew|e|1|50.45|30.52"
    }
}
