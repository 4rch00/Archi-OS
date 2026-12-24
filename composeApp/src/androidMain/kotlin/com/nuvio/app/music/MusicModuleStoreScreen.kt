package com.nuvio.app.music

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val SHEET_UPDATES = "updates"
private const val SHEET_SOURCES = "sources"
private const val SHEET_BATCH = "batch"

/**
 * The module store as a full-screen page that slides in over the Modules page. Back first clears a search or a
 * category, then closes the store. Nothing in here can cover or change the Modules page itself.
 */
@Composable
internal fun MusicModuleStoreOverlay(onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .musicEnter(EnterEdge.RIGHT)
        ) {
            MusicModuleStoreScreen(onClose)
        }
    }
}

/**
 * The store home: essentials packs up top, category chips, then the modules of each category, with a search over
 * every enabled source. Pull down to fetch the lists again; they open from the saved copy, so it works offline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicModuleStoreScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed by MusicModuleHost.installed.collectAsState()
    val sources by MusicModuleCatalogs.sources.collectAsState()
    val snapshots by MusicModuleCatalogs.snapshots.collectAsState()
    val refreshing by MusicModuleCatalogs.refreshing.collectAsState()
    val working by MusicModuleStoreWork.working.collectAsState()
    val failed by MusicModuleStoreWork.failed.collectAsState()
    val notice by MusicModuleStoreWork.notice.collectAsState()
    val saving by MusicSettings.dataSaverActive.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf(false) }

    val items = remember(snapshots) {
        val shown = snapshots.values
        MusicStoreLogic.items(shown.flatMap { it.entries }, shown.flatMap { it.essentials })
    }
    val searching = query.isNotBlank()
    val results = remember(items, query) { if (query.isBlank()) emptyList() else MusicStoreLogic.search(items, query) }
    val featured = remember(items) { MusicStoreLogic.featured(items) }
    val essentialPacks = remember(items) { MusicStoreLogic.essentials(items) }
    val counts = remember(items) { MusicStoreLogic.categoryCounts(items) }
    val activeCategory = category?.takeIf { chosen -> counts.any { it.first == chosen } }
    val shelves = remember(items, featured) {
        val featuredKeys = featured.map { it.key }.toSet()
        MusicStoreLogic.groupByCategory(items.filter { it.key !in featuredKeys })
    }
    val chosenShelf = remember(items, activeCategory) {
        if (activeCategory == null) emptyList() else MusicStoreLogic.inCategory(items, activeCategory)
    }
    val updatable = MusicStoreLogic.updatable(installed)
    val savedList = MusicStoreLogic.showingSavedList(snapshots.values)
    val problems = MusicStoreLogic.problems(snapshots.values)

    fun stateOf(item: MusicStoreItem): MusicStoreAddState =
        MusicStoreLogic.addState(item, installed, working, failed.keys)

    fun addOrUpdate(item: MusicStoreItem) {
        val module = MusicStoreLogic.installedFor(item, installed)
        when (stateOf(item)) {
            MusicStoreAddState.ADD, MusicStoreAddState.RETRY -> MusicModuleStoreWork.add(context, item)
            MusicStoreAddState.UPDATE -> if (module != null) MusicModuleStoreWork.update(context, module)
            MusicStoreAddState.ADDING, MusicStoreAddState.ADDED -> Unit
        }
    }

    // A pull-down is the listener asking, so it goes out even while Data saver is holding the automatic refresh.
    fun refreshAll(force: Boolean) {
        if (manual) return
        manual = true
        scope.launch {
            runCatching { MusicModuleCatalogs.refresh(force = force) }
            runCatching { MusicModuleInstaller.checkUpdates(context, force = force) }
            manual = false
        }
    }

    // Opening the store reads the saved lists at once, then asks for fresh ones; with Data saver saving, it does not.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { MusicModuleHost.init(context) }
        runCatching { MusicModuleCatalogs.refresh() }
        runCatching { MusicModuleInstaller.checkUpdates(context) }
    }

    BackHandler {
        when {
            searching -> query = ""
            activeCategory != null -> category = null
            else -> onClose()
        }
    }

    val fadeSpec = motionTween<Float>(220)
    val placeSpec = motionSpring<IntOffset>(dampingRatio = 1f, stiffness = 400f)
    val compact = isPhoneScreen()
    val gutter = if (compact) 20.dp else 40.dp

    CompositionLocalProvider(LocalStoreImages provides !saving) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MusicPalette.background)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = gutter, vertical = 20.dp)
            ) {
                StoreTitleRow(
                    title = stringResource(Res.string.music_mstore_title),
                    subtitle = stringResource(Res.string.music_mstore_subtitle),
                    backDescription = stringResource(Res.string.music_setp_back),
                    onBack = {
                        when {
                            searching -> query = ""
                            activeCategory != null -> category = null
                            else -> onClose()
                        }
                    },
                )
                Spacer(Modifier.height(14.dp))
                PullToRefreshBox(
                    isRefreshing = refreshing || manual,
                    onRefresh = { refreshAll(force = true) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item(key = "search") {
                            StoreSearchField(
                                query = query,
                                onChange = { query = it },
                                hint = stringResource(Res.string.music_mstore_search_hint),
                                clear = stringResource(Res.string.music_set_search_clear),
                            )
                        }
                        item(key = "actions") {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (updatable.isNotEmpty()) {
                                    MusicStatePill(
                                        label = stringResource(Res.string.music_mstore_updates_pill, updatable.size),
                                        primary = true,
                                        icon = Icons.Default.Download,
                                        onClick = { sheet = SHEET_UPDATES },
                                    )
                                }
                                MusicStatePill(
                                    label = stringResource(Res.string.music_mstore_sources_pill),
                                    icon = Icons.Default.Link,
                                    onClick = { sheet = SHEET_SOURCES },
                                )
                            }
                        }
                        if (saving) {
                            item(key = "note-saver") {
                                StoreSmallNote(stringResource(Res.string.music_mstore_data_saver_note))
                            }
                        } else if (savedList) {
                            item(key = "note-saved") {
                                StoreSmallNote(stringResource(Res.string.music_mstore_saved_list))
                            }
                        }
                        if (problems.isNotEmpty()) {
                            item(key = "note-problem") {
                                StoreSmallNote(stringResource(Res.string.music_mstore_refresh_failed))
                            }
                        }

                        if (items.isEmpty()) {
                            item(key = "empty") {
                                when {
                                    refreshing || manual -> MusicLoading(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 40.dp)
                                    )
                                    sources.none { it.enabled } -> MusicStateCard(
                                        icon = Icons.Default.Link,
                                        title = stringResource(Res.string.music_mstore_sources_off_title),
                                        body = stringResource(Res.string.music_mstore_sources_off_body),
                                    ) {
                                        MusicStatePill(
                                            label = stringResource(Res.string.music_mstore_sources_pill),
                                            primary = true,
                                            onClick = { sheet = SHEET_SOURCES },
                                        )
                                    }
                                    else -> MusicStateCard(
                                        icon = Icons.Default.CloudDownload,
                                        title = stringResource(Res.string.music_mstore_empty_title),
                                        body = stringResource(
                                            if (problems.isNotEmpty()) Res.string.music_mstore_empty_failed else Res.string.music_mstore_empty_body
                                        ),
                                    ) {
                                        MusicStatePill(
                                            label = stringResource(Res.string.music_mstore_try_again),
                                            primary = true,
                                            icon = Icons.Default.Refresh,
                                            onClick = { refreshAll(force = true) },
                                        )
                                    }
                                }
                            }
                        } else if (searching) {
                            item(key = "results-head") {
                                Head(stringResource(Res.string.music_mstore_results, results.size))
                            }
                            if (results.isEmpty()) {
                                item(key = "results-none") {
                                    SettingsNote(stringResource(Res.string.music_mstore_no_results, query.trim()))
                                }
                            }
                            items(results, key = { it.key }) { found ->
                                StoreRow(
                                    item = found,
                                    installed = installed,
                                    working = working,
                                    failed = failed,
                                    showCategory = true,
                                    onOpen = { detailKey = it.key },
                                    onAdd = { picked -> addOrUpdate(picked) },
                                    modifier = Modifier.animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec),
                                )
                            }
                        } else {
                            if (featured.isNotEmpty()) {
                                item(key = "featured-head") {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.weight(1f)) {
                                            Head(
                                                stringResource(
                                                    if (essentialPacks.isNotEmpty()) Res.string.music_mstore_essentials else Res.string.music_mstore_featured
                                                )
                                            )
                                        }
                                        if (essentialPacks.size > 1) {
                                            MusicStatePill(
                                                label = stringResource(Res.string.music_mstore_add_all),
                                                icon = Icons.Default.Download,
                                                onClick = { sheet = SHEET_BATCH },
                                            )
                                        }
                                    }
                                }
                                item(key = "featured-row") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        items(featured, key = { it.key }) { pack ->
                                            StoreEssentialCard(
                                                item = pack,
                                                state = stateOf(pack),
                                                onOpen = { detailKey = pack.key },
                                                onAdd = { addOrUpdate(pack) },
                                            )
                                        }
                                    }
                                }
                            }
                            if (counts.isNotEmpty()) {
                                item(key = "chips") {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        item(key = "chip-all") {
                                            MusicPill(
                                                label = stringResource(Res.string.music_mstore_all),
                                                selected = activeCategory == null,
                                                onClick = { category = null },
                                                compact = true,
                                            )
                                        }
                                        items(counts, key = { it.first }) { chip ->
                                            MusicPill(
                                                label = stringResource(moduleCategoryText(chip.first)) + " " + chip.second,
                                                selected = activeCategory == chip.first,
                                                onClick = { category = chip.first },
                                                compact = true,
                                            )
                                        }
                                    }
                                }
                            }
                            if (activeCategory == null) {
                                shelves.forEach { group ->
                                    item(key = "head-" + group.category) {
                                        Head(stringResource(moduleCategoryText(group.category)) + " · " + group.items.size)
                                    }
                                    items(group.items, key = { it.key }) { module ->
                                        StoreRow(
                                            item = module,
                                            installed = installed,
                                            working = working,
                                            failed = failed,
                                            showCategory = false,
                                            onOpen = { detailKey = it.key },
                                            onAdd = { picked -> addOrUpdate(picked) },
                                            modifier = Modifier.animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec),
                                        )
                                    }
                                }
                            } else {
                                item(key = "head-" + activeCategory) {
                                    Head(stringResource(moduleCategoryText(activeCategory)) + " · " + chosenShelf.size)
                                }
                                items(chosenShelf, key = { it.key }) { module ->
                                    StoreRow(
                                        item = module,
                                        installed = installed,
                                        working = working,
                                        failed = failed,
                                        showCategory = false,
                                        onOpen = { detailKey = it.key },
                                        onAdd = { picked -> addOrUpdate(picked) },
                                        modifier = Modifier.animateItem(fadeInSpec = fadeSpec, placementSpec = placeSpec, fadeOutSpec = fadeSpec),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            notice?.let { current ->
                LaunchedEffect(current) {
                    delay(6000)
                    MusicModuleStoreWork.clearNotice()
                }
                StoreNoticeCard(
                    notice = current,
                    onDismiss = { MusicModuleStoreWork.clearNotice() },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = gutter, vertical = 20.dp),
                )
            }
        }

        val detailItem = detailKey?.let { key -> items.firstOrNull { it.key == key } }
        if (detailItem != null) {
            StoreDetailsSheet(
                item = detailItem,
                state = stateOf(detailItem),
                problem = failed[detailItem.key],
                sourceName = sources.firstOrNull { it.id == detailItem.sourceId }?.name ?: detailItem.sourceId,
                onAdd = { addOrUpdate(detailItem) },
                onDismiss = { detailKey = null },
            )
        }
        when (sheet) {
            SHEET_UPDATES -> StoreUpdatesSheet(
                installed = installed,
                working = working,
                checking = manual,
                onUpdate = { MusicModuleStoreWork.update(context, it) },
                onUpdateAll = { MusicModuleStoreWork.updateAll(context, it) },
                onCheck = { refreshAll(force = true) },
                onDismiss = { sheet = null },
            )
            SHEET_SOURCES -> StoreSourcesSheet(
                sources = sources,
                snapshots = snapshots,
                refreshing = refreshing || manual,
                saving = saving,
                onRefresh = { refreshAll(force = true) },
                onDismiss = { sheet = null },
            )
            SHEET_BATCH -> StoreBatchSheet(
                packs = essentialPacks,
                installed = installed,
                working = working,
                failed = failed,
                onAddAll = { MusicModuleStoreWork.addAll(context, it) },
                onDismiss = { sheet = null },
            )
            else -> Unit
        }
    }
}

@Composable
private fun StoreRow(
    item: MusicStoreItem,
    installed: List<InstalledModule>,
    working: Set<String>,
    failed: Map<String, MusicModuleProblem>,
    showCategory: Boolean,
    onOpen: (MusicStoreItem) -> Unit,
    onAdd: (MusicStoreItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    StoreModuleCard(
        item = item,
        state = MusicStoreLogic.addState(item, installed, working, failed.keys),
        problem = failed[item.key],
        showCategory = showCategory,
        onOpen = { onOpen(item) },
        onAdd = { onAdd(item) },
        modifier = modifier,
    )
}
