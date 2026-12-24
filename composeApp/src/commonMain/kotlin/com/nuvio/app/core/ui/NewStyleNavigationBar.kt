package com.nuvio.app.core.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.nuvio.app.core.ui.glass.LiquidGlassEffectSettings
import com.nuvio.app.core.ui.glass.LiquidGlassStyle
import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.core.ui.glass.liquidGlassSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.nav_new_add_description
import nuvio.composeapp.generated.resources.nav_new_current
import nuvio.composeapp.generated.resources.nav_new_done
import nuvio.composeapp.generated.resources.nav_new_hint
import nuvio.composeapp.generated.resources.nav_new_hint_ok
import nuvio.composeapp.generated.resources.nav_new_move_left
import nuvio.composeapp.generated.resources.nav_new_move_left_description
import nuvio.composeapp.generated.resources.nav_new_move_right
import nuvio.composeapp.generated.resources.nav_new_move_right_description
import nuvio.composeapp.generated.resources.nav_new_remove
import nuvio.composeapp.generated.resources.nav_new_remove_description
import nuvio.composeapp.generated.resources.nav_new_removed
import nuvio.composeapp.generated.resources.nav_new_show_bar
import nuvio.composeapp.generated.resources.nav_new_tap_a_tab
import nuvio.composeapp.generated.resources.nav_new_undo
import nuvio.composeapp.generated.resources.nav_new_undo_description
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.floor
import kotlin.math.min

/** A section that exists but is not on the bar right now: shown as a "+" chip while editing. */
internal data class NavSectionChip(val id: String, val label: String)

/** The first-use hint shows once ever: it is marked seen the moment it appears, and read from disk on first use. */
private var newBarHintPending: Boolean? = null

private fun barHintPending(): Boolean {
    newBarHintPending?.let { return it }
    val pending = !ThemeSettingsStorage.loadNavHintSeen()
    newBarHintPending = pending
    return pending
}

private fun markBarHintSeen() {
    if (newBarHintPending == false) return
    newBarHintPending = false
    ThemeSettingsStorage.saveNavHintSeen()
}

private val OrbSize = 56.dp
private val BarHeight = 48.dp

/** How long the open Floating button waits without a touch before it folds away. */
private const val BarIdleCloseMs = 5_000L
private val StripHeight = 60.dp
private val MiniPlayerHeight = 62.dp

/**
 * The Floating button ([orb] = true) and Auto-hide bars. Both show every section on the bar with no More button, and
 * both are edited in place: hold the open bar, or use Settings → Navigation bar → Edit bar.
 *
 * [items] is the whole bar in order: Home, Search, the sections in [pinned], then Profile. [pinned] and [unpinned]
 * are the sections the user can remove and bring back.
 */
