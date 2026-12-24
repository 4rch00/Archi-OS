package com.nuvio.app.music

import android.content.Context
import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** What Music keeps on the phone, one entry per kind of data. */
internal enum class MusicStorageKind(val clearable: Boolean) {
    DOWNLOADS(clearable = false),
    STREAM(clearable = false),
    COVERS(clearable = true),
    ANALYSIS(clearable = true),
    LYRICS(clearable = true),
    SERVER(clearable = true),
    RECOMMENDATIONS(clearable = true),
    TEMP(clearable = true),
}

internal data class MusicStorageEntry(val kind: MusicStorageKind, val bytes: Long)

/** The sums, shares and file walking behind the storage page. None of it needs a device. */
internal object MusicStorageMath {
    /** A segment that exists is never drawn thinner than this share of the bar. */
    const val MIN_VISIBLE_SHARE = 0.025f

    /** Temporary export files younger than this may still be in use, so they are left alone. */
    const val STALE_TEMP_AGE_MS = 60L * 60L * 1000L

    private val tempPrefixes = listOf("nuvio-export-", "nuvio-remux-", "nuvio-mp3-", "nuvio-audio-", "music-upload-")

    /**
     * Streamed audio shares one folder with the downloads. What is in the folder beyond the bytes the
     * downloads account for is the disposable streamed part.
     */
    fun streamCacheBytes(downloadFolderBytes: Long, downloadedBytes: Long): Long =
        (downloadFolderBytes - downloadedBytes.coerceAtLeast(0L)).coerceAtLeast(0L)

    /**
     * Every kind in a fixed order. [folderBytes] is the size of the downloads folder on disk and
     * [downloadedBytes] what the downloads account for; [others] holds the remaining kinds.
     */
    fun entries(
        downloadedBytes: Long,
        folderBytes: Long,
        others: Map<MusicStorageKind, Long>
    ): List<MusicStorageEntry> = MusicStorageKind.entries.map { kind ->
        val bytes = when (kind) {
            MusicStorageKind.DOWNLOADS -> downloadedBytes.coerceAtLeast(0L)
            MusicStorageKind.STREAM -> streamCacheBytes(folderBytes, downloadedBytes)
            else -> (others[kind] ?: 0L).coerceAtLeast(0L)
        }
        MusicStorageEntry(kind, bytes)
    }

    fun total(entries: List<MusicStorageEntry>): Long = entries.sumOf { it.bytes }

    /**
     * The width of each bar segment as a share of 1. Empty kinds get 0. A kind that holds anything is
     * widened to at least [minShare] so it stays visible, and the rest is scaled down to make room.
     */
    fun barShares(bytes: List<Long>, minShare: Float = MIN_VISIBLE_SHARE): List<Float> {
        val total = bytes.sumOf { it.coerceAtLeast(0L) }
        if (total <= 0L) return bytes.map { 0f }
        val raw = bytes.map { if (it > 0L) maxOf(it.toFloat() / total, minShare) else 0f }
        val sum = raw.sum()
        return raw.map { it / sum }
    }

    /** The size of every file under [root]; 0 when it does not exist. */
    fun directoryBytes(root: File?): Long {
        if (root == null) return 0L
        return runCatching {
            when {
                root.isFile -> root.length()
                root.isDirectory -> root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                else -> 0L
            }
        }.getOrDefault(0L)
    }

    /** The combined size of [files]; ones that do not exist count as 0. */
    fun filesBytes(files: List<File>): Long = files.sumOf { directoryBytes(it) }

    /**
     * Deletes everything inside [root] and keeps the folder itself, so a store that writes into it
     * later still finds it. When [olderThanMs] is given, only files last changed before
     * `now - olderThanMs` go. Returns the bytes freed.
     */
    fun deleteContents(root: File?, olderThanMs: Long? = null, now: Long = System.currentTimeMillis()): Long {
        if (root == null || !root.isDirectory) return 0L
        var freed = 0L
        runCatching {
            root.walkBottomUp().forEach { file ->
                if (file == root) return@forEach
                if (file.isFile) {
                    val old = olderThanMs == null || file.lastModified() <= now - olderThanMs
                    if (old) {
                        val size = file.length()
                        if (file.delete()) freed += size
                    }
                } else if (file.isDirectory && file.list().isNullOrEmpty()) {
                    file.delete()
                }
            }
        }
        return freed
    }

