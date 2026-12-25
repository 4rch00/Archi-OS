package com.nuvio.tv.franchise

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val roadEase = CubicBezierEasing(.16f, 1f, .3f, 1f)

/**
 * Arrow keys and OK for a page that keeps its own highlight. OK only counts when it was both
 * pressed and let go here, so the press that opened the page doesn't also press something on it.
 */
@Composable
internal fun Modifier.roadKeys(onArrow: (dx: Int, dy: Int) -> Unit, onOk: () -> Unit): Modifier {
    val down = remember { booleanArrayOf(false) }
    return onPreviewKeyEvent { e ->
        val pressed = e.type == KeyEventType.KeyDown
        when (e.key) {
            Key.DirectionUp -> { if (pressed) onArrow(0, -1); true }
            Key.DirectionDown -> { if (pressed) onArrow(0, 1); true }
            Key.DirectionLeft -> { if (pressed) onArrow(-1, 0); true }
            Key.DirectionRight -> { if (pressed) onArrow(1, 0); true }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                if (pressed) down[0] = true else if (down[0]) { down[0] = false; onOk() }
                true
            }
            else -> false
        }
    }
}

/** One franchise's road map, one route at a time. The other franchises are a row of tabs on it. */
@Composable
fun FranchiseRoadmapScreen(
    packId: String,
    onBack: () -> Unit,
    onOpenTitle: (FranchiseStop) -> Unit,
    onContinue: (FranchiseStop) -> Unit,
    viewModel: FranchiseViewModel = hiltViewModel()
) {
    BackHandler(onBack = onBack)
    val repo = viewModel.repository
    val state by repo.state.collectAsStateWithLifecycle()
    var shown by rememberSaveable { mutableStateOf(packId) }
    var focusCode by rememberSaveable { mutableStateOf<String?>(null) }
    RoadStage {
        val s = state ?: return@RoadStage
        val pack = s.pack(shown)
        if (pack == null) {
            LaunchedEffect(Unit) { onBack() }
            return@RoadStage
        }
        LaunchedEffect(shown) {
            repo.markOpened(shown)
            if (s.packs.any { it.id == shown && it.id !in s.choices.hidden }) FranchiseHomeFocus.tile = shown
        }
        val route = s.route(pack)
        val stops = remember(s, pack, route) { s.stops(pack, route) }
        val tabs = remember(s.packs, s.choices.hidden, pack) { s.packs.filter { it.id !in s.choices.hidden || it.id == pack.id } }
        Roadmap(
            state = s, repo = repo, pack = pack, route = route, stops = stops, tabs = tabs,
            focusCode = focusCode, onFocus = { focusCode = it },
            onPack = { shown = it }, onOpenTitle = onOpenTitle, onContinue = onContinue
        )
    }
}

