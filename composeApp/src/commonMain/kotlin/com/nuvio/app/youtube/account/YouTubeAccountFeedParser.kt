package com.nuvio.app.youtube.account

import com.nuvio.app.youtube.innertube.YtChannelItem
import com.nuvio.app.youtube.innertube.YtFeedItem
import com.nuvio.app.youtube.innertube.YtHomeFeed
import com.nuvio.app.youtube.innertube.YtHomeShelf
import com.nuvio.app.youtube.innertube.YtPlaylistItem
import com.nuvio.app.youtube.innertube.YtVideoItem
import com.nuvio.app.youtube.innertube.a
import com.nuvio.app.youtube.innertube.boolVal
import com.nuvio.app.youtube.innertube.cleanOrNull
import com.nuvio.app.youtube.innertube.collectBadges
import com.nuvio.app.youtube.innertube.isDurationText
import com.nuvio.app.youtube.innertube.isLiveBadge
import com.nuvio.app.youtube.innertube.isUpcomingBadge
import com.nuvio.app.youtube.innertube.lastThumbnailUrl
import com.nuvio.app.youtube.innertube.o
import com.nuvio.app.youtube.innertube.s
import com.nuvio.app.youtube.innertube.ytText
import com.nuvio.app.youtube.innertube.ytThumbnailUrl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Parses authenticated TV (`TVHTML5`) browse responses into the shared OneTube feed models
 * ([YtHomeFeed] / [YtHomeShelf] / [YtVideoItem]).
 *
 * Shapes handled (all read defensively; unknown renderers are skipped, never thrown):
 * - Initial TV browse: `contents.tvBrowseRenderer.content.tvSurfaceContentRenderer.content`
 *   (`sectionListRenderer`, `gridRenderer`, `richGridRenderer`, `twoColumnRenderer`,
 *   `playlistVideoListRenderer`), plus `tvSecondaryNavRenderer.sections[].tvSecondaryNavSectionRenderer.tabs[]`
 *   (`tabRenderer` / `expandableTabRenderer`): subscribed-channel tabs become channels and the
 *   selected/FEsubscriptions tab's content is a fallback content source.
 * - Shelves: `shelfRenderer` (`horizontalListRenderer` / `expandedShelfContentsRenderer` /
 *   `gridRenderer` / `verticalListRenderer`), `reelShelfRenderer`, `richShelfRenderer`,
 *   `tileShelfRenderer`, `richSectionRenderer`, `itemSectionRenderer`, section-level grids and
 *   horizontal/vertical lists, `channelFeaturedContentRenderer`.
 * - Items: `tileRenderer` (TV home/subscriptions tiles, including `thumbnailOverlays` time-status
 *   badges and `tileMetadataRenderer` lines), `videoRenderer` / `gridVideoRenderer` /
 *   `compactVideoRenderer` / `playlistVideoRenderer` / `pivotVideoRenderer`, `reelItemRenderer`,
 *   `shortsLockupViewModel`, `lockupViewModel`, `tvMusicVideoRenderer`,
 *   `channelRenderer`-family and `playlistRenderer`-family.
 * - Continuations: `continuationContents.sectionListContinuation`, `gridContinuation`,
 *   `horizontalListContinuation`, `playlistVideoListContinuation`, `tvSurfaceContentContinuation`,
 *   `onResponseReceivedActions` / `onResponseReceivedCommands` / `onResponseReceivedEndpoints`
 *   (`appendContinuationItemsAction` / `reloadContinuationItemsCommand`), and the TV surface's
 *   `continuation` holder.
 */
internal object YouTubeAccountFeedParser {

    private const val MAX_ITEMS_PER_SHELF = 40
    private const val MAX_SHELVES = 30

    private val VIDEO_RENDERER_KEYS = listOf(
        "videoRenderer", "gridVideoRenderer", "compactVideoRenderer", "playlistVideoRenderer", "pivotVideoRenderer",
    )
    private val CHANNEL_RENDERER_KEYS = listOf(
        "channelRenderer", "gridChannelRenderer", "compactChannelRenderer", "pivotChannelRenderer",
    )
    private val PLAYLIST_RENDERER_KEYS = listOf(
        "playlistRenderer", "gridPlaylistRenderer", "compactPlaylistRenderer", "pivotPlaylistRenderer",
    )
    private val SHELF_KEYS = listOf(
        "shelfRenderer", "reelShelfRenderer", "richShelfRenderer", "tileShelfRenderer", "horizontalShelfRenderer",
    )

    private const val TILE_VIDEO = "TILE_CONTENT_TYPE_VIDEO"
    private const val TILE_PLAYLIST = "TILE_CONTENT_TYPE_PLAYLIST"
    private const val TILE_CHANNEL = "TILE_CONTENT_TYPE_CHANNEL"
    private const val SUBSCRIPTIONS_BROWSE_ID = "FEsubscriptions"
    private const val SHORTS_SHELF_TYPE = "TVHTML5_SHELF_RENDERER_TYPE_SHORTS"

    /** Parses a TV browse response (initial page or a continuation page) into a Home feed. */
    fun parse(root: JsonObject): YtHomeFeed {
        val shelves = mutableListOf<YtHomeShelf>()

        // Initial TV browse envelope: contents.tvBrowseRenderer.content.{tvSurfaceContentRenderer, tvSecondaryNavRenderer}
        val tvContent = root.o("contents").o("tvBrowseRenderer").o("content")
        val tvSurface = tvContent.o("tvSurfaceContentRenderer")
        tvSurface.o("content")?.let { content -> consumeRootContent(content, shelves) }

        val tabs = secondaryNavTabs(tvContent)
        if (tabs.isNotEmpty()) {
            if (shelves.isEmpty()) {
                val contentTabs = tabs.filter { it.o("content") != null }
                val preferred = contentTabs.firstOrNull { tab ->
                    tab.o("endpoint").o("browseEndpoint").s("browseId")?.cleanOrNull() == SUBSCRIPTIONS_BROWSE_ID
                } ?: contentTabs.firstOrNull()
                preferred?.o("content")?.let { tabContent -> consumeTabContent(tabContent, shelves) }
            }
            val channelItems = tabs.mapNotNull(::parseTabChannel)
            if (channelItems.isNotEmpty() && shelves.size < MAX_SHELVES) {
                shelves.add(
                    0,
                    YtHomeShelf(
                        title = "Channels",
                        channels = channelItems.distinctBy { it.channelId }.take(MAX_ITEMS_PER_SHELF),
                    ),
                )
            }
        }

        // Continuation envelopes returned by TVHTML5 for `continuation` requests.
        val cc = root.o("continuationContents")
        if (cc != null) {
            cc.o("sectionListContinuation")?.let { cont -> consumeSections(cont.a("contents"), shelves) }
            cc.o("tvSurfaceContentContinuation")?.o("content")?.let { content -> consumeRootContent(content, shelves) }
            for (key in listOf("gridContinuation", "horizontalListContinuation", "playlistVideoListContinuation")) {
                cc.o(key)?.let { wrapper ->
                    val bucket = ItemBucket()
                    val raw = wrapper.a("items") ?: wrapper.a("contents")
                    for (el in raw.orEmpty()) consumeEntry(el as? JsonObject, bucket)
                    bucket.toShelf(null, continuationFromList(wrapper.a("continuations")))?.let { shelf ->
                        if (shelves.size < MAX_SHELVES) shelves += shelf
                    }
                }
            }
        }

        // Action/command continuation envelopes (newer TV/WEB-like shapes).
        for (items in continuationItemArrays(root)) {
            consumeSections(items, shelves)
        }

        // Other direct content shapes (defensive; normal TV responses use tvBrowseRenderer above).
        if (tvContent == null) {
            val contents = root.o("contents")
            if (contents != null) {
                if (contents.o("tvSurfaceContentRenderer") != null || contents.o("sectionListRenderer") != null ||
                    contents.o("gridRenderer") != null || contents.o("richGridRenderer") != null
                ) {
                    consumeRootContent(contents, shelves)
                }
            }
        }

        val filtered = shelves
            .filter { it.hasItems() }
            .map { shelf ->
                shelf.copy(
                    videos = shelf.videos.take(MAX_ITEMS_PER_SHELF),
                    shorts = shelf.shorts.take(MAX_ITEMS_PER_SHELF),
                    channels = shelf.channels.take(MAX_ITEMS_PER_SHELF),
                    playlists = shelf.playlists.take(MAX_ITEMS_PER_SHELF),
                )
            }
            .take(MAX_SHELVES)
        return YtHomeFeed(shelves = filtered, continuation = findFeedContinuation(root))
    }