    /** Deletes the files in [files] that exist. Returns the bytes freed. */
    fun deleteFiles(files: List<File>): Long {
        var freed = 0L
        files.forEach { file ->
            if (file.isFile) {
                val size = file.length()
                if (file.delete()) freed += size
            }
        }
        return freed
    }

    /** True for the scratch files an export or an upload leaves in the cache folder. */
    fun isTempLeftover(name: String): Boolean = tempPrefixes.any { name.startsWith(it) }

    /** The leftover scratch files directly inside [cacheDir]. */
    fun tempLeftovers(cacheDir: File?): List<File> =
        cacheDir?.listFiles { file -> file.isFile && isTempLeftover(file.name) }?.toList().orEmpty()

    /** True for a saved set of recommendations, whichever account it is for. */
    fun isCurationFile(name: String): Boolean =
        name.startsWith("music_curation") && (name.endsWith(".json") || name.endsWith(".json.tmp"))

    /** True for a Gemini picks file name; those are tiny and belong with the recommendations. */
    fun isGeminiPicksFile(name: String): Boolean =
        name.startsWith("music_gemini_") && name.endsWith(".json")
}

/** The folders and files each kind lives in. */
private object MusicStoragePaths {
    private const val DOWNLOADS_FOLDER = "NuvioDownloads"

    fun downloadsFolder(context: Context): File {
        val root = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: File(context.filesDir, "Music")
        return File(root, DOWNLOADS_FOLDER)
    }

    fun analysis(context: Context) = File(context.cacheDir, "crossmix-analysis")
    fun lyrics(context: Context) = File(context.filesDir, "music_lyrics_translations")

    fun serverIndex(context: Context) = listOf(
        File(context.filesDir, "music_webdav_index.json"),
        File(context.filesDir, "music_webdav_index.json.tmp"),
    )

    fun recommendations(context: Context): List<File> {
        val gemini = context.filesDir.listFiles { file -> MusicStorageMath.isGeminiPicksFile(file.name) }
            ?.toList().orEmpty()
        // one file per YouTube account
        val curations = context.filesDir.listFiles { file -> MusicStorageMath.isCurationFile(file.name) }
            ?.toList().orEmpty()
        return curations + gemini
    }

    fun tempFolders(context: Context) = listOf(
        File(context.cacheDir, "lyrics_share"),
        File(context.cacheDir, "autoeq"),
    )
}

/** What was measured on disk. The downloads and streamed audio entries are worked out from live state. */
private class MusicStorageSnapshot(
    val downloadsFolderBytes: Long,
    val others: Map<MusicStorageKind, Long>,
    val freeBytes: Long,
    val phoneBytes: Long,
)

private fun measureMusicStorage(context: Context): MusicStorageSnapshot {
    val covers = runCatching { SingletonImageLoader.get(context).diskCache?.size ?: 0L }.getOrDefault(0L)
    val others = mapOf(
        MusicStorageKind.COVERS to covers,
        MusicStorageKind.ANALYSIS to MusicStorageMath.directoryBytes(MusicStoragePaths.analysis(context)),
        MusicStorageKind.LYRICS to MusicStorageMath.directoryBytes(MusicStoragePaths.lyrics(context)),
        MusicStorageKind.SERVER to MusicStorageMath.filesBytes(MusicStoragePaths.serverIndex(context)),
        MusicStorageKind.RECOMMENDATIONS to MusicStorageMath.filesBytes(MusicStoragePaths.recommendations(context)),
        MusicStorageKind.TEMP to
            MusicStoragePaths.tempFolders(context).sumOf { MusicStorageMath.directoryBytes(it) } +
            MusicStorageMath.filesBytes(MusicStorageMath.tempLeftovers(context.cacheDir)),
    )
    val stat = runCatching { StatFs(context.filesDir.path) }.getOrNull()
    return MusicStorageSnapshot(
        downloadsFolderBytes = MusicStorageMath.directoryBytes(MusicStoragePaths.downloadsFolder(context)),
        others = others,
        freeBytes = stat?.availableBytes ?: 0L,
        phoneBytes = stat?.totalBytes ?: 0L,
    )
}

