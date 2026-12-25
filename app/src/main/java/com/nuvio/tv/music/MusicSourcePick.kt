package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import com.nuvio.tv.R
import com.nuvio.tv.core.util.withAppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One source a song can be played from. */
data class MusicStreamProvider(val id: String, val label: String)

/** The ids [MusicStreamProvider] uses. An addon's id carries its configuration id after the prefix. */
internal object MusicProviderIds {
    const val YOUTUBE = "youtube"
    const val YOUTUBE_LABEL = "YouTube"
    private const val ADDON_PREFIX = "addon:"

    fun addon(configId: String): String = ADDON_PREFIX + configId

    /** The addon configuration id inside a provider id, or null when it is not an addon's. */
    fun addonConfigId(providerId: String): String? =
        providerId.takeIf { it.startsWith(ADDON_PREFIX) }?.removePrefix(ADDON_PREFIX)?.takeIf { it.isNotEmpty() }
}

/** What the source list needs to know about one addon. */
internal data class ProviderAddon(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val requiresLossless: Boolean
)

/**
 * The sources a song can be switched between: YouTube, then the addons that are on. Empty for the listener's own files
 * and when there is only one, since there is nothing to switch to.
 */
internal fun streamProviderOptions(videoId: String, isLocal: Boolean, addons: List<ProviderAddon>): List<MusicStreamProvider> {
    if (isLocal || videoId.isBlank()) return emptyList()
    if (listOf("local:", "webdav:", "navidrome:").any(videoId::startsWith)) return emptyList()
    val options = listOf(MusicStreamProvider(MusicProviderIds.YOUTUBE, MusicProviderIds.YOUTUBE_LABEL)) +
        addons.filter { it.enabled }.map { MusicStreamProvider(MusicProviderIds.addon(it.id), it.name) }
    return if (options.size >= 2) options else emptyList()
}

/** Whether a remembered pick can be tried now. */
internal enum class PickState {
    READY,

    /** The addon is switched off: keep the pick, but play from the usual source for now. */
    PAUSED,

    /** The addon was removed; forget the pick. */
    GONE
}

internal fun pickState(providerId: String, addons: List<ProviderAddon>): PickState {
    if (providerId == MusicProviderIds.YOUTUBE) return PickState.READY
    val addon = MusicProviderIds.addonConfigId(providerId)?.let { id -> addons.firstOrNull { it.id == id } }
    return when {
        addon == null -> PickState.GONE
        !addon.enabled -> PickState.PAUSED
        else -> PickState.READY
    }
}

/** The sources to try, in order: the pick, then the other lossless addons. YouTube is the last stop and not listed. */
internal fun pickChain(picked: String, addons: List<ProviderAddon>): List<String> {
    if (picked == MusicProviderIds.YOUTUBE) return listOf(picked)
    return (listOf(picked) + addons.filter { it.enabled && it.requiresLossless }.map { MusicProviderIds.addon(it.id) }).distinct()
}

/**
 * The source the listener picked to play from. It stays for the songs after it, until another is picked; a song it has
 * nothing for plays from the usual source and says so.
 */
internal object MusicSourcePick {
    private const val TAG = "MusicSourcePick"
    private const val PREFS = "music_source_pick"
    private const val KEY = "picked"

    /** How long a source other than the pick is waited for once the pick has missed. */
    private const val FALLBACK_WAIT_MS = 15_000L

    private var prefs: SharedPreferences? = null
    private var app: Context? = null
    private val _picked = MutableStateFlow<String?>(null)
    val picked: StateFlow<String?> = _picked.asStateFlow()