@Composable
private fun Roadmap(
    state: FranchiseState, repo: FranchiseRepository, pack: FranchisePack, route: FranchiseRoute,
    stops: List<FranchiseStop>, tabs: List<FranchisePack>, focusCode: String?, onFocus: (String) -> Unit,
    onPack: (String) -> Unit, onOpenTitle: (FranchiseStop) -> Unit, onContinue: (FranchiseStop) -> Unit
) {
    val accent = Color(pack.accent)
    val next = remember(stops) { FranchiseProgress.nextUp(stops) }
    val untitled = stringResource(R.string.franchise_saga)
    val page = remember(stops, pack, state.offlineSince != null) {
        RoadPage(Road.chapters(stops, untitled, pack.finale), pack.finale, state.offlineSince != null)
    }
    val nav = RoadNavigator(
        hasContinue = next != null, packs = tabs.map { it.id }, routes = pack.routes.map { it.id }, pack = pack.id, route = route.id,
        stopCount = stops.size
    )
    val focus = focusCode?.let { nav.valid(RoadFocus.decode(it)) } ?: nav.first()

    val scope = rememberCoroutineScope()
    val scroll = remember { Animatable(page.scrollFor(focus)) }
    fun glide(to: Float) = scope.launch { scroll.animateTo(to, tween(420, easing = roadEase)) }
    LaunchedEffect(focus, page) { scroll.animateTo(page.scrollFor(focus), tween(420, easing = roadEase)) }


    fun ok() {
        when (focus) {
            RoadFocus.Continue -> next?.let(onContinue)
            RoadFocus.Details -> onOpenTitle(next ?: stops.last())
            is RoadFocus.Pack -> if (focus.id != pack.id) { onFocus(focus.encode()); onPack(focus.id) }
            is RoadFocus.Route -> if (focus.id != route.id) { onFocus(focus.encode()); repo.chooseRoute(pack.id, focus.id) }
            is RoadFocus.Stop -> onOpenTitle(stops[focus.index])
        }
    }

    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    val spoken = spokenLabel(focus, pack, tabs, stops)
    // Redrawn in steps, not on every frame of a scroll.
    val band by remember { derivedStateOf { (scroll.value / 200f).toInt() * 200f } }
    fun visible(y: Float, h: Float) = y < band + PAGE_H + 500f && y + h > band - 300f

    Box(
        Modifier.fillMaxSize().clipToBounds()
            .roadKeys(
                onArrow = { dx, dy ->
                    when (val m = nav.move(focus, dx, dy)) {
                        is RoadNavigator.Move.To -> onFocus(m.focus.encode())
                        RoadNavigator.Move.End -> glide(page.maxScroll)
                        RoadNavigator.Move.Stay -> Unit
                    }
                },
                onOk = ::ok
            )
            .focusRequester(requester).focusable()
            .semantics { contentDescription = spoken; liveRegion = LiveRegionMode.Polite }
    ) {
        RoadPlane(Modifier.fillMaxSize().graphicsLayer { translationY = -scroll.value.u.toPx() }) {
            if (visible(0f, RoadPage.HERO_H)) Hero(pack, route, stops, next, focus, accent, repo)
            if (visible(page.packsY, 200f)) {
                PackTabs(tabs, pack, focus, repo)
                RouteTabs(pack, route, focus, accent)
                state.offlineSince?.let { OfflineTip(page.tipY, it) }
            }
            page.chapters.forEachIndexed { c, chapter ->
                if (visible(page.cardY[c], RoadPage.cardHeight(chapter))) key(route.id, "card", c) {
                    if (chapter.finale != null) Finale(chapter.finale, page.cardY[c], out = true)
                    else ChapterCard(c, chapter, page.cardY[c], accent, repo)
                }
                val more = page.continues(c)
                val top = page.roadY[c]
                if (visible(top, Road.height(chapter.stops.size, more))) {
                    key(route.id, "road", c) { RoadPiece(chapter, top, more, accent, band - top) }
                    chapter.stops.forEachIndexed { i, stop ->
                        val at = chapter.offset + i
                        val x = Road.LEFT + Road.x(at)
                        val y = top + Road.y(i)
                        if (visible(y - 160f, 320f)) key(pack.id, route.id, at) {
                            StopLabel(stop, x, y, isNext = stop === next, accent = accent)
                            StopTile(
                                stop, x, y, at, isNext = stop === next, focused = focus == RoadFocus.Stop(at), accent = accent, repo = repo
                            )
                        }
                    }
                }
            }
            page.ending?.let { if (visible(page.finaleY, RoadPage.finaleHeight(it))) Finale(it, page.finaleY) }
        }
    }
}

// ------------------------------------------------------------------ words

@Composable
private fun statusText(s: StopStatus): String? = when (s) {
    StopStatus.WATCHED -> stringResource(R.string.franchise_status_watched)
    StopStatus.IN_PROGRESS -> stringResource(R.string.franchise_status_progress)
    StopStatus.NOT_STARTED -> null
}

@Composable
private fun partText(n: FranchiseNode): String? = n.partLabel ?: if (n.tv) stringResource(R.string.franchise_series) else null

@Composable
/** Nothing for a title not started. */
private fun progressText(s: FranchiseStop): String? =
    if (s.status == StopStatus.IN_PROGRESS && s.totalEpisodes != null && s.watchedEpisodes > 0)
        stringResource(R.string.franchise_n_of_m_watched, s.watchedEpisodes, s.totalEpisodes)
    else statusText(s.status)

@Composable
private fun continueText(next: FranchiseStop?): String = next?.episodeLabel
    ?.let { stringResource(R.string.franchise_continue_route_episode, it) } ?: stringResource(R.string.franchise_continue_route)

