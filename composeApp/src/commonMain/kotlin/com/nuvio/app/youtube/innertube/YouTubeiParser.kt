package com.nuvio.app.youtube.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Defensive parser for InnerTube responses used by the native OneTube client.
 *
 * All shapes were checked against live responses fetched from https://www.youtube.com/youtubei/v1
 * during development (anon, hl=en, gl=US). Supported response shapes:
 *
 * ## Home (`browse` with `browseId=FEwhat_to_watch`)
 * - **ANDROID_VR** (primary, verified live):
 *   `contents.singleColumnBrowseResultsRenderer.tabs[0].tabRenderer.content.sectionListRenderer.contents[]`
 *   -> `shelfRenderer{ title, content.verticalListRenderer.items[].compactVideoRenderer }`.
 *   Continuation token: `...sectionListRenderer.continuations[].nextContinuationData.continuation`.
 *   Continuation page (verified live): `continuationContents.sectionListContinuation.contents[].shelfRenderer`.
 * - **WEB** (classic fallback, parsed but the anonymous WEB `FEwhat_to_watch` probe only returned a
 *   nudged/empty grid): `twoColumnBrowseResultsRenderer.tabs[].tabRenderer.content.richGridRenderer.contents[]`
 *   -> `richItemRenderer.content.{videoRenderer, lockupViewModel, shortsLockupViewModel, ...}` /
 *   `richSectionRenderer.content.{richShelfRenderer, gridShelfViewModel, ...}`, and
 *   `continuationContents.richGridContinuation`.
 * - Also handled: `reelShelfRenderer{ items[].reelItemRenderer }`, `gridShelfViewModel`,
 *   `richShelfRenderer`, `horizontalListRenderer`, `gridRenderer`, `itemSectionRenderer`.
 *
 * ## Search (`search`)
 * - **ANDROID_VR** (primary for normal video search, verified live with `params=EgIQAQ%3D%3D`):
 *   `contents.sectionListRenderer.contents[0].itemSectionRenderer.contents[].compactVideoRenderer`;
 *   continuation in `itemSectionRenderer.continuations[].nextContinuationData.continuation`, response
 *   items in `continuationContents.itemSectionContinuation.contents[]`.
 * - **WEB** (verified live with `params=EgIQAQ%3D%3D` for videos and `params=EgIYAQ%3D%3D` for Shorts):
 *   `contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents[].itemSectionRenderer.contents[]`
 *   -> `videoRenderer`, `lockupViewModel` (video / playlist / Mix), `gridShelfViewModel` ->
 *   `shortsLockupViewModel`, `channelRenderer`, `playlistRenderer`. Continuation token:
 *   `continuationItemRenderer.continuationEndpoint.continuationCommand.token`; continuation page:
 *   `onResponseReceivedCommands[].appendContinuationItemsAction.continuationItems[]`.
 *
 * ## Watch (`next` with `videoId`)
 * - **ANDROID_VR** (primary, verified live for a normal video and a live stream):
 *   `contents.singleColumnWatchNextResults.results.watchNextTabbedResultsRenderer.tabs[0]`
 *   -> `videoMetadataRenderer` (title, viewCountText, dateText, description, likeButton.likeButtonRenderer,
 *   owner.videoOwnerRenderer). Related videos: `tabs[1]` item sections' `compactVideoRenderer` items.
 *   Related token: `itemSectionRenderer.continuations[].nextContinuationData.continuation`.
 *   Comments token/count: `engagementPanels[].engagementPanelSectionListRenderer` with
 *   `panelIdentifier=comment-item-section` -> `header.engagementPanelTitleHeaderRenderer.contextualInfo`
 *   and `content.sectionListRenderer.continuations[].reloadContinuationData.continuation`.
 * - **WEB** (fallback, verified live):
 *   `contents.twoColumnWatchNextResults.results.results.contents[]` -> `videoPrimaryInfoRenderer`,
 *   `videoSecondaryInfoRenderer` (owner.videoOwnerRenderer, attributedDescription); related:
 *   `twoColumnWatchNextResults.secondaryResults.secondaryResults.results[].lockupViewModel`;
 *   `engagementPanels[].engagementPanelSectionListRenderer` `panelIdentifier=engagement-panel-comments-section`
 *   -> `content.sectionListRenderer.contents[].itemSectionRenderer.contents[].continuationItemRenderer`.
 *   `videoDescriptionHeaderRenderer` / Likes `factoidRenderer` are used as text fallbacks.
 *
 * ## Comments (`next` with `continuation` token from watch)
 * - **ANDROID_VR** (primary, verified live):
 *   `continuationContents.sectionListContinuation.contents[].itemSectionRenderer.contents[]`
 *   -> `commentThreadRenderer.comment.commentRenderer` (authorText, authorThumbnail, contentText,
 *   publishedTimeText, voteCount, replyCount, actionButtons). Next page token:
 *   `itemSectionRenderer.continuations[].nextContinuationData.continuation`.
 * - **WEB** (fallback, verified live):
 *   `frameworkUpdates.entityBatchUpdate.mutations[].payload.commentEntityPayload` joined with
 *   `onResponseReceivedEndpoints[].reloadContinuationItemsCommand.continuationItems[].commentThreadRenderer.commentViewModel`;
 *   next page token: trailing `continuationItemRenderer.continuationEndpoint.continuationCommand.token`.
 *
 * Every item parse is isolated with `runCatching`; unknown renderers are skipped, never thrown.
 */
object YouTubeiParser {

    /** Parses a `browse` Home response or Home continuation response. */
    fun parseHome(json: JsonObject): YtHomeFeed = runCatching { buildHomeFeed(json) }.getOrElse { YtHomeFeed(emptyList()) }

    /** Parses a `search` response or search continuation response (videos, Shorts, channels, playlists). */
    fun parseSearch(json: JsonObject): YtSearchResults =
        runCatching { buildSearchResults(json) }.getOrElse { YtSearchResults() }

    /** Parses a `next` watch response for [videoId]. */
    fun parseWatch(json: JsonObject, videoId: String): YtWatchInfo =
        runCatching { buildWatchInfo(json, videoId) }.getOrElse {
            YtWatchInfo(videoId = videoId, title = "", channelName = "", channelId = null)
        }

    /** Parses a comments page fetched from `next` with a comments continuation token. */
    fun parseComments(json: JsonObject): YtCommentsPage =
        runCatching { buildCommentsPage(json) }.getOrElse { YtCommentsPage(emptyList()) }

    /** Parses a related-videos continuation response (or a whole watch response's related list). */
    fun parseRelated(json: JsonObject): YtRelatedPage =
        runCatching { buildRelatedPage(json) }.getOrElse { YtRelatedPage() }

    /**
     * Parses a channel `browse` response: the channel page (header + tabs + selected tab content)
     * or a continuation page (content items only), fetched with `browseId = "UC..."` (and optional
     * tab `params` / `continuation`).
     */
    fun parseChannel(json: JsonObject, channelId: String): YtChannelPage =
        runCatching { buildChannelPage(json, channelId) }.getOrElse { YtChannelPage(channelId = channelId) }

    /** Parses a playlist `browse` response (`browseId = VL<playlistId>`), initial or continuation. */
    fun parsePlaylist(json: JsonObject, playlistId: String): YtPlaylistPage =
        runCatching { buildPlaylistPage(json, playlistId) }.getOrElse { YtPlaylistPage(playlistId = playlistId) }

    /**
     * Parses the caption/subtitle tracks from a `player` response
     * (`captions.playerCaptionsTracklistRenderer.captionTracks[]`). A `next` watch response that
     * happens to carry the same block is accepted too.
     */
    fun parseCaptionTracks(json: JsonObject): List<YtCaptionTrack> =
        runCatching { buildCaptionTracks(json) }.getOrElse { emptyList() }

