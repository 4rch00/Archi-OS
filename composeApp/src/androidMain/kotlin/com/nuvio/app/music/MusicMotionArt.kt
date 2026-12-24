package com.nuvio.app.music

import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.ConnectivityManager
import android.view.LayoutInflater
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.app.R
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** The looping animated cover of an album: a tall one (3:4), which suits the player, and a square one. */
internal data class MotionArt(val tall: String?, val square: String?) {
    val best: String? get() = tall ?: square
}

/**
 * Finds an album's animated cover. The album is matched through the public iTunes search, and its web page on Apple
 * Music is read for the looping video links it carries. It needs no account or key. It is unofficial, so the page can
 * change; when it does the lookup finds nothing and the still cover stays. What was found, or not found, is kept on
 * the phone so a song seen before asks nothing again.
 */
internal object MusicMotionArtLookup {
    private const val PREFS_NAME = "nuvio_music_motion_art"
    private const val FOUND_FOR_MS = 30L * 24 * 60 * 60 * 1000
    private const val MISSING_FOR_MS = 12L * 60 * 60 * 1000
    private const val MAX_ENTRIES = 3000
    private const val MAX_PAGE_BYTES = 3_000_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    private val memory = ConcurrentHashMap<String, Pair<MotionArt?, Long>>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun normal(text: String): String =
        text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    /** The title without "(feat. ...)", "- Remix" and the like, which is how the catalogue names the plain track. */
    private fun baseTitle(title: String): String =
        title.substringBefore(" (").substringBefore(" [").substringBefore(" - ").trim()

    private fun keyOf(song: Song): String =
        listOf(baseTitle(song.title), song.artist, song.albumName.orEmpty()).joinToString("|") { normal(it) }

    suspend fun find(context: Context, song: Song): MotionArt? = withContext(Dispatchers.IO) {
        if (song.title.isBlank() || song.artist.isBlank()) return@withContext null
        val key = keyOf(song)
        val now = System.currentTimeMillis()
        memory[key]?.let { (art, at) ->
            if (now - at < (if (art != null) FOUND_FOR_MS else MISSING_FOR_MS)) return@withContext art
        }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(key, null)?.let { saved ->
            val parts = saved.split('\t')
            val at = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val tall = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
            val square = parts.getOrNull(2)?.takeIf { it.isNotBlank() }
            val art = if (tall != null || square != null) MotionArt(tall, square) else null
            if (now - at < (if (art != null) FOUND_FOR_MS else MISSING_FOR_MS)) {
                memory[key] = art to at
                return@withContext art
            }
        }
        val art = runCatching { lookup(song) }.getOrNull()
        memory[key] = art to now
        runCatching {
            if (prefs.all.size > MAX_ENTRIES) prefs.edit().clear().apply()
            prefs.edit().putString(key, "$now\t${art?.tall.orEmpty()}\t${art?.square.orEmpty()}").apply()
        }
        art
    }

    private fun lookup(song: Song): MotionArt? {
        val albumUrl = albumPageFor(song) ?: return null
        val html = get(albumUrl) ?: return null
        val marker = html.indexOf("serialized-server-data")
        if (marker < 0) return null
        val open = html.indexOf('>', marker)
        val close = html.indexOf("</script>", open)
        if (open < 0 || close < 0) return null
        val json = html.substring(open + 1, close)
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: runCatching { JSONArray(json) }.getOrNull()
            ?: return null
        val tall = findVideo(root, "motionDetailTall")
        val square = findVideo(root, "motionDetailSquare")
        return if (tall == null && square == null) null else MotionArt(tall, square)
    }