/**
 * Empties one cache and returns the bytes it freed. Never touches downloads, playlists or settings:
 * every kind handled here is rebuilt on demand.
 */
private fun clearMusicStorage(context: Context, kind: MusicStorageKind): Long = when (kind) {
    MusicStorageKind.COVERS -> runCatching {
        val loader = SingletonImageLoader.get(context)
        val before = loader.diskCache?.size ?: 0L
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
        (before - (loader.diskCache?.size ?: 0L)).coerceAtLeast(0L)
    }.getOrDefault(0L)

    MusicStorageKind.ANALYSIS -> MusicStorageMath.deleteContents(MusicStoragePaths.analysis(context))
    MusicStorageKind.LYRICS -> MusicStorageMath.deleteContents(MusicStoragePaths.lyrics(context))

    MusicStorageKind.SERVER -> {
        val before = MusicStorageMath.filesBytes(MusicStoragePaths.serverIndex(context))
        MusicWebDavIndex.clear(context)
        MusicStorageMath.deleteFiles(MusicStoragePaths.serverIndex(context))
        before
    }

    MusicStorageKind.RECOMMENDATIONS -> {
        val before = MusicStorageMath.filesBytes(MusicStoragePaths.recommendations(context))
        MusicCurator.clearCache(context)
        MusicStorageMath.deleteFiles(MusicStoragePaths.recommendations(context))
        before
    }

    MusicStorageKind.TEMP ->
        MusicStoragePaths.tempFolders(context).sumOf { MusicStorageMath.deleteContents(it) } +
            MusicStorageMath.deleteFiles(
                MusicStorageMath.tempLeftovers(context.cacheDir).filter {
                    it.lastModified() <= System.currentTimeMillis() - MusicStorageMath.STALE_TEMP_AGE_MS
                }
            )

    // Downloads and streamed audio are never cleared from here.
    MusicStorageKind.DOWNLOADS, MusicStorageKind.STREAM -> 0L
}

private sealed interface StorageNotice {
    data class Cleared(val kind: MusicStorageKind, val freedBytes: Long) : StorageNotice
    data class RemovedDownloads(val count: Int) : StorageNotice
}

private val StorageSegmentColors: Map<MusicStorageKind, Color> = mapOf(
    MusicStorageKind.DOWNLOADS to MusicPalette.accent,
    MusicStorageKind.STREAM to MusicPalette.accentTeal,
    MusicStorageKind.COVERS to MusicPalette.accentCoral,
    MusicStorageKind.ANALYSIS to Color(0xFFF59E0B),
    MusicStorageKind.LYRICS to Color(0xFF3B82F6),
    MusicStorageKind.SERVER to Color(0xFFA3E635),
    MusicStorageKind.RECOMMENDATIONS to Color(0xFFF472B6),
    MusicStorageKind.TEMP to Color(0xFF22D3EE),
)

@Composable
private fun MusicStorageKind.label(): String = stringResource(
    when (this) {
        MusicStorageKind.DOWNLOADS -> Res.string.music_storage_kind_downloads
        MusicStorageKind.STREAM -> Res.string.music_storage_kind_stream
        MusicStorageKind.COVERS -> Res.string.music_storage_kind_covers
        MusicStorageKind.ANALYSIS -> Res.string.music_storage_kind_analysis
        MusicStorageKind.LYRICS -> Res.string.music_storage_kind_lyrics
        MusicStorageKind.SERVER -> Res.string.music_storage_kind_server
        MusicStorageKind.RECOMMENDATIONS -> Res.string.music_storage_kind_recommendations
        MusicStorageKind.TEMP -> Res.string.music_storage_kind_temp
    }
)