/** Not reached yet: neither watched, started nor next. It looks locked, but still opens. */
private fun FranchiseStop.isLocked(isNext: Boolean) = status == StopStatus.NOT_STARTED && !isNext

/** What a screen reader says for the highlight. */
@Composable
private fun spokenLabel(focus: RoadFocus, pack: FranchisePack, tabs: List<FranchisePack>, stops: List<FranchiseStop>): String = when (focus) {
    RoadFocus.Continue -> continueText(FranchiseProgress.nextUp(stops))
    RoadFocus.Details -> stringResource(R.string.franchise_details)
    is RoadFocus.Pack -> tabs.firstOrNull { it.id == focus.id }?.name.orEmpty()
    is RoadFocus.Route -> pack.route(focus.id).name
    is RoadFocus.Stop -> stops[focus.index].let { listOfNotNull(it.node.title, it.node.year.toString(), progressText(it)).joinToString(", ") }
}

private fun day(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

// ------------------------------------------------------------------ the top

@Composable
private fun Hero(
    pack: FranchisePack, route: FranchiseRoute, stops: List<FranchiseStop>, next: FranchiseStop?, focus: RoadFocus, accent: Color,
    repo: FranchiseRepository
) {
    val at = next ?: stops.last()
    val n = at.node
    Box(Modifier.at(0f, 0f).size(PAGE_W.u, RoadPage.HERO_H.u).background(RoadColors.Ink2)) {
        RoadImage(
            artOf(n, "background"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.5f),
            fallback = { repo.images(n)?.backdropUrl }
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, .74f to RoadColors.Ink.copy(alpha = .6f), 1f to RoadColors.Ink)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to RoadColors.Ink.copy(alpha = .95f), .38f to RoadColors.Ink.copy(alpha = .72f), .75f to RoadColors.Ink.copy(alpha = .1f))))
        Column(Modifier.fillMaxSize().padding(start = 58.u, end = 58.u, bottom = 24.u), verticalArrangement = Arrangement.Bottom) {
            Row {
                DisplayText(pack.name, 18, color = RoadColors.Muted, spacing = .18f)
                DisplayText("  /  ", 18, color = accent)
                DisplayText(route.name, 18, color = RoadColors.Muted, spacing = .18f)
            }
            Spacer(Modifier.height(14.u))
            val fill = if (next == null) RoadColors.Text else accent
            DisplayText(
                stringResource(
                    when {
                        next == null -> R.string.franchise_caught_up
                        next.status == StopStatus.IN_PROGRESS -> R.string.franchise_tag_continue
                        else -> R.string.franchise_tag_next
                    }
                ),
                18, Modifier.background(fill).padding(10.u, 4.u, 10.u, 3.u), RoadColors.on(fill), .16f
            )
            Spacer(Modifier.height(14.u))
            var noLogo by remember(n.key) { mutableStateOf(n.imdb == null) }
            if (noLogo) {
                val long = n.title.length > 16
                DisplayText(n.title, if (long) 68 else 100, Modifier.width(720.u), line = if (long) .95f else .9f, maxLines = 2)
            } else RoadImage(
                artOf(n, "logo"), Modifier.size(540.u, 160.u), scale = ContentScale.Fit, alignment = Alignment.BottomStart, onMissing = { noLogo = true }
            )
            Spacer(Modifier.height(14.u))
            DisplayText(
                listOfNotNull(n.year.toString(), n.group.ifBlank { null }, partText(n)).joinToString(" · "), 21, color = RoadColors.Soft, spacing = .1f
            )
            if (at.status == StopStatus.IN_PROGRESS && at.totalEpisodes != null) {
                Spacer(Modifier.height(12.u))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.u)) {
                    Box(Modifier.size(180.u, 5.u).background(Color.White.copy(alpha = .2f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(at.fraction.coerceIn(0f, 1f)).background(accent))
                    }
                    BodyText(stringResource(R.string.franchise_episodes_progress, at.watchedEpisodes, at.totalEpisodes), 17, color = RoadColors.Soft)
                }
            }
            Spacer(Modifier.height(18.u))
            Row(horizontalArrangement = Arrangement.spacedBy(16.u)) {
                if (next != null) RoadButton(continueText(next), focus == RoadFocus.Continue, fill = accent, playIcon = true)
                RoadButton(stringResource(R.string.franchise_details), focus == RoadFocus.Details)
            }
            Spacer(Modifier.height(30.u))
            RouteProgress(stops, next, accent)
        }
    }
}