    // ---- Content / section walking -----------------------------------------------------

    private fun consumeTabContent(tabContent: JsonObject, out: MutableList<YtHomeShelf>) {
        val surface = tabContent.o("tvSurfaceContentRenderer")
        if (surface != null) {
            surface.o("content")?.let { consumeRootContent(it, out) }
            return
        }
        consumeRootContent(tabContent, out)
    }

    private fun consumeRootContent(content: JsonObject, out: MutableList<YtHomeShelf>, titleHint: String? = null) {
        content.o("tvSurfaceContentRenderer")?.let { surface ->
            surface.o("content")?.let { consumeRootContent(it, out, titleHint) }
            return
        }
        content.o("sectionListRenderer")?.let { sectionList ->
            consumeSections(sectionList.a("contents"), out, titleHint)
            return
        }
        content.o("gridRenderer")?.let { grid ->
            addGridShelf(grid, titleHint, out)
            return
        }
        content.o("richGridRenderer")?.let { grid ->
            consumeSections(grid.a("contents") ?: grid.a("items"), out, titleHint)
            return
        }
        content.o("twoColumnRenderer")?.let { twoColumn ->
            val list = twoColumn.o("rightColumn").o("playlistVideoListRenderer")
            val raw = list.a("contents")
            val bucket = ItemBucket()
            for (el in raw.orEmpty()) consumeEntry(el as? JsonObject, bucket)
            val title = (twoColumn.o("leftColumn").o("entityMetadataRenderer").o("title")).ytText() ?: titleHint
            bucket.toShelf(title, continuationFromList(list.a("continuations")))?.let { shelf ->
                if (out.size < MAX_SHELVES) out += shelf
            }
            return
        }
        content.o("playlistVideoListRenderer")?.let { list ->
            val raw = list.a("contents")
            val bucket = ItemBucket()
            for (el in raw.orEmpty()) consumeEntry(el as? JsonObject, bucket)
            bucket.toShelf(titleHint, continuationFromList(list.a("continuations")))?.let { shelf ->
                if (out.size < MAX_SHELVES) out += shelf
            }
            return
        }
        if (content.o("sectionListContinuation") != null) {
            val cont = content.o("sectionListContinuation")
            consumeSections(cont.a("contents"), out, titleHint)
            return
        }
        content.o("gridContinuation")?.let { grid ->
            addGridShelf(grid, titleHint, out)
            return
        }
        // A bare shelf / item / horizontal list: treat it as a one-entry section list.
        consumeSections(JsonArray(listOf(content)), out, titleHint)
    }

    private fun consumeSections(sections: JsonArray?, out: MutableList<YtHomeShelf>, titleHint: String? = null) {
        if (sections == null) return
        val loose = ItemBucket()
        fun flush() {
            if (out.size < MAX_SHELVES) loose.toShelf(titleHint)?.let { out += it }
            loose.clear()
        }
        for (el in sections) {
            val section = el as? JsonObject ?: continue
            if (section.o("continuationItemRenderer") != null) continue

            var handled = false
            for (key in SHELF_KEYS) {
                val shelfObj = section.o(key) ?: continue
                flush()
                if (out.size < MAX_SHELVES) parseShelf(key, shelfObj)?.let { out += it }
                handled = true
                break
            }
            if (handled) continue

            val rich = section.o("richSectionRenderer")
            if (rich != null) {
                flush()
                if (out.size < MAX_SHELVES) parseRichSection(rich)?.let { out += it }
                continue
            }

            val itemSection = section.o("itemSectionRenderer")
            if (itemSection != null) {
                flush()
                val title = sectionHeaderTitle(itemSection.o("header")) ?: titleHint
                consumeSections(itemSection.a("contents"), out, title)
                continue
            }

            val grid = section.o("gridRenderer")
            if (grid != null) {
                flush()
                addGridShelf(grid, null, out)
                continue
            }

            val richGrid = section.o("richGridRenderer")
            if (richGrid != null) {
                flush()
                consumeSections(richGrid.a("contents") ?: richGrid.a("items"), out, titleHint)
                continue
            }

            val featured = section.o("channelFeaturedContentRenderer")
            if (featured != null) {
                flush()
                val bucket = ItemBucket()
                for (item in featured.a("items").orEmpty()) consumeEntry(item as? JsonObject, bucket)
                bucket.toShelf(null)?.let { shelf -> if (out.size < MAX_SHELVES) out += shelf }
                continue
            }

            val horizontalList = section.o("horizontalListRenderer")
            if (horizontalList != null) {
                flush()
                addListShelf(horizontalList, null, out)
                continue
            }

            val verticalList = section.o("verticalListRenderer")
            if (verticalList != null) {
                flush()
                addListShelf(verticalList, null, out)
                continue
            }

            val playlistList = section.o("playlistVideoListRenderer")
            if (playlistList != null) {
                flush()
                val bucket = ItemBucket()
                for (item in playlistList.a("contents").orEmpty()) consumeEntry(item as? JsonObject, bucket)
                bucket.toShelf(null, continuationFromList(playlistList.a("continuations")))?.let { shelf ->
                    if (out.size < MAX_SHELVES) out += shelf
                }
                continue
            }

            if (section.o("tvSecondaryNavSectionRenderer") != null) continue

            // richItemRenderer or a bare item renderer.
            consumeEntry(section, loose)
        }
        flush()
    }

    private fun addListShelf(list: JsonObject, title: String?, out: MutableList<YtHomeShelf>) {
        if (out.size >= MAX_SHELVES) return
        val raw = list.a("items") ?: list.a("contents") ?: return
        val bucket = ItemBucket()
        for (el in raw) consumeEntry(el as? JsonObject, bucket)
        val continuation = continuationFromList(list.a("continuations")) ?: tokenFromTrailingItem(raw)
        bucket.toShelf(title, continuation)?.let { out += it }
    }

    private fun addGridShelf(grid: JsonObject, titleHint: String?, out: MutableList<YtHomeShelf>) {
        if (out.size >= MAX_SHELVES) return
        val raw = grid.a("items") ?: grid.a("contents") ?: return
        val bucket = ItemBucket()
        for (el in raw) consumeEntry(el as? JsonObject, bucket)
        val title = (grid.o("header").o("gridHeaderRenderer").o("title")).ytText() ?: titleHint
        val continuation = continuationFromList(grid.a("continuations")) ?: tokenFromTrailingItem(raw)
        bucket.toShelf(title, continuation)?.let { out += it }
    }

