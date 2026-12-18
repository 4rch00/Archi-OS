package com.nuvio.app.youtube.account

import com.nuvio.app.music.MusicAccountPlaylist
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.ShelfLayout
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.innertube.a
import com.nuvio.app.youtube.innertube.o
import com.nuvio.app.youtube.innertube.s
import com.nuvio.app.youtube.innertube.ytText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Where `MusicAccountRepository.groupSongs(key)` should look for a shelf card's tracks.
 * Mirrors Android's `groupItems` map (which stores the [`MediaItem`] backing each key and asks
 * MediaServiceCore's content service to open it).
 */
internal sealed interface YouTubeGroupSource {
    data class Playlist(val playlistId: String) : YouTubeGroupSource
    data class Browse(val browseId: String, val params: String? = null) : YouTubeGroupSource
    data class Continuation(val token: String) : YouTubeGroupSource
    data object Unavailable : YouTubeGroupSource
}

internal data class YouTubeTvItem(
    val title: String,
    val subtitle: String = "",
    val thumbnailUrl: String? = null,
    val videoId: String? = null,
    val playlistId: String? = null,
    val channelId: String? = null,
    val browseId: String? = null,
    val browseParams: String? = null,
    val continuationToken: String? = null,
    val durationText: String? = null,
    val isVideo: Boolean = false,
    val contentType: String? = null,
    val contentId: String? = null,
)

internal data class YouTubeTvPage(
    val items: List<YouTubeTvItem>,
    val continuation: String?,
)

internal data class YouTubeTvShelfPage(
    val shelves: List<HomeShelf>,
    val continuation: String?,
)

internal fun normalizePlaylistId(id: String): String =
    if (id.startsWith("VL") && id.length > 2) id.removePrefix("VL") else id

private const val TILE_VIDEO = "TILE_CONTENT_TYPE_VIDEO"
private const val TILE_PLAYLIST = "TILE_CONTENT_TYPE_PLAYLIST"
private const val TILE_CHANNEL = "TILE_CONTENT_TYPE_CHANNEL"

internal fun YouTubeTvItem.toShelfItem(
    registerGroup: (String, YouTubeGroupSource) -> Unit,
): ShelfItem? {
    val label = title.takeIf { it.isNotBlank() } ?: return null
    val id = videoId?.takeIf { it.isNotBlank() }
    val browseKey = if (id != null) {
        null
    } else {
        val playlist = accountPlaylistId()
        if (playlist != null) {
            val key = "account:playlist:$playlist"
            registerGroup(key, YouTubeGroupSource.Playlist(playlist))
            key
        } else {
            val continuation = continuationToken?.takeIf { it.isNotBlank() }
            val groupId = browseId?.takeIf { it.isNotBlank() }
                ?: channelId?.takeIf { it.isNotBlank() }
            when {
                continuation != null -> {
                    val key = "account:group:$continuation"
                    registerGroup(key, YouTubeGroupSource.Continuation(continuation))
                    key
                }
                groupId != null -> {
                    val key = "account:group:$groupId"
                    registerGroup(key, YouTubeGroupSource.Browse(groupId, browseParams))
                    key
                }
                else -> {
                    val key = "account:group:$label"
                    registerGroup(key, YouTubeGroupSource.Unavailable)
                    key
                }
            }
        }
    }
    return ShelfItem(
        title = label,
        subtitle = subtitle.trim(),
        thumbnailUrl = thumbnailUrl,
        videoId = id,
        browseId = browseKey,
        isVideo = isVideo,
    )
}

internal fun YouTubeTvItem.toSong(): Song? {
    val id = videoId?.takeIf { it.isNotBlank() } ?: return null
    val label = title.takeIf { it.isNotBlank() } ?: return null
    val byline = subtitle.substringBefore(" • ").trim().ifBlank { subtitle.trim() }
    return Song(
        videoId = id,
        title = label,
        artist = byline,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText?.takeIf { it.isNotBlank() },
        artistId = channelId?.takeIf { it.isNotBlank() },
        isVideo = isVideo,
    )
}

internal fun YouTubeTvItem.accountPlaylistId(): String? {
    playlistId?.takeIf { it.isNotBlank() }?.let { return normalizePlaylistId(it) }
    val browse = browseId?.takeIf { it.isNotBlank() }
    if (browse != null && browse.startsWith("VL") && browse.length > 2) {
        return normalizePlaylistId(browse.removePrefix("VL"))
    }
    val content = contentId?.takeIf { it.isNotBlank() }
    if (content != null) {
        val looksLikePlaylist = contentType == TILE_PLAYLIST ||
            content.startsWith("VL") ||
            content.startsWith("PL") ||
            content.startsWith("OLAK5uy_")
        if (looksLikePlaylist) return normalizePlaylistId(content)
    }
    return null
}