@Composable
private fun RouteProgress(stops: List<FranchiseStop>, next: FranchiseStop?, accent: Color) {
    val done = stops.count { it.isWatched }
    val cast = stops.sumOf { it.node.introduces.size }
    val met = stops.filter { it.isWatched }.sumOf { it.node.introduces.size }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.u)) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.u)) {
                DisplayText("${(100f * done / stops.size).roundToInt()}%", 48, line = .9f)
                BodyText(stringResource(R.string.franchise_n_of_m_watched, done, stops.size), 17, color = RoadColors.Soft)
            }
            Spacer(Modifier.height(10.u))
            Box(Modifier.fillMaxWidth().height(13.u).drawBehind {
                val gap = 3.u.toPx()
                val w = (size.width - gap * (stops.size - 1)) / stops.size
                val r = CornerRadius(2.u.toPx())
                stops.forEachIndexed { i, s ->
                    val x = i * (w + gap)
                    val box = Size(w, size.height)
                    when (s.status) {
                        StopStatus.WATCHED -> drawRoundRect(RoadColors.Text, Offset(x, 0f), box, r)
                        StopStatus.IN_PROGRESS -> {
                            drawRoundRect(Color.White.copy(alpha = .32f), Offset(x, 0f), box, r)
                            drawRoundRect(accent, Offset(x, 0f), Size(w * s.fraction.coerceIn(.2f, .9f), size.height), r)
                        }
                        else -> drawRoundRect(Color.White.copy(alpha = .16f), Offset(x, 0f), box, r)
                    }
                    if (s === next) {
                        val o = 3.u.toPx()
                        drawRoundRect(accent, Offset(x - o, -o), Size(w + 2 * o, size.height + 2 * o), r, Stroke(2.u.toPx()))
                    }
                }
            })
        }
        if (cast > 0) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.u)) {
            DisplayText("$met", 34, line = .9f)
            DisplayText(stringResource(R.string.franchise_characters_met, cast), 21, color = RoadColors.Muted, spacing = .08f)
        }
    }
}

/** Keeps the highlighted tab of a row in view. */
@Composable
private fun FollowTab(scroll: ScrollState, x: Float?) {
    val lead = with(LocalDensity.current) { 400.u.toPx() }
    LaunchedEffect(x) { if (x != null) scroll.animateScrollTo((x - lead).roundToInt().coerceAtLeast(0), tween(300, easing = roadEase)) }
}

@Composable
private fun PackTabs(tabs: List<FranchisePack>, pack: FranchisePack, focus: RoadFocus, repo: FranchiseRepository) {
    val scroll = rememberScrollState()
    var x by remember { mutableStateOf<Float?>(null) }
    val target = (focus as? RoadFocus.Pack)?.id ?: pack.id
    FollowTab(scroll, x)
    Row(
        Modifier.at(Road.LEFT - 10f, RoadPage.HERO_H + 12f).width((Road.WIDTH + 20f).u).horizontalScroll(scroll, enabled = false).padding(10.u),
        horizontalArrangement = Arrangement.spacedBy(12.u)
    ) {
        tabs.forEach { p ->
            val active = p.id == pack.id
            val c = Color(p.accent)
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.height(40.u).then(if (p.id == target) Modifier.onPlaced { x = it.positionInParent().x } else Modifier)
                    .focusRing(focus == RoadFocus.Pack(p.id), 20f)
                    .background(if (active) c.copy(alpha = .14f) else Color.Transparent, shape)
                    .border(1.u, if (active) c else RoadColors.LineStrong, shape).padding(start = 12.u, end = 17.u),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.u)
            ) {
                Emblem(repo.emblem(p.emblem), 22f, SolidColor(if (active) c else RoadColors.Muted))
                DisplayText(p.shortName, 19, color = if (active) RoadColors.Text else RoadColors.Muted, spacing = .06f)
            }
        }
    }
}