    /** The first "video" link under a key of this name, anywhere in the page's data. */
    private fun findVideo(node: Any?, key: String, depth: Int = 0): String? {
        if (depth > 24) return null
        when (node) {
            is JSONObject -> {
                val hit = node.optJSONObject(key)
                val video = hit?.optString("video")?.takeIf { it.startsWith("https://") && it.contains(".m3u8") }
                if (video != null) return video
                val names = node.keys()
                while (names.hasNext()) {
                    findVideo(node.opt(names.next()), key, depth + 1)?.let { return it }
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                findVideo(node.opt(i), key, depth + 1)?.let { return it }
            }
        }
        return null
    }

    /** The album's page address, from the best match of the song in the public search. */
    private fun albumPageFor(song: Song): String? {
        val artistWanted = normal(song.artist.substringBefore(',').substringBefore('&').substringBefore(" feat"))
        val titleWanted = normal(baseTitle(song.title))
        val albumWanted = song.albumName?.let { normal(it) }.orEmpty()
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", "${baseTitle(song.title)} ${song.artist.substringBefore(',')}")
            .addQueryParameter("media", "music")
            .addQueryParameter("entity", "song")
            .addQueryParameter("limit", "8")
            .addQueryParameter("country", "us")
            .build()
            .toString()
        val results = JSONObject(get(url) ?: return null).optJSONArray("results") ?: return null
        var best: String? = null
        var bestScore = 0
        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val name = normal(r.optString("trackName"))
            val artist = normal(r.optString("artistName"))
            val album = normal(r.optString("collectionName"))
            val link = r.optString("collectionViewUrl").takeIf { it.startsWith("https://music.apple.com/") } ?: continue
            var score = 0
            if (name == titleWanted) score += 4 else if (name.contains(titleWanted) || titleWanted.contains(name)) score += 1
            if (artistWanted.isNotEmpty() && (artist.contains(artistWanted) || artistWanted.contains(artist))) score += 3
            if (albumWanted.isNotEmpty() && album == albumWanted) score += 3
            if (score > bestScore) {
                bestScore = score
                best = link
            }
        }
        // a title and an artist that both agree; anything less would put someone else's cover on the song
        return if (bestScore >= 7 || (bestScore >= 6 && albumWanted.isEmpty())) best?.substringBefore('?') else null
    }

    private fun get(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            val source = body.source()
            source.request(MAX_PAGE_BYTES)
            return source.buffer.clone().readUtf8()
        }
    }
}

private fun unmetered(context: Context): Boolean = runCatching {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    manager != null && !manager.isActiveNetworkMetered
}.getOrDefault(false)

/**
 * The song's animated album cover drawn over its still cover in the player, muted and looping, and faded in once its
 * first picture is up. It waits a moment after a song starts so skipping through songs asks for nothing, and it plays
 * on an unmetered connection only. Nothing is drawn when the album has no animated cover.
 */
@Composable
internal fun MusicMotionArtBackdrop(song: Song?, enabled: Boolean, modifier: Modifier = Modifier) {
    if (song == null || !enabled) return
    val context = LocalContext.current
    val dataSaver by MusicSettings.dataSaverActive.collectAsState()
    if (dataSaver || !unmetered(context)) return

    var art by remember(song.videoId) { mutableStateOf<MotionArt?>(null) }
    LaunchedEffect(song.videoId) {
        art = null
        delay(900L)
        art = MusicMotionArtLookup.find(context, song)
    }
    val url = art?.best ?: return

    var hasFrame by remember(url) { mutableStateOf(false) }
    val exo = remember(url) {
        val selector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setMaxVideoSize(1440, 1920)
                    .setMaxVideoBitrate(8_000_000)
                    .clearViewportSizeConstraints()
            )
        }
        ExoPlayer.Builder(context.applicationContext)
            .setTrackSelector(selector)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        hasFrame = true
                    }
                })
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
    }
    DisposableEffect(exo) { onDispose { exo.release() } }
    // it stops with the app in the background
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { exo.playWhenReady = false }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { exo.playWhenReady = true }

    val fade by animateFloatAsState(
        targetValue = if (hasFrame) 1f else 0f,
        animationSpec = tween(1100, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "motionArtFade"
    )
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            (LayoutInflater.from(ctx).inflate(R.layout.view_music_video_player, null) as PlayerView).apply {
                setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                isClickable = false
                isFocusable = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                player = exo
            }
        },
        update = { view ->
            if (view.player !== exo) view.player = exo
            view.alpha = fade
        },
        onRelease = { view -> view.player = null }
    )
}
