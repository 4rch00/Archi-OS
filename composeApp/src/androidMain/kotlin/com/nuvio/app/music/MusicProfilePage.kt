package com.nuvio.app.music

import com.nuvio.app.AppLoadingProfileAvatar
import com.nuvio.app.features.profiles.NuvioProfile
import com.nuvio.app.features.profiles.ProfileRepository

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** One day on the seven-day chart. [isToday] marks the last bar. */
internal data class MusicDayBar(val day: Long, val ms: Long, val isToday: Boolean)

/**
 * The listening numbers of the profile page. [weekMs] covers today and the six days before it.
 * The two `Approximate` flags are true when some of the time is worked out from song lengths rather
 * than measured.
 */
internal data class MusicListeningSummary(
    val week: List<MusicDayBar>,
    val weekMs: Long,
    val weekApproximate: Boolean,
    val allTimeMs: Long,
    val allTimeApproximate: Boolean,
    val bestDay: MusicDayBar?,
)

/** A length of time split for display. [underMinute] is true for something above zero but under a minute. */
internal data class MusicDuration(val hours: Int, val minutes: Int, val underMinute: Boolean) {
    val isZero: Boolean get() = hours == 0 && minutes == 0 && !underMinute
}

internal data class MusicProfileArtist(val name: String, val plays: Int, val coverUrl: String?)

internal data class MusicProfileSong(
    val videoId: String,
    val title: String,
    val artist: String,
    val plays: Int,
    val coverUrl: String?,
)

/** The counting behind the profile page. None of it needs a device. */
internal object MusicProfileMath {
    const val WEEK_DAYS = 7

    /**
     * Folds the per-day history into the week chart and the two totals. [today] is the day number of
     * today. Plays that were counted before days were kept ([totalPlays] minus the plays in [days])
     * are credited with an average song length in the all-time total and make it approximate.
     */
    fun summarize(days: List<MusicDayListen>, today: Long, totalPlays: Int): MusicListeningSummary {
        val byDay = days.associateBy { it.day }
        val week = (WEEK_DAYS - 1 downTo 0).map { back ->
            val day = today - back
            MusicDayBar(
                day = day,
                ms = byDay[day]?.let { MusicListeningDays.effectiveMs(it) } ?: 0L,
                isToday = back == 0
            )
        }
        val weekDays = (0 until WEEK_DAYS).mapNotNull { byDay[today - it] }
        val countedPlays = days.sumOf { it.plays }
        val legacyPlays = (totalPlays - countedPlays).coerceAtLeast(0)
        val estimatedDays = days.any { it.heardMs <= 0L && it.estimatedMs > 0L }
        val recorded = days.sumOf { MusicListeningDays.effectiveMs(it) }
        return MusicListeningSummary(
            week = week,
            weekMs = week.sumOf { it.ms },
            weekApproximate = weekDays.any { it.heardMs <= 0L && it.estimatedMs > 0L },
            allTimeMs = recorded + legacyPlays * MusicListeningDays.DEFAULT_TRACK_MS,
            allTimeApproximate = legacyPlays > 0 || estimatedDays,
            bestDay = week.filter { it.ms > 0L }.maxByOrNull { it.ms },
        )
    }

    /** [ms] rounded to the nearest minute and split into hours and minutes. */
    fun splitDuration(ms: Long): MusicDuration {
        if (ms <= 0L) return MusicDuration(0, 0, false)
        val minutes = ((ms + 30_000L) / 60_000L).toInt()
        if (minutes == 0) return MusicDuration(0, 0, underMinute = true)
        return MusicDuration(minutes / 60, minutes % 60, false)
    }

    /** The bar height as a share of the tallest bar; 0 for a day without listening. */
    fun barFraction(ms: Long, maxMs: Long): Float =
        if (ms <= 0L || maxMs <= 0L) 0f else (ms.toFloat() / maxMs).coerceIn(0f, 1f)

    /** The letter shown in the avatar: the first letter or digit of [name], upper case. Null when there is none. */
    fun avatarInitial(name: String?): String? =
        name?.trim()?.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString()

    /** A short weekday name for a day number, in the phone's language. */
    fun weekdayLabel(day: Long, locale: Locale = Locale.getDefault()): String =
        LocalDate.ofEpochDay(day).dayOfWeek.getDisplayName(TextStyle.SHORT, locale)

    /** A cover for [videoId] when the library knows none: the video's own thumbnail. */
    fun fallbackCover(videoId: String): String? =
        videoId.takeIf { it.isNotBlank() }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

