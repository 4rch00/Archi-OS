package com.nuvio.tv.franchise

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.i18n.tr

/** The Manage page's grid: which row each franchise is on, and where it goes. Row 0 is the two buttons. */
internal class ManageLayout(packs: List<FranchisePack>) {
    data class Shelf(val category: String, val y: Float, val packs: List<FranchisePack>)

    val shelves: List<Shelf>
    /** Franchises by row, below the buttons. */
    val rows: List<List<String>>
    val height: Float
    private val rowY: List<Float>

    init {
        var y = 226f
        val s = ArrayList<Shelf>()
        val r = ArrayList<List<String>>()
        val ys = ArrayList<Float>()
        FranchisePackParser.categories.forEach { c ->
            val list = packs.filter { it.category == c }
            if (list.isEmpty()) return@forEach
            s += Shelf(c, y, list)
            y += SHELF_HEAD
            list.chunked(COLUMNS).forEach { row ->
                r += row.map { it.id }
                ys += y
                y += CARD_H + GAP
            }
            y += 16f
        }
        shelves = s
        rows = r
        rowY = ys
        height = y + 60f
    }

    /** The scroll that shows card row [row] (0-based), moving as little as it can. */
    fun scrollFor(row: Int, now: Float): Float {
        val top = rowY.getOrNull(row) ?: return 0f
        if (row <= 0) return 0f
        return when {
            top - 64f < now -> top - 64f
            top + CARD_H + 40f > now + PAGE_H -> top + CARD_H + 40f - PAGE_H
            else -> now
        }.coerceIn(0f, (height - PAGE_H).coerceAtLeast(0f))
    }

    companion object {
        const val COLUMNS = 4
        const val CARD_W = 317.5f
        const val CARD_H = 200f
        const val GAP = 18f
        const val SHELF_HEAD = 40f
    }
}

/** Choose which franchises show on Home. */
@Composable
fun FranchiseManageScreen(onDone: () -> Unit, viewModel: FranchiseViewModel = hiltViewModel()) {
    BackHandler(onBack = onDone)
    val repo = viewModel.repository
    val state by repo.state.collectAsStateWithLifecycle()
    RoadStage {
        val s = state ?: return@RoadStage
        val layout = remember(s.packs) { ManageLayout(s.packs) }
        // What's ticked, until Done.
        var hidden by remember { mutableStateOf(s.choices.hidden) }
        // Row -1 is Cancel and Done.
        var row by remember { mutableStateOf(0) }
        var column by remember { mutableStateOf(0) }
        var creating by remember { mutableStateOf(false) }
        var sorting by remember { mutableStateOf(false) }
        var asked by remember { mutableStateOf<FranchisePack?>(null) }
        var again by remember { mutableStateOf<FranchisePack?>(null) }
        val shown = s.packs.count { it.id !in hidden }

        fun move(dx: Int, dy: Int) {
            val size = if (row < 0) 4 else layout.rows[row].size
            if (dx != 0) {
                column = (column + dx).coerceIn(0, size - 1)
                return
            }
            val to = row + dy
            if (to < -1 || to > layout.rows.lastIndex) return
            column = when {
                to < 0 -> 3
                row < 0 -> layout.rows[to].lastIndex
                else -> column.coerceAtMost(layout.rows[to].lastIndex)
            }
            row = to
        }

        fun ok() {
            if (row < 0) {
                if (column == 0) sorting = true
                else if (column == 1) creating = true
                else if (column == 2) onDone()
                else if (shown > 0) {
                    repo.setHidden(hidden)
                    onDone()
                }
            } else layout.rows[row][column].let { id ->
                val own = s.pack(id)?.takeIf { it.category == FranchisePackParser.OWN }
                if (own != null) asked = own else hidden = if (id in hidden) hidden - id else hidden + id
            }
        }

        val scroll = remember { Animatable(0f) }
        LaunchedEffect(row) {
            scroll.animateTo(if (row < 0) 0f else layout.scrollFor(row, scroll.targetValue), tween(420, easing = CubicBezierEasing(.16f, 1f, .3f, 1f)))
        }
        val band by remember { derivedStateOf { (scroll.value / 200f).toInt() * 200f } }
        val requester = remember { FocusRequester() }
        LaunchedEffect(creating, sorting, asked) { if (!creating && !sorting && asked == null) runCatching { requester.requestFocus() } }
        val on = if (row < 0) null else layout.rows.getOrNull(row)?.getOrNull(column)
        val spoken = when {
            on != null -> s.pack(on)?.name.orEmpty() + ", " + stringResource(if (on in hidden) R.string.franchise_hidden else R.string.franchise_shown)
            column == 0 -> tr("Order")
            column == 1 -> tr("Own franchise")
            else -> stringResource(if (column == 2) R.string.franchise_cancel else R.string.franchise_done)
        }
        Box(
            Modifier.fillMaxSize().clipToBounds().roadKeys(::move, ::ok).focusRequester(requester).focusable()
                .semantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }
        ) {
            RoadPlane(Modifier.fillMaxSize().graphicsLayer { translationY = -scroll.value.u.toPx() }) {
                Column(Modifier.at(58f, 52f)) {
                    DisplayText(stringResource(R.string.franchise_manage_eyebrow), 18, color = RoadColors.Muted, spacing = .18f)
                    Spacer(Modifier.height(8.u))
                    DisplayText(stringResource(R.string.franchise_manage_title), 60, line = 1f)
                    Spacer(Modifier.height(8.u))
                    BodyText(stringResource(R.string.franchise_manage_hint) + "  ·  " + pluralStringResource(R.plurals.franchise_count, shown, shown), 18)
                }
                Row(
                    Modifier.at(58f, 128f).width(1324.u), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.u, Alignment.End)
                ) {
                    RoadButton(tr("Order"), row < 0 && column == 0)
                    RoadButton("+ " + tr("Own franchise"), row < 0 && column == 1)
                    RoadButton(stringResource(R.string.franchise_cancel), row < 0 && column == 2)
                    RoadButton(stringResource(R.string.franchise_done), row < 0 && column == 3, fill = Color(0xFFE62429), enabled = shown > 0)
                }
                layout.shelves.forEach { shelf ->
                    Row(Modifier.at(58f, shelf.y), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.u)) {
                        DisplayText(stringResource(categoryName(shelf.category)), 19, color = RoadColors.Muted, spacing = .22f)
                        BodyText("${shelf.packs.size}", 15)
                    }
                    shelf.packs.forEachIndexed { i, p ->
                        val x = 58f + (i % ManageLayout.COLUMNS) * (ManageLayout.CARD_W + ManageLayout.GAP)
                        val y = shelf.y + ManageLayout.SHELF_HEAD + (i / ManageLayout.COLUMNS) * (ManageLayout.CARD_H + ManageLayout.GAP)
                        if (y < band + PAGE_H + 300f && y + ManageLayout.CARD_H > band - 100f) key(p.id) {
                            ManageCard(s, p, p.id !in hidden, p.id == on, repo, Modifier.at(x, y, if (p.id == on) 1f else 0f))
                        }
                    }
                }
            }
        }
        if (sorting) FranchiseOrderDialog(s.packs, s.choices.order, onSort = repo::sort, onDismiss = { sorting = false })
        if (creating) OwnFranchiseDialog(
            finder = viewModel.finder,
            onSave = { repo.addOwn(it); creating = false; row = 0; column = 0 },
            onDismiss = { creating = false }
        )
        again?.let { old ->
            OwnFranchiseDialog(
                finder = viewModel.finder, start = old.name,
                onSave = { repo.removeOwn(old.id); repo.addOwn(it); again = null; row = 0; column = 0 },
                onDismiss = { again = null }
            )
        }
        asked?.let { pack ->
            OwnFranchiseOptions(
                pack = pack,
                shown = pack.id !in hidden,
                onToggle = { hidden = if (pack.id in hidden) hidden - pack.id else hidden + pack.id; asked = null },
                onAgain = { asked = null; again = pack },
                onDelete = { row = 0; column = 0; repo.removeOwn(pack.id); asked = null },
                onDismiss = { asked = null }
            )
        }
    }
}