internal fun YouTubeTvItem.toMusicAccountPlaylist(): MusicAccountPlaylist? {
    val id = accountPlaylistId()?.takeIf { it.isNotBlank() } ?: return null
    val label = title.takeIf { it.isNotBlank() } ?: return null
    if (label.contains("liked", ignoreCase = true)) return null
    return MusicAccountPlaylist(
        id = id,
        title = label,
        thumbnailUrl = thumbnailUrl,
        count = null,
    )
}

/**
 * Parses the JSON returned by MediaServiceCore's TV (`TVHTML5`) InnerTube requests into the
 * shared Music models. The TV client renders Music shelves with `shelfRenderer` +
 * `horizontalListRenderer`/`expandedShelfContentsRenderer`/`gridRenderer` and items as
 * `tileRenderer`, `tvMusicVideoRenderer`, `videoRenderer`-family or lockup renderers, unlike
 * the WEB_REMIX shapes the anonymous Music engine parses — so this parser mirrors the
 * `TileItem`/`VideoItem`/`MusicItem`/`RadioItem`/`PlaylistItem`/`ChannelItem` field mapping in
 * `MediaServiceCore`'s `CommonHelper`/`WrapperMediaItem`.
 */
internal object YouTubeTvMusicParser {

    private val VIDEO_RENDERERS = listOf(
        "videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "pivotVideoRenderer",
        "reelItemRenderer", "playlistVideoRenderer",
    )
    private val RADIO_RENDERERS = listOf(
        "gridRadioRenderer", "pivotRadioRenderer", "compactRadioRenderer",
    )
    private val PLAYLIST_RENDERERS = listOf(
        "gridPlaylistRenderer", "pivotPlaylistRenderer", "compactPlaylistRenderer", "playlistRenderer",
    )
    private val CHANNEL_RENDERERS = listOf(
        "gridChannelRenderer", "pivotChannelRenderer", "compactChannelRenderer",
    )

    // ---- Public parsing entry points ---------------------------------------------------

    /** First page of a TV browse page such as `FEtopics_music`. */
    fun parseHomeShelves(
        root: JsonObject,
        registerGroup: (String, YouTubeGroupSource) -> Unit,
    ): YouTubeTvShelfPage {
        val content = tvSurfaceContent(root)
        val sectionList = content?.o("sectionListRenderer")
        val shelves = mutableListOf<HomeShelf>()
        sectionList?.a("contents")?.forEach { section ->
            val sectionObject = section as? JsonObject ?: return@forEach
            sectionObject.o("shelfRenderer")?.let { shelf ->
                parseShelfRenderer(shelf, registerGroup)?.let { shelves += it }
            }
            sectionObject.o("richSectionRenderer")?.let { rich ->
                parseRichSection(rich, registerGroup)?.let { shelves += it }
            }
        }
        if (shelves.isEmpty()) {
            content?.o("gridRenderer")?.let { grid ->
                val items = itemsFromArray(grid.a("items")).mapNotNull { it.toShelfItem(registerGroup) }
                if (items.isNotEmpty()) shelves += buildShelf("Music", items)
            }
        }
        val next = continuationFromList(sectionList?.a("continuations"))
            ?: continuationFromList(content?.o("gridRenderer")?.a("continuations"))
        return YouTubeTvShelfPage(shelves, next)
    }

    /** Subsequent pages of `FEtopics_music` (TV `sectionListContinuation` responses). */
    fun parseHomeContinuation(
        root: JsonObject,
        registerGroup: (String, YouTubeGroupSource) -> Unit,
    ): YouTubeTvShelfPage {
        val cc = root.o("continuationContents")
        val sectionList = cc?.o("sectionListContinuation")
            ?: cc?.o("tvSurfaceContentContinuation")?.o("content")?.o("sectionListRenderer")
        if (sectionList != null) {
            val shelves = mutableListOf<HomeShelf>()
            sectionList.a("contents")?.forEach { section ->
                val sectionObject = section as? JsonObject ?: return@forEach
                sectionObject.o("shelfRenderer")?.let { shelf ->
                    parseShelfRenderer(shelf, registerGroup)?.let { shelves += it }
                }
                sectionObject.o("richSectionRenderer")?.let { rich ->
                    parseRichSection(rich, registerGroup)?.let { shelves += it }
                }
            }
            val next = continuationFromList(sectionList.a("continuations"))
            return YouTubeTvShelfPage(shelves, next)
        }
        return YouTubeTvShelfPage(emptyList(), null)
    }