@Composable
internal fun BoxScope.NewStyleNavigationBar(
    orb: Boolean,
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    items: List<FloatingNavigationItem>,
    pinned: List<String>,
    unpinned: List<NavSectionChip>,
    onPinnedChange: (List<String>) -> Unit,
    editRequest: Int,
    scrollState: NuvioNavBarScrollState,
    backdrop: Backdrop?,
    glassStyle: LiquidGlassStyle,
    glowEnabled: Boolean,
    liquidGlassBarEffects: LiquidGlassEffectSettings,
    liquidGlassSelectionEffects: LiquidGlassEffectSettings,
    defaultIconColorOverride: Color?,
    miniPlayerVisible: Boolean,
    /** False in the settings preview, so showing the bar there never uses up the real first-use hint. */
    showHint: Boolean = true,
    /** The settings preview sits in a small box, so it sets its own gap above the bottom edge. */
    previewBottomPadding: androidx.compose.ui.unit.Dp? = null,
) {
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var removed by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val slots = remember { mutableMapOf<String, Int>() }
    var sliding by remember { mutableStateOf(false) }
    var hot by remember { mutableIntStateOf(-1) }
    var hintVisible by remember { mutableStateOf(false) }
    var seenRequest by remember { mutableIntStateOf(editRequest) }
    var parentSize by remember { mutableStateOf(IntSize.Zero) }
    var circleOrigin by remember { mutableStateOf(Offset.Zero) }

    val barOpen = open || editing
    val collapsed = scrollState.labelVisibility < 0.5f
    val barBottomPad = previewBottomPadding ?: floatingNavigationBarPadding().calculateBottomPadding()
    val aboveBar = barBottomPad + BarHeight + 10.dp
    // The tucked Floating button and the Auto-hide handle sit above a mini player instead of behind it.
    val lift by animateDpAsState(
        targetValue = if (miniPlayerVisible) MiniPlayerHeight + 10.dp else 0.dp,
        animationSpec = tween(260),
        label = "orb_mini_lift",
    )

    fun finishEdit() {
        editing = false
        selected = null
        removed = null
    }

    LaunchedEffect(editRequest) {
        if (editRequest != seenRequest) {
            seenRequest = editRequest
            onOpenChange(true)
            editing = true
            selected = null
            removed = null
        }
    }
    // Scrolling down puts the open Floating button away again, and hides the Auto-hide bar.
    LaunchedEffect(collapsed) {
        if (orb && collapsed && !editing && !sliding) onOpenChange(false)
    }

    // The open Floating button folds away again after a few seconds without a touch on the bar. The count restarts on
    // every touch, and waits while a finger is down, the first-use hint is up, or the bar is being edited or slid on.
    val idleMs = remember { longArrayOf(0L) }
    val touching = remember { booleanArrayOf(false) }
    LaunchedEffect(orb, barOpen, editing, sliding, hintVisible) {
        idleMs[0] = 0L
        if (!orb || !barOpen || editing || sliding || hintVisible) return@LaunchedEffect
        while (true) {
            delay(250L)
            if (touching[0]) idleMs[0] = 0L else idleMs[0] += 250L
            if (idleMs[0] >= BarIdleCloseMs) {
                onOpenChange(false)
                break
            }
        }
    }

    // What a tap on a tab does: pick it, or (while editing) select it for moving and removing.
    val displayItems = if (editing) {
        items.map { item ->
            val id = item.id
            FloatingNavigationItem(
                label = item.label,
                selected = id != null && id == selected,
                onClick = {
                    if (id != null && id in pinned) {
                        selected = id
                        removed = null
                    }
                },
                icon = item.icon,
                drawable = item.drawable,
                content = item.content,
                id = id,
            )
        }
    } else {
        items.map { item ->
            FloatingNavigationItem(
                label = item.label,
                selected = item.selected,
                onClick = {
                    if (!item.selected) item.onClick()
                    if (orb) onOpenChange(false)
                },
                icon = item.icon,
                drawable = item.drawable,
                content = item.content,
                id = item.id,
            )
        }
    }

    // A tap outside ends editing.
    if (editing) {
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(Unit) { detectTapGestures { finishEdit() } },
        )
    }

    val barVisible = if (orb) barOpen else (!collapsed || editing)
    AnimatedVisibility(
        visible = barVisible,
        modifier = Modifier.align(Alignment.BottomCenter),
        enter = if (orb) {
            scaleIn(tween(420), transformOrigin = TransformOrigin(1f, 1f)) + fadeIn(tween(200))
        } else {
            slideInVertically(tween(380)) { it } + fadeIn(tween(200))
        },
        exit = if (orb) {
            scaleOut(tween(300), transformOrigin = TransformOrigin(1f, 1f)) + fadeOut(tween(200))
        } else {
            slideOutVertically(tween(320)) { it } + fadeOut(tween(200))
        },
    ) {
        Box(
            Modifier
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            idleMs[0] = 0L
                            touching[0] = event.changes.any { it.pressed }
                        }
                    }
                }
                .holdToEdit(enabled = !editing) {
            selected = null
            removed = null
            editing = true
        }) {
            FloatingNavigationBar(
                items = displayItems,
                scrollState = null,
                backdrop = backdrop,
                glassStyle = glassStyle,
                glowEnabled = glowEnabled,
                liquidGlassBarEffects = liquidGlassBarEffects,
                liquidGlassSelectionEffects = liquidGlassSelectionEffects,
                inlineLabels = false,
                iconsOnly = true,
                defaultIconColorOverride = defaultIconColorOverride,
            )
        }
    }

    // Auto-hide: a small handle brings the bar back when it is away.
    if (!orb && !barVisible) {
        val showBar = stringResource(Res.string.nav_new_show_bar)
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = barBottomPad + lift)
                .size(width = 72.dp, height = 44.dp)
                .semantics {
                    contentDescription = showBar
                    role = Role.Button
                }
                .clickable { scrollState.expand() },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(width = 40.dp, height = 4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.55f)),
            )
        }
    }

    // The strip above the bar: the editor, the first-use hint, or the name of the tab under the thumb.
    if (editing) {
        val selId = selected
        val selLabel = items.firstOrNull { it.id == selId }?.label
        val index = if (selId == null) -1 else pinned.indexOf(selId)
        val leftDelta = if (isRtl) 1 else -1
        fun move(delta: Int) {
            val from = pinned.indexOf(selId ?: return)
            val to = from + delta
            if (from < 0 || to !in pinned.indices) return
            val next = pinned.toMutableList()
            next[from] = next[to].also { next[to] = next[from] }
            removed = null
            onPinnedChange(next)
        }
        EditStrip(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = aboveBar, start = 14.dp, end = 14.dp),
            backdrop = backdrop,
            selectedLabel = selLabel,
            removedLabel = removed?.first?.let { id -> items.firstOrNull { it.id == id }?.label ?: id },
            canMoveLeft = index >= 0 && (index + leftDelta) in pinned.indices,
            canMoveRight = index >= 0 && (index - leftDelta) in pinned.indices,
            chips = unpinned,
            onMoveLeft = { move(leftDelta) },
            onMoveRight = { move(-leftDelta) },
            onRemove = {
                val id = selId ?: return@EditStrip
                val at = pinned.indexOf(id)
                if (at < 0) return@EditStrip
                slots[id] = at
                removed = id to at
                selected = null
                onPinnedChange(pinned.filterNot { it == id })
            },
            onUndo = {
                val (id, at) = removed ?: return@EditStrip
                removed = null
                val next = pinned.toMutableList()
                next.add(min(at, next.size), id)
                onPinnedChange(next)
            },
            onAdd = { id ->
                removed = null
                val next = pinned.toMutableList()
                next.add(min(slots[id] ?: next.size, next.size), id)
                onPinnedChange(next)
            },
            onDone = ::finishEdit,
        )
    } else if (orb && barOpen && hintVisible && showHint && !sliding) {
        LaunchedEffect(Unit) { markBarHintSeen() }
        HintCard(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = aboveBar, start = 14.dp, end = 14.dp),
            backdrop = backdrop,
            onDismiss = {
                hintVisible = false
            },
        )
    }

    if (orb) {
        val current = items.firstOrNull { it.selected } ?: items.firstOrNull()
        val n = displayItems.size
        // The bar spans the screen less its side room; every tab gets an equal share of it.
        fun hotIndex(p: Offset): Int {
            if (n == 0 || parentSize.width == 0) return -1
            // Icons only: the bar always uses the compact 16 dp side room.
            val insetPx = 16f * density.density
            val barWidth = min(parentSize.width - 2 * insetPx, 400f * density.density)
            val left = (parentSize.width - barWidth) / 2f
            val barBottom = parentSize.height - with(density) { barBottomPad.toPx() }
            val barTop = barBottom - with(density) { BarHeight.toPx() }
            // A generous band: the thumb slides along its own row, above or below the bar's centre line.
            if (p.y < barTop - with(density) { 140.dp.toPx() } || p.y > barBottom + with(density) { 40.dp.toPx() }) return -1
            if (p.x < left || p.x >= left + barWidth) return -1
            val visual = floor((p.x - left) / (barWidth / n)).toInt().coerceIn(0, n - 1)
            return if (isRtl) n - 1 - visual else visual
        }
        OrbCircle(
            current = current,
            tucked = !barOpen,
            interactive = !barOpen || sliding,
            bottomPadding = barBottomPad + lift,
            backdrop = backdrop,
            onLayout = { size, origin ->
                parentSize = size
                circleOrigin = origin
            },
            onTap = {
                onOpenChange(true)
                if (showHint && barHintPending()) {
                    scope.launch {
                        delay(500)
                        hintVisible = true
                    }
                }
            },
            onSlideStart = {
                sliding = true
                hintVisible = false
                onOpenChange(true)
            },
            onSlideMove = { local ->
                hot = hotIndex(circleOrigin + local)
            },
            onSlideEnd = { local, moved ->
                val target = if (local == null) -1 else hotIndex(circleOrigin + local)
                sliding = false
                hot = -1
                if (local == null) {
                    onOpenChange(false)
                } else if (moved && target >= 0) {
                    displayItems[target].onClick()
                }
            },
        )
    }
}

