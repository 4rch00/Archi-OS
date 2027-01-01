package com.nuvio.app.features.franchise

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvioDesktopDragScroll
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** One franchise's road map: what comes next on top, then every chapter with its stretch of road, one route at a time. */
@Composable
internal fun FranchisePage(id: String, padding: Dp, onOpenTitle: (MetaPreview) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val choices by FranchiseRepository.choices.collectAsState()
    val packs by FranchiseRepository.packs.collectAsState()
    val seen = rememberSeen()
    PlatformBackHandler(enabled = true, onBack = onClose)
    var shown by rememberSaveable(id) { mutableStateOf(id) }
    val all = remember(choices, packs) { FranchiseRepository.all(choices, packs) }
    val franchise = all.firstOrNull { it.id == shown }
    var again by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxSize().background(RoadColors.Ink)) {
        if (franchise == null) return@BoxWithConstraints
        if (again) OwnFranchiseDialog(onDismiss = { again = false }, old = franchise)
        val road = remember(maxWidth >= 700.dp) { Road(maxWidth >= 700.dp) }
        // A wide window shows the design's full height; a very wide one only gets more room at the sides.
        val unit = if (road.wide) minOf(maxWidth / 1440f, maxHeight / 760f).coerceAtLeast(0.5.dp) else maxWidth / 560f
        val accent = Color(franchise.colour)
        val route = franchise.route(choices.routes[shown])
        val stops = remember(franchise, route, seen) { franchise.stops(route).map(seen::stop) }
        if (stops.isEmpty()) return@BoxWithConstraints
        val next = remember(stops) { Road.next(stops) }
        val untitled = tr("The story")
        val chapters = remember(stops, franchise) { Road.chapters(stops, untitled, franchise.finale) }
        val ending = franchise.finale.takeIf { chapters.none { it.finale != null } }
        val faces by FranchiseRepository.faces.collectAsState()
        val open: (RoadStop) -> Unit = { onOpenTitle(it.node.preview()) }
        CompositionLocalProvider(LocalUnit provides unit) {
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                item(key = "hero") { Hero(franchise, route, stops, next, accent, road, padding, open) }
                item(key = "tabs") {
                    Column(Modifier.fillMaxWidth().padding(top = 14.u, bottom = 26.u), horizontalAlignment = Alignment.CenterHorizontally) {
                        PackTabs(all.filter { it.id !in choices.hidden || it.id == shown }, franchise, road) { shown = it; scope.launch { list.scrollToItem(0) } }
                        RouteTabs(franchise, route, road, accent)
                        Row(Modifier.width(road.width.u).padding(top = 12.u), horizontalArrangement = Arrangement.spacedBy(20.u, Alignment.End)) {
                            if (franchise.own) {
                                Word(tr("Look it up again")) { again = true }
                                Word(tr("Delete")) { FranchiseRepository.remove(shown); onClose() }
                            } else Word(tr("Hide")) { FranchiseRepository.setHidden(shown, true); onClose() }
                        }
                    }
                }
                chapters.forEachIndexed { c, chapter ->
                    val more = c < chapters.lastIndex || ending != null
                    item(key = "c$c") {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            if (chapter.finale != null) Finale(chapter.finale, road, out = true) else ChapterCard(c, chapter, accent, road, faces)
                        }
                    }
                    items(chapter.stops.size, key = { "${chapter.stops[it].node.key}@$c" }) { at ->
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { Stretch(chapter, at, more, chapter.stops[at] === next, accent, road, open) }
                    }
                }
                if (ending != null) item(key = "end") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) { Finale(ending, road) } }
                item(key = "foot") { Spacer(Modifier.height(96.dp)) }
            }
            Box(
                Modifier.padding(start = padding, top = 18.dp).size(42.dp).clip(CircleShape).background(RoadColors.Ink.copy(alpha = .92f)).border(1.dp, RoadColors.LineStrong, CircleShape).clickable(onClick = onClose),
                contentAlignment = Alignment.Center
            ) { androidx.compose.material3.Text("‹", color = RoadColors.Text, style = androidx.compose.material3.MaterialTheme.typography.headlineSmall) }
        }
    }
}

@Composable
private fun Word(text: String, onClick: () -> Unit) = BodyText(text, 17, Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(6.dp), color = RoadColors.Soft)

@Composable
private fun partText(n: FranchiseNode): String? = n.part ?: if (!n.movie) tr("Series") else null