    /** The most played tracks, most played first, ties by what was heard last. */
    fun topSongs(
        tracks: List<MusicTrackListen>,
        covers: Map<String, String>,
        limit: Int
    ): List<MusicProfileSong> = tracks
        .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
        .take(limit)
        .map {
            MusicProfileSong(
                videoId = it.videoId,
                title = it.title,
                artist = it.artist,
                plays = it.plays,
                coverUrl = covers[it.videoId] ?: fallbackCover(it.videoId)
            )
        }

    /**
     * The most played artists, most played first. An artist's cover is the cover of their most played
     * track in [tracks]; with none, the artist has no cover and the page shows a placeholder.
     */
    fun topArtists(
        artists: List<MusicArtistListen>,
        tracks: List<MusicTrackListen>,
        covers: Map<String, String>,
        limit: Int
    ): List<MusicProfileArtist> {
        val byPlays = tracks.sortedByDescending { it.plays }
        return artists
            .sortedWith(compareByDescending<MusicArtistListen> { it.plays }.thenByDescending { it.lastPlayedMs })
            .take(limit)
            .map { artist ->
                val lead = byPlays.firstOrNull { track ->
                    MusicFilters.normalizeArtistName(track.artist) == artist.normalized ||
                        track.artist.equals(artist.name, ignoreCase = true)
                }
                MusicProfileArtist(
                    name = artist.name,
                    plays = artist.plays,
                    coverUrl = lead?.let { covers[it.videoId] ?: fallbackCover(it.videoId) }
                )
            }
    }

    /** The cover of every song the library holds, by video id. The first one seen wins. */
    fun coverIndex(songs: List<StoredSong>): Map<String, String> {
        val result = HashMap<String, String>()
        songs.forEach { song ->
            val url = song.thumbnailUrl
            if (!url.isNullOrBlank()) result.putIfAbsent(song.videoId, url)
        }
        return result
    }
}

private data class ProfileIdentity(val name: String?, val signedIn: Boolean)

/**
 * The listener's own page: who is signed in, how long they listened this week and in all, a bar for
 * each of the last seven days, their top artists and songs, and what they blocked. Everything comes
 * from the on-device listening history; nothing is uploaded.
 */
@Composable
internal fun MusicProfilePage(
    onBack: () -> Unit,
    onOpenBlocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    remember(context) {
        MusicListeningStore.init(context)
        MusicTasteSignals.init(context)
        MusicLibrary.init(context)
        true
    }

    val listeningRevision by MusicListeningStore.statsRevision.collectAsState()
    val tasteRevision by MusicTasteSignals.revision.collectAsState()
    val liked by MusicLibrary.liked.collectAsState()
    val recents by MusicLibrary.recents.collectAsState()
    val playlists by MusicLibrary.playlists.collectAsState()

    val identity by produceState(ProfileIdentity(null, false), context) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                MusicAccountRepository.init(context)
                if (MusicAccountRepository.isSignedIn()) {
                    val account = LegacyAccountScopes.engine(context, LegacyAccountScope.MUSIC)
                        .signInService.selectedAccount
                    val name = account?.name?.takeIf { it.isNotBlank() }
                        ?: account?.email?.takeIf { it.isNotBlank() }
                    ProfileIdentity(name, true)
                } else {
                    ProfileIdentity(null, false)
                }
            }.getOrDefault(ProfileIdentity(null, false))
        }
    }

    val covers = remember(liked, recents, playlists) {
        MusicProfileMath.coverIndex(recents + liked + playlists.flatMap { it.songs })
    }
    val summary = remember(listeningRevision) {
        MusicProfileMath.summarize(
            days = MusicListeningStore.dayHistory(),
            today = MusicListeningDays.localDayNumber(System.currentTimeMillis()),
            totalPlays = MusicListeningStore.totalPlays
        )
    }
    var periodIndex by rememberSaveable { mutableIntStateOf(0) }
    val period = MusicStatsPeriod.entries[periodIndex.coerceIn(0, MusicStatsPeriod.entries.lastIndex)]
    // The play-by-play work can touch tens of thousands of entries, so it stays off the main thread.
    val stats by produceState<MusicPeriodStats?>(null, period, listeningRevision) {
        value = withContext(Dispatchers.Default) {
            MusicStatsCompute.compute(
                period = period,
                events = MusicListeningStore.listenEvents(),
                days = MusicListeningStore.dayHistory(),
                tracks = MusicListeningStore.allTracks(),
                artists = MusicListeningStore.allArtists(),
                totalPlays = MusicListeningStore.totalPlays,
                nowMs = System.currentTimeMillis(),
                zone = ZoneId.systemDefault()
            )
        }
    }
    val blockedArtists = remember(tasteRevision) { MusicTasteSignals.dontRecommendArtists().size }
    val blockedSongs = remember(tasteRevision) { MusicTasteSignals.dontRecommendSongs().size }
    val hasHistory = MusicListeningStore.totalPlays > 0 || summary.allTimeMs > 0L

    BackHandler(onBack = onBack)

    Box(
        modifier
            .fillMaxSize()
            .background(MusicPalette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp + LocalMusicListBottomInset.current)
        ) {
            ProfileTopBar(title = stringResource(Res.string.music_profile_title), onBack = onBack)

            val nuvioProfile = ProfileRepository.state.collectAsState().value.activeProfile
            ProfileHeader(
                identity = identity,
                profile = nuvioProfile,
                plays = MusicListeningStore.totalPlays,
                artistCount = MusicListeningStore.artistCount
            )

            if (!hasHistory) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    MusicStateCard(
                        icon = Icons.Default.GraphicEq,
                        title = stringResource(Res.string.music_profile_empty_title),
                        body = stringResource(Res.string.music_profile_empty_body)
                    )
                }
            } else {
                MusicStatsPeriodPills(selected = period, onSelect = { periodIndex = it.ordinal })
                val shown = stats
                if (shown != null && shown.period == period) {
                    MusicStatsCards(stats = shown, covers = covers, weekSummary = summary)
                } else {
                    Spacer(Modifier.height(260.dp))
                }
            }

            Spacer(Modifier.height(10.dp))
            ProfileBlockedCard(
                artists = blockedArtists,
                songs = blockedSongs,
                onClick = onOpenBlocked
            )

            Text(
                text = buildString {
                    append(stringResource(Res.string.music_profile_private_note))
                    if (hasHistory && (summary.weekApproximate || summary.allTimeApproximate)) {
                        append(' ')
                        append(stringResource(Res.string.music_profile_estimate_note))
                    }
                },
                color = MusicPalette.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 16.dp)
            )
        }
    }
}