    /** The song a miss was last told for, so it is told once. */
    private var toldFor: String? = null

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        app = context.applicationContext
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _picked.value = prefs?.getString(KEY, null)
    }

    private fun addons() =
        MusicAddonRegistry.configs.value.map { ProviderAddon(it.id, it.name.ifBlank { it.id }, it.enabled, it.requiresLossless) }

    fun optionsFor(song: Song): List<MusicStreamProvider> = streamProviderOptions(
        videoId = song.videoId,
        isLocal = song.localUri != null || MusicDownloads.isDownloaded(song.videoId),
        addons = addons()
    )

    /** Remembers the choice; null goes back to choosing by itself. */
    fun pick(videoId: String, providerId: String?) {
        toldFor = null
        _picked.value = providerId
        prefs?.edit()?.apply { if (providerId == null) remove(KEY) else putString(KEY, providerId) }?.apply()
        if (providerId != null) MusicSourceProbe.forget(videoId, providerId)
    }

    /** Starts looking [song] up on each addon, for the marks next to the sources. */
    fun check(song: Song) {
        optionsFor(song).filter { it.id != MusicProviderIds.YOUTUBE }.forEach { lookup(song, it.id) }
    }

    private fun lookup(song: Song, providerId: String) = MusicSourceProbe.lookup(song.videoId, providerId) {
        withContext(Dispatchers.IO) { from(providerId, song) }
    }

    /** The stream [song] plays from by the listener's choice, or null when the usual lookup is to be used. */
    suspend fun resolve(song: Song): ResolvedMusicStream? {
        val pick = _picked.value ?: return null
        val addons = addons()
        when (pickState(pick, addons)) {
            PickState.GONE -> {
                pick(song.videoId, null)
                return null
            }
            PickState.PAUSED -> return null
            PickState.READY -> Unit
        }
        // Every source is asked at once and read in order, so a miss costs no more than the slowest answer needed.
        val pending = pickChain(pick, addons).map { id -> id to if (id == MusicProviderIds.YOUTUBE) null else lookup(song, id) }
        for ((id, lookup) in pending) {
            val found = try {
                when {
                    lookup == null -> withContext(Dispatchers.IO) { from(id, song) }
                    id == pick -> lookup.await()
                    else -> withTimeoutOrNull(FALLBACK_WAIT_MS) { lookup.await() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                Log.w(TAG, "$id failed for ${song.videoId}: ${failed.javaClass.simpleName}")
                null
            }
            if (found != null) {
                if (id != pick) tell(song, pick, labelOf(id, addons))
                return found
            }
        }
        if (pick != MusicProviderIds.YOUTUBE || MusicAddonRegistry.isAddonTrack(song.videoId)) tell(song, pick, null)
        return null
    }

    private fun labelOf(id: String, addons: List<ProviderAddon>) =
        if (id == MusicProviderIds.YOUTUBE) MusicProviderIds.YOUTUBE_LABEL
        else addons.firstOrNull { MusicProviderIds.addon(it.id) == id }?.name ?: id

    private suspend fun tell(song: Song, pick: String, playedFrom: String?) {
        val context = app ?: return
        if (toldFor == song.videoId) return
        toldFor = song.videoId
        val label = labelOf(pick, addons())
        val text = context.withAppLocale().let {
            if (playedFrom != null) it.getString(R.string.music_source_switched, label, playedFrom)
            else it.getString(R.string.music_source_missed, label)
        }
        withContext(Dispatchers.Main) { Toast.makeText(context, text, Toast.LENGTH_LONG).show() }
    }

    private suspend fun from(providerId: String, song: Song): ResolvedMusicStream? {
        val videoId = song.videoId
        if (providerId == MusicProviderIds.YOUTUBE) {
            if (!MusicAddonRegistry.isAddonTrack(videoId)) return MusicStreamResolver.resolve(videoId)
            // YouTube does not know an addon's id: its copy is found by title and artist and plays under the song's own.
            val copy = YtMusicRepository.songOnYouTube(song) ?: return null
            // asked anew: a link kept from before may be the one the player was just refused
            MusicStreamResolver.forget(copy.videoId)
            return MusicStreamResolver.resolve(copy.videoId)
                .copy(videoId = videoId, sourceName = MusicProviderIds.YOUTUBE_LABEL)
        }
        val configId = MusicProviderIds.addonConfigId(providerId) ?: return null
        // The addon the song came from is asked for that very track, not searched for one like it.
        val stream = if (MusicAddonRegistry.configOf(videoId)?.id == configId) {
            MusicAddonRegistry.resolveStream(videoId, ignoreOutputCheck = true).getOrNull()
        } else {
            MusicAddonRegistry.substitute(song, onlyConfigId = configId)
        } ?: return null
        return ResolvedMusicStream(
            videoId = videoId,
            url = stream.url,
            mimeType = stream.resolvedMimeType(),
            sourceName = stream.sourceName
        )
    }
}