@Composable
private fun progressText(s: RoadStop): String? = when {
    s.state == StopState.STARTED && s.total != null && s.seen > 0 -> tr("{0} of {1} watched", s.seen, s.total)
    s.state == StopState.STARTED -> tr("Started")
    s.watched -> tr("Watched")
    else -> null
}

/** Not reached yet: neither watched, begun nor next. It looks locked, but still opens. */
private fun RoadStop.locked(isNext: Boolean) = state == StopState.NEW && !isNext

// ------------------------------------------------------------------ the top

@Composable
private fun Hero(f: Franchise, route: FranchiseRoute, stops: List<RoadStop>, next: RoadStop?, accent: Color, road: Road, padding: Dp, open: (RoadStop) -> Unit) {
    val at = next ?: stops.last()
    val n = at.node
    Box(Modifier.fillMaxWidth().height(632.u).background(RoadColors.Ink2)) {
        RoadImage(n.art("background"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.5f), fallback = n.poster)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .4f to Color.Transparent, .74f to RoadColors.Ink.copy(alpha = .6f), 1f to RoadColors.Ink)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to RoadColors.Ink.copy(alpha = .95f), .38f to RoadColors.Ink.copy(alpha = .72f), .75f to RoadColors.Ink.copy(alpha = .1f))))
        Column(Modifier.fillMaxSize().padding(start = padding, end = padding, bottom = 24.u), verticalArrangement = Arrangement.Bottom) {
            Row {
                DisplayText(f.name, 18, Modifier.weight(1f, fill = false), color = RoadColors.Muted, spacing = .18f)
                DisplayText("  /  ", 18, color = accent)
                DisplayText(tr(route.name), 18, color = RoadColors.Muted, spacing = .18f)
            }
            Spacer(Modifier.height(14.u))
            val fill = if (next == null) RoadColors.Text else accent
            DisplayText(
                when { next == null -> tr("You have seen it all"); next.state == StopState.STARTED -> tr("Continue watching"); else -> tr("Up next") },
                18, Modifier.background(fill).padding(10.u, 4.u), RoadColors.on(fill), .16f
            )
            Spacer(Modifier.height(14.u))
            var noLogo by remember(n.key) { mutableStateOf(n.imdb == null) }
            if (noLogo) DisplayText(n.title, if (!road.wide) 62 else if (n.title.length > 16) 68 else 100, Modifier.fillMaxWidth(if (road.wide) .55f else 1f), line = .95f, maxLines = 2)
            else RoadImage(n.art("logo"), Modifier.size((if (road.wide) 540 else 400).u, (if (road.wide) 160 else 130).u), scale = ContentScale.Fit, alignment = Alignment.BottomStart, onMissing = { noLogo = true })
            Spacer(Modifier.height(14.u))
            DisplayText(listOfNotNull(n.year.takeIf { it > 0 }?.toString(), n.group, partText(n)).joinToString(" · "), 21, color = RoadColors.Soft, spacing = .1f)
            if (at.state == StopState.STARTED) {
                Spacer(Modifier.height(12.u))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.u)) {
                    Box(Modifier.size(180.u, 5.u).background(Color.White.copy(alpha = .2f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(at.fraction.coerceIn(.03f, 1f)).background(accent)) }
                    progressText(at)?.let { BodyText(it, 17, color = RoadColors.Soft) }
                }
            }
            Spacer(Modifier.height(18.u))
            Button(if (next == null) tr("Details") else if (next.state == StopState.STARTED) tr("Continue watching") else tr("Watch"), accent, play = next != null) { open(at) }
            Spacer(Modifier.height(28.u))
            RouteProgress(stops, next, accent, road)
        }
    }
}

@Composable
private fun Button(text: String, fill: Color, play: Boolean, onClick: () -> Unit) {
    val ink = RoadColors.on(fill)
    Row(
        Modifier.height(54.u).clip(RoundedCornerShape(4.u)).background(fill).clickable(onClick = onClick).padding(horizontal = 26.u),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.u)
    ) {
        if (play) Box(Modifier.size(15.u).drawBehind { drawPath(Path().apply { moveTo(size.width * .15f, 0f); lineTo(size.width, size.height / 2); lineTo(size.width * .15f, size.height); close() }, ink) })
        DisplayText(text, 21, color = ink, spacing = .08f)
    }
}