@Composable
private fun RouteTabs(pack: FranchisePack, route: FranchiseRoute, focus: RoadFocus, accent: Color) {
    val scroll = rememberScrollState()
    var x by remember { mutableStateOf<Float?>(null) }
    val target = (focus as? RoadFocus.Route)?.id ?: route.id
    FollowTab(scroll, x)
    val y = RoadPage.HERO_H + 22f + 56f
    Box(Modifier.at(Road.LEFT, y + 55f).size(Road.WIDTH.u, 1.u).background(RoadColors.Line))
    Row(
        Modifier.at(Road.LEFT - 8f, y - 8f).width((Road.WIDTH + 16f).u).horizontalScroll(scroll, enabled = false).padding(8.u),
        horizontalArrangement = Arrangement.spacedBy(14.u)
    ) {
        pack.routes.forEach { r ->
            val active = r.id == route.id
            val on = focus == RoadFocus.Route(r.id)
            Row(
                Modifier.height(56.u).then(if (r.id == target) Modifier.onPlaced { x = it.positionInParent().x } else Modifier)
                    .focusRing(on, 4f, gap = 0f)
                    .drawBehind { if (active) drawRect(accent, Offset(0f, size.height - 3.u.toPx()), Size(size.width, 3.u.toPx())) }
                    .padding(horizontal = 12.u),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.u)
            ) {
                DisplayText(r.name, 26, color = if (active || on) RoadColors.Text else RoadColors.Muted, spacing = .06f)
                BodyText("${remember(pack, r) { pack.nodesOf(r).size }}", 15, bold = true)
            }
        }
    }
}

@Composable
private fun OfflineTip(y: Float, savedAt: Long) {
    val shape = RoundedCornerShape(6.u)
    Row(
        Modifier.at(Road.LEFT, y).size(Road.WIDTH.u, 56.u).background(RoadColors.Ink2, shape).border(1.u, RoadColors.LineStrong, shape).padding(horizontal = 18.u),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.u)
    ) {
        BodyText(stringResource(R.string.franchise_offline_title), 17, color = RoadColors.Text, bold = true)
        BodyText(stringResource(R.string.franchise_offline_line, day(savedAt)), 17)
    }
}

// ------------------------------------------------------------------ chapters