@Composable
private fun BoxScope.OrbCircle(
    current: FloatingNavigationItem?,
    tucked: Boolean,
    interactive: Boolean,
    bottomPadding: Dp,
    backdrop: Backdrop?,
    onLayout: (IntSize, Offset) -> Unit,
    onTap: () -> Unit,
    onSlideStart: () -> Unit,
    onSlideMove: (Offset) -> Unit,
    onSlideEnd: (Offset?, Boolean) -> Unit,
) {
    val accent = MaterialTheme.nuvio.colors.accent
    val appear by animateFloatAsState(if (tucked) 1f else 0f, tween(200), label = "orb_circle")
    val latestTap by rememberUpdatedState(onTap)
    val latestStart by rememberUpdatedState(onSlideStart)
    val latestMove by rememberUpdatedState(onSlideMove)
    val latestEnd by rememberUpdatedState(onSlideEnd)
    val description = stringResource(Res.string.nav_new_current, current?.label.orEmpty())
    Box(
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 16.dp, bottom = bottomPadding)
            .size(OrbSize)
            .onGloballyPositioned { coords ->
                onLayout(
                    coords.parentLayoutCoordinates?.size ?: IntSize.Zero,
                    coords.positionInParent(),
                )
            }
            .graphicsLayer {
                alpha = appear
                val scale = 0.6f + 0.4f * appear
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (interactive) {
                    Modifier
                        .semantics(mergeDescendants = true) {
                            contentDescription = description
                            role = Role.Button
                            onClick { latestTap(); true }
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var released = false
                                val up = withTimeoutOrNull(220L) {
                                    val u = waitForUpOrCancellation()
                                    released = true
                                    u
                                }
                                if (released) {
                                    if (up != null) latestTap()
                                    return@awaitEachGesture
                                }
                                // Held: the bar opens and the thumb can slide to a section in one move.
                                latestStart()
                                val moveSlop = 12.dp.toPx()
                                var moved = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if ((change.position - down.position).getDistance() > moveSlop) moved = true
                                    if (!change.pressed) {
                                        change.consume()
                                        latestEnd(change.position, moved)
                                        return@awaitEachGesture
                                    }
                                    latestMove(change.position)
                                    change.consume()
                                }
                                latestEnd(null, false)
                            }
                        }
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            )
            .navGlass(backdrop, RoundedCornerShape(50)),
        contentAlignment = Alignment.Center,
    ) {
        val icon = current?.icon
        val drawable = current?.drawable
        Box(Modifier.padding(bottom = 4.dp)) {
            when {
                icon != null -> Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
                drawable != null -> Icon(
                    painterResource(drawable),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(26.dp),
                )
                else -> Icon(Icons.Filled.Person, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            }
        }
        // The small bar under the icon says this circle opens a menu.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 9.dp)
                .size(width = 16.dp, height = 3.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.72f)),
        )
    }
}