@Composable
private fun RouteProgress(stops: List<RoadStop>, next: RoadStop?, accent: Color, road: Road) {
    val done = stops.count { it.watched }
    val cast = stops.sumOf { it.node.introduces.size }
    val met = stops.filter { it.watched }.sumOf { it.node.introduces.size }
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    Column(verticalArrangement = Arrangement.spacedBy(10.u)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.u)) {
            DisplayText("${(100f * done / stops.size).roundToInt()}%", 48, line = .9f)
            BodyText(tr("{0} of {1} watched", done, stops.size), 17, Modifier.weight(1f), color = RoadColors.Soft)
            if (cast > 0) {
                DisplayText("$met", 34, line = .9f)
                DisplayText(tr("of {0} characters met", cast), if (road.wide) 21 else 17, color = RoadColors.Muted, spacing = .06f)
            }
        }
        Box(Modifier.fillMaxWidth().height(13.u).drawBehind {
            val gap = (if (stops.size > 60) 1.5f else 3f) * unit
            val w = (size.width - gap * (stops.size - 1)) / stops.size
            val r = CornerRadius(2 * unit)
            stops.forEachIndexed { i, s ->
                val x = i * (w + gap)
                val box = Size(w, size.height)
                when (s.state) {
                    StopState.SEEN -> drawRoundRect(RoadColors.Text, Offset(x, 0f), box, r)
                    StopState.STARTED -> {
                        drawRoundRect(Color.White.copy(alpha = .32f), Offset(x, 0f), box, r)
                        drawRoundRect(accent, Offset(x, 0f), Size(w * s.fraction.coerceIn(.2f, .9f), size.height), r)
                    }
                    StopState.NEW -> drawRoundRect(Color.White.copy(alpha = .16f), Offset(x, 0f), box, r)
                }
                if (s === next) { val o = 3 * unit; drawRoundRect(accent, Offset(x - o, -o), Size(w + 2 * o, size.height + 2 * o), r, Stroke(2 * unit)) }
            }
        })
    }
}

@Composable
private fun PackTabs(tabs: List<Franchise>, chosen: Franchise, road: Road, onChoose: (String) -> Unit) {
    val scroll = rememberScrollState()
    Row(
        Modifier.width(road.width.u).nuvioDesktopDragScroll(scroll).horizontalScroll(scroll).padding(vertical = 10.u), horizontalArrangement = Arrangement.spacedBy(12.u)
    ) {
        // The chosen one stands first, so nobody has to look for it in a long row.
        (listOf(chosen) + tabs.filter { it.id != chosen.id }).forEach { p ->
            val active = p.id == chosen.id
            val c = Color(p.colour)
            val shape = RoundedCornerShape(50)
            Row(
                Modifier.height(42.u).clip(shape).background(if (active) c.copy(alpha = .14f) else Color.Transparent).border(1.dp, if (active) c else RoadColors.LineStrong, shape)
                    .clickable { if (!active) onChoose(p.id) }.padding(start = 12.u, end = 17.u),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.u)
            ) {
                Emblem(p.emblem, 22.u, SolidColor(if (active) c else RoadColors.Muted))
                DisplayText(p.shortName ?: p.name, 19, color = if (active) RoadColors.Text else RoadColors.Muted, spacing = .06f)
            }
        }
    }
}

@Composable
private fun RouteTabs(f: Franchise, route: FranchiseRoute, road: Road, accent: Color) {
    val scroll = rememberScrollState()
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    Row(
        Modifier.width(road.width.u).drawBehind { drawRect(RoadColors.Line, Offset(0f, size.height - unit), Size(size.width, unit)) }.nuvioDesktopDragScroll(scroll).horizontalScroll(scroll),
        horizontalArrangement = Arrangement.spacedBy(14.u)
    ) {
        f.routes.forEach { r ->
            val active = r.id == route.id
            Row(
                Modifier.height(56.u).clickable { FranchiseRepository.choose(f.id, r.id) }
                    .drawBehind { if (active) drawRect(accent, Offset(0f, size.height - 3 * unit), Size(size.width, 3 * unit)) }.padding(horizontal = 12.u),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.u)
            ) {
                DisplayText(tr(r.name), 26, color = if (active) RoadColors.Text else RoadColors.Muted, spacing = .06f)
                BodyText("${remember(f, r) { f.stops(r).size }}", 15, bold = true)
            }
        }
    }
}

// ------------------------------------------------------------------ chapters