@Composable
private fun ChapterCard(index: Int, c: RoadChapter, y: Float, accent: Color, repo: FranchiseRepository) {
    val shape = RoundedCornerShape(6.u)
    val scene = c.stops.last().node
    val dots = rememberDots(Color.White.copy(alpha = .16f), 7f, 1.1f)
    Box(
        Modifier.at(Road.LEFT, y).size(Road.WIDTH.u, RoadPage.cardHeight(c).u).clip(shape)
            .background(Brush.linearGradient(listOf(RoadColors.Ink3, RoadColors.Ink))).background(dots)
    ) {
        RoadImage(artOf(scene, "background"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.4f), fallback = { repo.images(scene)?.backdropUrl })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.4f to Color.Transparent, 1f to RoadColors.Ink.copy(alpha = .92f))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to RoadColors.Ink.copy(alpha = .94f), .45f to RoadColors.Ink.copy(alpha = .7f), 1f to RoadColors.Ink.copy(alpha = .35f))))
        Box(Modifier.fillMaxSize().border(1.u, RoadColors.Line, shape))
        Column(Modifier.fillMaxSize().padding(start = 40.u, end = 40.u, top = 48.u)) {
            DisplayText(stringResource(R.string.franchise_chapter, "%02d".format(Locale.US, index + 1)), 18, color = accent, spacing = .24f)
            Spacer(Modifier.height(6.u))
            Box(Modifier.height(100.u), contentAlignment = Alignment.CenterStart) {
                val n = c.title.length
                // Free to be taller than its box: held to it, the letters lose their feet.
                DisplayText(c.title, if (n > 34) 56 else if (n > 20) 84 else 112, Modifier.wrapContentHeight(unbounded = true), line = 1f)
            }
            Spacer(Modifier.height(12.u))
            val years = c.stops.map { it.node.year }
            val lo = years.min()
            val hi = years.max()
            Facts(
                listOf(
                    if (lo == hi) "$lo" else "$lo – $hi",
                    pluralStringResource(R.plurals.franchise_titles, c.stops.size, c.stops.size),
                    stringResource(R.string.franchise_n_watched, c.stops.count { it.isWatched })
                ), accent
            )
            if (c.cast.isNotEmpty()) {
                LaunchedEffect(c.stops.first().node.key) { repo.wantFaces(c.cast.map { it.second.node }.distinct()) }
                val faces by repo.faces.collectAsStateWithLifecycle()
                Spacer(Modifier.height(24.u))
                DisplayText(stringResource(R.string.franchise_introducing), 17, color = RoadColors.Muted, spacing = .22f)
                Spacer(Modifier.height(15.u))
                Row(horizontalArrangement = Arrangement.spacedBy(14.u)) {
                    c.cast.forEach { (who, stop) ->
                        val path = who.image ?: faces[FranchiseRepository.faceKey(who.actor)]?.ifEmpty { null }
                        Face(who, stop, path, accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun Facts(facts: List<String>, accent: Color) = Row(verticalAlignment = Alignment.CenterVertically) {
    facts.forEachIndexed { i, f ->
        if (i > 0) Box(Modifier.padding(horizontal = 12.u).size(6.u).background(accent))
        DisplayText(f, 20, color = RoadColors.Soft, spacing = .1f)
    }
}

@Composable
private fun Face(who: FranchiseCharacter, stop: FranchiseStop, path: String?, accent: Color) {
    val met = stop.isWatched
    Column(Modifier.width(104.u), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(82.u).drawBehind {
                val w = (if (met) 3 else 2).u.toPx()
                drawCircle(if (met) accent else Color.White.copy(alpha = .14f), size.width / 2 + w / 2, style = Stroke(w))
            }.clip(CircleShape).background(RoadColors.Ink3),
            contentAlignment = Alignment.Center
        ) {
            DisplayText(who.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }, 26, color = Color(0xFF7B7B76))
            if (path != null) RoadImage(tmdbImage(path, "w185"), Modifier.fillMaxSize(), grey = !met, alignment = BiasAlignment(0f, -.6f))
        }
        Spacer(Modifier.height(9.u))
        DisplayText(who.name, 18, color = if (met) RoadColors.Text else RoadColors.Muted, spacing = .04f, line = 1f, align = TextAlign.Center, maxLines = 2)
        Spacer(Modifier.height(4.u))
        BodyText(stop.node.title, 14, align = TextAlign.Center)
    }
}

// ------------------------------------------------------------------ the road

/** One chapter's stretch of road. Only the curves near the screen are drawn. */
@Composable
private fun RoadPiece(c: RoadChapter, y: Float, more: Boolean, accent: Color, from: Float) {
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    val count = c.stops.size
    val segments = remember(c.offset, count, more) { Road.segments(Road.points(c.offset, count, more)) }
    val paths = remember(segments, unit) {
        segments.map { s ->
            Path().apply {
                moveTo(s.from.x * unit, s.from.y * unit)
                cubicTo(s.c1.x * unit, s.c1.y * unit, s.c2.x * unit, s.c2.y * unit, s.to.x * unit, s.to.y * unit)
            }
        }
    }
    val lit = Road.lit(c.stops, segments.size)
    Box(Modifier.at(Road.LEFT, y).size(Road.WIDTH.u, Road.height(count, more).u).drawBehind {
        val near = segments.indices.filter { segments[it].to.y > from - 400f && segments[it].from.y < from + PAGE_H + 600f }
        fun stroke(color: Color, width: Float, effect: PathEffect? = null, cap: StrokeCap = StrokeCap.Round, until: Int = segments.size) {
            val s = Stroke(width * unit, cap = cap, pathEffect = effect)
            near.forEach { if (it < until) drawPath(paths[it], color, style = s) }
        }
        stroke(Color.Black, 40f)
        stroke(Color(0xFF1D1D20), 31f)
        stroke(Color.White.copy(alpha = .35f), 3f, PathEffect.dashPathEffect(floatArrayOf(14f * unit, 16f * unit)), StrokeCap.Butt)
        if (lit > 0) stroke(accent, 7f, until = lit)
    })
}

@Composable
private fun StopLabel(stop: FranchiseStop, x: Float, y: Float, isNext: Boolean, accent: Color) {
    // The name goes on the side with more room, toward the middle of the page.
    val left = x > PAGE_W / 2
    val edge = Road.TILE_W / 2 + 38f
    val room = (if (left) x - Road.LEFT else Road.LEFT + Road.WIDTH - x) - edge
    val bright = isNext || stop.status == StopStatus.IN_PROGRESS
    val locked = stop.isLocked(isNext)
    Box(
        Modifier.at(if (left) x - edge - room else x + edge, y - Road.TILE_H / 2).size(room.u, Road.TILE_H.u),
        contentAlignment = if (left) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        val align = if (left) TextAlign.End else TextAlign.Start
        Column(horizontalAlignment = if (left) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(3.u)) {
            DisplayText(
                stop.node.title, 29,
                color = if (locked) Color(0xFF8A8A86) else RoadColors.Text,
                spacing = .01f, line = 1.04f, align = align, maxLines = 3
            )
            DisplayText(
                listOfNotNull(stop.node.year.toString(), partText(stop.node), progressText(stop)).joinToString(" · "),
                18, color = if (bright) accent else RoadColors.Muted, spacing = .1f, line = 1.25f, align = align, maxLines = 3
            )
        }
    }
}

@Composable
private fun StopTile(
    stop: FranchiseStop, x: Float, y: Float, index: Int, isNext: Boolean, focused: Boolean, accent: Color, repo: FranchiseRepository
) {
    val n = stop.node
    val locked = stop.isLocked(isNext)
    val shape = RoundedCornerShape(6.u)
    val grow by animateFloatAsState((if (focused) 1.12f else 1f) * (if (isNext) 1.08f else 1f), tween(280, easing = roadEase), label = "stop")
    Box(
        Modifier.at(x - Road.TILE_W / 2, y - Road.TILE_H / 2, if (focused) 2f else 1f).size(Road.TILE_W.u, Road.TILE_H.u)
            .graphicsLayer { scaleX = grow; scaleY = grow; rotationZ = if (index % 2 == 0) -2.5f else 2.5f }
            .drawBehind {
                // A soft shadow on the road, without a blur to pay for.
                for (i in 3 downTo 1) {
                    val o = (i * 5).u.toPx()
                    drawRoundRect(Color.Black.copy(alpha = .2f), Offset(-o, -o + 10.u.toPx()), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(o + 6.u.toPx()))
                }
            }
            .focusRing(focused, 6f, gap = 6f)
    ) {
        Box(Modifier.fillMaxSize().clip(shape).background(Color(0xFF141416))) {
            RoadImage(artOf(n, "poster"), Modifier.fillMaxSize(), grey = locked, fallback = { repo.images(n)?.posterUrl })
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.6f to Color.Transparent, 1f to Color.Black.copy(alpha = .6f))))
            if (n.episodeFrom != null) n.partLabel?.let { EpisodeChip(it, n.isCrossover) }
            if (stop.status == StopStatus.IN_PROGRESS) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.u).background(Color.Black)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(stop.fraction.coerceIn(.04f, 1f)).background(accent))
            }
        }
        Box(Modifier.fillMaxSize().drawBehind {
            val (color, w) = when {
                stop.isWatched -> Color.White to 3.5f
                isNext || stop.status == StopStatus.IN_PROGRESS -> accent to 4f
                else -> Color.White.copy(alpha = .4f) to 1.7f
            }
            drawRoundRect(
                color, cornerRadius = CornerRadius(6.u.toPx()),
                style = Stroke(w.u.toPx(), pathEffect = if (locked) PathEffect.dashPathEffect(floatArrayOf(6.u.toPx(), 5.u.toPx())) else null)
            )
        })
        if (locked) Lock()
        if (stop.isWatched) Box(
            Modifier.align(Alignment.TopEnd).offset(14.u, (-14).u).size(32.u).background(Color.White, CircleShape).border(2.5f.u, Color.Black, CircleShape),
            contentAlignment = Alignment.Center
        ) { Tick(17f, Color.Black, 3.4f) }
        if (isNext) Box(
            Modifier.align(Alignment.TopStart).offset(0.u, (-25).u).size(Road.TILE_W.u, 25.u).background(accent), contentAlignment = Alignment.Center
        ) {
            DisplayText(
                stringResource(if (stop.status == StopStatus.IN_PROGRESS) R.string.franchise_ribbon_continue else R.string.franchise_tag_next),
                17, color = RoadColors.on(accent), spacing = .16f
            )
        }
    }
}

