package com.nuvio.tv.livetv.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.tv.R
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.livetv.ui.LiveText
import com.nuvio.tv.ui.theme.NuvioTheme

/** One square to pick in [SportsChooser]. */
internal class SportsChoice(
    val key: String,
    val label: String,
    val icon: String = "",
    val logo: String? = null,
    val league: League? = null,
    /** What the page shows now, or a league that is switched on. */
    val on: Boolean = false,
    /** Stays open after OK, for what is only switched on and off. */
    val stays: Boolean = false,
    val onHold: (() -> Unit)? = null,
    val onPick: () -> Unit,
)

internal class SportsChoices(val title: String, val hint: String = "", val items: List<SportsChoice>)

/**
 * Everything there is to choose on the Sports page, in one place: which sport, which of your teams,
 * which leagues, and how it looks. Squares in rows of [COLUMNS], so anything is a few presses away
 * and not at the end of a long line of buttons.
 */
@Composable
internal fun SportsChooser(sections: List<SportsChoices>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    // The one that is on now, else the very first.
    val start = remember { sections.flatMap { it.items }.let { all -> (all.firstOrNull { it.on && !it.stays } ?: all.firstOrNull())?.key } }
    // Opens where that one is, or it could not take the highlight.
    val list = rememberLazyListState(remember {
        var line = 0
        sections.filter { it.items.isNotEmpty() }.forEach { section ->
            val at = section.items.indexOfFirst { it.key == start }
            if (at >= 0) return@remember if (line == 0 && at < 2 * COLUMNS) 0 else line + 1 + at / COLUMNS
            line += 1 + (section.items.size + COLUMNS - 1) / COLUMNS
        }
        0
    })
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.width(560.dp).fillMaxHeight().background(Color(0xF2131316)).padding(start = 28.dp, end = 28.dp, top = 26.dp)) {
                LiveText(tr("Choose"), size = 24.sp, weight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 4.dp, end = 4.dp, bottom = 28.dp)) {
                    sections.forEach { section -> choices(section, start, first) }
                }
            }
        }
    }
    LaunchedEffect(Unit) { requestSportsFocus(first) }
}

private const val COLUMNS = 3

private fun LazyListScope.choices(section: SportsChoices, start: String?, first: FocusRequester) {
    if (section.items.isEmpty()) return
    item(key = "title_" + section.title) {
        Column(Modifier.padding(top = 12.dp, bottom = 2.dp)) {
            LiveText(section.title, size = 15.sp, weight = FontWeight.Bold)
            if (section.hint.isNotEmpty()) LiveText(section.hint, size = 11.sp, color = SportsLook.Dim)
        }
    }
    section.items.chunked(COLUMNS).forEach { row ->
        item(key = section.title + row.first().key) {
            Row(Modifier.fillMaxWidth().focusGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { choice -> ChoiceTile(choice, Modifier.weight(1f).then(if (choice.key == start) Modifier.focusRequester(first) else Modifier)) }
                repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChoiceTile(choice: SportsChoice, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val filled = choice.on && !choice.stays
    Row(
        modifier.height(54.dp).clip(shape)
            .background(if (filled) Color.White else if (focused) SportsLook.CardRaised else Color.White.copy(alpha = 0.06f))
            .border(if (focused) NuvioTheme.focusRing.border(2.dp) else androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), shape)
            .onFocusChanged { focused = it.isFocused }
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onLongClick = choice.onHold, onClick = choice.onPick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val ink = if (filled) SportsLook.Ink else Color.White
        when {
            choice.logo != null -> SportsLogoImage(choice.logo, 24.dp, null)
            choice.league != null -> LeagueMark(choice.league, 24.dp)
            choice.icon.isNotEmpty() -> LiveText(choice.icon, size = 17.sp, color = ink)
        }
        LiveText(choice.label, Modifier.weight(1f), color = ink.copy(alpha = if (choice.stays && !choice.on) 0.55f else 1f), size = 12.sp, weight = FontWeight.SemiBold, maxLines = 2)
        if (choice.stays) Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(if (choice.on) Color(0xFF5FD79A) else Color.White.copy(alpha = 0.18f)))
    }
}