@Composable
private fun ChapterCard(index: Int, c: RoadChapter, accent: Color, road: Road, faces: Map<String, String>) {
    val shape = RoundedCornerShape(6.u)
    val scene = c.stops.last().node
    val cast = c.cast.take(if (road.wide) 9 else 4)
    Box(
        Modifier.width(road.width.u).height((if (cast.isEmpty()) 248 else 462).u).clip(shape).background(Brush.linearGradient(listOf(RoadColors.Ink3, RoadColors.Ink))).dots(7.u)
    ) {
        RoadImage(scene.art("background"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.4f), fallback = scene.poster)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.4f to Color.Transparent, 1f to RoadColors.Ink.copy(alpha = .92f))))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to RoadColors.Ink.copy(alpha = .94f), .45f to RoadColors.Ink.copy(alpha = .7f), 1f to RoadColors.Ink.copy(alpha = .35f))))
        Box(Modifier.fillMaxSize().border(1.dp, RoadColors.Line, shape))
        val side = if (road.wide) 40.u else 24.u
        Column(Modifier.fillMaxSize().padding(start = side, end = side, top = 44.u)) {
            DisplayText(tr("Chapter {0}", "${index + 1}".padStart(2, '0')), 18, color = accent, spacing = .24f)
            Spacer(Modifier.height(6.u))
            Box(Modifier.height(100.u), contentAlignment = Alignment.CenterStart) {
                val n = c.title.length
                val size = if (road.wide) (if (n > 34) 56 else if (n > 20) 84 else 112) else if (n > 34) 36 else if (n > 20) 46 else 66
                DisplayText(c.title, size, Modifier.wrapContentHeight(unbounded = true), line = 1f, maxLines = if (road.wide) 1 else 2)
            }
            Spacer(Modifier.height(12.u))
            val years = c.stops.map { it.node.year }.filter { it > 0 }
            val facts = listOfNotNull(
                years.minOrNull()?.let { lo -> val hi = years.max(); if (lo == hi) "$lo" else "$lo – $hi" },
                if (c.stops.size == 1) tr("1 title") else tr("{0} titles", c.stops.size), tr("{0} watched", c.stops.count { it.watched })
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                facts.forEachIndexed { i, fact ->
                    if (i > 0) Box(Modifier.padding(horizontal = 12.u).size(6.u).background(accent))
                    DisplayText(fact, 20, color = RoadColors.Soft, spacing = .1f)
                }
            }
            if (cast.isNotEmpty()) {
                LaunchedEffect(c.stops.first().node.key) { FranchiseRepository.wantFaces(cast.map { it.second.node }.distinct()) }
                Spacer(Modifier.height(24.u))
                DisplayText(tr("Introducing"), 17, color = RoadColors.Muted, spacing = .22f)
                Spacer(Modifier.height(15.u))
                Row(horizontalArrangement = Arrangement.spacedBy(14.u)) { cast.forEach { (who, stop) -> Face(who, stop, who.image ?: faces[who.actor.trim().lowercase()], accent) } }
            }
        }
    }
}