    private fun sectionHeaderTitle(header: JsonObject?): String? {
        val h = header ?: return null
        return (h.o("itemSectionHeaderRenderer").o("title")).ytText()
            ?: (h.o("shelfHeaderRenderer").o("title")).ytText()
            ?: (h.o("richSectionHeaderRenderer").o("title")).ytText()
            ?: (h.o("richShelfHeaderRenderer").o("title")).ytText()
    }

    private fun parseRichSection(rich: JsonObject): YtHomeShelf? {
        val header = rich.o("header")
        val title = (header.o("richSectionHeaderRenderer").o("title")).ytText()
            ?: (header.o("richShelfHeaderRenderer").o("title")).ytText()
            ?: (header.o("shelfHeaderRenderer").o("title")).ytText()
            ?: (header.o("itemSectionHeaderRenderer").o("title")).ytText()
        val content = rich.o("content") ?: return null
        for (key in SHELF_KEYS) {
            content.o(key)?.let { return parseShelf(key, it, titleOverride = title) }
        }
        val tmp = mutableListOf<YtHomeShelf>()
        consumeRootContent(content, tmp, title)
        return tmp.firstOrNull()
    }

    // ---- Shelves -----------------------------------------------------------------------

    private fun parseShelf(key: String, shelf: JsonObject, titleOverride: String? = null): YtHomeShelf? {
        val title = shelfTitle(shelf, key) ?: titleOverride
        val isShortsShelf = shelf.s("tvhtml5ShelfRendererType")?.cleanOrNull() == SHORTS_SHELF_TYPE

        val content = shelf.o("content")
        val list = content.o("horizontalListRenderer")
            ?: content.o("expandedShelfContentsRenderer")
            ?: content.o("gridRenderer")
            ?: content.o("verticalListRenderer")
            ?: content.o("tileGridRenderer")
            ?: shelf.o("gridRenderer")
            ?: shelf.o("horizontalListRenderer")
        val rawItems: List<JsonElement> = (list?.a("items") ?: list?.a("contents")).orEmpty()
            .ifEmpty { content.a("contents").orEmpty() }
            .ifEmpty { shelf.a("items").orEmpty() }
            .ifEmpty { shelf.a("contents").orEmpty() }

        val bucket = ItemBucket()
        for (raw in rawItems) {
            val obj = raw as? JsonObject ?: continue
            val inner = obj.o("richItemRenderer")?.o("content") ?: obj
            consumeEntry(inner, bucket)
        }
        val continuation = continuationFromList(list?.a("continuations"))
            ?: continuationFromList(shelf.a("continuations"))
            ?: continuationFromList(content?.a("continuations"))
            ?: tokenFromTrailingItem(JsonArray(rawItems))
        val built = bucket.toShelf(title, continuation) ?: return null
        if (!isShortsShelf) return built
        val shorts = (built.shorts + built.videos)
            .distinctBy { it.videoId }
            .map { it.copy(isShort = true) }
        return built.copy(videos = emptyList(), shorts = shorts)
    }

    private fun shelfTitle(shelf: JsonObject, key: String): String? {
        val headerRenderer = shelf.o("headerRenderer")
        val header = shelf.o("header")
        return (shelf.o("title")).ytText()
            ?: (headerRenderer.o("shelfHeaderRenderer").o("title")).ytText()
            ?: (headerRenderer.o("shelfHeaderRenderer").o("avatarLockup").o("avatarLockupRenderer").o("title")).ytText()
            ?: (header.o("shelfHeaderRenderer").o("title")).ytText()
            ?: (header.o("richShelfHeaderRenderer").o("title")).ytText()
            ?: (header.o("richSectionHeaderRenderer").o("title")).ytText()
            ?: (headerRenderer.o("chipCloudRenderer").a("chips")?.firstOrNull()
                ?.o("chipCloudChipRenderer").o("text")).ytText()
            ?: (header.o("chipCloudRenderer").a("chips")?.firstOrNull()
                ?.o("chipCloudChipRenderer").o("text")).ytText()
            ?: if (key == "reelShelfRenderer") "Shorts" else null
    }

    // ---- Item dispatch -----------------------------------------------------------------

    private fun consumeEntry(obj: JsonObject?, bucket: ItemBucket) {
        val node = obj ?: return
        node.o("richItemRenderer")?.let { richItem ->
            consumeEntry(richItem.o("content"), bucket)
            return
        }
        node.o("itemSectionRenderer")?.let { itemSection ->
            for (el in itemSection.a("contents").orEmpty()) consumeEntry(el as? JsonObject, bucket)
            return
        }
        node.o("tileRenderer")?.let { tile ->
            parseTile(tile)?.let(bucket::add)
            return
        }
        for (key in VIDEO_RENDERER_KEYS) {
            node.o(key)?.let { renderer ->
                parseVideoRenderer(renderer)?.let(bucket::add)
                return
            }
        }
        node.o("reelItemRenderer")?.let { reel ->
            parseReelItem(reel)?.let(bucket::add)
            return
        }
        node.o("shortsLockupViewModel")?.let { shorts ->
            parseShortsLockup(shorts)?.let(bucket::add)
            return
        }
        node.o("lockupViewModel")?.let { lockup ->
            parseLockup(lockup)?.let(bucket::add)
            return
        }
        node.o("tvMusicVideoRenderer")?.let { music ->
            parseTvMusicVideo(music)?.let(bucket::add)
            return
        }
        for (key in CHANNEL_RENDERER_KEYS) {
            node.o(key)?.let { renderer ->
                parseChannelRenderer(renderer)?.let(bucket::add)
                return
            }
        }
        for (key in PLAYLIST_RENDERER_KEYS) {
            node.o(key)?.let { renderer ->
                parsePlaylistRenderer(renderer)?.let(bucket::add)
                return
            }
        }
        // Unsupported renderer (e.g. continuationItemRenderer, ads, nudges): skipped silently.
    }

    // ---- tileRenderer ------------------------------------------------------------------

    private data class TileLineInfo(
        val channelName: String,
        val viewsText: String?,
        val publishedText: String?,
    )

    private fun tileMetadataLines(meta: JsonObject?): List<List<String>> {
        val lines = meta?.a("lines") ?: return emptyList()
        val out = mutableListOf<List<String>>()
        for (line in lines) {
            val items = (line as? JsonObject)?.o("lineRenderer").a("items") ?: continue
            val parts = mutableListOf<String>()
            for (item in items) {
                val lineItem = (item as? JsonObject)?.o("lineItemRenderer") ?: continue
                val text = (lineItem.o("text")).ytText()?.cleanOrNull()
                if (text != null && text != "•" && text != "·" && text != "-") parts += text
                val badgeLabel = (lineItem.o("badge").o("metadataBadgeRenderer").s("label"))?.cleanOrNull()
                if (badgeLabel != null && badgeLabel != "•" && badgeLabel != "·") parts += badgeLabel
            }
            if (parts.isNotEmpty()) out += parts
        }
        return out
    }