@Composable
private fun ProfileTopBar(title: String, onBack: () -> Unit) {
    val backLabel = stringResource(Res.string.action_back)
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            Modifier
                .size(44.dp)
                .musicPressScale(interaction, 0.95f)
                .clip(CircleShape)
                .background(Color(0xD9282830))
                .semantics {
                    role = Role.Button
                    contentDescription = backLabel
                }
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    onClick = onBack
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = title,
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 32.sp,
            lineHeight = 33.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.44).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
    }
}

@Composable
private fun ProfileHeader(identity: ProfileIdentity, profile: NuvioProfile?, plays: Int, artistCount: Int) {
    // the listener is the Nuvio profile in use: its name and its avatar, not the name of a linked YouTube account
    val profileName = profile?.name?.takeIf { it.isNotBlank() }
    val initial = MusicProfileMath.avatarInitial(profileName ?: identity.name)
    val name = profileName ?: identity.name ?: stringResource(Res.string.music_profile_guest)
    Row(
        Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (profile != null) {
            AppLoadingProfileAvatar(
                profile = profile,
                modifier = Modifier
                    .size(64.dp)
                    .clearAndSetSemantics { }
            )
        } else Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MusicPalette.accent)
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center
        ) {
            if (initial != null) {
                Text(
                    text = initial,
                    color = Color(0xFF0B0B0D),
                    fontFamily = MusicDisplay,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            } else {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = Color(0xFF0B0B0D),
                    modifier = Modifier.size(30.dp)
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 22.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.8).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (plays > 0) {
                    stringResource(Res.string.music_profile_summary, plays, artistCount)
                } else {
                    stringResource(Res.string.music_profile_summary_empty)
                },
                color = MusicPalette.textSecondary,
                fontSize = 14.sp
            )
        }
    }
}

/** "2 h 15 m", "45 m", "Under 1 m" or "None". */
@Composable
internal fun listeningDurationText(ms: Long): String {
    val duration = MusicProfileMath.splitDuration(ms)
    return when {
        duration.isZero -> stringResource(Res.string.music_profile_time_none)
        duration.underMinute -> stringResource(Res.string.music_profile_time_under)
        duration.hours == 0 -> stringResource(Res.string.music_profile_time_m, duration.minutes)
        duration.minutes == 0 -> stringResource(Res.string.music_profile_time_h, duration.hours)
        else -> stringResource(Res.string.music_profile_time_hm, duration.hours, duration.minutes)
    }
}

@Composable
internal fun ProfileSectionTitle(text: String) {
    Text(
        text = text,
        color = MusicPalette.text,
        fontFamily = MusicDisplay,
        fontSize = 22.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.8).sp,
        modifier = Modifier
            .padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 10.dp)
            .semantics { heading() }
    )
}

