package com.nuvio.app.youtube

import androidx.compose.runtime.Composable
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.youtube_settings_auto
import nuvio.composeapp.generated.resources.youtube_settings_category_filler
import nuvio.composeapp.generated.resources.youtube_settings_category_interaction
import nuvio.composeapp.generated.resources.youtube_settings_category_intro
import nuvio.composeapp.generated.resources.youtube_settings_category_music_offtopic
import nuvio.composeapp.generated.resources.youtube_settings_category_outro
import nuvio.composeapp.generated.resources.youtube_settings_category_preview
import nuvio.composeapp.generated.resources.youtube_settings_category_selfpromo
import nuvio.composeapp.generated.resources.youtube_settings_category_sponsor
import nuvio.composeapp.generated.resources.youtube_settings_codec_auto
import nuvio.composeapp.generated.resources.youtube_settings_codec_avc
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Your YouTube choices, kept on this device. */
object YouTubeSettings {
    private const val PREFS = "youtube_settings"
    private const val KEY_SPONSORBLOCK = "sponsorblock_enabled"
    private const val KEY_CATEGORIES = "sponsorblock_categories"
    private const val KEY_QUALITY = "preferred_height"
    private const val KEY_HIDDEN_TABS = "hidden_tabs"
    private const val KEY_AUTOPLAY = "autoplay_next"
    private const val KEY_HIDE_SHORTS = "hide_shorts"
    private const val KEY_HIDDEN_WORDS = "hidden_keywords"
    private const val KEY_HIDDEN_CHANNELS = "hidden_channels"
    private const val KEY_LAST_TAB = "last_tab"
    private const val KEY_TAB_ORDER = "tab_order"
    private const val KEY_REMEMBER_TAB = "remember_last_tab"
    private const val KEY_SPEED = "playback_speed"
    private const val KEY_SPONSOR_NOTICE = "sponsorblock_notice"
    private const val KEY_SPONSOR_ASK = "sponsorblock_ask"
    private const val KEY_DEARROW_TITLES = "dearrow_titles"
    private const val KEY_DEARROW_THUMBS = "dearrow_thumbnails"
    private const val KEY_HIDE_WATCHED = "hide_watched"
    private const val KEY_HIDE_UPCOMING = "hide_upcoming"
    private const val KEY_CODEC = "codec_preference"
    private const val KEY_FEED_PREVIEW = "feed_preview"
    private const val KEY_CONTENT_REGION = "content_region"
    private const val KEY_CONTINUE_WATCHING_HOME = "continue_watching_home"
    private const val KEY_LEGACY_WATCH_PAGE = "legacy_watch_page"

    /** SponsorBlock's segment types, in the order they're listed. */
    val sponsorCategories: List<Pair<String, StringResource>> = listOf(
        "sponsor" to Res.string.youtube_settings_category_sponsor,
        "selfpromo" to Res.string.youtube_settings_category_selfpromo,
        "interaction" to Res.string.youtube_settings_category_interaction,
        "intro" to Res.string.youtube_settings_category_intro,
        "outro" to Res.string.youtube_settings_category_outro,
        "preview" to Res.string.youtube_settings_category_preview,
        "music_offtopic" to Res.string.youtube_settings_category_music_offtopic,
        "filler" to Res.string.youtube_settings_category_filler
    )

    private val defaultCategories = setOf("sponsor", "selfpromo", "interaction")

    /** The sizes you can set as a default; 0 is automatic. */
    val qualityChoices = listOf(0, 2160, 1440, 1080, 720, 480, 360)

    fun sponsorBlockEnabled(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_SPONSORBLOCK, true)

    fun setSponsorBlockEnabled(enabled: Boolean) {
        YouTubePrefs.putBoolean(PREFS, KEY_SPONSORBLOCK, enabled)
    }

    fun sponsorCategoriesOn(): Set<String> =
        YouTubePrefs.getStringSet(PREFS, KEY_CATEGORIES) ?: defaultCategories

    fun setSponsorCategory(category: String, on: Boolean) {
        val next = sponsorCategoriesOn().toMutableSet().apply { if (on) add(category) else remove(category) }
        YouTubePrefs.putStringSet(PREFS, KEY_CATEGORIES, next)
    }