    private fun classifyTileLines(lines: List<List<String>>): TileLineInfo {
        val pieces = mutableListOf<String>()
        for (line in lines) {
            for (part in line) {
                val split = part.split("•", "·").map { it.trim() }.filter { it.isNotEmpty() && it != "-" }
                if (split.isEmpty()) part.cleanOrNull()?.let(pieces::add) else pieces += split
            }
        }
        var channelName: String? = null
        var viewsText: String? = null
        var publishedText: String? = null
        for (piece in pieces) {
            val lower = piece.lowercase()
            val isViews = lower.contains(" view") || lower.contains("views") ||
                lower.contains("watching") || lower.contains("waiting")
            val isPublished = !isViews && (
                lower.contains("ago") || lower.contains("streamed") || lower.contains("premiere") ||
                    lower.contains("scheduled") || lower.contains("started")
                )
            if (isViews && viewsText == null) {
                viewsText = piece
                continue
            }
            if (isPublished && publishedText == null) {
                publishedText = piece
                continue
            }
            if (isDurationText(piece)) continue
            if (channelName == null && !lower.contains("subscriber") && piece.length <= 60) channelName = piece
        }
        return TileLineInfo(channelName.orEmpty(), viewsText, publishedText)
    }

    private fun parseTile(tile: JsonObject): YtFeedItem? = runCatching {
        val metadata = tile.o("metadata").o("tileMetadataRenderer")
        val header = tile.o("header")
        val tileHeader = header.o("tileHeaderRenderer")
        val trackHeader = header.o("trackTileHeaderRenderer")
        val overlays = tileHeader.a("thumbnailOverlays").orEmpty()
        val overlayMeta = overlays.firstNotNullOfOrNull { it.o("tileMetadataRenderer") }

        val title = (metadata.o("title")).ytText()?.cleanOrNull()
            ?: (overlayMeta.o("title")).ytText()?.cleanOrNull()
            ?: (trackHeader.o("title")).ytText()?.cleanOrNull()
            ?: (tile.o("onLongPressCommand").o("showMenuCommand").o("title")).ytText()?.cleanOrNull()
            ?: return null
        val lineParts = tileMetadataLines(metadata).ifEmpty { tileMetadataLines(overlayMeta) }
        val info = classifyTileLines(lineParts)

        val thumbnail = thumbUrl(tileHeader.o("thumbnail"))
            ?: thumbUrl(tileHeader.o("onFocusThumbnail"))
            ?: thumbUrl(tileHeader.o("movingThumbnail"))
            ?: thumbUrl(tileHeader.o("richThumbnail"))
            ?: thumbUrl(trackHeader.o("thumbnail"))

        val status = overlays.firstNotNullOfOrNull { it.o("thumbnailOverlayTimeStatusRenderer") }
        val statusText = (status?.o("text")).ytText()?.cleanOrNull()
        val statusStyle = status?.s("style").orEmpty().uppercase()
        val duration = statusText?.takeIf { isDurationText(it) }
            ?: (trackHeader.o("duration")).ytText()?.cleanOrNull()?.takeIf { isDurationText(it) }
        val isLive = statusStyle.contains("LIVE") || statusText.equals("LIVE", ignoreCase = true)
        val isUpcoming = !isLive && (
            statusStyle.contains("UPCOMING") || statusStyle.contains("SCHEDULED") ||
                statusText?.contains("UPCOMING", ignoreCase = true) == true ||
                statusText?.contains("SCHEDULED", ignoreCase = true) == true
            )
        val tileStyle = tile.s("style").orEmpty().uppercase()
        val isShort = statusStyle.contains("SHORTS") || tileStyle.contains("SHORTS")

        val onSelect = tile.o("onSelectCommand")
        val watch = onSelect.o("watchEndpoint")
        val reel = onSelect.o("reelWatchEndpoint")
        val browse = onSelect.o("browseEndpoint")
        val menu = tile.o("menu") ?: tile.o("onLongPressCommand").o("showMenuCommand").o("menu")
        val contentType = tile.s("contentType")?.trim()?.uppercase().orEmpty()
        val contentId = tile.s("contentId")?.cleanOrNull()
        val videoId = watch.s("videoId")?.cleanOrNull()
            ?: reel.s("videoId")?.cleanOrNull()
            ?: contentId?.takeIf { contentType == TILE_VIDEO && it.length == 11 && !it.startsWith("UC") }
        val playlistId = watch.s("playlistId")?.cleanOrNull() ?: menuPlaylistId(menu)
        val onSelectBrowse = browse.s("browseId")?.cleanOrNull()
        val menuBrowse = menuBrowseId(menu)
        val descriptionSnippet = header.o("richTextTileHeaderRenderer").a("textContent")
            ?.mapNotNull { (it as? JsonObject)?.ytText()?.cleanOrNull() }
            ?.joinToString(" ")
            ?.cleanOrNull()

        if (videoId != null) {
            val channelId = menuBrowse?.takeIf { it.startsWith("UC") }
                ?: onSelectBrowse?.takeIf { it.startsWith("UC") && contentType == TILE_CHANNEL }
            val video = YtVideoItem(
                videoId = videoId,
                title = title,
                channelName = info.channelName,
                channelId = channelId,
                thumbnailUrl = thumbnail,
                durationText = duration,
                viewsText = info.viewsText,
                publishedText = info.publishedText,
                isLive = isLive,
                isUpcoming = isUpcoming,
                isShort = isShort,
                descriptionSnippet = descriptionSnippet,
            )
            return if (isShort) YtFeedItem.Short(video) else YtFeedItem.Video(video)
        }

        if (contentType == TILE_PLAYLIST || playlistId != null || onSelectBrowse?.startsWith("VL") == true) {
            val rawId = playlistId ?: contentId ?: onSelectBrowse
            val pid = rawId?.let { normalizePlaylistId(it.removePrefix("VL")) }?.cleanOrNull()
            if (pid != null) {
                return YtFeedItem.Playlist(
                    YtPlaylistItem(
                        playlistId = pid,
                        title = title,
                        thumbnailUrl = thumbnail,
                        videoCountText = lineParts.flatten().firstOrNull {
                            it.contains("video", ignoreCase = true) || it.contains("episode", ignoreCase = true)
                        },
                        channelName = info.channelName.takeIf { it.isNotBlank() },
                    ),
                )
            }
        }

        if (contentType == TILE_CHANNEL || onSelectBrowse?.startsWith("UC") == true || contentId?.startsWith("UC") == true) {
            val channelId = onSelectBrowse?.takeIf { it.startsWith("UC") }
                ?: contentId?.takeIf { it.startsWith("UC") }
                ?: menuBrowse
                ?: ""
            if (channelId.isNotBlank()) {
                return YtFeedItem.Channel(
                    YtChannelItem(
                        channelId = channelId,
                        title = title,
                        thumbnailUrl = thumbnail,
                        subscriberText = lineParts.flatten().firstOrNull { it.contains("subscriber", ignoreCase = true) },
                        handle = lineParts.flatten().firstOrNull { it.startsWith("@") },
                    ),
                )
            }
        }
        null
    }.getOrNull()

    // ---- Classic video renderers -------------------------------------------------------