@Composable
private fun BoxScope.EpisodeChip(label: String, crossover: Boolean) {
    val ink = if (crossover) RoadColors.Ink else Color.White
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().height((if (crossover) 52 else 32).u)
            .background(if (crossover) Color.White else RoadColors.Ink.copy(alpha = .9f)),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (crossover) DisplayText(stringResource(R.string.franchise_crossover), 20, color = ink, spacing = .06f)
        DisplayText(label, 20, color = ink, spacing = .06f)
    }
}

@Composable
private fun BoxScope.Lock() = Box(
    Modifier.align(Alignment.Center).size(50.u).background(RoadColors.Ink.copy(alpha = .8f), CircleShape)
        .border(1.5f.u, Color.White.copy(alpha = .35f), CircleShape).drawBehind {
            val k = 1.u.toPx()
            val s = Stroke(2.6f * k, cap = StrokeCap.Round)
            val c = center
            drawRoundRect(Color.White, c + Offset(-9 * k, -2 * k), Size(18 * k, 14 * k), CornerRadius(2.5f * k), s)
            drawPath(Path().apply {
                moveTo(c.x - 5.5f * k, c.y - 2 * k)
                lineTo(c.x - 5.5f * k, c.y - 7 * k)
                cubicTo(c.x - 5.5f * k, c.y - 14.5f * k, c.x + 5.5f * k, c.y - 14.5f * k, c.x + 5.5f * k, c.y - 7 * k)
                lineTo(c.x + 5.5f * k, c.y - 2 * k)
            }, Color.White, style = s)
        }
)

