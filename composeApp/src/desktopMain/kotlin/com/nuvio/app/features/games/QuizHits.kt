package com.nuvio.app.features.games

/**
 * The songs nearly everybody has heard. Only they are asked about: in a large collection a song by
 * chance is one nobody knows, and many files there are named in a way no answer should read like.
 */
internal object QuizHits {
    private val table: Map<String, List<String>> = """
        Queen=Bohemian Rhapsody;We Will Rock You;We Are the Champions;Don't Stop Me Now;Another One Bites the Dust;Radio Ga Ga;I Want to Break Free;Somebody to Love;Killer Queen;The Show Must Go On;A Kind of Magic;Who Wants to Live Forever;Crazy Little Thing Called Love
        ABBA=Dancing Queen;Mamma Mia;Waterloo;Money, Money, Money;Fernando;Take a Chance on Me;Super Trouper;The Winner Takes It All;Gimme! Gimme! Gimme!;SOS;Chiquitita;Thank You for the Music
        Michael Jackson=Billie Jean;Beat It;Thriller;Bad;Smooth Criminal;Black or White;Man in the Mirror;Earth Song;They Don't Care About Us;Don't Stop 'Til You Get Enough;Heal the World;Remember the Time;The Way You Make Me Feel
        Madonna=Like a Prayer;Like a Virgin;La Isla Bonita;Material Girl;Vogue;Hung Up;Frozen;Papa Don't Preach;Holiday;Into the Groove
        The Beatles=Hey Jude;Let It Be;Yesterday;Here Comes the Sun;Come Together;Help!;Yellow Submarine;All You Need Is Love;Twist and Shout;She Loves You;I Want to Hold Your Hand;Penny Lane
        Elton John=I'm Still Standing;Rocket Man;Your Song;Tiny Dancer;Sacrifice;Candle in the Wind;Crocodile Rock
        AC/DC=Highway to Hell;Thunderstruck;Back in Black;T.N.T.;You Shook Me All Night Long;Hells Bells
        Metallica=Nothing Else Matters;Enter Sandman;Master of Puppets;The Unforgiven;One;Fade to Black
        Nirvana=Smells Like Teen Spirit;Come as You Are;Lithium;Heart-Shaped Box;In Bloom
        Guns N' Roses=Sweet Child O' Mine;November Rain;Welcome to the Jungle;Paradise City;Knockin' on Heaven's Door;Don't Cry
        Bon Jovi=Livin' on a Prayer;It's My Life;You Give Love a Bad Name;Always;Wanted Dead or Alive;Bed of Roses
        Eminem=Lose Yourself;The Real Slim Shady;Stan;Without Me;Mockingbird;Not Afraid;Love the Way You Lie;Rap God;Superman;My Name Is;Just Lose It;When I'm Gone;Till I Collapse
        50 Cent=In da Club;Candy Shop;P.I.M.P.;21 Questions;Just a Lil Bit;Many Men
        2Pac=California Love;Changes;Dear Mama;Ambitionz Az a Ridah;Hit 'Em Up;All Eyez on Me
        Snoop Dogg=Drop It Like It's Hot;Gin and Juice;Beautiful;Who Am I
        Dr. Dre=Still D.R.E.;The Next Episode;Forgot About Dre;Nuthin' but a 'G' Thang
        Drake=God's Plan;Hotline Bling;One Dance;In My Feelings;Started from the Bottom
        Kanye West=Stronger;Gold Digger;Heartless;All of the Lights;Flashing Lights
        JAY-Z=Empire State of Mind;99 Problems;Big Pimpin';Hard Knock Life
        Rihanna=Umbrella;Diamonds;We Found Love;Only Girl;Don't Stop the Music;Disturbia;SOS;Rude Boy;Work;Man Down;S&M;Pon de Replay
        Beyoncé=Crazy in Love;Halo;Single Ladies;If I Were a Boy;Irreplaceable;Run the World
        Lady Gaga=Poker Face;Bad Romance;Just Dance;Paparazzi;Alejandro;Born This Way;Telephone;Shallow;Judas
        Britney Spears=...Baby One More Time;Toxic;Oops!... I Did It Again;Gimme More;Womanizer;Circus;Everytime;I'm a Slave 4 U
        Christina Aguilera=Genie in a Bottle;Beautiful;Dirrty;Candyman;Hurt;Fighter
        Shakira=Whenever, Wherever;Hips Don't Lie;Waka Waka;She Wolf;La Tortura;Loca
        Katy Perry=Firework;Roar;I Kissed a Girl;California Gurls;Hot n Cold;Teenage Dream;Last Friday Night;Dark Horse
        Taylor Swift=Shake It Off;Blank Space;Love Story;Anti-Hero;You Belong with Me;Cruel Summer;Look What You Made Me Do
        Adele=Rolling in the Deep;Someone Like You;Hello;Set Fire to the Rain;Skyfall;Easy on Me
        Ed Sheeran=Shape of You;Perfect;Thinking Out Loud;Bad Habits;Castle on the Hill;Photograph;Galway Girl;The A Team
        Bruno Mars=Just the Way You Are;Grenade;Uptown Funk;24K Magic;Locked Out of Heaven;The Lazy Song;Marry You;When I Was Your Man
        Coldplay=Viva la Vida;Yellow;Fix You;The Scientist;Paradise;A Sky Full of Stars;Clocks;Hymn for the Weekend;Something Just Like This
        Linkin Park=In the End;Numb;What I've Done;Faint;Crawling;One Step Closer;Breaking the Habit;Somewhere I Belong;New Divide
        Red Hot Chili Peppers=Californication;Under the Bridge;Otherside;Scar Tissue;By the Way;Snow;Can't Stop;Dani California
        Green Day=Boulevard of Broken Dreams;American Idiot;Basket Case;Wake Me Up When September Ends;Holiday
        The Weeknd=Blinding Lights;Starboy;Can't Feel My Face;The Hills;Save Your Tears;I Feel It Coming
        Billie Eilish=Bad Guy;Lovely;Ocean Eyes;Happier Than Ever;Birds of a Feather;What Was I Made For?
        Dua Lipa=New Rules;Don't Start Now;Levitating;One Kiss;Physical;IDGAF
        Justin Timberlake=Cry Me a River;SexyBack;Can't Stop the Feeling!;Mirrors;Rock Your Body;My Love
        Justin Bieber=Baby;Sorry;Love Yourself;What Do You Mean?;Peaches
        David Guetta=Titanium;When Love Takes Over;Sexy Bitch;Memories;Play Hard;Without You;I'm Good
        Avicii=Wake Me Up;Levels;Hey Brother;Waiting for Love;The Nights;Addicted to You
        Calvin Harris=Summer;This Is What You Came For;Feel So Close;Blame;How Deep Is Your Love
        Daft Punk=Get Lucky;One More Time;Around the World;Harder, Better, Faster, Stronger;Da Funk
        Depeche Mode=Enjoy the Silence;Personal Jesus;Just Can't Get Enough;People Are People;Never Let Me Down Again
        Falco=Rock Me Amadeus;Der Kommissar;Jeanny;Vienna Calling;Out of the Dark;Egoist;Junge Roemer;Ganz Wien
        Rammstein=Du hast;Sonne;Engel;Deutschland;Ich will;Mein Herz brennt;Amerika;Ohne dich;Feuer frei!;Mutter
        Die Ärzte=Schrei nach Liebe;Männer sind Schweine;Junge;Westerland;Zu spät;Lasse redn
        Die Toten Hosen=Tage wie diese;Hier kommt Alex;Zehn kleine Jägermeister;Alles aus Liebe;Bonnie & Clyde
        Peter Fox=Haus am See;Schwarz zu Blau;Alles neu;Stadtaffe;Zukunft Pink
        Seeed=Ding;Dickes B;Augenbling;Dancehall Caballeros;Aufstehn!
        Sido=Mein Block;Bilder im Kopf;Astronaut;Au revoir;Schlechtes Vorbild
        Bushido=Für immer jung;Alles verloren;Sonnenbank Flavour;Von der Skyline zum Bordstein zurück;Janine
        Cro=Easy;Traum;Einmal um die Welt;Du;Bad Chick
        Wanda=Bologna;Columbo;Auseinandergehen ist schwer;Bussi Baby;Meine beiden Schwestern
        Bilderbuch=Maschin;Bungalow;Spliff;Plansch
        Seiler und Speer=Ham kummst;Der letzte Tanz;Ala bin;Principessa
        EAV=Märchenprinz;Ba-Ba-Banküberfall;Küss die Hand, schöne Frau;An der Copacabana;Fata Morgana;Ding Dong
        Rainhard Fendrich=I Am from Austria;Macho Macho;Es lebe der Sport;Strada del Sole;Weus'd a Herz hast wia a Bergwerk
        Wolfgang Ambros=Schifoan;Da Hofa;Es lebe der Zentralfriedhof;Zwickt's mi;Langsam wachs ma z'amm
        STS=Fürstenfeld;Großvater;Irgendwann bleib i dann dort;Gö, du bleibst heut Nacht bei mir
        Opus=Live Is Life
        Georg Danzer=Jö schau;Lass mi amoi no d'Sunn aufgeh' segn;Weiße Pferde
        Nena=99 Luftballons;Nur geträumt;Leuchtturm;Irgendwie, irgendwo, irgendwann
        Herbert Grönemeyer=Männer;Mensch;Bochum;Flugzeuge im Bauch;Alkohol;Der Weg
        Udo Jürgens=Griechischer Wein;Ich war noch niemals in New York;Aber bitte mit Sahne;Mit 66 Jahren;Merci, Chérie
        Helene Fischer=Atemlos durch die Nacht;Herzbeben;Achterbahn
        Andreas Gabalier=Hulapalu;I sing a Liad für di;Amoi seg' ma uns wieder
        Scooter=How Much Is the Fish?;Hyper Hyper;Maria;Nessaja;Weekend!;The Logical Song
        Backstreet Boys=I Want It That Way;Everybody;As Long as You Love Me;Larger Than Life;Quit Playing Games
        Spice Girls=Wannabe;Spice Up Your Life;Stop;2 Become 1;Viva Forever
        Black Eyed Peas=I Gotta Feeling;Where Is the Love?;Pump It;Boom Boom Pow;My Humps;Let's Get It Started;The Time;Don't Phunk with My Heart
        OutKast=Hey Ya!;Ms. Jackson;The Way You Move;Roses
        Gorillaz=Feel Good Inc.;Clint Eastwood;On Melancholy Hill;DARE
        Robbie Williams=Angels;Feel;Rock DJ;Let Me Entertain You;Supreme;Candy;She's the One
        Whitney Houston=I Will Always Love You;I Wanna Dance with Somebody;How Will I Know;Greatest Love of All;I Have Nothing
        Mariah Carey=All I Want for Christmas Is You;Without You;Hero;We Belong Together;Fantasy
        Prince=Purple Rain;Kiss;When Doves Cry;1999;Raspberry Beret
        David Bowie=Heroes;Space Oddity;Let's Dance;Starman;Life on Mars?;Changes
        The Rolling Stones=Satisfaction;Paint It Black;Angie;Start Me Up;Sympathy for the Devil;Gimme Shelter;Wild Horses
        Pink Floyd=Another Brick in the Wall;Wish You Were Here;Comfortably Numb;Money;Time
        Bob Marley & The Wailers=No Woman No Cry;Could You Be Loved;One Love;Is This Love;Buffalo Soldier;Three Little Birds;I Shot the Sheriff;Jamming;Redemption Song
        U2=With or Without You;One;Beautiful Day;Sunday Bloody Sunday;Where the Streets Have No Name
        The Police=Every Breath You Take;Roxanne;Message in a Bottle
        Toto=Africa;Hold the Line;Rosanna
        a-ha=Take On Me;The Sun Always Shines on T.V.;Hunting High and Low
        Eurythmics=Sweet Dreams;There Must Be an Angel;Here Comes the Rain Again
        Bee Gees=Stayin' Alive;How Deep Is Your Love;Night Fever;Tragedy;You Should Be Dancing
        Boney M.=Rasputin;Daddy Cool;Rivers of Babylon;Sunny;Ma Baker
        Modern Talking=You're My Heart, You're My Soul;Cheri, Cheri Lady;Brother Louie;You Can Win If You Want
        Snap!=Rhythm Is a Dancer;The Power
        Culture Beat=Mr. Vain
        Eiffel 65=Blue;Move Your Body
        Usher=Yeah!;DJ Got Us Fallin' in Love;Burn;OMG;U Remind Me
        Alicia Keys=Fallin';No One;If I Ain't Got You;Girl on Fire
        P!nk=Just Give Me a Reason;So What;Get the Party Started;Raise Your Glass;Try;Who Knew;Family Portrait
        Avril Lavigne=Complicated;Sk8er Boi;Girlfriend;I'm with You
        Kesha=Tik Tok;Die Young;We R Who We R;Timber
        Pitbull=Give Me Everything;Timber;Hotel Room Service;I Know You Want Me;Fireball
        Maroon 5=Sugar;This Love;Moves Like Jagger;She Will Be Loved;Girls Like You;Payphone;Animals
        OneRepublic=Counting Stars;Apologize;Secrets;Love Runs Out
        Imagine Dragons=Radioactive;Believer;Demons;Thunder;Enemy
        Miley Cyrus=Wrecking Ball;Flowers;Party in the U.S.A.;We Can't Stop
        Post Malone=Rockstar;Circles;Sunflower;Congratulations
        Wham!=Last Christmas;Wake Me Up Before You Go-Go
        George Michael=Careless Whisper;Faith;Freedom! '90
        Cyndi Lauper=Girls Just Want to Have Fun;Time After Time
        Bonnie Tyler=Total Eclipse of the Heart;Holding Out for a Hero
        Survivor=Eye of the Tiger
        Europe=The Final Countdown
        Journey=Don't Stop Believin'
        Bryan Adams=Summer of '69;Heaven;Everything I Do
        Tina Turner=The Best;What's Love Got to Do with It;Private Dancer
        Oasis=Wonderwall;Don't Look Back in Anger
        The White Stripes=Seven Nation Army
        Rick Astley=Never Gonna Give You Up
        Haddaway=What Is Love
        Vengaboys=Boom, Boom, Boom, Boom!!;We Like to Party!;We're Going to Ibiza
        Aqua=Barbie Girl;Doctor Jones
        Lou Bega=Mambo No. 5
        Luis Fonsi=Despacito
        PSY=Gangnam Style
        Gloria Gaynor=I Will Survive
        Village People=Y.M.C.A.;In the Navy;Macho Man
        Coolio=Gangsta's Paradise
        Nelly=Hot in Herre;Dilemma;Ride wit Me
        Sean Paul=Temperature;Get Busy;Gimme the Light;No Lie
        Akon=Lonely;Smack That;Right Now
        Flo Rida=Low;Whistle;Right Round;Good Feeling
        LMFAO=Party Rock Anthem;Sexy and I Know It
        Gnarls Barkley=Crazy
        Gotye=Somebody That I Used to Know
        Carly Rae Jepsen=Call Me Maybe
        Hozier=Take Me to Church
        Lewis Capaldi=Someone You Loved
        Sia=Chandelier;Cheap Thrills;Unstoppable
        Alan Walker=Faded;Alone
        Tokio Hotel=Durch den Monsun
        Xavier Naidoo=Dieser Weg;Sie sieht mich nicht
        Mark Forster=Chöre;Au revoir;Sowieso
        Andreas Bourani=Auf uns
        Kraftwerk=Das Model;Autobahn
        Alphaville=Forever Young;Big in Japan
        Scorpions=Wind of Change;Rock You Like a Hurricane;Still Loving You
        DJ Ötzi=Hey Baby;Ein Stern
        RAF Camora=Primo;500 PS;Ohne mein Team
    """.trim().lines().associate { it.trim().substringBefore('=') to it.substringAfter('=').split(';') }