private fun categoryName(id: String): Int = when (id) {
    FranchisePackParser.OWN -> R.string.franchise_cat_own
    "superheroes" -> R.string.franchise_cat_superheroes
    "sci-fi" -> R.string.franchise_cat_scifi
    "fantasy" -> R.string.franchise_cat_fantasy
    "horror" -> R.string.franchise_cat_horror
    else -> R.string.franchise_cat_other
}

@Composable
private fun ManageCard(s: FranchiseState, p: FranchisePack, ticked: Boolean, focused: Boolean, repo: FranchiseRepository, modifier: Modifier) {
    val accent = Color(p.accent)
    val shape = RoundedCornerShape(10.u)
    val stops = remember(s, p) { s.stops(p) }
    val watched = stops.count { it.isWatched }
    Box(
        modifier.size(ManageLayout.CARD_W.u, ManageLayout.CARD_H.u).focusRing(focused, 10f)
            .background(if (focused) RoadColors.Ink3 else RoadColors.Ink2, shape).border(2.u, if (ticked) accent else RoadColors.Line, shape)
            .padding(20.u)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.size(54.u).background(accent.copy(alpha = .18f), RoundedCornerShape(8.u)), contentAlignment = Alignment.Center) {
                Emblem(repo.emblem(p.emblem), 37f, SolidColor(accent))
            }
            Spacer(Modifier.weight(1f))
            DisplayText(p.name, if (p.name.length > 20) 24 else 29, spacing = .02f, line = 1f, maxLines = 2)
            Spacer(Modifier.height(6.u))
            BodyText(
                if (watched > 0) stringResource(R.string.franchise_n_of_m_watched, watched, stops.size)
                else pluralStringResource(R.plurals.franchise_titles, stops.size, stops.size) + " · " +
                    pluralStringResource(R.plurals.franchise_routes, p.routes.size, p.routes.size),
                16
            )
            Spacer(Modifier.height(10.u))
            Box(Modifier.fillMaxWidth().height(6.u).clip(RoundedCornerShape(3.u)).background(RoadColors.Line)) {
                if (watched > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(watched.toFloat() / stops.size).background(accent))
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).size(28.u).background(if (ticked) accent else Color.Transparent, CircleShape)
                .border(2.u, if (ticked) accent else RoadColors.LineStrong, CircleShape),
            contentAlignment = Alignment.Center
        ) { if (ticked) Tick(15f, RoadColors.on(accent), 2.8f) }
    }
}