    /**
     * Storyboard sprite-sheet spec from a `player` response: `storyboards.playerStoryboardSpecRenderer.spec`
     * (falling back to the live storyboard block, or a nested renderer anywhere in the response).
     */
    fun parseStoryboardSpec(json: JsonObject): String? = runCatching {
        val storyboards = json.o("storyboards") ?: return@runCatching null
        val regular = storyboards.o("playerStoryboardSpecRenderer")
            ?: collectObjects(storyboards, "playerStoryboardSpecRenderer").firstOrNull()
        val live = storyboards.o("playerLiveStoryboardSpecRenderer")
            ?: collectObjects(storyboards, "playerLiveStoryboardSpecRenderer").firstOrNull()
        (regular?.s("spec") ?: live?.s("spec"))?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /**
     * Parses one page of `live_chat/get_live_chat`: text messages, paid messages/stickers,
     * memberships and the pinned banner, plus the continuation token for the next poll.
     */
    fun parseLiveChat(json: JsonObject): YtLiveChatPage =
        runCatching { buildLiveChatPage(json) }.getOrElse { YtLiveChatPage() }

    /**
     * Finds the next continuation token in a response, handling the shapes observed live:
     * 1. `continuationItemRenderer.continuationEndpoint.continuationCommand.token`
     *    (also `commandExecutorCommand.commands[].continuationCommand.token` and `button.buttonRenderer.command`)
     *    — WEB search, WEB Shorts search, WEB related/comments continuation pages.
     * 2. `nextContinuationData.continuation` — ANDROID_VR home/search/watch/related/comments.
     * 3. any `continuationCommand.token` — older envelopes / chip rows.
     * 4. `reloadContinuationData.continuation` — last resort (e.g. an empty home continuation
     *    that needs one refresh hop; [reloadContinuationToken] detects that case).
     */
    fun findContinuationToken(json: JsonObject): String? = findContinuationTokenIn(json)

    /**
     * Same as [findContinuationToken] but on any JSON subtree, used to scope token discovery to a
     * feed container (channel tabs embed unrelated engagement-panel tokens in their headers).
     */
    internal fun findContinuationTokenIn(root: JsonElement?): String? {
        return runCatching {
            // 1. continuationItemRenderer (WEB / classic), skipping reply-expansion tokens inside comment replies.
            for (cir in collectContinuationItemRenderers(root)) {
                tokenFromContinuationEndpoint(cir.o("continuationEndpoint"))?.let { return it }
                cir.o("button").o("buttonRenderer").o("command")?.let { cmd ->
                    tokenFromContinuationEndpoint(cmd)?.let { return it }
                }
            }
            // 2. nextContinuationData (ANDROID_VR)
            for (ncd in collectObjects(root, "nextContinuationData")) {
                ncd.s("continuation")?.cleanOrNull()?.let { return it }
            }
            // 3. continuationCommand.token anywhere (e.g. WEB continuationItemViewModel)
            for (cc in collectObjects(root, "continuationCommand")) {
                cc.s("token")?.cleanOrNull()?.let { return it }
            }
            // 4. reloadContinuationData
            for (rcd in collectObjects(root, "reloadContinuationData")) {
                rcd.s("continuation")?.cleanOrNull()?.let { return it }
            }
            null
        }.getOrNull()
    }

    /**
     * Token for an empty Home continuation that YouTube answered with a refresh token instead of
     * shelves (`continuationContents.sectionListContinuation.continuations[].reloadContinuationData`).
     * Re-sending that token yields the actual shelves (verified live against ANDROID_VR).
     */
    internal fun reloadContinuationToken(json: JsonObject): String? {
        val cont = json.o("continuationContents").o("sectionListContinuation") ?: return null
        if (!cont.a("contents").isNullOrEmpty()) return null
        for (el in cont.a("continuations").orEmpty()) {
            val token = (el as? JsonObject)?.o("reloadContinuationData")?.s("continuation")?.cleanOrNull()
            if (token != null) return token
        }
        return null
    }

    /** Continuation token for related videos from either a watch page or a related continuation page. */
    internal fun findRelatedContinuation(json: JsonObject): String? {
        return runCatching {
            // VR related continuation envelope: continuationContents.itemSectionContinuation.continuations[].nextContinuationData
            json.o("continuationContents").o("itemSectionContinuation")?.let { cont ->
                firstNextContinuationToken(cont)?.let { return it }
                for (cir in collectContinuationItemRenderers(cont)) {
                    tokenFromContinuationEndpoint(cir.o("continuationEndpoint"))?.let { return it }
                }
            }
            // WEB related continuation envelope: onResponseReceivedEndpoints[].appendContinuationItemsAction
            for (items in continuationItemLists(json)) {
                tokenFromContinuationItems(items)?.let { return it }
            }
            val contents = json.o("contents")
            // WEB watch page: secondaryResults.secondaryResults.results[].continuationItemRenderer
            contents.o("twoColumnWatchNextResults").o("secondaryResults").o("secondaryResults").a("results")?.let { results ->
                tokenFromContinuationItems(results)?.let { return it }
            }
            // ANDROID_VR watch page: watchNextTabbedResultsRenderer.tabs[1..] itemSectionRenderer continuations
            val tabs = contents.o("singleColumnWatchNextResults").o("results").o("watchNextTabbedResultsRenderer").a("tabs")
            if (tabs != null) {
                for (i in 1 until tabs.size) {
                    val tab = tabs[i] as? JsonObject ?: continue
                    val slr = tab.o("tabRenderer").o("content").o("sectionListRenderer") ?: continue
                    for (sec in slr.a("contents").orEmpty()) {
                        val isr = (sec as? JsonObject)?.o("itemSectionRenderer") ?: continue
                        firstNextContinuationToken(isr)?.let { return it }
                    }
                    firstNextContinuationToken(slr)?.let { return it }
                }
            }
            null
        }.getOrNull()
    }

    /** Continuation token that loads the first page of comments from a watch `next` response. */
    internal fun findCommentsContinuation(json: JsonObject): String? {
        return runCatching {
            val panel = findCommentsPanel(json) ?: return@runCatching null
            findContinuationToken(panel.o("content") ?: return@runCatching null)
        }.getOrNull()
    }

    /**
     * Comments count text from the watch page. Verified live:
     * `engagementPanels[].engagementPanelSectionListRenderer.header.engagementPanelTitleHeaderRenderer.contextualInfo`
     * (e.g. "2.4M").
     */
    internal fun findCommentsCountText(json: JsonObject): String? {
        return runCatching {
            findCommentsPanel(json)?.let { panel ->
                val header = panel.o("header").o("engagementPanelTitleHeaderRenderer")
                (header.o("contextualInfo").ytText() ?: header.o("countText").ytText())?.cleanOrNull()?.let { return it }
            }
            for (header in collectObjects(json, "commentsHeaderRenderer")) {
                (header.o("countText").ytText() ?: header.o("contextualInfo").ytText())?.cleanOrNull()?.let { return it }
            }
            null
        }.getOrNull()
    }

    /**
     * Live chat continuation token from a watch `next` response (live streams only). Verified shapes:
     * - ANDROID_VR: `contents.singleColumnWatchNextResults.conversationBar.liveChatRenderer.continuations[].reloadContinuationData.continuation`
     * - WEB: `contents.twoColumnWatchNextResults.conversationBar.liveChatRenderer.continuations[]`
     * Also accepts a `liveChatRenderer` inside a live-chat engagement panel.
     */
    internal fun findLiveChatContinuation(json: JsonObject): String? {
        return runCatching {
            val contents = json.o("contents")
            liveChatRendererToken(contents.o("singleColumnWatchNextResults").o("conversationBar").o("liveChatRenderer"))?.let { return it }
            liveChatRendererToken(contents.o("twoColumnWatchNextResults").o("conversationBar").o("liveChatRenderer"))?.let { return it }
            if (json.a("engagementPanels") != null) {
                for (panel in collectObjects(json, "engagementPanelSectionListRenderer")) {
                    val id = panel.s("panelIdentifier").orEmpty()
                    val targetId = panel.s("targetId").orEmpty()
                    if (
                        id.contains("live-chat", ignoreCase = true) || id.contains("live_chat", ignoreCase = true) ||
                        targetId.contains("live-chat", ignoreCase = true) || targetId.contains("live_chat", ignoreCase = true)
                    ) {
                        val content = panel.o("content")
                        liveChatRendererToken(content.o("liveChatRenderer"))?.let { return it }
                        liveChatRendererToken(panel.o("liveChatRenderer"))?.let { return it }
                        findContinuationToken(content ?: panel)?.let { return it }
                    }
                }
            }
            null
        }.getOrNull()
    }

    /** All `continuationItems` arrays produced by append/reload continuation actions in [json]. */
    internal fun continuationItemLists(json: JsonObject): List<JsonArray> {
        val out = mutableListOf<JsonArray>()
        for (containerKey in arrayOf("onResponseReceivedCommands", "onResponseReceivedEndpoints", "onResponseReceivedActions")) {
            val actions = json.a(containerKey) ?: continue
            for (el in actions) {
                val action = el as? JsonObject ?: continue
                action.o("appendContinuationItemsAction")?.a("continuationItems")?.let(out::add)
                action.o("reloadContinuationItemsCommand")?.a("continuationItems")?.let(out::add)
            }
        }
        return out
    }
}

// ---- Home -------------------------------------------------------------------

private fun buildHomeFeed(json: JsonObject): YtHomeFeed {
    val shelves = mutableListOf<YtHomeShelf>()

    fun consumeSections(sections: JsonArray?) {
        sections?.forEach { el ->
            val section = el as? JsonObject ?: return@forEach
            appendHomeSection(section, shelves)
        }
    }

    // Browse tabs: ANDROID_VR uses singleColumnBrowseResultsRenderer + sectionListRenderer;
    // WEB uses twoColumnBrowseResultsRenderer + richGridRenderer.
    val tabs = json.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")
        ?: json.o("contents").o("twoColumnBrowseResultsRenderer").a("tabs")
    tabs?.forEach { tab ->
        val content = (tab as? JsonObject)?.o("tabRenderer").o("content") ?: return@forEach
        content.o("sectionListRenderer")?.let { consumeSections(it.a("contents")) }
        content.o("richGridRenderer")?.let { appendRichGrid(it.a("contents"), shelves) }
    }
    json.o("contents").o("sectionListRenderer")?.let { consumeSections(it.a("contents")) }

    // Continuation envelopes (verified live for ANDROID_VR: sectionListContinuation.contents[].shelfRenderer).
    json.o("continuationContents")?.let { cont ->
        cont.o("sectionListContinuation")?.let { consumeSections(it.a("contents")) }
        cont.o("richGridContinuation")?.let { appendRichGrid(it.a("contents"), shelves) }
        cont.o("itemSectionContinuation")?.let { appendItemSectionContents(null, it.a("contents"), shelves) }
    }
    // Action/command continuation items (WEB reload/append shapes).
    for (items in YouTubeiParser.continuationItemLists(json)) appendHomeContinuationItems(items, shelves)

    return YtHomeFeed(
        shelves = shelves.filter { it.hasContent() },
        continuation = YouTubeiParser.findContinuationToken(json),
    )
}

private fun YtHomeShelf.hasContent(): Boolean =
    videos.isNotEmpty() || shorts.isNotEmpty() || channels.isNotEmpty() || playlists.isNotEmpty()

private fun appendHomeSection(section: JsonObject, out: MutableList<YtHomeShelf>) {
    val shelf = section.o("shelfRenderer")
    if (shelf != null) {
        val bucket = ItemBucket()
        bucket.consumeShelfContent(shelf.o("content"))
        bucket.toShelf(shelf.o("title").ytText())?.let(out::add)
        return
    }
    val richShelf = section.o("richShelfRenderer")
    if (richShelf != null) {
        val bucket = ItemBucket()
        bucket.consumeRichShelfContents(richShelf.a("contents") ?: richShelf.a("items"))
        val title = richShelf.o("title").ytText()
            ?: richShelf.o("header").o("richShelfHeaderRenderer").o("title").ytText()
        bucket.toShelf(title)?.let(out::add)
        return
    }
    val reelShelf = section.o("reelShelfRenderer")
    if (reelShelf != null) {
        val bucket = ItemBucket()
        for (el in reelShelf.a("items").orEmpty()) {
            val reel = (el as? JsonObject)?.o("reelItemRenderer") ?: continue
            bucket.addVideo(parseReelItem(reel))
        }
        bucket.toShelf(reelShelf.o("title").ytText())?.let(out::add)
        return
    }
    val richSection = section.o("richSectionRenderer")
    if (richSection != null) {
        val header = richSection.o("header")
        val title = header.o("richSectionHeaderRenderer").o("title").ytText()
            ?: header.o("richShelfHeaderRenderer").o("title").ytText()
        richSection.o("content")?.let { appendRichContent(it, title, out) }
        return
    }
    val itemSection = section.o("itemSectionRenderer")
    if (itemSection != null) {
        appendItemSectionContents(sectionHeaderTitle(itemSection.o("header")), itemSection.a("contents"), out)
        return
    }
    val richGrid = section.o("richGridRenderer")
    if (richGrid != null) {
        appendRichGrid(richGrid.a("contents"), out)
        return
    }
    // A section may be a bare renderer.
    val bucket = ItemBucket()
    bucket.consumeAnyObject(section)
    bucket.toShelf(null)?.let(out::add)
}

private fun sectionHeaderTitle(header: JsonObject?): String? {
    val h = header ?: return null
    return h.o("itemSectionHeaderRenderer").o("title").ytText()
        ?: h.o("shelfHeaderRenderer").o("title").ytText()
        ?: h.o("richSectionHeaderRenderer").o("title").ytText()
        ?: h.o("richShelfHeaderRenderer").o("title").ytText()
}

private fun appendItemSectionContents(title: String?, contents: JsonArray?, out: MutableList<YtHomeShelf>) {
    if (contents == null) return
    val loose = ItemBucket()
    for (el in contents) {
        val item = el as? JsonObject ?: continue
        val isShelf = item.o("shelfRenderer") != null || item.o("richShelfRenderer") != null ||
            item.o("reelShelfRenderer") != null || item.o("richSectionRenderer") != null
        if (isShelf) {
            loose.toShelf(null)?.let(out::add)
            loose.clear()
            appendHomeSection(item, out)
        } else {
            loose.consumeAnyObject(item)
        }
    }
    loose.toShelf(title)?.let(out::add)
}

private fun appendRichGrid(entries: JsonArray?, out: MutableList<YtHomeShelf>) {
    if (entries == null) return
    val loose = ItemBucket()
    fun flush() {
        loose.toShelf(null)?.let(out::add)
        loose.clear()
    }
    for (el in entries) {
        val entry = el as? JsonObject ?: continue
        val richSection = entry.o("richSectionRenderer")
        if (richSection != null) {
            flush()
            val header = richSection.o("header")
            val title = header.o("richShelfHeaderRenderer").o("title").ytText()
                ?: header.o("richSectionHeaderRenderer").o("title").ytText()
            richSection.o("content")?.let { appendRichContent(it, title, out) }
            continue
        }
        if (entry.o("richShelfRenderer") != null) {
            flush()
            appendHomeSection(entry, out)
            continue
        }
        val richItem = entry.o("richItemRenderer")
        if (richItem != null) {
            richItem.o("content")?.let { loose.consumeAnyObject(it) }
            continue
        }
        loose.consumeAnyObject(entry)
    }
    flush()
}

private fun appendRichContent(content: JsonObject, title: String?, out: MutableList<YtHomeShelf>) {
    val richShelf = content.o("richShelfRenderer")
    if (richShelf != null) {
        val bucket = ItemBucket()
        bucket.consumeRichShelfContents(richShelf.a("contents") ?: richShelf.a("items"))
        bucket.toShelf(richShelf.o("title").ytText() ?: title)?.let(out::add)
        return
    }
    val shelf = content.o("shelfRenderer")
    if (shelf != null) {
        val bucket = ItemBucket()
        bucket.consumeShelfContent(shelf.o("content"))
        bucket.toShelf(shelf.o("title").ytText() ?: title)?.let(out::add)
        return
    }
    val reelShelf = content.o("reelShelfRenderer")
    if (reelShelf != null) {
        val bucket = ItemBucket()
        for (el in reelShelf.a("items").orEmpty()) {
            val reel = (el as? JsonObject)?.o("reelItemRenderer") ?: continue
            bucket.addVideo(parseReelItem(reel))
        }
        bucket.toShelf(reelShelf.o("title").ytText() ?: title)?.let(out::add)
        return
    }
    val gridShelf = content.o("gridShelfViewModel")
    if (gridShelf != null) {
        val bucket = ItemBucket()
        for (el in gridShelf.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
        bucket.toShelf(title ?: gridShelf.o("title").ytText())?.let(out::add)
        return
    }
    val bucket = ItemBucket()
    bucket.consumeAnyObject(content)
    bucket.toShelf(title)?.let(out::add)
}

private fun appendHomeContinuationItems(items: JsonArray, out: MutableList<YtHomeShelf>) {
    val loose = ItemBucket()
    fun flush() {
        loose.toShelf(null)?.let(out::add)
        loose.clear()
    }
    for (el in items) {
        val item = el as? JsonObject ?: continue
        val itemSection = item.o("itemSectionRenderer")
        if (itemSection != null) {
            flush()
            appendItemSectionContents(sectionHeaderTitle(itemSection.o("header")), itemSection.a("contents"), out)
            continue
        }
        val isShelf = item.o("shelfRenderer") != null || item.o("richShelfRenderer") != null ||
            item.o("reelShelfRenderer") != null || item.o("richSectionRenderer") != null
        if (isShelf) {
            flush()
            appendHomeSection(item, out)
            continue
        }
        loose.consumeAnyObject(item)
    }
    flush()
}

// ---- Search -----------------------------------------------------------------

private fun buildSearchResults(json: JsonObject): YtSearchResults {
    val bucket = ItemBucket()
    // ANDROID_VR: contents.sectionListRenderer.contents[].itemSectionRenderer.contents[].compactVideoRenderer
    json.o("contents").o("sectionListRenderer")?.let { consumeSearchSections(it.a("contents"), bucket) }
    // WEB: contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents[]
    json.o("contents").o("twoColumnSearchResultsRenderer").o("primaryContents").o("sectionListRenderer")?.let {
        consumeSearchSections(it.a("contents"), bucket)
    }
    // Continuation envelopes: VR itemSectionContinuation; WEB appendContinuationItemsAction (below).
    json.o("continuationContents")?.let { cont ->
        cont.o("itemSectionContinuation")?.let { bucket.consumeAll(it.a("contents")) }
        cont.o("sectionListContinuation")?.let { consumeSearchSections(it.a("contents"), bucket) }
    }
    for (items in YouTubeiParser.continuationItemLists(json)) {
        for (el in items) {
            val item = el as? JsonObject ?: continue
            val itemSection = item.o("itemSectionRenderer")
            if (itemSection != null) {
                bucket.consumeAll(itemSection.a("contents"))
            } else {
                bucket.consumeAnyObject(item)
            }
        }
    }
    return YtSearchResults(
        videos = bucket.videos.values.toList(),
        shorts = bucket.shorts.values.toList(),
        channels = bucket.channels.values.toList(),
        playlists = bucket.playlists.values.toList(),
        continuation = YouTubeiParser.findContinuationToken(json),
    )
}

private fun consumeSearchSections(sections: JsonArray?, bucket: ItemBucket) {
    if (sections == null) return
    for (el in sections) {
        val section = el as? JsonObject ?: continue
        val itemSection = section.o("itemSectionRenderer")
        if (itemSection != null) {
            bucket.consumeAll(itemSection.a("contents"))
            continue
        }
        val richSection = section.o("richSectionRenderer")
        if (richSection != null) {
            richSection.o("content")?.let(bucket::consumeAnyObject)
            continue
        }
        bucket.consumeAnyObject(section)
    }
}

// ---- Watch ------------------------------------------------------------------

private fun buildWatchInfo(json: JsonObject, requestedVideoId: String): YtWatchInfo {
    var parsedVideoId: String? = null
    var title: String? = null
    var channelName: String? = null
    var channelId: String? = null
    var channelAvatarUrl: String? = null
    var subscriberText: String? = null
    var viewCountText: String? = null
    var dateText: String? = null
    var likeText: String? = null
    var description: String? = null
    val badges = mutableListOf<BadgeInfo>()

    // --- ANDROID_VR watch page: tabs[0] -> videoMetadataRenderer
    val metadata = collectObjects(json, "videoMetadataRenderer").firstOrNull()
    if (metadata != null) {
        parsedVideoId = metadata.s("videoId")?.cleanOrNull()
        title = metadata.o("title").ytText()?.cleanOrNull()
        viewCountText = (metadata.o("viewCountText").ytText() ?: metadata.o("shortViewCountText").ytText())?.cleanOrNull()
        dateText = metadata.o("dateText").ytText()?.cleanOrNull()
        description = metadata.o("description").ytText()?.cleanOrNull()
        val like = metadata.o("likeButton").o("likeButtonRenderer")
        likeText = like.o("likeCountText").ytText()?.cleanOrNull()
            ?: like.o("likeCountWithLikeText").ytText()?.cleanOrNull()
            ?: like.intVal("likeCount")?.takeIf { it > 0 }?.toString()
        val owner = metadata.o("owner").o("videoOwnerRenderer")
        if (owner != null) {
            channelName = owner.o("title").ytText()?.cleanOrNull()
            channelId = owner.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
                ?: owner.o("subscribeButton").o("subscribeButtonRenderer").s("channelId")?.cleanOrNull()
            channelAvatarUrl = owner.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: owner.ytThumbnailUrl()
            subscriberText = owner.o("subscriberCountText").ytText()?.cleanOrNull()
                ?: owner.s("subscriberCountText")?.cleanOrNull()
        }
        badges += collectBadges(metadata)
    }

    // --- WEB / classic two-column watch page: contents.twoColumnWatchNextResults.results.results.contents[]
    val twoCol = json.o("contents").o("twoColumnWatchNextResults").o("results").o("results").a("contents")
    if (twoCol != null) {
        val primary = twoCol.firstNotNullOfOrNull { (it as? JsonObject)?.o("videoPrimaryInfoRenderer") }
        val secondary = twoCol.firstNotNullOfOrNull { (it as? JsonObject)?.o("videoSecondaryInfoRenderer") }
        if (primary != null) {
            if (title.isNullOrBlank()) title = primary.o("title").ytText()?.cleanOrNull()
            if (viewCountText.isNullOrBlank()) {
                val vc = primary.o("viewCount").o("videoViewCountRenderer")
                viewCountText = (vc.o("viewCount").ytText() ?: vc.o("shortViewCount").ytText() ?: primary.o("viewCount").ytText())?.cleanOrNull()
            }
            if (dateText.isNullOrBlank()) {
                dateText = (primary.o("dateText").ytText() ?: primary.o("relativeDateText").ytText())?.cleanOrNull()
            }
            badges += collectBadges(primary)
        }
        if (secondary != null) {
            val owner = secondary.o("owner").o("videoOwnerRenderer")
            if (owner != null) {
                if (channelName.isNullOrBlank()) channelName = owner.o("title").ytText()?.cleanOrNull()
                if (channelId.isNullOrBlank()) {
                    channelId = owner.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
                        ?: owner.o("subscribeButton").o("subscribeButtonRenderer").s("channelId")?.cleanOrNull()
                }
                if (channelAvatarUrl.isNullOrBlank()) {
                    channelAvatarUrl = owner.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: owner.ytThumbnailUrl()
                }
                if (subscriberText.isNullOrBlank()) {
                    subscriberText = owner.o("subscriberCountText").ytText()?.cleanOrNull()
                        ?: owner.s("subscriberCountText")?.cleanOrNull()
                }
            }
            if (description.isNullOrBlank()) {
                description = (secondary.o("attributedDescription").ytText() ?: secondary.o("description").ytText())?.cleanOrNull()
            }
        }
    }

    // --- WEB structured-description fallbacks (videoDescriptionHeaderRenderer + Likes factoid)
    val descHeader = collectObjects(json, "videoDescriptionHeaderRenderer").firstOrNull()
    if (descHeader != null) {
        if (title.isNullOrBlank()) title = descHeader.o("title").ytText()?.cleanOrNull()
        if (channelName.isNullOrBlank()) channelName = descHeader.o("channel").ytText()?.cleanOrNull()
        if (viewCountText.isNullOrBlank()) viewCountText = descHeader.o("views").ytText()?.cleanOrNull()
        if (dateText.isNullOrBlank()) dateText = descHeader.o("publishDate").ytText()?.cleanOrNull()
    }
    if (likeText.isNullOrBlank()) {
        for (factoid in collectObjects(json, "factoidRenderer")) {
            val label = factoid.o("label").ytText().orEmpty()
            if (label.equals("Likes", ignoreCase = true)) {
                likeText = factoid.o("value").ytText()?.cleanOrNull()
                if (!likeText.isNullOrBlank()) break
            }
        }
    }
    if (likeText.isNullOrBlank()) {
        val likeRenderer = collectObjects(json, "likeButtonRenderer").firstOrNull()
        likeText = likeRenderer?.o("likeCountText")?.ytText()?.cleanOrNull()
            ?: likeRenderer?.intVal("likeCount")?.takeIf { it > 0 }?.toString()
    }

    // --- Live / upcoming heuristics (badges, "N watching/waiting" counts, streaming/scheduled date text).
    val watching = viewCountText?.contains("watching", ignoreCase = true) == true
    val waiting = viewCountText?.contains("waiting", ignoreCase = true) == true
    val scheduledDate = dateText?.let { d ->
        d.contains("scheduled", ignoreCase = true) || d.contains("premiere", ignoreCase = true) ||
            d.contains("upcoming", ignoreCase = true)
    } == true
    val startedStreaming = dateText?.contains("started streaming", ignoreCase = true) == true
    val isUpcoming = badges.any(::isUpcomingBadge) || waiting || scheduledDate
    val isLive = !isUpcoming && (badges.any(::isLiveBadge) || watching || startedStreaming)

    return YtWatchInfo(
        videoId = requestedVideoId.trim().ifEmpty { parsedVideoId.orEmpty() },
        title = title.orEmpty(),
        channelName = channelName.orEmpty(),
        channelId = channelId,
        channelAvatarUrl = channelAvatarUrl,
        subscriberText = subscriberText,
        viewCountText = viewCountText,
        dateText = dateText,
        likeText = likeText,
        description = description,
        isLive = isLive,
        isUpcoming = isUpcoming,
        related = collectRelatedVideos(json),
        relatedContinuation = YouTubeiParser.findRelatedContinuation(json),
        commentsContinuation = YouTubeiParser.findCommentsContinuation(json),
        commentsCountText = YouTubeiParser.findCommentsCountText(json),
        captionTracks = YouTubeiParser.parseCaptionTracks(json),
        liveChatContinuation = YouTubeiParser.findLiveChatContinuation(json),
        storyboardSpec = YouTubeiParser.parseStoryboardSpec(json),
    )
}

private fun collectRelatedVideos(json: JsonObject): List<YtVideoItem> {
    val out = LinkedHashMap<String, YtVideoItem>()

    fun add(obj: JsonObject) {
        val video = parseVideoFromAny(obj) ?: return
        if (video.videoId !in out) out[video.videoId] = video
    }

    val contents = json.o("contents")
    // ANDROID_VR: watchNextTabbedResultsRenderer.tabs[].tabRenderer.content.sectionListRenderer.contents[]
    //              -> itemSectionRenderer.contents[].compactVideoRenderer
    val tabs = contents.o("singleColumnWatchNextResults").o("results").o("watchNextTabbedResultsRenderer").a("tabs")
    if (tabs != null) {
        for (tab in tabs) {
            val slr = (tab as? JsonObject)?.o("tabRenderer").o("content").o("sectionListRenderer") ?: continue
            for (sec in slr.a("contents").orEmpty()) {
                val itemSection = (sec as? JsonObject)?.o("itemSectionRenderer") ?: continue
                for (el in itemSection.a("contents").orEmpty()) (el as? JsonObject)?.let { add(it) }
            }
        }
    }
    // WEB: contents.twoColumnWatchNextResults.secondaryResults.secondaryResults.results[] -> lockupViewModel
    contents.o("twoColumnWatchNextResults").o("secondaryResults").o("secondaryResults").a("results")?.let { results ->
        for (el in results) (el as? JsonObject)?.let { add(it) }
    }
    return out.values.toList()
}

private fun buildRelatedPage(json: JsonObject): YtRelatedPage {
    val videos = LinkedHashMap<String, YtVideoItem>()

    fun add(obj: JsonObject) {
        val video = parseVideoFromAny(obj) ?: return
        if (video.videoId !in videos) videos[video.videoId] = video
    }

    // VR related continuation envelope: continuationContents.itemSectionContinuation.contents[]
    json.o("continuationContents")?.let { cont ->
        cont.o("itemSectionContinuation")?.a("contents")?.forEach { el -> (el as? JsonObject)?.let { add(it) } }
        cont.o("sectionListContinuation")?.a("contents")?.forEach { sec ->
            val itemSection = (sec as? JsonObject)?.o("itemSectionRenderer") ?: return@forEach
            itemSection.a("contents")?.forEach { el -> (el as? JsonObject)?.let { add(it) } }
        }
    }
    // WEB related continuation: onResponseReceivedEndpoints[].appendContinuationItemsAction.continuationItems[]
    for (items in YouTubeiParser.continuationItemLists(json)) {
        for (el in items) {
            val item = el as? JsonObject ?: continue
            val itemSection = item.o("itemSectionRenderer")
            if (itemSection != null) {
                itemSection.a("contents")?.forEach { sub -> (sub as? JsonObject)?.let { add(it) } }
            } else {
                add(item)
            }
        }
    }
    // Whole watch response: VR tabs + WEB secondaryResults
    val contents = json.o("contents")
    contents.o("singleColumnWatchNextResults").o("results").o("watchNextTabbedResultsRenderer").a("tabs")?.forEach { tab ->
        val slr = (tab as? JsonObject)?.o("tabRenderer").o("content").o("sectionListRenderer") ?: return@forEach
        slr.a("contents")?.forEach { sec ->
            val itemSection = (sec as? JsonObject)?.o("itemSectionRenderer") ?: return@forEach
            itemSection.a("contents")?.forEach { el -> (el as? JsonObject)?.let { add(it) } }
        }
    }
    contents.o("twoColumnWatchNextResults").o("secondaryResults").o("secondaryResults").a("results")?.forEach { el ->
        (el as? JsonObject)?.let { add(it) }
    }
    // A packed watch response can also carry the related token in those same containers.
    return YtRelatedPage(videos.values.toList(), YouTubeiParser.findRelatedContinuation(json))
}

// ---- Channel pages ----------------------------------------------------------

private fun buildChannelPage(json: JsonObject, requestedChannelId: String): YtChannelPage {
    var title = ""
    var avatarUrl: String? = null
    var bannerUrl: String? = null
    var handle: String? = null
    var subscriberText: String? = null
    var videoCountText: String? = null
    var description: String? = null

    // ANDROID_VR / classic channel header
    val c4 = json.o("header").o("c4TabbedHeaderRenderer")
    if (c4 != null) {
        c4["title"].ytText()?.cleanOrNull()?.let { title = it }
        avatarUrl = c4.o("avatar").a("thumbnails").lastThumbnailUrl() ?: c4.o("avatar").ytThumbnailUrl()
        bannerUrl = c4.o("banner").a("thumbnails").lastThumbnailUrl() ?: c4.o("banner").ytThumbnailUrl()
        subscriberText = c4.o("subscriberCountText").ytText()?.cleanOrNull()
        videoCountText = c4.o("videosCountText").ytText()?.cleanOrNull()
        handle = c4.o("channelHandleText").ytText()?.cleanOrNull()
    }

    // WEB channel header: header.pageHeaderRenderer.content.pageHeaderViewModel
    val pageHeader = json.o("header").o("pageHeaderRenderer").o("content").o("pageHeaderViewModel")
        ?: json.o("header").o("pageHeaderViewModel")
    if (pageHeader != null) {
        val headerTitle = pageHeader.o("title").o("dynamicTextViewModel").o("text").s("content")?.cleanOrNull()
            ?: pageHeader.o("title").ytText()?.cleanOrNull()
        if (!headerTitle.isNullOrBlank()) title = headerTitle
        val image = pageHeader.o("image")
        avatarUrl = image.o("decoratedAvatarViewModel").o("avatar").o("avatarViewModel").o("image")
            .a("sources").lastThumbnailUrl()
            ?: image.o("decoratedAvatarViewModel").o("avatar").o("avatarViewModel").ytThumbnailUrl()
            ?: image.ytThumbnailUrl()
            ?: avatarUrl
        bannerUrl = pageHeader.o("banner").o("imageBannerViewModel").o("image").a("sources").lastThumbnailUrl()
            ?: pageHeader.o("banner").o("imageBannerViewModel").ytThumbnailUrl()
            ?: bannerUrl
        for (rowEl in pageHeader.o("metadata").o("contentMetadataViewModel").a("metadataRows").orEmpty()) {
            val parts = (rowEl as? JsonObject)?.a("metadataParts") ?: continue
            for (partEl in parts) {
                val part = partEl as? JsonObject ?: continue
                val text = part.o("text").ytText()?.cleanOrNull()
                    ?: part.o("avatarStack").o("avatarStackViewModel").o("text").s("content")?.cleanOrNull()
                    ?: part.o("avatarStack").o("avatarStackViewModel").s("text")?.cleanOrNull()
                    ?: continue
                when {
                    text.startsWith("@") -> if (handle.isNullOrBlank()) handle = text
                    text.contains("subscriber", ignoreCase = true) ->
                        if (subscriberText.isNullOrBlank()) subscriberText = text
                    text.contains("video", ignoreCase = true) && text.any { it.isDigit() } ->
                        if (videoCountText.isNullOrBlank()) videoCountText = text
                }
            }
        }
        val headerDesc = pageHeader.o("description").o("descriptionPreviewViewModel").o("description")
            .s("content")?.cleanOrNull()
            ?: pageHeader.o("description").ytText()?.cleanOrNull()
        if (!headerDesc.isNullOrBlank()) description = headerDesc
    }

    // Channel metadata / microformat fallbacks
    val channelMeta = json.o("metadata").o("channelMetadataRenderer")
    if (channelMeta != null) {
        if (title.isBlank()) title = channelMeta.s("title")?.cleanOrNull().orEmpty()
        if (description.isNullOrBlank()) description = channelMeta.s("description")?.cleanOrNull()
        if (avatarUrl.isNullOrBlank()) avatarUrl = channelMeta.o("avatar").a("thumbnails").lastThumbnailUrl()
    }
    val micro = json.o("microformat").o("microformatDataRenderer")
    if (micro != null) {
        if (title.isBlank()) title = micro.s("title")?.cleanOrNull().orEmpty()
        if (description.isNullOrBlank()) description = micro.s("description")?.cleanOrNull()
        if (avatarUrl.isNullOrBlank()) avatarUrl = micro.ytThumbnailUrl()
    }

    // Tabs (WEB twoColumnBrowseResultsRenderer / VR singleColumnBrowseResultsRenderer)
    val rawTabs = json.o("contents").o("twoColumnBrowseResultsRenderer").a("tabs")
        ?: json.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")
    val tabs = mutableListOf<YtChannelTab>()
    val tabRenderers = mutableListOf<JsonObject>()
    for (el in rawTabs.orEmpty()) {
        val tab = (el as? JsonObject)?.o("tabRenderer") ?: continue
        val tabTitle = tab["title"].ytText()?.cleanOrNull() ?: continue
        tabRenderers += tab
        tabs += YtChannelTab(
            title = tabTitle,
            params = tab.o("endpoint").o("browseEndpoint").s("params")?.cleanOrNull(),
            selected = tab.boolVal("selected") == true,
        )
    }
    val chosenTab = tabRenderers.firstOrNull { it.boolVal("selected") == true && it.o("content") != null }
        ?: tabRenderers.firstOrNull { it.o("content") != null }
    val selectedTab = chosenTab?.get("title").ytText()?.cleanOrNull()
        ?: tabs.firstOrNull { it.selected }?.title
    val selectedContent = chosenTab?.o("content")

    val bucket = ItemBucket()
    if (selectedContent != null) consumeChannelContent(selectedContent, bucket)
    val continuation = consumeChannelContinuation(json, selectedContent, bucket)

    val finalTitle = title.cleanOrNull().orEmpty()
    fun withChannelInfo(video: YtVideoItem): YtVideoItem =
        if (finalTitle.isNotEmpty() && video.channelName.isBlank()) {
            video.copy(
                channelName = finalTitle,
                channelId = video.channelId ?: requestedChannelId.cleanOrNull(),
            )
        } else {
            video
        }
    return YtChannelPage(
        channelId = requestedChannelId,
        title = finalTitle,
        avatarUrl = avatarUrl,
        bannerUrl = bannerUrl,
        handle = handle,
        subscriberText = subscriberText,
        videoCountText = videoCountText,
        description = description,
        tabs = tabs,
        selectedTab = selectedTab,
        videos = bucket.videos.values.map(::withChannelInfo),
        shorts = bucket.shorts.values.map(::withChannelInfo),
        playlists = bucket.playlists.values.toList(),
        continuation = continuation,
    )
}

private fun consumeChannelContent(content: JsonObject, bucket: ItemBucket) {
    content.o("richGridRenderer")?.let { grid ->
        for (el in grid.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }
    content.o("sectionListRenderer")?.let { slr ->
        for (el in slr.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }
    content.o("richSectionRenderer")?.let(bucket::consumeAnyObject)
    content.o("gridRenderer")?.let(bucket::consumeAnyObject)
    content.o("reelShelfRenderer")?.let(bucket::consumeAnyObject)
}

private fun consumeChannelContinuation(
    json: JsonObject,
    selectedContent: JsonObject?,
    bucket: ItemBucket,
): String? {
    // ANDROID_VR continuation envelopes
    json.o("continuationContents")?.let { cont ->
        for (key in arrayOf("itemSectionContinuation", "sectionListContinuation", "richGridContinuation")) {
            cont.o(key)?.a("contents")?.forEach { el ->
                (el as? JsonObject)?.let(bucket::consumeAnyObject)
            }
        }
    }
    // WEB append/reload continuation actions (onResponseReceivedActions / Commands / Endpoints)
    for (items in YouTubeiParser.continuationItemLists(json)) {
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            if (obj.o("continuationItemRenderer") != null || obj.o("continuationItemViewModel") != null) continue
            val itemSection = obj.o("itemSectionRenderer")
            if (itemSection != null) {
                itemSection.a("contents")?.forEach { sub -> (sub as? JsonObject)?.let(bucket::consumeAnyObject) }
            } else {
                bucket.consumeAnyObject(obj)
            }
        }
    }
    return findResponseContinuationToken(json, selectedContent)
}

// ---- Playlist pages ---------------------------------------------------------

private fun buildPlaylistPage(json: JsonObject, requestedPlaylistId: String): YtPlaylistPage {
    var title = ""
    var authorName: String? = null
    var authorId: String? = null
    var authorAvatarUrl: String? = null
    var thumbnailUrl: String? = null
    var videoCountText: String? = null
    var viewCountText: String? = null
    var description: String? = null

    // ANDROID_VR header
    val vrHeader = json.o("header").o("playlistHeaderRenderer")
    if (vrHeader != null) {
        vrHeader.o("title").ytText()?.cleanOrNull()?.let { title = it }
        vrHeader.o("descriptionText").ytText()?.cleanOrNull()?.let { description = it }
        vrHeader.o("numVideosText").ytText()?.cleanOrNull()?.let { videoCountText = it }
        vrHeader.o("viewCountText").ytText()?.cleanOrNull()?.let { viewCountText = it }
        vrHeader.o("ownerText").ytText()?.cleanOrNull()?.let { authorName = it }
        authorId = vrHeader.o("ownerEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
            ?: vrHeader.o("ownerText").a("runs")?.firstNotNullOfOrNull { run ->
                (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
            }
        thumbnailUrl = vrHeader.o("playlistHeaderBanner").o("heroPlaylistThumbnailRenderer")
            .o("thumbnail").a("thumbnails").lastThumbnailUrl()
            ?: vrHeader.ytThumbnailUrl()
    }

    // WEB sidebar: sidebar.playlistSidebarRenderer.items[]
    for (el in json.o("sidebar").o("playlistSidebarRenderer").a("items").orEmpty()) {
        val item = el as? JsonObject ?: continue
        val primary = item.o("playlistSidebarPrimaryInfoRenderer")
        if (primary != null) {
            if (title.isBlank()) title = primary.o("title").ytText()?.cleanOrNull().orEmpty()
            if (description.isNullOrBlank()) description = primary.o("description").ytText()?.cleanOrNull()
            if (thumbnailUrl.isNullOrBlank()) {
                thumbnailUrl = primary.o("thumbnailRenderer").o("playlistVideoThumbnailRenderer")
                    .o("thumbnail").a("thumbnails").lastThumbnailUrl()
                    ?: primary.o("thumbnailRenderer").ytThumbnailUrl()
            }
            for (statEl in primary.a("stats").orEmpty()) {
                val text = statEl.ytText()?.cleanOrNull() ?: continue
                when {
                    text.contains("video", ignoreCase = true) && text.any { it.isDigit() } ->
                        if (videoCountText.isNullOrBlank()) videoCountText = text
                    text.contains("view", ignoreCase = true) ->
                        if (viewCountText.isNullOrBlank()) viewCountText = text
                }
            }
        }
        val owner = item.o("playlistSidebarSecondaryInfoRenderer").o("videoOwner").o("videoOwnerRenderer")
        if (owner != null) {
            if (authorName.isNullOrBlank()) authorName = owner.o("title").ytText()?.cleanOrNull()
            if (authorId.isNullOrBlank()) {
                authorId = owner.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
                    ?: owner.o("title").a("runs")?.firstNotNullOfOrNull { run ->
                        (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
                    }
            }
            if (authorAvatarUrl.isNullOrBlank()) {
                authorAvatarUrl = owner.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: owner.ytThumbnailUrl()
            }
        }
    }

    // metadata.playlistMetadataRenderer
    val playlistMeta = json.o("metadata").o("playlistMetadataRenderer")
    if (playlistMeta != null) {
        if (title.isBlank()) title = playlistMeta.s("title")?.cleanOrNull().orEmpty()
        if (description.isNullOrBlank()) description = playlistMeta.s("description")?.cleanOrNull()
    }

    // WEB page header: header.pageHeaderRenderer.content.pageHeaderViewModel
    val pageHeader = json.o("header").o("pageHeaderRenderer").o("content").o("pageHeaderViewModel")
        ?: json.o("header").o("pageHeaderViewModel")
    if (pageHeader != null) {
        val headerTitle = pageHeader.o("title").o("dynamicTextViewModel").o("text").s("content")?.cleanOrNull()
            ?: pageHeader.o("title").ytText()?.cleanOrNull()
        if (!headerTitle.isNullOrBlank() && title.isBlank()) title = headerTitle
        val headerDesc = pageHeader.o("description").o("descriptionPreviewViewModel").o("description")
            .s("content")?.cleanOrNull()
            ?: pageHeader.o("description").ytText()?.cleanOrNull()
        if (description.isNullOrBlank() && !headerDesc.isNullOrBlank()) description = headerDesc
        for (rowEl in pageHeader.o("metadata").o("contentMetadataViewModel").a("metadataRows").orEmpty()) {
            for (partEl in (rowEl as? JsonObject)?.a("metadataParts").orEmpty()) {
                val part = partEl as? JsonObject ?: continue
                val text = part.o("text").ytText()?.cleanOrNull()
                    ?: part.o("avatarStack").o("avatarStackViewModel").o("text").s("content")?.cleanOrNull()
                    ?: continue
                when {
                    text.contains("video", ignoreCase = true) && text.any { it.isDigit() } ->
                        if (videoCountText.isNullOrBlank()) videoCountText = text
                    text.contains("view", ignoreCase = true) && !text.contains("review", ignoreCase = true) ->
                        if (viewCountText.isNullOrBlank()) viewCountText = text
                    text.startsWith("by ", ignoreCase = true) && authorName.isNullOrBlank() ->
                        authorName = text.substring(3).cleanOrNull()
                }
            }
        }
    }

    // Video entries: selected tab content on initial pages, continuation envelopes otherwise
    val rawTabs = json.o("contents").o("twoColumnBrowseResultsRenderer").a("tabs")
        ?: json.o("contents").o("singleColumnBrowseResultsRenderer").a("tabs")
    val tabRenderers = rawTabs.orEmpty().mapNotNull { (it as? JsonObject)?.o("tabRenderer") }
    val selectedContent = tabRenderers.firstOrNull { it.boolVal("selected") == true && it.o("content") != null }?.o("content")
        ?: tabRenderers.firstOrNull { it.o("content") != null }?.o("content")

    val bucket = ItemBucket()
    if (selectedContent != null) consumePlaylistContent(selectedContent, bucket)
    json.o("continuationContents")?.let { cont ->
        for (key in arrayOf(
            "playlistVideoListContinuation",
            "itemSectionContinuation",
            "sectionListContinuation",
            "richGridContinuation",
        )) {
            cont.o(key)?.a("contents")?.forEach { el -> (el as? JsonObject)?.let(bucket::consumeAnyObject) }
        }
    }
    for (items in YouTubeiParser.continuationItemLists(json)) {
        for (el in items) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }

    val ownerName = authorName?.cleanOrNull()
    val videos = bucket.videos.values.map { video ->
        if (ownerName != null && video.channelName.isBlank()) video.copy(channelName = ownerName) else video
    }
    return YtPlaylistPage(
        playlistId = requestedPlaylistId,
        title = title.cleanOrNull().orEmpty(),
        authorName = ownerName,
        authorId = authorId,
        authorAvatarUrl = authorAvatarUrl,
        thumbnailUrl = thumbnailUrl ?: videos.firstOrNull()?.thumbnailUrl,
        videoCountText = videoCountText,
        viewCountText = viewCountText,
        description = description,
        videos = videos,
        continuation = findResponseContinuationToken(json, selectedContent),
    )
}

private fun consumePlaylistContent(content: JsonObject, bucket: ItemBucket) {
    content.o("sectionListRenderer")?.let { slr ->
        for (el in slr.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }
    content.o("playlistVideoListRenderer")?.let { pvl ->
        for (el in pvl.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }
    content.o("richGridRenderer")?.let { grid ->
        for (el in grid.a("contents").orEmpty()) (el as? JsonObject)?.let(bucket::consumeAnyObject)
    }
}

// ---- Scoped feed continuation tokens ----------------------------------------

/**
 * Token for the next page of a feed container, ignoring unrelated tokens embedded in headers
 * (WEB channel pages carry shelf "more" engagement-panel tokens inside shelf titles).
 */
private fun findResponseContinuationToken(json: JsonObject, selectedContent: JsonObject?): String? {
    findFeedContinuationToken(selectedContent)?.let { return it }
    val cont = json.o("continuationContents")
    if (cont != null) {
        for (key in arrayOf(
            "itemSectionContinuation",
            "sectionListContinuation",
            "richGridContinuation",
            "playlistVideoListContinuation",
            "playlistVideoListRenderer",
        )) {
            findFeedContinuationToken(cont.o(key))?.let { return it }
        }
    }
    for (items in YouTubeiParser.continuationItemLists(json)) {
        tokenFromContinuationItems(items)?.let { return it }
        for (el in items) {
            val obj = el as? JsonObject ?: continue
            if (obj.o("itemSectionRenderer") != null || obj.o("richItemRenderer") != null) {
                findFeedContinuationToken(obj)?.let { return it }
            }
        }
    }
    return null
}

private fun directContinuationToken(obj: JsonObject): String? {
    val conts = obj.a("continuations") ?: return null
    for (el in conts) {
        val token = (el as? JsonObject)?.o("nextContinuationData")?.s("continuation")?.cleanOrNull()
        if (token != null) return token
    }
    for (el in conts) {
        val token = (el as? JsonObject)?.o("reloadContinuationData")?.s("continuation")?.cleanOrNull()
        if (token != null) return token
    }
    return null
}

private fun findFeedContinuationToken(container: JsonObject?): String? {
    val c = container ?: return null
    // Browse wrappers: look only inside the selected tab's content.
    val browseWrap = c.o("twoColumnBrowseResultsRenderer") ?: c.o("singleColumnBrowseResultsRenderer")
    if (browseWrap != null) {
        val tabRenderers = browseWrap.a("tabs").orEmpty().mapNotNull { (it as? JsonObject)?.o("tabRenderer") }
        val chosen = tabRenderers.firstOrNull { it.boolVal("selected") == true && it.o("content") != null }
            ?: tabRenderers.firstOrNull { it.o("content") != null }
        return findFeedContinuationToken(chosen?.o("content"))
    }
    c.o("richGridRenderer")?.let { grid ->
        tokenFromContinuationItems(grid.a("contents").orEmpty())?.let { return it }
        directContinuationToken(grid)?.let { return it }
    }
    c.o("richGridContinuation")?.let { grid ->
        tokenFromContinuationItems(grid.a("contents").orEmpty())?.let { return it }
        directContinuationToken(grid)?.let { return it }
    }
    c.o("sectionListRenderer")?.let { slr -> findSectionListContinuationToken(slr)?.let { return it } }
    c.o("sectionListContinuation")?.let { slc -> findSectionListContinuationToken(slc)?.let { return it } }
    c.o("itemSectionRenderer")?.let { isr -> findItemSectionContinuationToken(isr)?.let { return it } }
    c.o("itemSectionContinuation")?.let { isc ->
        directContinuationToken(isc)?.let { return it }
        tokenFromContinuationItems(isc.a("contents").orEmpty())?.let { return it }
    }
    c.o("richSectionRenderer")?.let { rs ->
        rs.o("content")?.let { inner -> findFeedContinuationToken(inner)?.let { return it } }
    }
    c.o("playlistVideoListRenderer")?.let { pvl -> directContinuationToken(pvl)?.let { return it } }
    c.o("playlistVideoListContinuation")?.let { pvl -> directContinuationToken(pvl)?.let { return it } }
    // The container itself may carry a continuations array (e.g. a bare playlistVideoListContinuation).
    directContinuationToken(c)?.let { return it }
    tokenFromContinuationItems(c.a("contents").orEmpty())?.let { return it }
    return null
}

private fun findSectionListContinuationToken(slr: JsonObject): String? {
    val contents = slr.a("contents").orEmpty()
    // Nested item-section continuations first: on WEB playlist pages the outer trailing
    // continuation loads recommended playlists, while the item section's trailing item loads the
    // next videos.
    for (el in contents) {
        val section = el as? JsonObject ?: continue
        section.o("itemSectionRenderer")?.let { isr ->
            findItemSectionContinuationToken(isr)?.let { return it }
        }
    }
    directContinuationToken(slr)?.let { return it }
    tokenFromContinuationItems(contents)?.let { return it }
    for (el in contents) {
        val section = el as? JsonObject ?: continue
        section.o("playlistVideoListRenderer")?.let { pvl ->
            directContinuationToken(pvl)?.let { return it }
        }
        section.o("richSectionRenderer")?.let { rs ->
            rs.o("content")?.let { inner -> findFeedContinuationToken(inner)?.let { return it } }
        }
        section.o("richItemRenderer")?.o("content")?.let { inner ->
            findFeedContinuationToken(inner)?.let { return it }
        }
    }
    return null
}

private fun findItemSectionContinuationToken(isr: JsonObject): String? {
    directContinuationToken(isr)?.let { return it }
    val contents = isr.a("contents").orEmpty()
    tokenFromContinuationItems(contents)?.let { return it }
    for (el in contents) {
        val sub = el as? JsonObject ?: continue
        when {
            sub.o("richGridRenderer") != null ->
                findFeedContinuationToken(sub)?.let { return it }
            sub.o("richSectionRenderer") != null ->
                findFeedContinuationToken(sub)?.let { return it }
            sub.o("sectionListRenderer") != null ->
                findFeedContinuationToken(sub)?.let { return it }
            sub.o("itemSectionRenderer") != null ->
                findFeedContinuationToken(sub)?.let { return it }
        }
    }
    return null
}

// ---- Comments ---------------------------------------------------------------

private fun buildCommentsPage(json: JsonObject): YtCommentsPage {
    val comments = mutableListOf<YtComment>()
    val seen = HashSet<String>()

    fun add(comment: YtComment?) {
        if (comment == null) return
        val key = comment.commentId?.cleanOrNull() ?: "${comment.author}|${comment.text.take(80)}"
        if (seen.add(key)) comments += comment
    }

    // 1. ANDROID_VR / classic: commentThreadRenderer.comment.commentRenderer (verified live).
    for (thread in collectObjects(json, "commentThreadRenderer")) {
        val renderer = thread.o("comment").o("commentRenderer") ?: continue
        add(parseClassicComment(thread, renderer))
    }
    // 2. WEB: commentThreadRenderer.commentViewModel.commentViewModel + frameworkUpdates commentEntityPayload.
    if (comments.isEmpty()) {
        val payloads = collectObjects(json, "commentEntityPayload")
        if (payloads.isNotEmpty()) {
            val byId = HashMap<String, JsonObject>()
            val byKey = HashMap<String, JsonObject>()
            for (payload in payloads) {
                payload.o("properties").s("commentId")?.let { byId[it] = payload }
                payload.s("key")?.let { byKey[it] = payload }
            }
            var matchedThreads = false
            for (thread in collectObjects(json, "commentThreadRenderer")) {
                val vm = thread.o("commentViewModel").o("commentViewModel")
                    ?: thread.o("comment").o("commentViewModel").o("commentViewModel")
                    ?: continue
                val payload = vm.s("commentId")?.let { byId[it] }
                    ?: vm.s("commentKey")?.let { byKey[it] }
                    ?: continue
                matchedThreads = true
                add(parseEntityComment(payload, thread))
            }
            if (!matchedThreads) {
                for (payload in payloads) add(parseEntityComment(payload, null))
            }
        }
    }
    // 3. Last resort: any commentRenderer nested anywhere (inline replies / older shapes).
    if (comments.isEmpty()) {
        for (renderer in collectObjects(json, "commentRenderer")) {
            add(parseClassicComment(null, renderer))
        }
    }
    return YtCommentsPage(
        comments = comments,
        continuation = YouTubeiParser.findContinuationToken(json),
        commentsCountText = YouTubeiParser.findCommentsCountText(json),
    )
}

private fun parseClassicComment(thread: JsonObject?, renderer: JsonObject): YtComment? {
    val author = renderer.o("authorText").ytText()?.cleanOrNull() ?: return null
    val text = renderer.o("contentText").ytText()?.cleanOrNull() ?: return null
    val actionButtons = renderer.o("actionButtons").o("commentActionButtonsRenderer")
    val like = renderer.o("voteCount").ytText()?.cleanOrNull()?.takeUnless { it == "0" }
    val reply = renderer.intVal("replyCount")?.takeIf { it > 0 }?.toString()
        ?: actionButtons.o("replyButton").o("buttonRenderer").o("text").ytText()?.cleanOrNull()?.takeUnless { it == "0" }
    val isHearted = renderer.boolVal("isHearted") == true ||
        renderer.boolVal("hasCreatorHeart") == true ||
        actionButtons.o("creatorHeart") != null ||
        actionButtons.o("hearted") != null
    return YtComment(
        commentId = renderer.s("commentId")?.cleanOrNull(),
        author = author,
        authorAvatarUrl = renderer.o("authorThumbnail").a("thumbnails").lastThumbnailUrl()
            ?: renderer.o("authorThumbnail").ytThumbnailUrl(),
        text = text,
        publishedText = renderer.o("publishedTimeText").ytText()?.cleanOrNull(),
        likeCountText = like,
        replyCountText = reply,
        isPinned = isPinnedMarker(renderer) || isPinnedMarker(thread),
        isHearted = isHearted,
    )
}

private fun parseEntityComment(payload: JsonObject, thread: JsonObject?): YtComment? {
    val props = payload.o("properties")
    val authorObj = payload.o("author")
    val toolbar = payload.o("toolbar")
    val author = authorObj.s("displayName")?.cleanOrNull()
        ?: authorObj.o("displayName").ytText()?.cleanOrNull()
        ?: return null
    val text = props.o("content").ytText()?.cleanOrNull()
        ?: props.s("content")?.cleanOrNull()
        ?: return null
    val heartState = toolbar.s("heartState").orEmpty().uppercase()
    val isHearted = heartState.endsWith("HEARTED") && !heartState.contains("UNHEARTED")
    val like = (toolbar.s("likeCountNotliked") ?: toolbar.s("likeCountLiked") ?: toolbar.s("likeCountA11y"))
        ?.cleanOrNull()?.takeUnless { it == "0" }
    val replies = (toolbar.s("replyCount") ?: toolbar.s("replyCountA11y"))
        ?.cleanOrNull()?.takeUnless { it == "0" }
    return YtComment(
        commentId = props.s("commentId")?.cleanOrNull(),
        author = author,
        authorAvatarUrl = authorObj.s("avatarThumbnailUrl")?.cleanOrNull(),
        text = text,
        publishedText = props.s("publishedTime")?.cleanOrNull(),
        likeCountText = like,
        replyCountText = replies,
        isPinned = isPinnedMarker(payload) || isPinnedMarker(props) || isPinnedMarker(authorObj) || isPinnedMarker(thread),
        isHearted = isHearted,
    )
}

/** Best-effort pinned marker detection (the exact key varies by client/locale; none seen in live samples). */
private fun isPinnedMarker(obj: JsonObject?): Boolean {
    if (obj == null) return false
    if (obj.boolVal("isPinned") == true || obj.boolVal("pinned") == true) return true
    for ((key, value) in obj) {
        if (!key.contains("pinned", ignoreCase = true)) continue
        if (value is JsonNull) continue
        if (value is JsonPrimitive) {
            val content = value.contentOrNull
            if (content.isNullOrBlank() || content.equals("false", ignoreCase = true)) continue
        }
        return true
    }
    return false
}

// ---- Continuation helpers ---------------------------------------------------

private fun firstNextContinuationToken(node: JsonElement?): String? {
    val o = node as? JsonObject ?: return null
    for (ncd in collectObjects(o, "nextContinuationData")) {
        ncd.s("continuation")?.cleanOrNull()?.let { return it }
    }
    return null
}

/**
 * `continuationItemRenderer` objects in document order, excluding reply-expansion tokens
 * nested inside `commentRepliesRenderer` (those load replies, not the next comments page).
 */
private fun collectContinuationItemRenderers(root: JsonElement?): List<JsonObject> {
    val out = mutableListOf<JsonObject>()

    fun walk(node: JsonElement?, insideReplies: Boolean) {
        when (node) {
            is JsonObject -> {
                for ((key, value) in node) {
                    val skip = insideReplies || key == "commentRepliesRenderer"
                    if (key == "continuationItemRenderer" && value is JsonObject && !skip) out += value
                    walk(value, skip)
                }
            }
            is JsonArray -> for (item in node) walk(item, insideReplies)
            else -> Unit
        }
    }

    walk(root, false)
    return out
}

private fun tokenFromContinuationEndpoint(endpoint: JsonObject?): String? {
    if (endpoint == null) return null
    endpoint.o("continuationCommand")?.s("token")?.cleanOrNull()?.let { return it }
    val commands = endpoint.o("commandExecutorCommand")?.a("commands")
    if (commands != null) {
        for (cmd in commands) {
            (cmd as? JsonObject)?.o("continuationCommand")?.s("token")?.cleanOrNull()?.let { return it }
        }
    }
    endpoint.s("token")?.cleanOrNull()?.let { return it }
    return null
}

/** Token from a trailing `{"continuationItemRenderer": ...}` or `{"continuationItemViewModel": ...}` entry. */
private fun tokenFromContinuationItems(items: List<JsonElement>): String? {
    for (el in items) {
        val obj = el as? JsonObject ?: continue
        obj.o("continuationItemRenderer")?.let { cir ->
            tokenFromContinuationEndpoint(cir.o("continuationEndpoint"))?.let { return it }
            cir.o("button").o("buttonRenderer").o("command")?.let { cmd ->
                tokenFromContinuationEndpoint(cmd)?.let { return it }
            }
        }
        // WEB continuationItemViewModel wraps the command in continuationCommand.innertubeCommand
        obj.o("continuationItemViewModel")?.let { vm ->
            val command = vm.o("continuationCommand")
            command.o("innertubeCommand").o("continuationCommand")?.s("token")?.cleanOrNull()?.let { return it }
            command.o("continuationCommand")?.s("token")?.cleanOrNull()?.let { return it }
            command.o("innertubeCommand").o("continuationCommand")?.let { cc ->
                tokenFromContinuationEndpoint(cc)?.let { return it }
            }
        }
    }
    return null
}

/** First object whose `panelIdentifier` or `targetId` names a comments panel (VR and WEB watch pages). */
private fun findCommentsPanel(json: JsonObject): JsonObject? {
    val panels = json.a("engagementPanels") ?: return null
    for (el in panels) {
        val panel = (el as? JsonObject)?.o("engagementPanelSectionListRenderer") ?: continue
        val id = panel.s("panelIdentifier").orEmpty()
        val targetId = panel.s("targetId").orEmpty()
        if (id.contains("comment", ignoreCase = true) || targetId.contains("comment", ignoreCase = true)) return panel
    }
    return null
}

// ---- Captions & live chat ---------------------------------------------------

/** `captions.playerCaptionsTracklistRenderer.captionTracks[]` from a player (or watch) response. */
private fun buildCaptionTracks(json: JsonObject): List<YtCaptionTrack> {
    val renderer = json.o("captions").o("playerCaptionsTracklistRenderer")
        ?: collectObjects(json, "playerCaptionsTracklistRenderer").firstOrNull()
        ?: return emptyList()
    val tracks = renderer.a("captionTracks") ?: return emptyList()
    val out = ArrayList<YtCaptionTrack>(tracks.size)
    for (el in tracks) {
        val track = el as? JsonObject ?: continue
        val baseUrl = (track.s("baseUrl") ?: track.s("url"))?.cleanOrNull() ?: continue
        val languageCode = track.s("languageCode")?.cleanOrNull()
            ?: track.s("lang")?.cleanOrNull()
            ?: track.s("vssId")?.removePrefix(".")?.cleanOrNull()
            ?: ""
        val name = track.o("name").ytText()?.cleanOrNull()
            ?: languageCode.ifBlank { "Unknown" }
        out += YtCaptionTrack(
            languageCode = languageCode,
            name = name,
            baseUrl = baseUrl,
            kind = track.s("kind")?.cleanOrNull(),
            isTranslatable = track.boolVal("isTranslatable") == true,
        )
    }
    return out
}

/** Continuation token inside a `liveChatRenderer` (`continuations[].reloadContinuationData.continuation` etc.). */
private fun liveChatRendererToken(renderer: JsonObject?): String? {
    renderer ?: return null
    val continuations = renderer.a("continuations").orEmpty()
    for (key in arrayOf("reloadContinuationData", "invalidationContinuationData", "timedContinuationData", "nextContinuationData")) {
        for (el in continuations) {
            (el as? JsonObject)?.o(key)?.s("continuation")?.cleanOrNull()?.let { return it }
        }
    }
    // Some variants put the token directly on the continuation item.
    for (el in continuations) {
        (el as? JsonObject)?.s("continuation")?.cleanOrNull()?.let { return it }
    }
    return null
}

private fun buildLiveChatPage(json: JsonObject): YtLiveChatPage {
    val continuation = json.o("continuationContents").o("liveChatContinuation")
        ?: collectObjects(json, "liveChatContinuation").firstOrNull()
        ?: return YtLiveChatPage()
    val messages = ArrayList<YtLiveChatMessage>()
    for (el in continuation.a("actions").orEmpty()) {
        val action = el as? JsonObject ?: continue
        parseLiveChatAction(action)?.let(messages::add)
    }
    var nextContinuation: String? = null
    var timeoutMs: Long? = null
    for (el in continuation.a("continuations").orEmpty()) {
        val item = el as? JsonObject ?: continue
        // Prefer timedContinuationData (it carries timeoutMs), then invalidation and the classic ones.
        for (key in arrayOf("timedContinuationData", "invalidationContinuationData", "reloadContinuationData", "nextContinuationData")) {
            val data = item.o(key) ?: continue
            val token = data.s("continuation")?.cleanOrNull() ?: continue
            if (nextContinuation == null) nextContinuation = token
            if (timeoutMs == null) timeoutMs = data.intVal("timeoutMs")?.toLong()?.takeIf { it > 0L }
            break
        }
    }
    return YtLiveChatPage(
        messages = messages,
        continuation = nextContinuation,
        timeoutMs = timeoutMs,
    )
}

private fun parseLiveChatAction(action: JsonObject): YtLiveChatMessage? {
    action.o("addChatItemAction").o("item")?.let { item ->
        parseLiveChatItem(item)?.let { return it }
    }
    val banner = action.o("addBannerToLiveChatCommand").o("bannerRenderer").o("liveChatBannerRenderer")
    if (banner != null) {
        banner.o("contents")?.let { contents ->
            parseLiveChatItem(contents)?.let { return it }
        }
        val header = banner.o("header").o("liveChatBannerHeaderRenderer")
        val headerText = header.o("text").ytText()?.cleanOrNull() ?: header.ytText()?.cleanOrNull()
        if (!headerText.isNullOrBlank()) {
            return YtLiveChatMessage(id = null, author = "Pinned", text = headerText)
        }
    }
    return null
}

private fun parseLiveChatItem(item: JsonObject): YtLiveChatMessage? {
    item.o("liveChatTextMessageRenderer")?.let { r ->
        val author = r.o("authorName").ytText()?.cleanOrNull() ?: return null
        val text = liveChatMessageText(r.o("message")) ?: return null
        return liveChatMessageFromRenderer(r, author, text)
    }
    item.o("liveChatPaidMessageRenderer")?.let { r ->
        val author = r.o("authorName").ytText()?.cleanOrNull() ?: return null
        val text = liveChatMessageText(r.o("message"))?.takeIf { it.isNotBlank() } ?: "Sent a Super Chat"
        return liveChatMessageFromRenderer(r, author, text).copy(
            amountText = r.o("purchaseAmountText").ytText()?.cleanOrNull(),
            isPaid = true,
        )
    }
    item.o("liveChatPaidStickerRenderer")?.let { r ->
        val author = r.o("authorName").ytText()?.cleanOrNull() ?: return null
        return liveChatMessageFromRenderer(r, author, "Sent a sticker").copy(
            amountText = r.o("purchaseAmountText").ytText()?.cleanOrNull(),
            isPaid = true,
        )
    }
    item.o("liveChatMembershipRenderer")?.let { r ->
        val author = r.o("authorName").ytText()?.cleanOrNull() ?: return null
        val text = liveChatMessageText(r.o("message"))
            ?: liveChatMessageText(r.o("headerSubtext"))
            ?: liveChatMessageText(r.o("headerPrimaryText"))
            ?: "Joined as a member"
        return liveChatMessageFromRenderer(r, author, text).copy(isMember = true)
    }
    item.o("liveChatSponsorshipsGiftPurchaseAnnouncementRenderer")?.let { r ->
        val header = r.o("header").o("liveChatSponsorshipsHeaderRenderer")
        val author = header.o("authorName").ytText()?.cleanOrNull()
            ?: r.o("authorName").ytText()?.cleanOrNull()
            ?: "Someone"
        val text = liveChatMessageText(header.o("primaryText"))
            ?: liveChatMessageText(r.o("primaryText"))
            ?: "Gifted a membership"
        return YtLiveChatMessage(
            id = r.s("id")?.cleanOrNull(),
            author = author,
            text = text,
            amountText = null,
            isPaid = true,
        )
    }
    return null
}

private fun liveChatMessageFromRenderer(
    renderer: JsonObject,
    author: String,
    text: String,
): YtLiveChatMessage {
    val badges = liveChatBadges(renderer)
    return YtLiveChatMessage(
        id = renderer.s("id")?.cleanOrNull(),
        author = author,
        text = text,
        timestampText = renderer.o("timestampText").ytText()?.cleanOrNull(),
        isMember = badges.member,
        isModerator = badges.moderator,
        isOwner = badges.owner,
    )
}

private data class LiveChatBadges(
    val member: Boolean = false,
    val moderator: Boolean = false,
    val owner: Boolean = false,
)

private fun liveChatBadges(renderer: JsonObject): LiveChatBadges {
    var member = false
    var moderator = false
    var owner = false
    for (el in renderer.a("authorBadges").orEmpty()) {
        val badge = (el as? JsonObject)?.o("liveChatAuthorBadgeRenderer") ?: continue
        val icon = badge.o("icon")?.s("iconType").orEmpty()
        val tooltip = badge.s("tooltip").orEmpty()
        val hasCustomThumbnail = badge.o("customThumbnail") != null
        when {
            icon.equals("OWNER", ignoreCase = true) || tooltip.contains("owner", ignoreCase = true) -> owner = true
            icon.equals("MODERATOR", ignoreCase = true) || tooltip.contains("moderator", ignoreCase = true) -> moderator = true
            icon.equals("MEMBER", ignoreCase = true) || hasCustomThumbnail || tooltip.contains("member", ignoreCase = true) -> member = true
        }
    }
    return LiveChatBadges(member = member, moderator = moderator, owner = owner)
}

/** Text of a live chat message: `simpleText`, `runs[].text` or `runs[].emoji.shortcuts`. */
private fun liveChatMessageText(element: JsonElement?): String? {
    if (element == null || element is JsonNull) return null
    val obj = element as? JsonObject ?: return element.ytText()
    obj.s("simpleText")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val runs = obj.a("runs") ?: return obj.ytText()
    val builder = StringBuilder()
    for (runEl in runs) {
        val run = runEl as? JsonObject ?: continue
        val text = run.s("text")
        if (text != null) {
            builder.append(text)
            continue
        }
        val emoji = run.o("emoji") ?: continue
        val shortcut = emoji.a("shortcuts")?.firstNotNullOfOrNull { shortcutEl ->
            (shortcutEl as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
        }
        val replacement = shortcut
            ?: emoji.s("emojiId")?.takeIf { it.isNotEmpty() }
            ?: emoji.s("accessibilityLabel")?.takeIf { it.isNotEmpty() }
        if (replacement != null) builder.append(replacement)
    }
    return builder.toString().trim().takeIf { it.isNotEmpty() }
}

// ---- Item routing / buckets -------------------------------------------------

private class ItemBucket {
    val videos = LinkedHashMap<String, YtVideoItem>()
    val shorts = LinkedHashMap<String, YtVideoItem>()
    val channels = LinkedHashMap<String, YtChannelItem>()
    val playlists = LinkedHashMap<String, YtPlaylistItem>()

    fun clear() {
        videos.clear()
        shorts.clear()
        channels.clear()
        playlists.clear()
    }

    fun addVideo(video: YtVideoItem?) {
        if (video == null || video.videoId.isBlank()) return
        if (video.isShort) {
            if (video.videoId !in shorts) shorts[video.videoId] = video
        } else {
            if (video.videoId !in videos) videos[video.videoId] = video
        }
    }

    fun addChannel(channel: YtChannelItem?) {
        if (channel == null || channel.channelId.isBlank()) return
        if (channel.channelId !in channels) channels[channel.channelId] = channel
    }

    fun addPlaylist(playlist: YtPlaylistItem?) {
        if (playlist == null || playlist.playlistId.isBlank()) return
        if (playlist.playlistId !in playlists) playlists[playlist.playlistId] = playlist
    }

    fun toShelf(title: String?): YtHomeShelf? {
        if (videos.isEmpty() && shorts.isEmpty() && channels.isEmpty() && playlists.isEmpty()) return null
        return YtHomeShelf(
            title = title,
            videos = videos.values.toList(),
            shorts = shorts.values.toList(),
            channels = channels.values.toList(),
            playlists = playlists.values.toList(),
        )
    }

    fun consumeAll(items: JsonArray?) {
        items?.forEach { el -> (el as? JsonObject)?.let(::consumeAnyObject) }
    }

    fun consumeShelfContent(content: JsonObject?) {
        val c = content ?: return
        c.o("verticalListRenderer")?.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
        c.o("horizontalListRenderer")?.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
        c.o("expandedShelfContentsRenderer")?.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
        c.o("gridRenderer")?.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
        c.o("richGridRenderer")?.let { grid ->
            grid.a("contents")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
        }
        c.o("horizontalCardListRenderer")?.let(::consumeHorizontalCards)
        val handledList = c.o("verticalListRenderer") != null || c.o("horizontalListRenderer") != null ||
            c.o("expandedShelfContentsRenderer") != null || c.o("gridRenderer") != null
        if (!handledList && c.keys.any { it in RENDERER_WRAPPER_KEYS }) consumeAnyObject(c)
    }

    fun consumeRichShelfContents(items: JsonArray?) {
        items?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val richItem = obj.o("richItemRenderer")
            if (richItem != null) richItem.o("content")?.let(::consumeAnyObject) else consumeAnyObject(obj)
        }
    }

    fun consumeHorizontalCards(cards: JsonObject) {
        cards.a("cards")?.forEach { card ->
            val obj = card as? JsonObject ?: return@forEach
            consumeAnyObject(obj)
        }
    }

    fun consumeAnyObject(obj: JsonObject) {
        val richItem = obj.o("richItemRenderer")
        if (richItem != null) {
            richItem.o("content")?.let(::consumeAnyObject)
            return
        }
        val richSection = obj.o("richSectionRenderer")
        if (richSection != null) {
            richSection.o("content")?.let(::consumeAnyObject)
            return
        }
        val itemSection = obj.o("itemSectionRenderer")
        if (itemSection != null) {
            consumeAll(itemSection.a("contents"))
            return
        }
        val shelf = obj.o("shelfRenderer")
        if (shelf != null) {
            consumeShelfContent(shelf.o("content"))
            return
        }
        val richShelf = obj.o("richShelfRenderer")
        if (richShelf != null) {
            consumeRichShelfContents(richShelf.a("contents") ?: richShelf.a("items"))
            return
        }
        val reelShelf = obj.o("reelShelfRenderer")
        if (reelShelf != null) {
            reelShelf.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
            return
        }
        val gridShelf = obj.o("gridShelfViewModel")
        if (gridShelf != null) {
            gridShelf.a("contents")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
            return
        }
        val grid = obj.o("gridRenderer")
        if (grid != null) {
            grid.a("items")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
            return
        }
        val playlistVideoList = obj.o("playlistVideoListRenderer")
        if (playlistVideoList != null) {
            playlistVideoList.a("contents")?.forEach { (it as? JsonObject)?.let(::consumeAnyObject) }
            return
        }
        if (obj.o("verticalListRenderer") != null || obj.o("horizontalListRenderer") != null) {
            consumeShelfContent(obj)
            return
        }
        val horizontal = obj.o("horizontalCardListRenderer")
        if (horizontal != null) {
            consumeHorizontalCards(horizontal)
            return
        }
        consumeRenderer(obj)
    }

    private fun consumeRenderer(obj: JsonObject) {
        obj.o("compactVideoRenderer")?.let { addVideo(parseVideoRenderer(it)); return }
        obj.o("videoRenderer")?.let { addVideo(parseVideoRenderer(it)); return }
        obj.o("gridVideoRenderer")?.let { addVideo(parseVideoRenderer(it)); return }
        obj.o("playlistVideoRenderer")?.let { addVideo(parseVideoRenderer(it)); return }
        obj.o("channelVideoPlayerRenderer")?.let { addVideo(parseChannelVideoPlayerRenderer(it)); return }
        obj.o("reelItemRenderer")?.let { addVideo(parseReelItem(it)); return }
        obj.o("shortsLockupViewModel")?.let { addVideo(parseShortsLockup(it)); return }
        obj.o("lockupViewModel")?.let { lockup ->
            when (val parsed = parseLockup(lockup)) {
                is LockupParsed.Video -> addVideo(parsed.video)
                is LockupParsed.Channel -> addChannel(parsed.channel)
                is LockupParsed.Playlist -> addPlaylist(parsed.playlist)
                null -> Unit
            }
            return
        }
        obj.o("channelRenderer")?.let { addChannel(parseChannelRenderer(it)); return }
        obj.o("gridChannelRenderer")?.let { addChannel(parseChannelRenderer(it)); return }
        obj.o("compactChannelRenderer")?.let { addChannel(parseChannelRenderer(it)); return }
        obj.o("playlistRenderer")?.let { addPlaylist(parsePlaylistRenderer(it)); return }
        obj.o("gridPlaylistRenderer")?.let { addPlaylist(parsePlaylistRenderer(it)); return }
        obj.o("compactPlaylistRenderer")?.let { addPlaylist(parsePlaylistRenderer(it)); return }
        // Unknown renderer or ViewModel: skipped silently.
    }
}

private val RENDERER_WRAPPER_KEYS = setOf(
    "compactVideoRenderer", "videoRenderer", "gridVideoRenderer", "reelItemRenderer",
    "shortsLockupViewModel", "lockupViewModel", "channelRenderer", "gridChannelRenderer",
    "compactChannelRenderer", "playlistRenderer", "gridPlaylistRenderer", "compactPlaylistRenderer",
    "richItemRenderer", "itemSectionRenderer",
)

// ---- Renderer parsers -------------------------------------------------------

/** Parses `videoRenderer`, `compactVideoRenderer` (ANDROID_VR home/search/related) and `gridVideoRenderer`. */
private fun parseVideoRenderer(renderer: JsonObject): YtVideoItem? {
    return runCatching {
    val videoId = renderer.s("videoId")?.cleanOrNull() ?: return null
    val title = renderer.o("title").ytText()?.cleanOrNull() ?: ""
    val byline = renderer.o("ownerText") ?: renderer.o("longBylineText") ?: renderer.o("shortBylineText")
    val firstRun = byline?.a("runs")?.firstOrNull() as? JsonObject
    val channelName = firstRun?.s("text")?.cleanOrNull() ?: byline?.ytText()?.cleanOrNull() ?: ""
    val channelId = byline?.a("runs")?.firstNotNullOfOrNull { run ->
        (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
    } ?: renderer.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
    val thumbnailUrl = renderer.ytThumbnailUrl()
    val durationText = renderer.o("lengthText").ytText()?.cleanOrNull()
        ?: renderer.a("thumbnailOverlays")?.firstNotNullOfOrNull { overlay ->
            val status = (overlay as? JsonObject)?.o("thumbnailOverlayTimeStatusRenderer")
                ?: return@firstNotNullOfOrNull null
            status.o("text").ytText()?.cleanOrNull()?.takeIf(::isDurationText)
        }
    val viewsText = (renderer.o("viewCountText").ytText() ?: renderer.o("shortViewCountText").ytText())?.cleanOrNull()
    val publishedText = renderer.o("publishedTimeText").ytText()?.cleanOrNull()
    val badges = collectBadges(renderer)
    val viewsWatching = viewsText?.contains("watching", ignoreCase = true) == true
    val viewsWaiting = viewsText?.contains("waiting", ignoreCase = true) == true
    val isUpcoming = badges.any(::isUpcomingBadge) || viewsWaiting ||
        publishedText?.contains("scheduled", ignoreCase = true) == true ||
        publishedText?.contains("premiere", ignoreCase = true) == true
    val isLive = !isUpcoming && (badges.any(::isLiveBadge) || viewsWatching)
    val navigation = renderer.o("navigationEndpoint")
    val webUrl = navigation.o("commandMetadata").o("webCommandMetadata").s("url").orEmpty()
    val isShort = navigation.o("reelWatchEndpoint") != null ||
        webUrl.contains("/shorts/") ||
        badges.any { it.label.equals("SHORTS", ignoreCase = true) }
    val descriptionSnippet = renderer.a("detailedMetadataSnippets")?.firstNotNullOfOrNull { snippet ->
        (snippet as? JsonObject)?.o("snippetText").ytText()?.cleanOrNull()
    } ?: renderer.o("descriptionSnippet").ytText()?.cleanOrNull()
    YtVideoItem(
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
    }.getOrNull()
}

/** Classic `reelItemRenderer` (Shorts shelf item). */
private fun parseReelItem(reel: JsonObject): YtVideoItem? {
    return runCatching {
    val endpoint = reel.o("navigationEndpoint")
    val videoId = reel.s("videoId")?.cleanOrNull()
        ?: endpoint.o("reelWatchEndpoint").s("videoId")?.cleanOrNull()
        ?: endpoint.o("watchEndpoint").s("videoId")?.cleanOrNull()
        ?: return null
    val byline = reel.o("ownerText") ?: reel.o("shortBylineText")
    val firstRun = byline?.a("runs")?.firstOrNull() as? JsonObject
    val channelName = firstRun?.s("text")?.cleanOrNull() ?: byline?.ytText()?.cleanOrNull() ?: ""
    val channelId = byline?.a("runs")?.firstNotNullOfOrNull { run ->
        (run as? JsonObject)?.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
    }
    YtVideoItem(
        videoId = videoId,
        title = reel.o("headline").ytText()?.cleanOrNull() ?: "",
        channelName = channelName,
        channelId = channelId,
        thumbnailUrl = reel.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: reel.ytThumbnailUrl(),
        durationText = null,
        viewsText = reel.o("viewCountText").ytText()?.cleanOrNull(),
        publishedText = null,
        isLive = false,
        isUpcoming = false,
        isShort = true,
    )
    }.getOrNull()
}

/** WEB `shortsLockupViewModel` (verified live in Shorts-filtered and unfiltered search). */
private fun parseShortsLockup(vm: JsonObject): YtVideoItem? {
    return runCatching {
    val endpoint = vm.o("onTap").o("innertubeCommand")
    val reel = endpoint.o("reelWatchEndpoint")
    val videoId = reel?.s("videoId")?.cleanOrNull()
        ?: endpoint.o("watchEndpoint").s("videoId")?.cleanOrNull()
        ?: vm.s("entityId")?.removePrefix("shorts-shelf-item-")?.cleanOrNull()
        ?: return null
    val overlay = vm.o("overlayMetadata")
    val title = overlay.o("primaryText").ytText()?.cleanOrNull()
        ?: vm.s("accessibilityText")?.substringBefore(",")?.cleanOrNull()
        ?: ""
    val secondRow = overlay.o("secondRow").a("metadataParts").orEmpty().mapNotNull { part ->
        (part as? JsonObject)?.o("text").ytText()?.cleanOrNull()
    }
    val parts = secondRow.flatMap { it.split("·", "•") }.map { it.trim() }.filter { it.isNotEmpty() }
    var viewsText: String? = null
    var publishedText: String? = null
    if (parts.size >= 2) {
        viewsText = parts.first()
        publishedText = parts.drop(1).joinToString(" · ")
    } else if (parts.size == 1) {
        val only = parts.first()
        if (only.contains("view", ignoreCase = true) || only.contains("watch", ignoreCase = true)) {
            viewsText = only
        } else {
            publishedText = only
        }
    }
    val thumbnailUrl = reel?.o("thumbnail").a("thumbnails").lastThumbnailUrl()
        ?: vm.o("thumbnailViewModel").o("thumbnailViewModel").o("image").a("sources").lastThumbnailUrl()
        ?: vm.o("thumbnailViewModel").o("thumbnailViewModel").ytThumbnailUrl()
    YtVideoItem(
        videoId = videoId,
        title = title,
        channelName = "",
        channelId = null,
        thumbnailUrl = thumbnailUrl,
        durationText = null,
        viewsText = viewsText,
        publishedText = publishedText,
        isLive = false,
        isUpcoming = false,
        isShort = true,
    )
    }.getOrNull()
}

private sealed interface LockupParsed {
    data class Video(val video: YtVideoItem) : LockupParsed
    data class Channel(val channel: YtChannelItem) : LockupParsed
    data class Playlist(val playlist: YtPlaylistItem) : LockupParsed
}

/**
 * WEB/View-model `lockupViewModel` (verified live in WEB watch related videos and WEB search):
 * `contentId`, `contentType`, `metadata.lockupMetadataViewModel.title.content`,
 * `metadata.lockupMetadataViewModel.metadata.contentMetadataViewModel.metadataRows[].metadataParts[].text.content`,
 * `contentImage.{thumbnailViewModel|collectionThumbnailViewModel.primaryThumbnail.thumbnailViewModel}.image.sources[]`,
 * duration/LIVE in `thumbnailBottomOverlayViewModel.badges[].thumbnailBadgeViewModel.text`.
 */
private fun parseLockup(vm: JsonObject): LockupParsed? {
    return runCatching {
    val contentId = vm.s("contentId")?.cleanOrNull() ?: return null
    val contentType = vm.s("contentType").orEmpty().uppercase()
    val lm = vm.o("metadata").o("lockupMetadataViewModel")
    val title = lm.o("title").ytText()?.cleanOrNull() ?: ""
    val rowObjects = lm.o("metadata").o("contentMetadataViewModel").a("metadataRows").orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { it.boolVal("isSpacerRow") != true }
    val rowTexts: List<List<String>> = rowObjects.map { row ->
        row.a("metadataParts").orEmpty().mapNotNull { part ->
            (part as? JsonObject)?.o("text").ytText()?.cleanOrNull()
        }
    }
    val allTexts = rowTexts.flatten()
    val thumbnailUrl = lockupThumbnail(vm)
    val badgeTexts = lockupBadgeTexts(vm)

    if (contentType.contains("CHANNEL")) {
        val avatar = lm.o("image").o("decoratedAvatarViewModel").o("avatar").o("avatarViewModel").o("image")
            .a("sources").lastThumbnailUrl()
            ?: lm.o("image").ytThumbnailUrl()
            ?: thumbnailUrl
        val handle = allTexts.firstOrNull { it.startsWith("@") }
        val subscriber = allTexts.firstOrNull { it != handle && it.contains("subscriber", ignoreCase = true) }
            ?: rowTexts.lastOrNull()?.firstOrNull { it != handle && !it.startsWith("@") }
        return LockupParsed.Channel(
            YtChannelItem(
                channelId = contentId,
                title = title,
                thumbnailUrl = avatar,
                subscriberText = subscriber,
                handle = handle,
            ),
        )
    }

    val isShowLockup = contentType.contains("SHOW")
    if (contentType.contains("PLAYLIST") || contentType.contains("MIX") || isShowLockup ||
        contentId.startsWith("RD") || contentId.startsWith("VL")
    ) {
        val channelName = if (isShowLockup) {
            null
        } else {
            rowTexts.firstOrNull()?.firstOrNull { part ->
                !part.equals("Playlist", ignoreCase = true) && !part.equals("Mix", ignoreCase = true) &&
                    !part.startsWith("@") && !isDurationText(part) &&
                    !part.contains("full playlist", ignoreCase = true)
            }
        }
        val countText = allTexts.firstOrNull { it.contains("video", ignoreCase = true) && it.any { c -> c.isDigit() } }
            ?: badgeTexts.firstOrNull {
                (it.contains("video", ignoreCase = true) || it.contains("episode", ignoreCase = true)) &&
                    it.any { c -> c.isDigit() }
            }
        return LockupParsed.Playlist(
            YtPlaylistItem(
                playlistId = contentId.removePrefix("VL"),
                title = title,
                thumbnailUrl = thumbnailUrl,
                videoCountText = countText,
                channelName = channelName,
            ),
        )
    }

    val channelName = rowTexts.getOrNull(0)?.firstOrNull()
        ?: allTexts.firstOrNull {
            !it.contains("view", ignoreCase = true) && !it.contains("ago", ignoreCase = true) && !isDurationText(it)
        }
        ?: ""
    val channelId = lm.o("image").o("decoratedAvatarViewModel").o("rendererContext").o("commandContext").o("onTap")
        .o("innertubeCommand").o("browseEndpoint").s("browseId")?.cleanOrNull()
        ?: run {
            val wrapper = JsonObject(mapOf("rows" to JsonArray(rowObjects)))
            findStringDeep(wrapper, "browseId")?.cleanOrNull()
        }
    val metaRow = rowTexts.getOrNull(1)
    val viewsText = metaRow?.getOrNull(0)?.takeUnless { it.equals(channelName, ignoreCase = true) }
        ?: allTexts.firstOrNull { it.contains("view", ignoreCase = true) || it.contains("watch", ignoreCase = true) }
    val publishedText = metaRow?.getOrNull(1)
        ?: allTexts.firstOrNull {
            it.contains("ago", ignoreCase = true) || it.contains("streamed", ignoreCase = true) ||
                it.contains("premiere", ignoreCase = true)
        }
    val isLive = badgeTexts.any { it.equals("LIVE", ignoreCase = true) } ||
        viewsText?.contains("watching", ignoreCase = true) == true
    val isUpcoming = !isLive && badgeTexts.any {
        it.contains("UPCOMING", ignoreCase = true) || it.contains("SCHEDULED", ignoreCase = true)
    }
    LockupParsed.Video(
        YtVideoItem(
            videoId = contentId,
            title = title,
            channelName = channelName,
            channelId = channelId,
            thumbnailUrl = thumbnailUrl,
            durationText = badgeTexts.firstOrNull(::isDurationText),
            viewsText = viewsText,
            publishedText = publishedText,
            isLive = isLive,
            isUpcoming = isUpcoming,
            isShort = false,
        ),
    )
    }.getOrNull()
}

private fun lockupThumbnail(vm: JsonObject): String? {
    val contentImage = vm.o("contentImage") ?: return null
    contentImage.o("thumbnailViewModel")?.let { tv ->
        tv.o("image").a("sources").lastThumbnailUrl()?.let { return it }
        tv.ytThumbnailUrl()?.let { return it }
    }
    contentImage.o("collectionThumbnailViewModel")?.let { ct ->
        ct.o("primaryThumbnail")?.let { pt ->
            pt.o("thumbnailViewModel")?.let { tv ->
                tv.o("image").a("sources").lastThumbnailUrl()?.let { return it }
                tv.ytThumbnailUrl()?.let { return it }
            }
            pt.ytThumbnailUrl()?.let { return it }
        }
    }
    return contentImage.ytThumbnailUrl()
}

private fun lockupBadgeTexts(vm: JsonObject): List<String> {
    val out = mutableListOf<String>()
    val root = vm.o("contentImage") ?: return out
    val thumbs = listOfNotNull(
        root.o("thumbnailViewModel"),
        root.o("collectionThumbnailViewModel").o("primaryThumbnail").o("thumbnailViewModel"),
    )
    for (tv in thumbs) {
        val overlays = tv.a("overlays") ?: continue
        for (overlay in overlays) {
            val overlayObj = overlay as? JsonObject ?: continue
            val badgeArrays = listOfNotNull(
                overlayObj.o("thumbnailBottomOverlayViewModel").a("badges"),
                overlayObj.o("thumbnailOverlayBadgeViewModel").a("thumbnailBadges"),
            )
            for (arr in badgeArrays) {
                for (badge in arr) {
                    val badgeVm = (badge as? JsonObject)?.o("thumbnailBadgeViewModel") ?: continue
                    badgeVm.s("text")?.cleanOrNull()?.let(out::add)
                }
            }
        }
    }
    return out
}

private fun parseChannelRenderer(renderer: JsonObject): YtChannelItem? {
    return runCatching {
    val channelId = renderer.s("channelId")?.cleanOrNull()
        ?: renderer.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
        ?: return null
    val subscriber = renderer.o("subscriberCountText").ytText()?.cleanOrNull()
        ?: renderer.o("videoCountText").ytText()?.cleanOrNull()?.takeIf { it.contains("subscriber", ignoreCase = true) }
    val handle = renderer.o("subscriberCountText").ytText()?.cleanOrNull()?.takeIf { it.startsWith("@") }
        ?: renderer.o("videoCountText").ytText()?.cleanOrNull()?.takeIf { it.startsWith("@") }
    YtChannelItem(
        channelId = channelId,
        title = renderer.o("title").ytText()?.cleanOrNull() ?: "",
        thumbnailUrl = renderer.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: renderer.ytThumbnailUrl(),
        subscriberText = subscriber,
        handle = handle,
    )
    }.getOrNull()
}

private fun parseChannelVideoPlayerRenderer(renderer: JsonObject): YtVideoItem? {
    return runCatching {
    val videoId = renderer.s("videoId")?.cleanOrNull() ?: return null
    YtVideoItem(
        videoId = videoId,
        title = renderer.o("title").ytText()?.cleanOrNull() ?: "",
        channelName = "",
        channelId = null,
        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
        viewsText = renderer.o("viewCountText").ytText()?.cleanOrNull(),
        publishedText = renderer.o("publishedTimeText").ytText()?.cleanOrNull(),
        descriptionSnippet = renderer.o("description").ytText()?.cleanOrNull()?.take(240),
    )
    }.getOrNull()
}

private fun parsePlaylistRenderer(renderer: JsonObject): YtPlaylistItem? {
    return runCatching {
    val rawId = renderer.s("playlistId")?.cleanOrNull()
        ?: renderer.o("navigationEndpoint").o("browseEndpoint").s("browseId")?.cleanOrNull()
        ?: return null
    val playlistId = rawId.removePrefix("VL").cleanOrNull() ?: return null
    YtPlaylistItem(
        playlistId = playlistId,
        title = renderer.o("title").ytText()?.cleanOrNull() ?: "",
        thumbnailUrl = renderer.o("thumbnail").a("thumbnails").lastThumbnailUrl() ?: renderer.ytThumbnailUrl(),
        videoCountText = renderer.o("videoCountText").ytText()?.cleanOrNull()
            ?: renderer.o("videoCountShortText").ytText()?.cleanOrNull()
            ?: renderer.s("videoCount")?.cleanOrNull(),
        channelName = renderer.o("shortBylineText").ytText()?.cleanOrNull()
            ?: renderer.o("longBylineText").ytText()?.cleanOrNull()
            ?: renderer.o("ownerText").ytText()?.cleanOrNull(),
    )
    }.getOrNull()
}

private fun parseVideoFromAny(obj: JsonObject): YtVideoItem? {
    obj.o("compactVideoRenderer")?.let { return parseVideoRenderer(it) }
    obj.o("videoRenderer")?.let { return parseVideoRenderer(it) }
    obj.o("gridVideoRenderer")?.let { return parseVideoRenderer(it) }
    obj.o("reelItemRenderer")?.let { return parseReelItem(it) }
    obj.o("shortsLockupViewModel")?.let { return parseShortsLockup(it) }
    val richItem = obj.o("richItemRenderer")
    if (richItem != null) richItem.o("content")?.let { return parseVideoFromAny(it) }
    val lockup = obj.o("lockupViewModel")
    if (lockup != null) {
        val parsed = parseLockup(lockup)
        return (parsed as? LockupParsed.Video)?.video
    }
    return null
}