    /**
     * Root items of a TV browse page, matching `BrowseResultTV.getItems()` priority:
     * `gridRenderer.items`, then the playlist's two-column `playlistVideoListRenderer`, then the
     * first shelf's items. Used for playlist pages and the `FEplaylist_aggregation` feed.
     */
    fun parseRootItemsPage(root: JsonObject): YouTubeTvPage {
        val content = tvSurfaceContent(root)
        if (content != null) {
            content.o("gridRenderer")?.let { grid ->
                val raw = grid.a("items") ?: grid.a("contents")
                return YouTubeTvPage(
                    items = itemsFromArray(raw),
                    continuation = continuationFromList(grid.a("continuations")) ?: tokenFromLastItem(raw),
                )
            }
            content.o("twoColumnRenderer")?.let { twoColumn ->
                val list = twoColumn.o("rightColumn").o("playlistVideoListRenderer")
                if (list != null) {
                    val raw = list.a("contents")
                    return YouTubeTvPage(
                        items = itemsFromArray(raw),
                        continuation = continuationFromList(list.a("continuations")) ?: tokenFromLastItem(raw),
                    )
                }
            }
            content.o("sectionListRenderer")?.let { sectionList ->
                val firstShelf = sectionList.a("contents").orEmpty()
                    .firstNotNullOfOrNull { (it as? JsonObject)?.o("shelfRenderer") }
                val items = if (firstShelf != null) {
                    shelfRawItems(firstShelf).mapNotNull(::parseItemWrapper)
                } else {
                    sectionList.a("contents").orEmpty().flatMap { sectionTvItems(it) }
                }
                val next = continuationFromList(sectionList.a("continuations"))
                    ?: firstShelf?.let(::shelfContinuation)
                return YouTubeTvPage(items, next)
            }
        }
        if (root.o("continuationContents") != null) return parseContinuationPage(root)
        return YouTubeTvPage(emptyList(), null)
    }

    /** Items of a TV browse page (channel grid, section lists flattened, playlists feed). */
    fun parseItemsPage(root: JsonObject): YouTubeTvPage {
        val content = tvSurfaceContent(root)
        if (content != null) {
            content.o("gridRenderer")?.let { grid ->
                val raw = grid.a("items") ?: grid.a("contents")
                return YouTubeTvPage(
                    items = itemsFromArray(raw),
                    continuation = continuationFromList(grid.a("continuations")) ?: tokenFromLastItem(raw),
                )
            }
            content.o("twoColumnRenderer")?.let { twoColumn ->
                val list = twoColumn.o("rightColumn").o("playlistVideoListRenderer")
                if (list != null) {
                    val raw = list.a("contents")
                    return YouTubeTvPage(
                        items = itemsFromArray(raw),
                        continuation = continuationFromList(list.a("continuations")) ?: tokenFromLastItem(raw),
                    )
                }
            }
            content.o("sectionListRenderer")?.let { sectionList ->
                val items = sectionList.a("contents").orEmpty().flatMap { sectionTvItems(it) }
                val next = continuationFromList(sectionList.a("continuations"))
                    ?: firstShelfContinuation(sectionList)
                return YouTubeTvPage(items, next)
            }
        }
        if (root.o("continuationContents") != null) return parseContinuationPage(root)
        return YouTubeTvPage(emptyList(), null)
    }

    /**
     * First non-empty shelf of a TV channel/artist page, which is what Android's
     * `getChannelAsGrid` -> `getChannelVideosTV` opens for a channel shelf card.
     */
    fun parseGroupBrowsePage(root: JsonObject): YouTubeTvPage {
        val content = tvSurfaceContent(root)
        val sectionList = content?.o("sectionListRenderer")
        sectionList?.a("contents")?.forEach { section ->
            val shelf = (section as? JsonObject)?.o("shelfRenderer") ?: return@forEach
            val items = shelfRawItems(shelf).mapNotNull { parseItemWrapper(it) }
            if (items.isNotEmpty()) {
                return YouTubeTvPage(items, shelfContinuation(shelf))
            }
        }
        return parseItemsPage(root)
    }