    /** Names of the tabs you've turned off on the YouTube page. */
    fun hiddenTabs(): Set<String> =
        YouTubePrefs.getStringSet(PREFS, KEY_HIDDEN_TABS) ?: emptySet()

    fun setTabVisible(tab: YtTab, visible: Boolean) {
        val next = hiddenTabs().toMutableSet().apply { if (visible) remove(tab.name) else add(tab.name) }
        YouTubePrefs.putStringSet(PREFS, KEY_HIDDEN_TABS, next)
    }

    /** Every tab in the order you've set. Tabs added in a later version go on the end. */
    fun tabOrder(): List<YtTab> {
        val saved = YouTubePrefs.getString(PREFS, KEY_TAB_ORDER)
            ?.split(',')
            ?.mapNotNull { name -> YtTab.entries.firstOrNull { it.name == name } }
            .orEmpty()
            .distinct()
        return saved + YtTab.entries.filter { it !in saved }
    }

    fun setTabOrder(order: List<YtTab>) =
        YouTubePrefs.putString(PREFS, KEY_TAB_ORDER, order.joinToString(",") { it.name })

    /** The tabs to show, in your order. There is always at least one. */
    fun visibleTabs(): List<YtTab> {
        val hidden = hiddenTabs()
        return tabOrder().filter { it.name !in hidden }.ifEmpty { listOf(YtTab.HOME) }
    }

    /** The tab you were last on, if it's still switched on; otherwise the first one. */
    fun lastTab(): YtTab {
        val visible = visibleTabs()
        if (!rememberLastTab()) return visible.first()
        val saved = YouTubePrefs.getString(PREFS, KEY_LAST_TAB)
        return visible.firstOrNull { it.name == saved } ?: visible.first()
    }

    /** Open on the tab you were last on; off means the first tab each time. */
    fun rememberLastTab(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_REMEMBER_TAB, true)
    fun setRememberLastTab(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_REMEMBER_TAB, on)

    /** The playback speed you last picked on a YouTube video, used to start the next one. */
    fun playbackSpeed(): Float = YouTubePrefs.getFloat(PREFS, KEY_SPEED, 1f)
    fun setPlaybackSpeed(speed: Float) = YouTubePrefs.putFloat(PREFS, KEY_SPEED, speed)

    fun setLastTab(tab: YtTab) = YouTubePrefs.putString(PREFS, KEY_LAST_TAB, tab.name)

    /** Ask before skipping a SponsorBlock segment, instead of skipping it straight away. */
    fun sponsorAsk(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_SPONSOR_ASK, false)
    fun setSponsorAsk(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_SPONSOR_ASK, on)

    /** Whether skipping a SponsorBlock segment shows a short notice. */
    fun sponsorNotice(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_SPONSOR_NOTICE, true)
    fun setSponsorNotice(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_SPONSOR_NOTICE, on)

    /** DeArrow: community titles and thumbnails in place of clickbait. */
    fun deArrowTitles(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_DEARROW_TITLES, true)
    fun deArrowThumbnails(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_DEARROW_THUMBS, true)
    fun setDeArrowTitles(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_DEARROW_TITLES, on)
    fun setDeArrowThumbnails(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_DEARROW_THUMBS, on)

    /** Words that keep a video off the page when they're in its title or channel name. Lower case. */
    fun hiddenKeywords(): List<String> =
        (YouTubePrefs.getStringSet(PREFS, KEY_HIDDEN_WORDS) ?: emptySet()).sorted()

    fun addHiddenKeyword(word: String) {
        val clean = word.trim().lowercase()
        if (clean.isBlank()) return
        YouTubePrefs.putStringSet(PREFS, KEY_HIDDEN_WORDS, (hiddenKeywords() + clean).toSet())
    }

    fun removeHiddenKeyword(word: String) {
        YouTubePrefs.putStringSet(PREFS, KEY_HIDDEN_WORDS, (hiddenKeywords() - word).toSet())
    }