@Composable
private fun MusicStorageKind.hint(): String = stringResource(
    when (this) {
        MusicStorageKind.DOWNLOADS -> Res.string.music_storage_kind_downloads_hint
        MusicStorageKind.STREAM -> Res.string.music_storage_kind_stream_hint
        MusicStorageKind.COVERS -> Res.string.music_storage_kind_covers_hint
        MusicStorageKind.ANALYSIS -> Res.string.music_storage_kind_analysis_hint
        MusicStorageKind.LYRICS -> Res.string.music_storage_kind_lyrics_hint
        MusicStorageKind.SERVER -> Res.string.music_storage_kind_server_hint
        MusicStorageKind.RECOMMENDATIONS -> Res.string.music_storage_kind_recommendations_hint
        MusicStorageKind.TEMP -> Res.string.music_storage_kind_temp_hint
    }
)

@Composable
private fun MusicStorageKind.effect(): String = stringResource(
    when (this) {
        MusicStorageKind.COVERS -> Res.string.music_storage_effect_covers
        MusicStorageKind.ANALYSIS -> Res.string.music_storage_effect_analysis
        MusicStorageKind.LYRICS -> Res.string.music_storage_effect_lyrics
        MusicStorageKind.SERVER -> Res.string.music_storage_effect_server
        MusicStorageKind.RECOMMENDATIONS -> Res.string.music_storage_effect_recommendations
        else -> Res.string.music_storage_effect_temp
    }
)

/**
 * What Music keeps on this phone: one stacked bar, a row per kind with its size, a Clear button for
 * every cache that can safely be rebuilt, and a separate, confirmed row to remove all downloads.
 * Sizes are measured when the page opens and again after every clear.
 */
@Composable
internal fun MusicStoragePage(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloads by MusicDownloads.state.collectAsState()

    var snapshot by remember { mutableStateOf<MusicStorageSnapshot?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var busyKind by remember { mutableStateOf<MusicStorageKind?>(null) }
    var confirmKind by remember { mutableStateOf<MusicStorageKind?>(null) }
    var confirmRemoveAll by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<StorageNotice?>(null) }

    val downloadedBytes = downloads.items.sumOf {
        if (it.status == MusicDownloadStatus.COMPLETE) it.totalBytes.coerceAtLeast(it.bytes) else it.bytes
    }
    val downloadCount = downloads.items.size + downloads.starting.size

    LaunchedEffect(Unit) { MusicDownloads.init(context) }

    // Measure on open, after every clear or refresh, and when a download is added or removed.
    LaunchedEffect(refreshTick, downloads.items.size) {
        snapshot = withContext(Dispatchers.IO) { measureMusicStorage(context) }
    }

    BackHandler(onBack = onBack)

    val current = snapshot
    val entries = remember(current, downloadedBytes) {
        MusicStorageMath.entries(
            downloadedBytes = downloadedBytes,
            folderBytes = current?.downloadsFolderBytes ?: 0L,
            others = current?.others.orEmpty(),
        )
    }
    val total = MusicStorageMath.total(entries)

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
            StorageTopBar(
                title = stringResource(Res.string.music_storage_title),
                onBack = onBack,
                onRefresh = { refreshTick++ }
            )

            StorageSummaryCard(
                entries = entries,
                total = total,
                freeBytes = current?.freeBytes ?: 0L,
                phoneBytes = current?.phoneBytes ?: 0L,
                measuring = current == null,
            )

            notice?.let { StorageNoticeCard(it) }

            StorageSectionLabel(stringResource(Res.string.music_storage_section_files))
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(26.dp)))
                    .background(MusicPalette.surface)
            ) {
                val rows = entries.filter { it.bytes > 0L || it.kind.clearable }
                rows.forEachIndexed { index, entry ->
                    StorageKindRow(
                        entry = entry,
                        measuring = current == null,
                        busy = busyKind == entry.kind,
                        anyBusy = busyKind != null,
                        onClear = { confirmKind = entry.kind }
                    )
                    if (index < rows.lastIndex) StorageDivider()
                }
            }

            StorageSectionLabel(stringResource(Res.string.music_storage_section_downloads))
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(musicCorner(26.dp)))
                    .background(MusicPalette.surface)
            ) {
                StorageRemoveAllRow(
                    count = downloadCount,
                    bytes = downloadedBytes,
                    onClick = { confirmRemoveAll = true }
                )
            }
        }
    }

    confirmKind?.let { kind ->
        val freed = entries.firstOrNull { it.kind == kind }?.bytes ?: 0L
        StorageConfirmDialog(
            title = stringResource(Res.string.music_storage_confirm_title, kind.label()),
            body = kind.effect() + " " +
                stringResource(Res.string.music_storage_confirm_frees, formatDownloadBytes(freed)),
            confirmLabel = stringResource(Res.string.action_clear),
            onConfirm = {
                confirmKind = null
                scope.launch {
                    busyKind = kind
                    val freedBytes = withContext(Dispatchers.IO) { clearMusicStorage(context, kind) }
                    notice = StorageNotice.Cleared(kind, freedBytes)
                    busyKind = null
                    refreshTick++
                }
            },
            onDismiss = { confirmKind = null }
        )
    }

    if (confirmRemoveAll) {
        StorageConfirmDialog(
            title = stringResource(Res.string.music_storage_remove_all_title),
            body = stringResource(Res.string.music_storage_remove_all_body, downloadCount),
            confirmLabel = stringResource(Res.string.music_storage_remove_all_confirm),
            destructive = true,
            onConfirm = {
                confirmRemoveAll = false
                val state = MusicDownloads.state.value
                val ids = (state.items.map { it.videoId } + state.starting.keys).distinct()
                ids.forEach { MusicDownloads.remove(it) }
                notice = StorageNotice.RemovedDownloads(ids.size)
                scope.launch {
                    // The download manager frees the files a moment later.
                    delay(800)
                    refreshTick++
                    delay(2_000)
                    refreshTick++
                }
            },
            onDismiss = { confirmRemoveAll = false }
        )
    }
}