@Composable
private fun Face(who: FranchiseCharacter, stop: RoadStop, path: String?, accent: Color) {
    val met = stop.watched
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    Column(Modifier.width(104.u), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(82.u).drawBehind { val w = (if (met) 3 else 2) * unit; drawCircle(if (met) accent else Color.White.copy(alpha = .14f), size.width / 2 + w / 2, style = Stroke(w)) }.clip(CircleShape).background(RoadColors.Ink3),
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

/** One stop with its piece of the road, lit as far as somebody has come. */
@Composable
private fun Stretch(c: RoadChapter, at: Int, more: Boolean, isNext: Boolean, accent: Color, road: Road, open: (RoadStop) -> Unit) {
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    val count = c.stops.size
    val segments = remember(road, c.offset, count, more) { road.segments(c.offset, count, more) }
    val near = (at - 1)..(at + 2)
    val paths = remember(segments, unit, at) {
        near.filter { it in segments.indices }.map { i ->
            val s = segments[i]
            i to Path().apply { moveTo(s.from.x * unit, s.from.y * unit); cubicTo(s.c1.x * unit, s.c1.y * unit, s.c2.x * unit, s.c2.y * unit, s.to.x * unit, s.to.y * unit) }
        }
    }
    val lit = Road.lit(c.stops, segments.size)
    val top = road.top(at)
    val stop = c.stops[at]
    Box(Modifier.width(road.width.u).height((road.bottom(at, count, more) - top).u).drawBehind {
        clipRect { translate(top = -top * unit) {
            fun stroke(color: Color, width: Float, effect: PathEffect? = null, cap: StrokeCap = StrokeCap.Round, until: Int = segments.size) {
                val s = Stroke(width * unit, cap = cap, pathEffect = effect)
                paths.forEach { (i, path) -> if (i < until) drawPath(path, color, style = s) }
            }
            stroke(Color.Black, 40f)
            stroke(Color(0xFF1D1D20), 31f)
            stroke(Color.White.copy(alpha = .35f), 3f, PathEffect.dashPathEffect(floatArrayOf(14f * unit, 16f * unit)), StrokeCap.Butt)
            if (lit > 0) stroke(accent, 7f, until = lit)
        } }
    }) {
        val x = road.x(c.offset + at)
        val y = road.y(at) - top
        StopLabel(stop, x, y, isNext, accent, road)
        StopTile(stop, c.offset + at, isNext, accent, Modifier.offset((x - Road.TILE_W / 2).u, (y - Road.TILE_H / 2).u), open)
    }
}

@Composable
private fun StopLabel(stop: RoadStop, x: Float, y: Float, isNext: Boolean, accent: Color, road: Road) {
    // The name goes on the side with more room, toward the middle of the page.
    val left = x > road.width / 2
    val edge = Road.TILE_W / 2 + if (road.wide) 38f else 24f
    val room = (if (left) x else road.width - x) - edge
    val align = if (left) TextAlign.End else TextAlign.Start
    Box(
        Modifier.offset((if (left) 0f else x + edge).u, (y - Road.TILE_H / 2).u).size(room.u, Road.TILE_H.u), contentAlignment = if (left) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Column(horizontalAlignment = if (left) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(3.u)) {
            DisplayText(stop.node.title, if (road.wide) 29 else 26, color = if (stop.locked(isNext)) Color(0xFF8A8A86) else RoadColors.Text, spacing = .01f, line = 1.04f, align = align, maxLines = 4)
            DisplayText(
                listOfNotNull(stop.node.year.takeIf { it > 0 }?.toString(), partText(stop.node), progressText(stop)).joinToString(" · "), 18,
                color = if (isNext || stop.state == StopState.STARTED) accent else RoadColors.Muted, spacing = .1f, line = 1.25f, align = align, maxLines = 3
            )
        }
    }
}

@Composable
private fun StopTile(stop: RoadStop, index: Int, isNext: Boolean, accent: Color, place: Modifier, open: (RoadStop) -> Unit) {
    val n = stop.node
    val locked = stop.locked(isNext)
    val shape = RoundedCornerShape(6.u)
    val unit = with(LocalDensity.current) { 1.u.toPx() }
    val mouse = remember { MutableInteractionSource() }
    val over by mouse.collectIsHoveredAsState()
    val grow by animateFloatAsState((if (over) 1.05f else 1f) * (if (isNext) 1.05f else 1f), label = "stop")
    Box(
        place.size(Road.TILE_W.u, Road.TILE_H.u).graphicsLayer { scaleX = grow; scaleY = grow; rotationZ = if (index % 2 == 0) -2.5f else 2.5f }.drawBehind {
            // A soft shadow on the road, without a blur to pay for.
            for (i in 3 downTo 1) { val o = i * 5 * unit; drawRoundRect(Color.Black.copy(alpha = .2f), Offset(-o, -o + 10 * unit), Size(size.width + 2 * o, size.height + 2 * o), CornerRadius(o + 6 * unit)) }
        }.hoverable(mouse)
    ) {
        Box(Modifier.fillMaxSize().clip(shape).background(Color(0xFF141416)).clickable { open(stop) }) {
            RoadImage(n.poster, Modifier.fillMaxSize(), grey = locked)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.6f to Color.Transparent, 1f to Color.Black.copy(alpha = .6f))))
            if (n.from != null) n.part?.let { EpisodeChip(it, n.isCrossover) }
            if (stop.state == StopState.STARTED) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.u).background(Color.Black)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(stop.fraction.coerceIn(.04f, 1f)).background(accent))
            }
        }
        Box(Modifier.fillMaxSize().drawBehind {
            val (color, w) = when {
                stop.watched -> Color.White to 3.5f
                isNext || stop.state == StopState.STARTED -> accent to 4f
                else -> Color.White.copy(alpha = .4f) to 1.7f
            }
            drawRoundRect(color, cornerRadius = CornerRadius(6 * unit), style = Stroke(w * unit, pathEffect = if (locked) PathEffect.dashPathEffect(floatArrayOf(6 * unit, 5 * unit)) else null))
        })
        if (locked) Lock()
        if (stop.watched) Box(
            Modifier.align(Alignment.TopEnd).offset(14.u, (-14).u).size(32.u).background(Color.White, CircleShape).border(2.5f.u, Color.Black, CircleShape), contentAlignment = Alignment.Center
        ) { Tick(17.u, Color.Black, 3.4f.u) }
        if (isNext) Box(Modifier.align(Alignment.TopStart).offset(0.u, (-22).u).size(Road.TILE_W.u, 23.u).background(accent), contentAlignment = Alignment.Center) {
            DisplayText(if (stop.state == StopState.STARTED) tr("Continue") else tr("Up next"), 16, color = RoadColors.on(accent), spacing = .12f)
        }
    }
}