    /** Channels you've hidden, as (id, name). */
    fun hiddenChannels(): List<Pair<String, String>> =
        (YouTubePrefs.getStringSet(PREFS, KEY_HIDDEN_CHANNELS) ?: emptySet())
            .mapNotNull { entry -> entry.split('|', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
            .sortedBy { it.second.lowercase() }

    fun hideChannel(id: String, name: String) {
        val kept = hiddenChannels().filter { it.first != id } + (id to name)
        YouTubePrefs.putStringSet(PREFS, KEY_HIDDEN_CHANNELS, kept.map { "${it.first}|${it.second}" }.toSet())
    }

    fun unhideChannel(id: String) {
        val kept = hiddenChannels().filter { it.first != id }
        YouTubePrefs.putStringSet(PREFS, KEY_HIDDEN_CHANNELS, kept.map { "${it.first}|${it.second}" }.toSet())
    }

    /** A short muted preview of the video in view, in the feeds. On by default. */
    fun feedPreview(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_FEED_PREVIEW, true)
    fun setFeedPreview(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_FEED_PREVIEW, on)

    /** The country whose videos show in News and Live; blank follows the device region. */
    fun contentRegion(): String = YouTubePrefs.getString(PREFS, KEY_CONTENT_REGION) ?: ""
    fun setContentRegion(region: String) =
        YouTubePrefs.putString(PREFS, KEY_CONTENT_REGION, region.trim().uppercase())

    /** Feed filters. Upcoming premieres can't be played yet, so they're hidden unless you say otherwise. */
    fun hideShorts(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_HIDE_SHORTS, false)
    fun hideWatched(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_HIDE_WATCHED, false)
    fun hideUpcoming(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_HIDE_UPCOMING, true)

    fun setHideShorts(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_HIDE_SHORTS, on)
    fun setHideWatched(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_HIDE_WATCHED, on)
    fun setHideUpcoming(on: Boolean) = YouTubePrefs.putBoolean(PREFS, KEY_HIDE_UPCOMING, on)

    /** Play the next video when one ends. */
    fun autoplayNext(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_AUTOPLAY, true)

    fun setAutoplayNext(on: Boolean) {
        YouTubePrefs.putBoolean(PREFS, KEY_AUTOPLAY, on)
    }

    /** Show videos started on the YouTube page in a Continue Watching row on Home. */
    fun continueWatchingOnHome(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_CONTINUE_WATCHING_HOME, false)
    fun setContinueWatchingOnHome(on: Boolean) =
        YouTubePrefs.putBoolean(PREFS, KEY_CONTINUE_WATCHING_HOME, on)

    /** Open videos in the full player, like before the inline watch page; off shows the watch page. */
    fun legacyWatchPage(): Boolean = YouTubePrefs.getBoolean(PREFS, KEY_LEGACY_WATCH_PAGE, false)
    fun setLegacyWatchPage(on: Boolean) =
        YouTubePrefs.putBoolean(PREFS, KEY_LEGACY_WATCH_PAGE, on)

    /** Which video format to prefer when YouTube offers the same size in several. */
    val codecChoices = listOf("auto", "avc", "vp9", "av1")

    fun codecPreference(): String =
        YouTubePrefs.getString(PREFS, KEY_CODEC)?.takeIf { it in codecChoices } ?: "auto"

    fun setCodecPreference(codec: String) {
        YouTubePrefs.putString(PREFS, KEY_CODEC, codec)
    }

    @Composable
    fun codecLabel(codec: String) = when (codec) {
        "avc" -> stringResource(Res.string.youtube_settings_codec_avc)
        "vp9" -> "VP9"
        "av1" -> "AV1"
        else -> stringResource(Res.string.youtube_settings_codec_auto)
    }

    /** Video MIME types in the order to try them. Auto leaves AV1 for last: few boxes decode it well. */
    fun codecMimeOrder(): List<String> {
        val vp9 = "video/x-vnd.on2.vp9"
        val avc = "video/avc"
        val av1 = "video/av01"
        return when (codecPreference()) {
            "avc" -> listOf(avc, vp9, av1)
            "vp9" -> listOf(vp9, avc, av1)
            "av1" -> listOf(av1, vp9, avc)
            else -> listOf(vp9, avc, av1)
        }
    }

    /** The video height to start at; 0 lets the player choose. */
    fun preferredHeight(): Int = YouTubePrefs.getInt(PREFS, KEY_QUALITY, 0)

    fun setPreferredHeight(height: Int) {
        YouTubePrefs.putInt(PREFS, KEY_QUALITY, height)
    }

    @Composable
    fun qualityLabel(height: Int) = if (height <= 0) stringResource(Res.string.youtube_settings_auto) else "${height}p"
}