@Composable
private fun EditStrip(
    modifier: Modifier,
    backdrop: Backdrop?,
    selectedLabel: String?,
    removedLabel: String?,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    chips: List<NavSectionChip>,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onRemove: () -> Unit,
    onUndo: () -> Unit,
    onAdd: (String) -> Unit,
    onDone: () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(StripHeight)
            .navGlass(backdrop, RoundedCornerShape(22.dp))
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (removedLabel != null && selectedLabel == null) {
                Text(
                    text = stringResource(Res.string.nav_new_removed, removedLabel),
                    modifier = Modifier.widthIn124().semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE6E6EA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                StripButton(
                    label = stringResource(Res.string.nav_new_undo),
                    description = stringResource(Res.string.nav_new_undo_description, removedLabel),
                    onClick = onUndo,
                )
            } else {
                Text(
                    text = selectedLabel ?: stringResource(Res.string.nav_new_tap_a_tab),
                    modifier = Modifier.widthIn124(),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE6E6EA),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selectedLabel != null) {
                StripButton(
                    label = stringResource(Res.string.nav_new_move_left),
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    enabled = canMoveLeft,
                    description = stringResource(Res.string.nav_new_move_left_description, selectedLabel),
                    onClick = onMoveLeft,
                )
                StripButton(
                    label = stringResource(Res.string.nav_new_move_right),
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    enabled = canMoveRight,
                    description = stringResource(Res.string.nav_new_move_right_description, selectedLabel),
                    onClick = onMoveRight,
                )
                StripButton(
                    label = stringResource(Res.string.nav_new_remove),
                    icon = Icons.Filled.Close,
                    description = stringResource(Res.string.nav_new_remove_description, selectedLabel),
                    onClick = onRemove,
                )
            }
            chips.forEach { chip ->
                StripButton(
                    label = chip.label,
                    icon = Icons.Filled.Add,
                    description = stringResource(Res.string.nav_new_add_description, chip.label),
                    onClick = { onAdd(chip.id) },
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        StripButton(label = stringResource(Res.string.nav_new_done), filled = true, onClick = onDone)
    }
}

private fun Modifier.widthIn124(): Modifier = this.then(Modifier.widthIn(max = 124.dp))

@Composable
private fun HintCard(modifier: Modifier, backdrop: Backdrop?, onDismiss: () -> Unit) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .navGlass(backdrop, RoundedCornerShape(20.dp))
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(Res.string.nav_new_hint),
            modifier = Modifier.weight(1f),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFF2F2F5),
        )
        StripButton(label = stringResource(Res.string.nav_new_hint_ok), filled = true, onClick = onDismiss)
    }
}