// ------------------------------------------------------------------ where the road ends

@Composable
private fun Finale(f: FranchiseFinale, y: Float, out: Boolean = false) {
    val shape = RoundedCornerShape(6.u)
    val dark = Color(0xFF07130D)
    val dots = rememberDots(Color.White.copy(alpha = .16f), 7f, 1.1f)
    val date = remember(f.releaseDate) { runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(f.releaseDate) }.getOrNull() }
    Box(
        Modifier.at(Road.LEFT, y).size(Road.WIDTH.u, RoadPage.finaleHeight(f).u).clip(shape).background(dark)
    ) {
        f.backdrop?.let {
            RoadImage(tmdbImage(it, "w1280"), Modifier.fillMaxSize().graphicsLayer { alpha = .78f }, alignment = Alignment.TopCenter)
        }
        Box(Modifier.fillMaxSize().background(dots).background(Brush.verticalGradient(0f to dark.copy(alpha = .1f), .45f to dark.copy(alpha = .35f), 1f to dark.copy(alpha = .9f))))
        Box(Modifier.fillMaxSize().border(1.u, RoadColors.Doom.copy(alpha = .3f), shape))
        Column(
            Modifier.fillMaxSize().padding(start = 18.u, end = 18.u, top = RoadPage.finaleTop(f).u), horizontalAlignment = Alignment.CenterHorizontally
        ) {
            DisplayText(stringResource(if (out) R.string.franchise_out_now else R.string.franchise_road_ends), 18, color = RoadColors.Doom, spacing = .26f)
            Spacer(Modifier.height(8.u))
            val long = f.title.length > 24
            DisplayText(f.title, if (long) 80 else 124, line = .9f, align = TextAlign.Center, maxLines = if (long) 2 else 1)
            Spacer(Modifier.height(14.u))
            if (date != null) {
                val days = daysUntil(date)
                val whenText = stringResource(
                    if (f.streaming) R.string.franchise_finale_streaming else R.string.franchise_finale_theaters, day(date.time)
                )
                DisplayText(
                    if (days > 0) pluralStringResource(R.plurals.franchise_finale_days, days, days) + " · " + whenText else whenText,
                    22, color = Color(0xFFC4C4C0), spacing = .1f
                )
            }
            f.character?.let { who ->
                who.image?.let {
                    Spacer(Modifier.height(24.u))
                    Box(Modifier.size(148.u).clip(CircleShape).border(3.u, RoadColors.Doom.copy(alpha = .6f), CircleShape)) {
                        RoadImage(tmdbImage(it, "w300"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.4f))
                    }
                }
                Spacer(Modifier.height(10.u))
                DisplayText(who.name, 30, color = RoadColors.Doom)
                BodyText(who.actor, 15)
            }
        }
    }
}

private fun daysUntil(date: Date): Int {
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    return ((date.time - today) / 86_400_000.0).roundToInt()
}