@Composable
private fun StorageTopBar(title: String, onBack: () -> Unit, onRefresh: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        StorageRoundButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            label = stringResource(Res.string.action_back),
            onClick = onBack
        )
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
        StorageRoundButton(
            icon = Icons.Default.Refresh,
            label = stringResource(Res.string.music_storage_refresh),
            onClick = onRefresh
        )
    }
}

/** A 44 dp round icon button that shrinks a little while pressed. */
@Composable
private fun StorageRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(44.dp)
            .musicPressScale(interaction, 0.95f)
            .clip(CircleShape)
            .background(Color(0xD9282830))
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = MusicPalette.text, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun StorageSummaryCard(
    entries: List<MusicStorageEntry>,
    total: Long,
    freeBytes: Long,
    phoneBytes: Long,
    measuring: Boolean,
) {
    val labels = entries.filter { it.bytes > 0L }.map { it.kind to it.bytes }
    val parts = labels.map { (kind, bytes) ->
        stringResource(Res.string.music_storage_legend_item, kind.label(), formatDownloadBytes(bytes))
    }
    val barDescription = if (total <= 0L) {
        stringResource(Res.string.music_storage_bar_empty_description)
    } else {
        stringResource(
            Res.string.music_storage_bar_description,
            formatDownloadBytes(total),
            parts.joinToString(", ")
        )
    }
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_storage_total_label),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = if (measuring && total <= 0L) {
                stringResource(Res.string.music_storage_measuring)
            } else {
                formatDownloadBytes(total)
            },
            color = MusicPalette.text,
            fontFamily = MusicDisplay,
            fontSize = 46.sp,
            lineHeight = 48.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-2.3).sp,
            modifier = Modifier.padding(top = 2.dp)
        )
        Spacer(Modifier.height(14.dp))
        StorageBar(
            entries = entries,
            modifier = Modifier.clearAndSetSemantics {
                role = Role.Image
                contentDescription = barDescription
            }
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (phoneBytes > 0L) {
                stringResource(
                    Res.string.music_storage_free,
                    formatDownloadBytes(freeBytes),
                    formatDownloadBytes(phoneBytes)
                )
            } else {
                stringResource(Res.string.music_storage_free_unknown)
            },
            color = MusicPalette.textSecondary,
            fontSize = 14.sp
        )
    }
}