@Composable
internal fun ProfileWeekChart(summary: MusicListeningSummary) {
    val maxMs = summary.week.maxOfOrNull { it.ms } ?: 0L
    val dayLine = summary.week.map { bar ->
        stringResource(
            Res.string.music_profile_chart_day,
            MusicProfileMath.weekdayLabel(bar.day),
            listeningDurationText(bar.ms)
        )
    }
    val chartDescription = stringResource(
        Res.string.music_profile_chart_description,
        dayLine.joinToString(", ")
    )
    val best = summary.bestDay
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surface)
            .padding(horizontal = 14.dp, vertical = 16.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clearAndSetSemantics {
                    role = Role.Image
                    contentDescription = chartDescription
                },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            summary.week.forEach { bar ->
                ProfileDayBar(
                    label = MusicProfileMath.weekdayLabel(bar.day),
                    fraction = MusicProfileMath.barFraction(bar.ms, maxMs),
                    today = bar.isToday
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (best != null) {
                stringResource(
                    Res.string.music_profile_best_day,
                    MusicProfileMath.weekdayLabel(best.day),
                    listeningDurationText(best.ms)
                )
            } else {
                stringResource(Res.string.music_profile_no_listening_week)
            },
            color = MusicPalette.textSecondary,
            fontSize = 14.sp
        )
    }
}

@Composable
private fun RowScope.ProfileDayBar(label: String, fraction: Float, today: Boolean) {
    val animated by animateFloatAsState(
        targetValue = fraction,
        animationSpec = motionTween(500),
        label = "profileDayBar"
    )
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .width(24.dp)
                    // A day without listening still shows a stub, so the seven columns always read as a chart.
                    .height((4.dp + 92.dp * animated.coerceIn(0f, 1f)))
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        when {
                            today -> MusicPalette.accent
                            fraction > 0f -> Color.White.copy(alpha = 0.34f)
                            else -> Color.White.copy(alpha = 0.10f)
                        }
                    )
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            color = if (today) MusicPalette.text else MusicPalette.textSecondary,
            fontSize = 12.sp,
            fontWeight = if (today) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun playsText(plays: Int): String =
    if (plays == 1) {
        stringResource(Res.string.music_profile_plays_one)
    } else {
        stringResource(Res.string.music_profile_plays_many, plays)
    }

@Composable
internal fun ProfileArtistRow(artists: List<MusicProfileArtist>) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        artists.forEach { artist ->
            val plays = playsText(artist.plays)
            val description = stringResource(Res.string.music_profile_artist_item, artist.name, plays)
            Column(
                Modifier
                    .width(92.dp)
                    .semantics(mergeDescendants = true) { contentDescription = description },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                MusicArtwork(
                    url = artist.coverUrl,
                    modifier = Modifier.size(88.dp),
                    cornerRadius = 44.dp,
                    iconSize = 34.dp
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = artist.name,
                    color = MusicPalette.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = plays,
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun ProfileSongList(songs: List<MusicProfileSong>) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surface)
    ) {
        songs.forEachIndexed { index, song ->
            val plays = playsText(song.plays)
            val description = stringResource(
                Res.string.music_profile_song_item, song.title, song.artist, plays
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .semantics(mergeDescendants = true) { contentDescription = description },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = (index + 1).toString(),
                    color = MusicPalette.textMuted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(18.dp)
                )
                MusicArtwork(
                    url = song.coverUrl,
                    modifier = Modifier.size(50.dp),
                    cornerRadius = 12.dp,
                    iconSize = 22.dp
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        color = MusicPalette.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = song.artist.withoutMusicServiceBrand().withoutChannelHandles(),
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = plays,
                    color = MusicPalette.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
            if (index < songs.lastIndex) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 94.dp)
                        .height(1.dp)
                        .background(Color.White.copy(alpha = 0.07f))
                )
            }
        }
    }
}

@Composable
private fun ProfileBlockedCard(artists: Int, songs: Int, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val openLabel = stringResource(Res.string.music_profile_blocked_open)
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .musicPressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surface)
            .semantics { role = Role.Button }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClickLabel = openLabel,
                onClick = onClick
            )
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(musicCorner(12.dp)))
                .background(MusicPalette.surfaceRaised),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.Block,
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.music_blocked_title),
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Text(
                text = if (artists + songs == 0) {
                    stringResource(Res.string.music_profile_blocked_none)
                } else {
                    stringResource(Res.string.music_profile_blocked_counts, artists, songs)
                },
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(24.dp)
        )
    }
}