    val artists: List<String> get() = table.keys.toList()

    private val titles: Map<String, List<Pair<String, String>>> by lazy { table.flatMap { (artist, songs) -> songs.map { short(it) to (artist to it) } }.groupBy({ it.first }, { it.second }) }

    /** Only what is heard of a name: "Sweet Child O’ Mine" and "sweet child o mine" are the same. */
    internal fun short(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).filter(Char::isLetterOrDigit).removePrefix("the").ifEmpty { text.lowercase() }

    /** Whether [title] stands in the list, whatever a count says. */
    fun has(artist: String, title: String): Boolean = titles[short(title)].orEmpty().any { short(it.first) == short(artist) }

    private val Number = Regex("^(?:\\d{1,3}\\s*[._)\\-]+\\s*|0\\d\\s+)(?=\\S)")
    private val Ending = Regex("\\.(mp3|flac|m4a|wav|ogg|wma|aac|opus)$", RegexOption.IGNORE_CASE)
    private val Junk = Regex("[\\\\/|_#@]|www|https?:|\\bkbps\\b|\\btrack\\s*\\d+|official|lyrics?|karaoke|\\bcover\\b|\\bremix\\b|\\bmix\\b|medley|\\bhq\\b|\\bhd\\b|^\\d+$|\\b(?:19|20)\\d\\d\\b", RegexOption.IGNORE_CASE)