/** The stacked bar: one segment per kind that holds anything, widths following the sizes. */
@Composable
private fun StorageBar(entries: List<MusicStorageEntry>, modifier: Modifier = Modifier) {
    val shares = MusicStorageMath.barShares(entries.map { it.bytes })
    Row(
        modifier
            .fillMaxWidth()
            .height(14.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(MusicPalette.surfaceRaised),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        entries.forEachIndexed { index, entry ->
            StorageBarSegment(
                color = StorageSegmentColors.getValue(entry.kind),
                share = shares[index]
            )
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.StorageBarSegment(color: Color, share: Float) {
    val animated by animateFloatAsState(
        targetValue = share,
        animationSpec = motionTween(450),
        label = "storageSegment"
    )
    if (animated > 0.001f) {
        Box(
            Modifier
                .weight(animated)
                .fillMaxHeight()
                .background(color)
        )
    }
}

@Composable
private fun StorageSectionLabel(text: String) {
    Text(
        text = text.uppercase(),
        color = MusicPalette.textSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier
            .padding(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 8.dp)
            .semantics { heading() }
    )
}

@Composable
private fun StorageDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 38.dp)
            .height(1.dp)
            .background(Color.White.copy(alpha = 0.07f))
    )
}

@Composable
private fun StorageKindRow(
    entry: MusicStorageEntry,
    measuring: Boolean,
    busy: Boolean,
    anyBusy: Boolean,
    onClear: () -> Unit,
) {
    val label = entry.kind.label()
    val clearDescription = stringResource(Res.string.music_storage_clear_description, label)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(12.dp)
                .clip(CircleShape)
                .background(StorageSegmentColors.getValue(entry.kind))
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Text(
                text = if (measuring) {
                    stringResource(Res.string.music_storage_measuring)
                } else {
                    formatDownloadBytes(entry.bytes)
                },
                color = MusicPalette.text.copy(alpha = 0.82f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = entry.kind.hint(),
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
        if (entry.kind.clearable && (entry.bytes > 0L || busy)) {
            MusicStatePill(
                label = if (busy) {
                    stringResource(Res.string.music_storage_clearing)
                } else {
                    stringResource(Res.string.action_clear)
                },
                onClick = { if (!anyBusy) onClear() },
                modifier = Modifier.semantics { contentDescription = clearDescription }
            )
        }
    }
}

@Composable
private fun StorageRemoveAllRow(count: Int, bytes: Long, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val enabled = count > 0
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(
                if (enabled) {
                    Modifier
                        .semantics { role = Role.Button }
                        .clickable(
                            interactionSource = interaction,
                            indication = LocalIndication.current,
                            onClick = onClick
                        )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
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
                imageVector = if (enabled) Icons.Default.Delete else Icons.Default.Storage,
                contentDescription = null,
                tint = if (enabled) MusicPalette.error else MusicPalette.textMuted,
                modifier = Modifier.size(22.dp)
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.music_storage_remove_all),
                color = if (enabled) MusicPalette.error else MusicPalette.textMuted,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Text(
                text = if (enabled) {
                    stringResource(
                        Res.string.music_storage_remove_all_detail,
                        count,
                        formatDownloadBytes(bytes)
                    )
                } else {
                    stringResource(Res.string.music_storage_remove_all_none)
                },
                color = MusicPalette.textSecondary,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
private fun StorageNoticeCard(notice: StorageNotice) {
    val text = when (notice) {
        is StorageNotice.Cleared ->
            if (notice.freedBytes > 0L) {
                stringResource(
                    Res.string.music_storage_cleared,
                    notice.kind.label(),
                    formatDownloadBytes(notice.freedBytes)
                )
            } else {
                stringResource(Res.string.music_storage_cleared_nothing, notice.kind.label())
            }
        is StorageNotice.RemovedDownloads ->
            stringResource(Res.string.music_storage_removed, notice.count)
    }
    Text(
        text = text,
        color = MusicPalette.text,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        modifier = Modifier
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(20.dp)))
            .background(MusicPalette.accentSoft)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun StorageConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MusicPalette.surface,
        titleContentColor = MusicPalette.text,
        textContentColor = MusicPalette.textSecondary,
        title = {
            Text(
                text = title,
                fontFamily = MusicDisplay,
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = { Text(text = body, fontSize = 14.sp, lineHeight = 20.sp) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = confirmLabel,
                    color = if (destructive) MusicPalette.error else MusicPalette.accent,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(Res.string.action_cancel),
                    color = MusicPalette.text
                )
            }
        }
    )
}