    /** Any TV continuation response (`continuationContents.*`). */
    fun parseContinuationPage(root: JsonObject): YouTubeTvPage {
        val cc = root.o("continuationContents")
        if (cc == null) return parseItemsPage(root)

        // Grid-like continuation wrappers (horizontal, grid, playlist video list, TV grid).
        for (key in listOf("gridContinuation", "horizontalListContinuation", "playlistVideoListContinuation")) {
            val wrapper = cc.o(key) ?: continue
            val raw = wrapper.a("items") ?: wrapper.a("contents")
            if (raw != null) {
                val items = itemsFromArray(raw)
                val next = continuationFromList(wrapper.a("continuations"))
                    ?: tokenFromLastItem(raw)
                return YouTubeTvPage(items, next)
            }
        }
        cc.o("tvSurfaceContentContinuation")?.o("content")?.let { content ->
            content.o("gridRenderer")?.let { grid ->
                val raw = grid.a("items") ?: grid.a("contents")
                if (raw != null) {
                    val items = itemsFromArray(raw)
                    val next = continuationFromList(grid.a("continuations"))
                        ?: tokenFromLastItem(raw)
                    return YouTubeTvPage(items, next)
                }
            }
            content.o("sectionListRenderer")?.let { sectionList ->
                val items = sectionList.a("contents").orEmpty().flatMap { sectionTvItems(it) }
                val next = continuationFromList(sectionList.a("continuations"))
                    ?: firstShelfContinuation(sectionList)
                return YouTubeTvPage(items, next)
            }
        }
        cc.o("sectionListContinuation")?.let { sectionList ->
            val items = sectionList.a("contents").orEmpty().flatMap { sectionTvItems(it) }
            val next = continuationFromList(sectionList.a("continuations"))
                ?: firstShelfContinuation(sectionList)
            return YouTubeTvPage(items, next)
        }
        return YouTubeTvPage(emptyList(), null)
    }

    // ---- Model mapping -----------------------------------------------------------------

    // ---- Shelf helpers -----------------------------------------------------------------

    private fun parseShelfRenderer(
        shelf: JsonObject,
        registerGroup: (String, YouTubeGroupSource) -> Unit,
    ): HomeShelf? {
        val header = shelf.o("headerRenderer")
        val title = (shelf.o("title")).ytText()
            ?: (header?.o("shelfHeaderRenderer")?.o("title")).ytText()
            ?: (header?.o("shelfHeaderRenderer")?.o("avatarLockup")?.o("avatarLockupRenderer")?.o("title")).ytText()
            ?: (
                header?.o("chipCloudRenderer")?.a("chips")?.firstOrNull()
                    ?.o("chipCloudChipRenderer")?.o("text")
            ).ytText()
            ?: "Music"
        val items = shelfRawItems(shelf).mapNotNull { parseItemWrapper(it) }
            .mapNotNull { it.toShelfItem(registerGroup) }
        if (items.isEmpty()) return null
        val endpoint = shelf.o("endpoint").o("browseEndpoint")
        return HomeShelf(
            title = title,
            items = items,
            subtitle = "",
            moreBrowseId = endpoint.s("browseId")?.takeIf { it.isNotBlank() },
            moreParams = endpoint.s("params")?.takeIf { it.isNotBlank() },
            layout = layoutFor(items),
        )
    }

    private fun parseRichSection(
        rich: JsonObject,
        registerGroup: (String, YouTubeGroupSource) -> Unit,
    ): HomeShelf? {
        val shelf = rich.o("content").o("richShelfRenderer") ?: return null
        val title = (shelf.o("title")).ytText()?.takeIf { it.isNotBlank() } ?: "Music"
        val items = shelf.a("contents").orEmpty().mapNotNull { entry ->
            val content = (entry as? JsonObject)?.o("richItemRenderer")?.o("content")
                ?: return@mapNotNull null
            parseItemWrapper(content)?.toShelfItem(registerGroup)
        }
        if (items.isEmpty()) return null
        return buildShelf(title, items)
    }

    private fun buildShelf(title: String, items: List<ShelfItem>): HomeShelf =
        HomeShelf(title = title, items = items, layout = layoutFor(items))

    private fun layoutFor(items: List<ShelfItem>): ShelfLayout {
        val tracks = items.count { it.videoId != null }
        val videos = items.count { it.isVideo }
        return when {
            tracks * 2 > items.size -> ShelfLayout.LIST
            videos * 2 > items.size -> ShelfLayout.VIDEO
            else -> ShelfLayout.CARDS
        }
    }

    private fun shelfRawItems(shelf: JsonObject): List<JsonObject> {
        val content = shelf.o("content")
        val list = content?.o("horizontalListRenderer")
            ?: content?.o("expandedShelfContentsRenderer")
            ?: content?.o("gridRenderer")
            ?: shelf.o("gridRenderer")
        val array = list?.a("items") ?: return emptyList()
        return array.mapNotNull { it as? JsonObject }
    }