    /** "01 - Queen - Bohemian Rhapsody.mp3" is a song of its own name by its own singer. */
    private fun tidy(song: QuizSong): QuizSong {
        var title = song.title.trim().replace(Ending, "").replace('_', ' ')
        // "99 Luftballons" keeps its number, "07 - " goes.
        title = title.replace(Number, "")
        var artist = song.artist.trim()
        val parts = title.split(Regex("\\s+[-–—]\\s+")).filter(String::isNotBlank)
        if (parts.size >= 2) {
            val own = short(artist)
            when {
                artist.isBlank() -> { artist = parts[0]; title = parts[1] }
                short(parts[0]).let { it == own || own.isNotEmpty() && it in own } -> title = parts[1]
                short(parts[1]) == own -> title = parts[0]
            }
        }
        return song.copy(title = QuizSongs.plain(title), artist = artist)
    }

    /** What nearly everybody knows of [found], under its proper name, every song once. */
    fun known(found: List<QuizSong>): List<QuizSong> {
        val tidied = found.map(::tidy)
        val famous = tidied.mapNotNull { song ->
            val who = short(song.artist)
            if (Junk.containsMatchIn(song.title.replace(Regex("\\b(1999|1985)\\b"), ""))) return@mapNotNull null
            val bare = song.title.replace(Regex("\\s*[(\\[].*"), "")
            (titles[short(song.title)].orEmpty() + titles[short(bare)].orEmpty()).firstOrNull { (artist, _) -> short(artist).let { it == who || who.isNotEmpty() && it.length > 2 && it in who } }
                ?.let { (artist, title) -> song.copy(title = title, artist = artist) }
        }
        // By somebody everybody knows, and on so many albums that it must be one of the big ones.
        val stars = artists.associateBy(::short)
        val often = tidied.filter { short(it.artist) in stars && it.album.isNotBlank() && it.title.length in 2..40 && !Junk.containsMatchIn(it.title) && "(" !in it.title }
            .groupBy { short(it.artist) + "|" + short(it.title) }.values.filter { same -> same.map { short(it.album) }.distinct().size >= 3 }
            .map { same -> same.first().let { it.copy(artist = stars.getValue(short(it.artist))) } }
        return (famous + often).distinctBy { short(it.artist) + "|" + short(it.title) }
    }
}