    private fun parseVideoRenderer(v: JsonObject): YtFeedItem? = runCatching {
        val endpoint = v.o("navigationEndpoint")
        val videoId = v.s("videoId")?.cleanOrNull()
            ?: endpoint.o("watchEndpoint").s("videoId")?.cleanOrNull()
            ?: endpoint.o("reelWatchEndpoint").s("videoId")?.cleanOrNull()
            ?: return null
        val title = (v.o("title")).ytText()?.cleanOrNull()
            ?: (v.o("headline")).ytText()?.cleanOrNull()
            ?: ""
        val byline = v.o("ownerText") ?: v.o("longBylineText") ?: v.o("shortBylineText")
        val firstRun = byline.a("runs")?.firstOrNull() as? JsonObject
        val channelName = firstRun?.s("text")?.cleanOrNull() ?: byline.ytText()?.cleanOrNull() ?: ""
        val channelId = byline.a("runs")?.firstNotNullOfOrNull { run ->
            (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
        } ?: endpoint.o("browseEndpoint").s("browseId")?.cleanOrNull()
        val thumbnailUrl = thumbUrl(v.o("thumbnail")) ?: v.ytThumbnailUrl()?.let(::cleanUrl)
        val overlays = v.a("thumbnailOverlays")
        val durationText = (v.o("lengthText")).ytText()?.cleanOrNull()
            ?: overlays?.firstNotNullOfOrNull { overlay ->
                val status = (overlay as? JsonObject)?.o("thumbnailOverlayTimeStatusRenderer")
                    ?: return@firstNotNullOfOrNull null
                status.o("text").ytText()?.cleanOrNull()?.takeIf(::isDurationText)
            }
        val viewsText = ((v.o("viewCountText")).ytText() ?: (v.o("shortViewCountText")).ytText())?.cleanOrNull()
        val publishedText = (v.o("publishedTimeText")).ytText()?.cleanOrNull()
        val badges = collectBadges(v)
        val viewsWatching = viewsText?.contains("watching", ignoreCase = true) == true
        val viewsWaiting = viewsText?.contains("waiting", ignoreCase = true) == true
        val isUpcoming = badges.any(::isUpcomingBadge) || viewsWaiting ||
            publishedText?.contains("scheduled", ignoreCase = true) == true ||
            publishedText?.contains("premiere", ignoreCase = true) == true
        val isLive = !isUpcoming && (badges.any(::isLiveBadge) || viewsWatching)
        val webUrl = endpoint.o("commandMetadata").o("webCommandMetadata").s("url").orEmpty()
        val isShort = endpoint.o("reelWatchEndpoint") != null ||
            webUrl.contains("/shorts/") ||
            badges.any { badge ->
                badge.label.equals("SHORTS", ignoreCase = true) ||
                    badge.style.orEmpty().contains("SHORTS", ignoreCase = true)
            }
        val descriptionSnippet = v.a("detailedMetadataSnippets")?.firstNotNullOfOrNull { snippet ->
            (snippet as? JsonObject)?.o("snippetText").ytText()?.cleanOrNull()
        } ?: (v.o("descriptionSnippet")).ytText()?.cleanOrNull()
        val video = YtVideoItem(
            videoId = videoId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumbnailUrl,
            durationText = durationText,
            viewsText = viewsText,
            publishedText = publishedText,
            isLive = isLive,
            isUpcoming = isUpcoming,
            isShort = isShort,
            descriptionSnippet = descriptionSnippet,
        )
        if (isShort) YtFeedItem.Short(video) else YtFeedItem.Video(video)
    }.getOrNull()

    private fun parseReelItem(reel: JsonObject): YtFeedItem? = runCatching {
        val endpoint = reel.o("navigationEndpoint")
        val videoId = reel.s("videoId")?.cleanOrNull()
            ?: endpoint.o("reelWatchEndpoint").s("videoId")?.cleanOrNull()
            ?: endpoint.o("watchEndpoint").s("videoId")?.cleanOrNull()
            ?: return null
        val byline = reel.o("ownerText") ?: reel.o("shortBylineText")
        val firstRun = byline.a("runs")?.firstOrNull() as? JsonObject
        val channelName = firstRun?.s("text")?.cleanOrNull() ?: byline.ytText()?.cleanOrNull() ?: ""
        val channelId = byline.a("runs")?.firstNotNullOfOrNull { run ->
            (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
        }
        YtFeedItem.Short(
            YtVideoItem(
                videoId = videoId,
                title = (reel.o("headline")).ytText()?.cleanOrNull()
                    ?: (reel.o("title")).ytText()?.cleanOrNull()
                    ?: "",
                channelName = channelName,
                channelId = channelId,
                thumbnailUrl = thumbUrl(reel.o("thumbnail")) ?: reel.ytThumbnailUrl()?.let(::cleanUrl),
                viewsText = (reel.o("viewCountText")).ytText()?.cleanOrNull(),
                isShort = true,
            ),
        )
    }.getOrNull()

    private fun parseShortsLockup(vm: JsonObject): YtFeedItem? = runCatching {
        val command = vm.o("onTap").o("innertubeCommand")
        val reel = command.o("reelWatchEndpoint")
        val videoId = reel.s("videoId")?.cleanOrNull()
            ?: command.o("watchEndpoint").s("videoId")?.cleanOrNull()
            ?: vm.s("entityId")?.removePrefix("shorts-shelf-item-")?.cleanOrNull()
            ?: vm.s("contentId")?.cleanOrNull()
            ?: return null
        val overlay = vm.o("overlayMetadata")
        val title = (overlay.o("primaryText")).ytText()?.cleanOrNull()
            ?: vm.s("accessibilityText")?.substringBefore(",")?.cleanOrNull()
            ?: ""
        val secondary = (overlay.o("secondaryText")).ytText()?.cleanOrNull()
        val info = classifyTileLines(listOf(listOfNotNull(secondary)))
        val thumbnailUrl = thumbUrl(reel.o("thumbnail"))
            ?: thumbUrl(vm.o("thumbnail"))
            ?: thumbUrl(vm.o("thumbnailViewModel").o("thumbnailViewModel").o("image"))
        YtFeedItem.Short(
            YtVideoItem(
                videoId = videoId,
                title = title,
                channelName = info.channelName,
                channelId = null,
                thumbnailUrl = thumbnailUrl,
                viewsText = info.viewsText,
                publishedText = info.publishedText,
                isShort = true,
            ),
        )
    }.getOrNull()

    // ---- lockupViewModel / shortsLockupViewModel ---------------------------------------

    private data class LockupBadge(val text: String, val style: String)

    private fun lockupThumbnail(vm: JsonObject): String? {
        val contentImage = vm.o("contentImage") ?: return null
        contentImage.o("thumbnailViewModel")?.let { tv ->
            thumbUrl(tv.o("image"))?.let { return it }
            tv.o("image").a("sources").lastThumbnailUrl()?.let { return cleanUrl(it) }
        }
        contentImage.o("collectionThumbnailViewModel").o("primaryThumbnail").o("thumbnailViewModel")?.let { tv ->
            thumbUrl(tv.o("image"))?.let { return it }
        }
        return thumbUrl(contentImage) ?: contentImage.ytThumbnailUrl()?.let(::cleanUrl)
    }

    private fun lockupBadges(vm: JsonObject): List<LockupBadge> {
        val thumbnailView = vm.o("contentImage").o("thumbnailViewModel")
            ?: vm.o("contentImage").o("collectionThumbnailViewModel").o("primaryThumbnail").o("thumbnailViewModel")
            ?: return emptyList()
        val overlays = thumbnailView.a("overlays") ?: return emptyList()
        val out = mutableListOf<LockupBadge>()
        for (overlay in overlays) {
            val overlayObj = overlay as? JsonObject ?: continue
            val arrays = listOfNotNull(
                overlayObj.o("thumbnailOverlayBadgeViewModel")?.a("thumbnailBadges"),
                overlayObj.o("thumbnailBottomOverlayViewModel")?.a("badges"),
            )
            for (array in arrays) {
                for (badge in array) {
                    val badgeVm = (badge as? JsonObject)?.o("thumbnailBadgeViewModel") ?: continue
                    val text = badgeVm.s("text")?.cleanOrNull()
                        ?: (badgeVm.o("text")).ytText()?.cleanOrNull()
                        ?: ""
                    val style = badgeVm.s("badgeStyle").orEmpty().uppercase()
                    if (text.isNotEmpty() || style.isNotEmpty()) out += LockupBadge(text, style)
                }
            }
        }
        return out
    }

    private fun parseLockup(vm: JsonObject): YtFeedItem? = runCatching {
        val contentId = vm.s("contentId")?.cleanOrNull() ?: return null
        val contentType = vm.s("contentType").orEmpty().uppercase()
        val lm = vm.o("metadata").o("lockupMetadataViewModel")
        val title = (lm.o("title")).ytText()?.cleanOrNull() ?: ""
        val rowTexts: List<List<String>> = lm.o("metadata").o("contentMetadataViewModel").a("metadataRows").orEmpty()
            .mapNotNull { it as? JsonObject }
            .filter { it.boolVal("isSpacerRow") != true }
            .map { row ->
                row.a("metadataParts").orEmpty().mapNotNull { part ->
                    ((part as? JsonObject)?.o("text")).ytText()?.cleanOrNull()
                }
            }
        val allTexts = rowTexts.flatten()
        val thumbnailUrl = lockupThumbnail(vm)
        val badges = lockupBadges(vm)
        val command = vm.o("rendererContext").o("commandContext").o("onTap").o("innertubeCommand")
        val watch = command.o("watchEndpoint")
        val reel = command.o("reelWatchEndpoint")
        val browse = command.o("browseEndpoint")
        val videoId = watch.s("videoId")?.cleanOrNull() ?: reel.s("videoId")?.cleanOrNull()
        val playlistId = watch.s("playlistId")?.cleanOrNull()
        val browseId = browse.s("browseId")?.cleanOrNull()
        val isShort = contentType.contains("SHORT") || reel != null

        if (videoId != null) {
            val channelName = rowTexts.firstOrNull()?.firstOrNull()
                ?: allTexts.firstOrNull { text ->
                    !text.contains("view", ignoreCase = true) && !text.contains("ago", ignoreCase = true) &&
                        !isDurationText(text)
                }
                ?: ""
            val channelId = browseId?.takeIf { it.startsWith("UC") }
                ?: lm.o("image").o("decoratedAvatarViewModel").o("rendererContext").o("commandContext")
                    .o("onTap").o("innertubeCommand").o("browseEndpoint").s("browseId")?.cleanOrNull()
            val metaRow = rowTexts.getOrNull(1)
            val viewsText = metaRow?.getOrNull(0)?.takeUnless { it.equals(channelName, ignoreCase = true) }
                ?: allTexts.firstOrNull { it.contains("view", ignoreCase = true) || it.contains("watch", ignoreCase = true) }
            val publishedText = metaRow?.getOrNull(1)
                ?: allTexts.firstOrNull {
                    it.contains("ago", ignoreCase = true) || it.contains("streamed", ignoreCase = true) ||
                        it.contains("premiere", ignoreCase = true)
                }
            val isLive = badges.any { badge ->
                badge.style.contains("LIVE") || badge.text.equals("LIVE", ignoreCase = true)
            }
            val isUpcoming = !isLive && badges.any { badge ->
                badge.style.contains("UPCOMING") || badge.style.contains("SCHEDULED") ||
                    badge.text.contains("UPCOMING", ignoreCase = true) ||
                    badge.text.contains("SCHEDULED", ignoreCase = true)
            }
            val video = YtVideoItem(
                videoId = videoId,
                title = title,
                channelName = channelName,
                channelId = channelId,
                thumbnailUrl = thumbnailUrl,
                durationText = badges.firstNotNullOfOrNull { it.text.takeIf(::isDurationText) },
                viewsText = viewsText?.takeUnless { isDurationText(it) },
                publishedText = publishedText?.takeUnless { isDurationText(it) },
                isLive = isLive,
                isUpcoming = isUpcoming,
                isShort = isShort,
            )
            return if (isShort) YtFeedItem.Short(video) else YtFeedItem.Video(video)
        }

        if (contentType.contains("CHANNEL")) {
            val avatar = lm.o("image").o("decoratedAvatarViewModel").o("avatar").o("avatarViewModel").o("image")
                .a("sources").lastThumbnailUrl()?.let(::cleanUrl) ?: thumbnailUrl
            return YtFeedItem.Channel(
                YtChannelItem(
                    channelId = browseId ?: contentId,
                    title = title,
                    thumbnailUrl = avatar,
                    subscriberText = allTexts.firstOrNull { it.contains("subscriber", ignoreCase = true) },
                    handle = allTexts.firstOrNull { it.startsWith("@") },
                ),
            )
        }

        if (contentType.contains("PLAYLIST") || contentType.contains("MIX") ||
            contentType.contains("PODCAST") || contentType.contains("SHOW") ||
            contentId.startsWith("VL") || playlistId != null
        ) {
            val pid = normalizePlaylistId(playlistId ?: contentId.removePrefix("VL"))
            if (pid.isBlank()) return null
            val channelName = rowTexts.firstOrNull()?.firstOrNull { part ->
                !part.equals("Playlist", ignoreCase = true) && !part.equals("Mix", ignoreCase = true) &&
                    !part.startsWith("@") && !isDurationText(part) && !part.contains("full playlist", ignoreCase = true)
            }
            val countText = allTexts.firstOrNull { it.contains("video", ignoreCase = true) && it.any { c -> c.isDigit() } }
                ?: badges.firstOrNull { badge ->
                    (badge.text.contains("video", ignoreCase = true) || badge.text.contains("episode", ignoreCase = true)) &&
                        badge.text.any { c -> c.isDigit() }
                }?.text
            return YtFeedItem.Playlist(
                YtPlaylistItem(
                    playlistId = pid,
                    title = title,
                    thumbnailUrl = thumbnailUrl,
                    videoCountText = countText,
                    channelName = channelName,
                ),
            )
        }

        if (contentType.contains("VIDEO")) {
            val channelName = rowTexts.firstOrNull()?.firstOrNull() ?: ""
            val metaRow = rowTexts.getOrNull(1)
            val viewsText = metaRow?.getOrNull(0)
                ?: allTexts.firstOrNull { it.contains("view", ignoreCase = true) }
            val publishedText = metaRow?.getOrNull(1)
                ?: allTexts.firstOrNull { it.contains("ago", ignoreCase = true) }
            return YtFeedItem.Video(
                YtVideoItem(
                    videoId = contentId,
                    title = title,
                    channelName = channelName,
                    channelId = browseId?.takeIf { it.startsWith("UC") },
                    thumbnailUrl = thumbnailUrl,
                    durationText = badges.firstNotNullOfOrNull { it.text.takeIf(::isDurationText) },
                    viewsText = viewsText?.takeUnless(::isDurationText),
                    publishedText = publishedText?.takeUnless(::isDurationText),
                    isLive = badges.any { it.style.contains("LIVE") },
                ),
            )
        }
        null
    }.getOrNull()

    // ---- Channels / playlists / TV music -----------------------------------------------

    private fun parseChannelRenderer(v: JsonObject): YtFeedItem? = runCatching {
        val title = (v.o("title")).ytText()?.cleanOrNull()
            ?: (v.o("displayName")).ytText()?.cleanOrNull()
            ?: return null
        val channelId = v.s("channelId")?.cleanOrNull()
            ?: v.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
            ?: return null
        val subscriberText = (v.o("subscriberCountText")).ytText()?.cleanOrNull()
        val videoCountText = (v.o("videoCountText")).ytText()?.cleanOrNull()
        val handle = subscriberText?.takeIf { it.startsWith("@") } ?: videoCountText?.takeIf { it.startsWith("@") }
        YtFeedItem.Channel(
            YtChannelItem(
                channelId = channelId,
                title = title,
                thumbnailUrl = thumbUrl(v.o("thumbnail")) ?: v.ytThumbnailUrl()?.let(::cleanUrl),
                subscriberText = subscriberText?.takeUnless { it.startsWith("@") },
                handle = handle,
            ),
        )
    }.getOrNull()

    private fun parsePlaylistRenderer(v: JsonObject): YtFeedItem? = runCatching {
        val title = (v.o("title")).ytText()?.cleanOrNull() ?: return null
        val playlistId = v.s("playlistId")?.cleanOrNull()
            ?: v.o("navigationEndpoint").o("watchEndpoint").s("playlistId")?.cleanOrNull()
            ?: v.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()?.removePrefix("VL")
            ?: return null
        val thumbnail = thumbUrl(v.o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("playlistVideoThumbnailRenderer").o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("playlistCustomThumbnailRenderer").o("thumbnail"))
            ?: thumbUrl(v.o("thumbnailRenderer").o("musicThumbnailRenderer").o("thumbnail"))
            ?: thumbUrl(v.a("thumbnails")?.firstOrNull() as? JsonObject)
        val channelName = (v.o("shortBylineText")).ytText()?.cleanOrNull()
            ?: (v.o("longBylineText")).ytText()?.cleanOrNull()
        YtFeedItem.Playlist(
            YtPlaylistItem(
                playlistId = normalizePlaylistId(playlistId),
                title = title,
                thumbnailUrl = thumbnail,
                videoCountText = (v.o("videoCountText")).ytText()?.cleanOrNull()
                    ?: (v.o("videoCountShortText")).ytText()?.cleanOrNull(),
                channelName = channelName,
            ),
        )
    }.getOrNull()

    private fun parseTvMusicVideo(v: JsonObject): YtFeedItem? = runCatching {
        val title = (v.o("primaryText")).ytText()?.cleanOrNull() ?: return null
        val watch = v.o("navigationEndpoint").o("watchEndpoint")
        val reel = v.o("navigationEndpoint").o("reelWatchEndpoint")
        val videoId = watch.s("videoId")?.cleanOrNull() ?: reel.s("videoId")?.cleanOrNull() ?: return null
        val channelName = (v.o("secondaryText")).ytText()?.cleanOrNull() ?: ""
        val tertiary = (v.o("tertiaryText")).ytText()?.cleanOrNull()
        val info = classifyTileLines(listOf(listOfNotNull(tertiary)))
        YtFeedItem.Video(
            YtVideoItem(
                videoId = videoId,
                title = title,
                channelName = channelName,
                channelId = null,
                thumbnailUrl = thumbUrl(v.o("thumbnail")),
                durationText = (v.o("lengthText")).ytText()?.cleanOrNull(),
                viewsText = info.viewsText,
                publishedText = info.publishedText,
            ),
        )
    }.getOrNull()

    // ---- TVs secondary-nav tabs (Subscriptions channels) -------------------------------

    private fun secondaryNavTabs(tvContent: JsonObject?): List<JsonObject> {
        val nav = tvContent.o("tvSecondaryNavRenderer") ?: return emptyList()
        val out = mutableListOf<JsonObject>()
        for (section in nav.a("sections").orEmpty()) {
            val tabs = (section as? JsonObject)?.o("tvSecondaryNavSectionRenderer").a("tabs") ?: continue
            for (tab in tabs) {
                val tabObj = tab as? JsonObject ?: continue
                val renderer = tabObj.o("tabRenderer") ?: tabObj.o("expandableTabRenderer") ?: continue
                out += renderer
            }
        }
        return out
    }

    private fun parseTabChannel(tab: JsonObject): YtChannelItem? = runCatching {
        val browse = tab.o("endpoint").o("browseEndpoint")
        val channelId = browse.s("browseId")?.cleanOrNull()?.takeIf { it.startsWith("UC") } ?: return null
        val title = (tab.o("title")).ytText()?.cleanOrNull() ?: return null
        YtChannelItem(
            channelId = channelId,
            title = title,
            thumbnailUrl = thumbUrl(tab.o("thumbnail")),
        )
    }.getOrNull()

    // ---- Continuation tokens -----------------------------------------------------------

    private fun findFeedContinuation(root: JsonObject): String? {
        val tvContent = root.o("contents").o("tvBrowseRenderer").o("content")
        tvContent.o("tvSurfaceContentRenderer")?.let { surface ->
            tokenFromSurface(surface)?.let { return it }
        }
        val contentTabs = secondaryNavTabs(tvContent).filter { it.o("content") != null }
        val preferredTab = contentTabs.firstOrNull { tab ->
            tab.o("endpoint").o("browseEndpoint").s("browseId")?.cleanOrNull() == SUBSCRIPTIONS_BROWSE_ID
        } ?: contentTabs.firstOrNull()
        preferredTab?.o("content")?.let { content ->
            val surface = content.o("tvSurfaceContentRenderer")
            if (surface != null) {
                tokenFromSurface(surface)?.let { return it }
            } else {
                tokenFromContent(content)?.let { return it }
            }
        }
        root.o("continuationContents")?.let { cc ->
            cc.o("sectionListContinuation")?.let { cont ->
                continuationFromList(cont.a("continuations"))?.let { return it }
                tokenFromTrailingItem(cont.a("contents"))?.let { return it }
            }
            for (key in listOf("gridContinuation", "horizontalListContinuation", "playlistVideoListContinuation")) {
                cc.o(key)?.let { wrapper ->
                    continuationFromList(wrapper.a("continuations"))?.let { return it }
                    tokenFromTrailingItem(wrapper.a("items") ?: wrapper.a("contents"))?.let { return it }
                }
            }
            cc.o("tvSurfaceContentContinuation")?.let { cont ->
                tokenFromNode(cont.o("continuation"))?.let { return it }
                cont.o("content")?.let { content -> tokenFromContent(content)?.let { return it } }
            }
        }
        for (items in continuationItemArrays(root)) {
            tokenFromTrailingItem(items)?.let { return it }
        }
        if (tvContent == null) {
            val contents = root.o("contents")
            if (contents != null) {
                contents.o("tvSurfaceContentRenderer")?.let { surface ->
                    tokenFromSurface(surface)?.let { return it }
                }
                tokenFromContent(contents)?.let { return it }
            }
        }
        return null
    }

    private fun tokenFromSurface(surface: JsonObject): String? {
        // Prefer the content's own next-page continuation (sectionListRenderer/gridRenderer
        // continuations or a trailing continuation item); the surface-level `continuation` is a
        // fallback (it can be a reload token for the tab).
        surface.o("content")?.let { content -> tokenFromContent(content)?.let { return it } }
        tokenFromNode(surface.o("continuation"))?.let { return it }
        return null
    }

    private fun tokenFromContent(content: JsonObject): String? {
        content.o("tvSurfaceContentRenderer")?.let { surface ->
            tokenFromSurface(surface)?.let { return it }
        }
        content.o("sectionListRenderer")?.let { sectionList ->
            continuationFromList(sectionList.a("continuations"))?.let { return it }
            tokenFromTrailingItem(sectionList.a("contents"))?.let { return it }
        }
        content.o("gridRenderer")?.let { grid ->
            continuationFromList(grid.a("continuations"))?.let { return it }
            tokenFromTrailingItem(grid.a("items") ?: grid.a("contents"))?.let { return it }
        }
        content.o("richGridRenderer")?.let { grid ->
            continuationFromList(grid.a("continuations"))?.let { return it }
            tokenFromTrailingItem(grid.a("contents"))?.let { return it }
        }
        content.o("playlistVideoListRenderer")?.let { list ->
            continuationFromList(list.a("continuations"))?.let { return it }
            tokenFromTrailingItem(list.a("contents"))?.let { return it }
        }
        content.o("sectionListContinuation")?.let { cont ->
            continuationFromList(cont.a("continuations"))?.let { return it }
            tokenFromTrailingItem(cont.a("contents"))?.let { return it }
        }
        return null
    }

    private fun continuationItemArrays(root: JsonObject): List<JsonArray> {
        val out = mutableListOf<JsonArray>()
        for (key in listOf("onResponseReceivedActions", "onResponseReceivedCommands", "onResponseReceivedEndpoints")) {
            val actions = root.a(key) ?: continue
            for (action in actions) {
                val obj = action as? JsonObject ?: continue
                obj.o("appendContinuationItemsAction")?.a("continuationItems")?.let(out::add)
                obj.o("reloadContinuationItemsCommand")?.a("continuationItems")?.let(out::add)
            }
        }
        return out
    }

    private fun continuationFromList(array: JsonArray?): String? {
        for (element in array.orEmpty()) {
            val obj = element as? JsonObject ?: continue
            obj.o("nextContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
            obj.o("reloadContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
            obj.o("nextRadioContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
            tokenFromContinuationItem(obj)?.let { return it }
        }
        return null
    }

    private fun tokenFromTrailingItem(array: JsonArray?): String? {
        val elements = array ?: return null
        for (index in elements.indices.reversed()) {
            if (elements.size - index > 2) break
            val obj = elements[index] as? JsonObject ?: continue
            val isContinuation = obj.o("continuationItemRenderer") != null || obj.o("continuationEndpoint") != null
            if (isContinuation) tokenFromContinuationItem(obj)?.let { return it }
        }
        return null
    }

    private fun tokenFromContinuationItem(obj: JsonObject): String? {
        val item = obj.o("continuationItemRenderer") ?: obj
        val endpoint = item.o("continuationEndpoint")
        endpoint.o("continuationCommand").s("token")?.cleanOrNull()?.let { return it }
        endpoint.o("commandExecutorCommand").a("commands").orEmpty().firstNotNullOfOrNull { command ->
            (command as? JsonObject)?.o("continuationCommand").s("token")?.cleanOrNull()
        }?.let { return it }
        item.o("continuationCommand").s("token")?.cleanOrNull()?.let { return it }
        item.o("button").o("buttonRenderer").o("command").o("continuationCommand").s("token")?.cleanOrNull()?.let { return it }
        return null
    }

    private fun tokenFromNode(node: JsonObject?): String? {
        val obj = node ?: return null
        tokenFromContinuationItem(obj)?.let { return it }
        obj.o("nextContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
        obj.o("reloadContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
        obj.o("nextRadioContinuationData").s("continuation")?.cleanOrNull()?.let { return it }
        obj.o("commandExecutorCommand").a("commands").orEmpty().firstNotNullOfOrNull { command ->
            (command as? JsonObject)?.o("continuationCommand").s("token")?.cleanOrNull()
        }?.let { return it }
        return null
    }

    // ---- Shared helpers -----------------------------------------------------------------

    private class ItemBucket {
        private val videos = LinkedHashMap<String, YtVideoItem>()
        private val shorts = LinkedHashMap<String, YtVideoItem>()
        private val channels = LinkedHashMap<String, YtChannelItem>()
        private val playlists = LinkedHashMap<String, YtPlaylistItem>()

        fun add(item: YtFeedItem?) {
            when (item) {
                is YtFeedItem.Video -> {
                    val video = item.video
                    if (video.videoId.isNotBlank() && video.videoId !in videos) videos[video.videoId] = video
                }
                is YtFeedItem.Short -> {
                    val video = item.video
                    if (video.videoId.isNotBlank() && video.videoId !in shorts) shorts[video.videoId] = video
                }
                is YtFeedItem.Channel -> {
                    val channel = item.channel
                    if (channel.channelId.isNotBlank() && channel.channelId !in channels) channels[channel.channelId] = channel
                }
                is YtFeedItem.Playlist -> {
                    val playlist = item.playlist
                    if (playlist.playlistId.isNotBlank() && playlist.playlistId !in playlists) {
                        playlists[playlist.playlistId] = playlist
                    }
                }
                null -> Unit
            }
        }

        fun clear() {
            videos.clear()
            shorts.clear()
            channels.clear()
            playlists.clear()
        }

        fun toShelf(title: String?, continuation: String? = null): YtHomeShelf? {
            if (videos.isEmpty() && shorts.isEmpty() && channels.isEmpty() && playlists.isEmpty()) return null
            return YtHomeShelf(
                title = title?.cleanOrNull(),
                videos = videos.values.take(MAX_ITEMS_PER_SHELF),
                shorts = shorts.values.take(MAX_ITEMS_PER_SHELF),
                channels = channels.values.take(MAX_ITEMS_PER_SHELF),
                playlists = playlists.values.take(MAX_ITEMS_PER_SHELF),
                continuation = continuation,
            )
        }
    }

    private fun YtHomeShelf.hasItems(): Boolean =
        videos.isNotEmpty() || shorts.isNotEmpty() || channels.isNotEmpty() || playlists.isNotEmpty()

    private fun menuEndpoints(menu: JsonElement?): List<JsonObject> =
        menu.o("menuRenderer").a("items").orEmpty().mapNotNull { item ->
            (item as? JsonObject)?.o("menuNavigationItemRenderer")?.o("navigationEndpoint")
        }

    private fun menuPlaylistId(menu: JsonElement?): String? =
        menuEndpoints(menu).firstNotNullOfOrNull { endpoint ->
            endpoint.o("watchEndpoint").s("playlistId")?.cleanOrNull()
                ?: endpoint.o("watchPlaylistEndpoint").s("playlistId")?.cleanOrNull()
        }

    private fun menuBrowseId(menu: JsonElement?): String? =
        menuEndpoints(menu).firstNotNullOfOrNull { endpoint ->
            endpoint.o("browseEndpoint").s("browseId")?.cleanOrNull()
        }

    private fun thumbUrl(holder: JsonElement?): String? {
        val obj = holder as? JsonObject ?: return null
        val list = obj.a("thumbnails") ?: obj.a("sources") ?: return null
        val urls = list.mapNotNull { entry ->
            val url = (entry as? JsonObject)?.s("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            cleanUrl(url)
        }
        if (urls.isEmpty()) return null
        return urls.getOrElse(3) { urls.last() }
    }

    private fun cleanUrl(url: String): String {
        val fixed = if (url.startsWith("//")) "https:$url" else url
        return fixed.replace("\\u0026", "&").replace("&amp;", "&")
    }
}