    private fun shelfContinuation(shelf: JsonObject): String? {
        val content = shelf.o("content")
        return continuationFromList(content?.o("horizontalListRenderer")?.a("continuations"))
            ?: continuationFromList(content?.o("gridRenderer")?.a("continuations"))
            ?: continuationFromList(shelf.a("continuations"))
    }

    private fun firstShelfContinuation(sectionList: JsonObject): String? =
        sectionList.a("contents").orEmpty().firstNotNullOfOrNull { section ->
            (section as? JsonObject)?.o("shelfRenderer")?.let(::shelfContinuation)
        }

    // ---- Item parsing ------------------------------------------------------------------

    private fun parseItemWrapper(wrapper: JsonObject): YouTubeTvItem? {
        wrapper.o("tileRenderer")?.let { return parseTile(it) }
        for (key in VIDEO_RENDERERS) wrapper.o(key)?.let { return parseVideoRenderer(it) }
        wrapper.o("tvMusicVideoRenderer")?.let { return parseMusicItem(it) }
        wrapper.o("musicTwoRowItemRenderer")?.let { return parseRadioItem(it) }
        for (key in RADIO_RENDERERS) wrapper.o(key)?.let { return parseRadioItem(it) }
        for (key in PLAYLIST_RENDERERS) wrapper.o(key)?.let { return parsePlaylistItem(it) }
        for (key in CHANNEL_RENDERERS) wrapper.o(key)?.let { return parseChannelItem(it) }
        wrapper.o("lockupViewModel")?.let { return parseLockup(it) }
        wrapper.o("shortsLockupViewModel")?.let { return parseShorts(it) }
        return null
    }

    private fun itemsFromArray(array: JsonArray?): List<YouTubeTvItem> =
        array.orEmpty().mapNotNull { element ->
            (element as? JsonObject)?.let(::parseItemWrapper)
        }