@Composable
private fun BoxScope.EpisodeChip(label: String, crossover: Boolean) {
    val ink = if (crossover) RoadColors.Ink else Color.White
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth().height((if (crossover) 52 else 32).u).background(if (crossover) Color.White else RoadColors.Ink.copy(alpha = .9f)),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (crossover) DisplayText(tr("Crossover"), 20, color = ink, spacing = .06f)
        DisplayText(label, 20, color = ink, spacing = .06f)
    }
}

@Composable
private fun BoxScope.Lock() {
    val k = with(LocalDensity.current) { 1.u.toPx() }
    Box(
        Modifier.align(Alignment.Center).size(50.u).background(RoadColors.Ink.copy(alpha = .8f), CircleShape).border(1.5f.u, Color.White.copy(alpha = .35f), CircleShape).drawBehind {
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
}

// ------------------------------------------------------------------ where the road ends

/** "2026-12-18" as a number of days, so two of them can be taken from each other. */
internal fun dayNumber(date: String): Int {
    val (y, m, d) = date.take(10).split('-').map(String::toInt)
    val year = if (m <= 2) y - 1 else y
    return 365 * year + year / 4 - year / 100 + year / 400 + (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d
}

@Composable
private fun Finale(f: FranchiseFinale, road: Road, out: Boolean = false) {
    val shape = RoundedCornerShape(6.u)
    val dark = Color(0xFF07130D)
    val long = f.title.length > 24 || !road.wide
    val who = f.introduces.firstOrNull()
    val days = remember(f.date) { runCatching { dayNumber(f.date) - dayNumber(CurrentDateProvider.todayIsoDate()) }.getOrNull() }
    Box(Modifier.width(road.width.u).clip(shape).background(dark)) {
        f.backdrop?.let { RoadImage(tmdbImage(it, "w1280"), Modifier.matchParentSize().graphicsLayer { alpha = .78f }, alignment = Alignment.TopCenter) }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to dark.copy(alpha = .1f), .45f to dark.copy(alpha = .35f), 1f to dark.copy(alpha = .9f))).dots(7.u))
        Box(Modifier.matchParentSize().border(1.dp, RoadColors.Doom.copy(alpha = .3f), shape))
        Column(Modifier.fillMaxWidth().padding(start = 18.u, end = 18.u, top = (if (f.backdrop != null && road.wide) 330 else 90).u, bottom = 40.u), horizontalAlignment = Alignment.CenterHorizontally) {
            DisplayText(if (out) tr("Out now") else tr("The road ends here"), 18, color = RoadColors.Doom, spacing = .26f)
            Spacer(Modifier.height(8.u))
            DisplayText(f.title, if (!road.wide) 54 else if (long) 80 else 124, line = .95f, align = TextAlign.Center, maxLines = 2)
            Spacer(Modifier.height(14.u))
            val day = f.date.split('-').let { if (it.size == 3) "${it[2]}.${it[1]}.${it[0]}" else f.date }
            val place = if (f.streaming) tr("Streaming {0}", day) else tr("In cinemas {0}", day)
            DisplayText(if (days != null && days > 0) tr("In {0} days", days) + " · " + place else place, 22, color = Color(0xFFC4C4C0), spacing = .1f)
            if (who != null) {
                who.image?.let {
                    Spacer(Modifier.height(24.u))
                    Box(Modifier.size(148.u).clip(CircleShape).border(3.u, RoadColors.Doom.copy(alpha = .6f), CircleShape)) { RoadImage(tmdbImage(it, "w300"), Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.4f)) }
                }
                Spacer(Modifier.height(10.u))
                DisplayText(who.name, 30, color = RoadColors.Doom)
                BodyText(who.actor, 15)
            }
        }
    }
}