@Composable
private fun StripButton(
    label: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    filled: Boolean = false,
    description: String? = null,
    onClick: () -> Unit,
) {
    val foreground = if (filled) Color(0xFF111111) else Color.White
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(RoundedCornerShape(50))
            .background(if (filled) Color(0xFFECECEE) else Color.White.copy(alpha = 0.12f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (description != null) contentDescription = description }
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = foreground, modifier = Modifier.size(15.dp))
        Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = foreground, maxLines = 1)
    }
}

/**
 * Darker glass than the classic pill: a tab label stays at 4.5:1 or better even over the brightest artwork
 * (worked out at 4.65:1 in the worst case).
 */
private fun Modifier.navGlass(backdrop: Backdrop?, shape: Shape): Modifier = liquidGlassSurface(
    backdrop = backdrop,
    shape = shape,
    tint = Color(0xFF14141A).copy(alpha = 0.78f),
    fallback = Color(0xFF14141A).copy(alpha = 0.94f),
    blurRadius = 24.dp,
)

/** Holding the open bar for 600 ms starts editing. Moving the finger or lifting it first cancels. */
private fun Modifier.holdToEdit(enabled: Boolean, onHold: () -> Unit): Modifier =
    if (!enabled) this else pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            val lifted = withTimeoutOrNull(600L) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed || (change.position - down.position).getDistance() > slop) break
                }
                true
            }
            if (lifted == null) onHold()
        }
    }