    private fun parseTile(tile: JsonObject): YouTubeTvItem? {
        val metadata = tile.o("metadata").o("tileMetadataRenderer")
        val header = tile.o("header")
        val tileHeader = header?.o("tileHeaderRenderer")
        val trackHeader = header?.o("trackTileHeaderRenderer")
        val overlays = tileHeader?.a("thumbnailOverlays").orEmpty()
        val overlayMeta = overlays.firstNotNullOfOrNull { it.o("tileMetadataRenderer") }
        val title = (metadata?.o("title")).ytText()
            ?: (overlayMeta?.o("title")).ytText()
            ?: (trackHeader?.o("title")).ytText()
            ?: (tile.o("onLongPressCommand").o("showMenuCommand").o("title")).ytText()
            ?: return null
        val subtitle = tileLinesText(metadata).ifBlank { tileLinesText(overlayMeta) }
        val thumbnail = thumbUrl(tileHeader?.o("thumbnail"))
            ?: thumbUrl(trackHeader?.o("thumbnail"))
            ?: thumbUrl(tileHeader?.o("movingThumbnail"))
            ?: thumbUrl(tileHeader?.o("onFocusThumbnail"))
        val duration = overlays.firstNotNullOfOrNull { overlay ->
            (overlay.o("thumbnailOverlayTimeStatusRenderer").o("text")).ytText()
        } ?: (trackHeader?.o("duration")).ytText()
        val onSelect = tile.o("onSelectCommand")
        val watch = onSelect.o("watchEndpoint")
        val browse = onSelect.o("browseEndpoint")
        val menu = tile.o("menu") ?: tile.o("onLongPressCommand").o("showMenuCommand").o("menu")
        val contentType = tile.s("contentType")?.takeIf { it.isNotBlank() }
        val contentId = tile.s("contentId")?.takeIf { it.isNotBlank() }
        val videoId = watch.s("videoId")?.takeIf { it.isNotBlank() }
        val playlistId = watch.s("playlistId")?.takeIf { it.isNotBlank() } ?: menuPlaylistId(menu)
        val onSelectBrowse = browse.s("browseId")?.takeIf { it.isNotBlank() }
        val menuBrowse = menuBrowseId(menu)
        val contentTypeBrowse = contentId?.takeIf {
            contentType == TILE_CHANNEL || contentType == TILE_PLAYLIST
        }
        val browseId = onSelectBrowse
            ?: (if (videoId == null && playlistId == null) menuBrowse ?: contentTypeBrowse else null)
        val channelId = menuBrowse ?: onSelectBrowse?.takeIf { contentType == TILE_CHANNEL }
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbnail,
            videoId = videoId,
            playlistId = playlistId,
            channelId = channelId,
            browseId = browseId,
            browseParams = browse.s("params")?.takeIf { it.isNotBlank() },
            durationText = duration,
            isVideo = contentType == TILE_VIDEO,
            contentType = contentType,
            contentId = contentId,
        )
    }

    private fun tileLinesText(meta: JsonObject?): String {
        val lines = meta?.a("lines") ?: return ""
        val parts = lines.mapNotNull { line ->
            val items = line.o("lineRenderer").a("items") ?: return@mapNotNull null
            val textParts = items.mapNotNull { item ->
                (item.o("lineItemRenderer").o("text")).ytText()?.trim()?.takeIf { it.isNotEmpty() && it != "•" }
            }
            textParts.joinToString(" ").trim().takeIf { it.isNotEmpty() }
        }
        return parts.joinToString(" • ")
    }

    private fun parseVideoRenderer(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("title")).ytText() ?: (v.o("headline")).ytText() ?: return null
        val endpoint = v.o("navigationEndpoint")
        val videoId = v.s("videoId")?.takeIf { it.isNotBlank() }
            ?: endpoint.o("watchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
            ?: return null
        val byline = (v.o("shortBylineText")).ytText() ?: (v.o("longBylineText")).ytText()
        val views = (v.o("shortViewCountText")).ytText() ?: (v.o("viewCountText")).ytText() ?: (v.o("videoInfo")).ytText()
        val published = (v.o("publishedTimeText")).ytText()
        val subtitle = listOfNotNull(byline, views, published)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" • ")
        val channelId = v.o("shortBylineText").a("runs")
            ?.firstNotNullOfOrNull { it.o("navigationEndpoint").o("browseEndpoint").s("browseId") }
            ?: v.o("longBylineText").a("runs")
                ?.firstNotNullOfOrNull { it.o("navigationEndpoint").o("browseEndpoint").s("browseId") }
            ?: menuBrowseId(v.o("menu"))
        val playlistId = endpoint.o("watchEndpoint").s("playlistId")?.takeIf { it.isNotBlank() }
            ?: menuPlaylistId(v.o("menu"))
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl(v.o("thumbnail")),
            videoId = videoId,
            playlistId = playlistId,
            channelId = channelId?.takeIf { it.isNotBlank() },
            durationText = (v.o("lengthText")).ytText(),
            isVideo = true,
        )
    }

    private fun parseMusicItem(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("primaryText")).ytText() ?: return null
        val endpoint = v.o("navigationEndpoint")
        val watch = endpoint.o("watchEndpoint")
        val menu = v.o("menu")
        val videoId = watch.s("videoId")?.takeIf { it.isNotBlank() }
            ?: endpoint.o("reelWatchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
            ?: menuVideoId(menu)
        val artist = (v.o("secondaryText")).ytText()
        val tertiary = (v.o("tertiaryText")).ytText()
        val subtitle = listOfNotNull(artist, tertiary)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" • ")
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl(v.o("thumbnail")),
            videoId = videoId,
            playlistId = watch.s("playlistId")?.takeIf { it.isNotBlank() } ?: menuPlaylistId(menu),
            channelId = menuBrowseId(menu),
            browseId = endpoint.o("browseEndpoint").s("browseId")?.takeIf { it.isNotBlank() },
            browseParams = endpoint.o("browseEndpoint").s("params")?.takeIf { it.isNotBlank() },
            durationText = (v.o("lengthText")).ytText(),
            isVideo = false,
        )
    }

    private fun parseRadioItem(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("title")).ytText() ?: return null
        val endpoint = v.o("navigationEndpoint")
        val watch = endpoint.o("watchEndpoint")
        val browse = endpoint.o("browseEndpoint")
        val menu = v.o("menu")
        val thumbnail = thumbUrl(v.o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("musicThumbnailRenderer").o("thumbnail"))
        return YouTubeTvItem(
            title = title,
            subtitle = (v.o("subtitle")).ytText().orEmpty(),
            thumbnailUrl = thumbnail,
            videoId = watch.s("videoId")?.takeIf { it.isNotBlank() } ?: menuVideoId(menu),
            playlistId = watch.s("playlistId")?.takeIf { it.isNotBlank() }
                ?: endpoint.o("watchPlaylistEndpoint").s("playlistId")?.takeIf { it.isNotBlank() }
                ?: menuPlaylistId(menu),
            channelId = menuBrowseId(menu),
            browseId = browse.s("browseId")?.takeIf { it.isNotBlank() },
            browseParams = browse.s("params")?.takeIf { it.isNotBlank() },
            isVideo = false,
        )
    }

    private fun parsePlaylistItem(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("title")).ytText() ?: return null
        val endpoint = v.o("navigationEndpoint")
        val playlistId = v.s("playlistId")?.takeIf { it.isNotBlank() }
            ?: endpoint.o("watchEndpoint").s("playlistId")?.takeIf { it.isNotBlank() }
            ?: endpoint.o("browseEndpoint").s("browseId")?.takeIf { it.isNotBlank() }
        val thumbnail = thumbUrl(v.o("thumbnail"))
            ?: thumbUrl(v.a("thumbnails")?.firstOrNull())
            ?: thumbUrl(v.o("thumbnailRenderer").o("playlistVideoThumbnailRenderer").o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("playlistCustomThumbnailRenderer").o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("musicThumbnailRenderer").o("thumbnail"))
        return YouTubeTvItem(
            title = title,
            subtitle = (v.o("videoCountText")).ytText() ?: (v.o("videoCountShortText")).ytText().orEmpty(),
            thumbnailUrl = thumbnail,
            playlistId = playlistId,
            isVideo = false,
            contentType = TILE_PLAYLIST,
        )
    }

    private fun parseChannelItem(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("title")).ytText() ?: (v.o("displayName")).ytText() ?: return null
        val channelId = v.s("channelId")?.takeIf { it.isNotBlank() }
            ?: v.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.takeIf { it.isNotBlank() }
        val subtitle = listOfNotNull(
            (v.o("subscriberCountText")).ytText(),
            (v.o("videoCountText")).ytText(),
        ).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" • ")
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl(v.o("thumbnail")),
            channelId = channelId,
            browseId = channelId,
            isVideo = false,
            contentType = TILE_CHANNEL,
            contentId = channelId,
        )
    }

    private fun parseLockup(v: JsonObject): YouTubeTvItem? {
        val meta = v.o("metadata").o("lockupMetadataViewModel")
        val title = (meta.o("title")).ytText() ?: return null
        val rows = meta.o("metadata").o("contentMetadataViewModel").a("metadataRows").orEmpty()
            .flatMap { row ->
                (row as? JsonObject)?.a("metadataParts").orEmpty().mapNotNull { part ->
                    ((part as? JsonObject)?.o("text")).ytText()
                }
            }
        val subtitle = rows.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" • ")
        val image = v.o("contentImage").o("thumbnailViewModel").o("image")
            ?: v.o("contentImage").o("collectionThumbnailViewModel").o("primaryThumbnail")
                .o("thumbnailViewModel").o("image")
        val command = v.o("rendererContext").o("commandContext").o("onTap").o("innertubeCommand")
        val watch = command.o("watchEndpoint")
        val browse = command.o("browseEndpoint")
        val videoId = watch.s("videoId")?.takeIf { it.isNotBlank() }
        val playlistId = watch.s("playlistId")?.takeIf { it.isNotBlank() }
        val browseId = browse.s("browseId")?.takeIf { it.isNotBlank() }
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl(image),
            videoId = videoId,
            playlistId = playlistId,
            channelId = browseId?.takeIf { videoId == null && playlistId == null },
            browseId = browseId,
            browseParams = browse.s("params")?.takeIf { it.isNotBlank() },
            isVideo = false,
        )
    }

    private fun parseShorts(v: JsonObject): YouTubeTvItem? {
        val title = (v.o("overlayMetadata").o("primaryText")).ytText() ?: return null
        val subtitle = (v.o("overlayMetadata").o("secondaryText")).ytText().orEmpty()
        val command = v.o("onTap").o("innertubeCommand")
        val videoId = command.o("watchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
            ?: command.o("reelWatchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
            ?: v.o("onTap").o("reelWatchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
        return YouTubeTvItem(
            title = title,
            subtitle = subtitle,
            thumbnailUrl = thumbUrl(v.o("thumbnail")) ?: thumbUrl(v.o("onTap").o("reelWatchEndpoint").o("thumbnail")),
            videoId = videoId,
            isVideo = false,
        )
    }

    // ---- TV section / continuation helpers ---------------------------------------------

    private fun tvSurfaceContent(root: JsonObject): JsonObject? =
        root.o("contents")
            .o("tvBrowseRenderer")
            .o("content")
            .o("tvSurfaceContentRenderer")
            .o("content")

    private fun sectionTvItems(section: JsonElement): List<YouTubeTvItem> {
        val obj = section as? JsonObject ?: return emptyList()
        obj.o("shelfRenderer")?.let { shelf ->
            return shelfRawItems(shelf).mapNotNull(::parseItemWrapper)
        }
        obj.o("gridRenderer")?.let { grid ->
            return itemsFromArray(grid.a("items") ?: grid.a("contents"))
        }
        obj.o("playlistVideoListRenderer")?.let { list ->
            return itemsFromArray(list.a("contents"))
        }
        obj.o("itemSectionRenderer")?.let { itemSection ->
            return itemSection.a("contents").orEmpty().flatMap { content ->
                val contentObj = content as? JsonObject ?: return@flatMap emptyList()
                val inner = contentObj.o("richItemRenderer")?.o("content") ?: contentObj
                listOfNotNull(parseItemWrapper(inner))
            }
        }
        obj.o("richSectionRenderer")?.let { rich ->
            return rich.o("content").o("richShelfRenderer").a("contents").orEmpty().mapNotNull { entry ->
                (entry as? JsonObject)?.o("richItemRenderer")?.o("content")?.let(::parseItemWrapper)
            }
        }
        obj.o("richItemRenderer")?.let { richItem ->
            return listOfNotNull(richItem.o("content")?.let(::parseItemWrapper))
        }
        return listOfNotNull(parseItemWrapper(obj))
    }

    private fun continuationFromList(list: JsonArray?): String? {
        val array = list ?: return null
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            obj.o("nextContinuationData").s("continuation")?.takeIf { it.isNotBlank() }?.let { return it }
            obj.o("reloadContinuationData").s("continuation")?.takeIf { it.isNotBlank() }?.let { return it }
            obj.o("nextRadioContinuationData").s("continuation")?.takeIf { it.isNotBlank() }?.let { return it }
            continuationItemToken(obj)?.let { return it }
        }
        return null
    }

    private fun continuationItemToken(obj: JsonObject): String? {
        val endpoint = obj.o("continuationEndpoint") ?: return null
        return endpoint.o("continuationCommand").s("token")?.takeIf { it.isNotBlank() }
            ?: endpoint.o("commandExecutorCommand").a("commands").orEmpty()
                .firstNotNullOfOrNull {
                    (it as? JsonObject)?.o("continuationCommand").s("token")?.takeIf { value -> value.isNotBlank() }
                }
    }

    private fun tokenFromLastItem(array: JsonArray?): String? {
        val last = array?.lastOrNull() as? JsonObject ?: return null
        return last.o("continuationItemRenderer")?.let(::continuationItemToken)
            ?: continuationItemToken(last)
    }

    // ---- Renderer field helpers -------------------------------------------------------

    private fun menuEndpoints(menu: JsonElement?): List<JsonObject> =
        menu?.o("menuRenderer")?.a("items").orEmpty().mapNotNull { item ->
            (item as? JsonObject)?.o("menuNavigationItemRenderer")?.o("navigationEndpoint")
        }

    private fun menuPlaylistId(menu: JsonElement?): String? =
        menuEndpoints(menu).firstNotNullOfOrNull { endpoint ->
            endpoint.o("watchEndpoint").s("playlistId")?.takeIf { it.isNotBlank() }
                ?: endpoint.o("watchPlaylistEndpoint").s("playlistId")?.takeIf { it.isNotBlank() }
        }

    private fun menuBrowseId(menu: JsonElement?): String? =
        menuEndpoints(menu).firstNotNullOfOrNull { endpoint ->
            endpoint.o("browseEndpoint").s("browseId")?.takeIf { it.isNotBlank() }
        }

    private fun menuVideoId(menu: JsonElement?): String? =
        menuEndpoints(menu).firstNotNullOfOrNull { endpoint ->
            endpoint.o("watchEndpoint").s("videoId")?.takeIf { it.isNotBlank() }
        }

    private fun thumbUrl(thumbnailHolder: JsonElement?): String? {
        val obj = thumbnailHolder as? JsonObject ?: return null
        val list = obj.a("thumbnails") ?: obj.a("sources") ?: return null
        val urls = list.mapNotNull { entry ->
            val url = (entry as? JsonObject)?.s("url")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val fixed = if (url.startsWith("//")) "https:$url" else url
            fixed.replace("\\u0026", "&").replace("&amp;", "&")
        }
        if (urls.isEmpty()) return null
        return urls.getOrElse(3) { urls.last() }
    }
}
