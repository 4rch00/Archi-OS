package com.nuvio.tv.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import kotlinx.coroutines.delay

/*
 * The mockup's Search page: the words you have typed on top, a grid of keys under them, and on the
 * right either your recent searches or what YouTube suggests for what you have typed. Pressing OK
 * on a suggestion, or on Search, runs the search and shows the results on the usual page. The TV's
 * own keyboard (with voice and typing from a phone) is one press away.
 */

private val KeyRows: List<List<Char>> = "abcdefghijklmnopqrstuvwxyz1234567890".toList().chunked(10)

@Composable
internal fun OtSearchPage(
    viewModel: YouTubeViewModel,
    suggestions: List<String>,
    onSearch: (String) -> Unit,
    onUseTvKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    val firstKey = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { firstKey.requestFocus() }
    }
    // Ask for suggestions once typing pauses, so a quick word does not make a request per letter.
    LaunchedEffect(query) {
        delay(if (query.isEmpty()) 0 else 220)
        viewModel.suggest(query)
    }

    Row(
        modifier.fillMaxSize().padding(top = 8.mpx),
        horizontalArrangement = Arrangement.spacedBy(48.mpx)
    ) {
        Column(Modifier.width(870.mpx)) {
            // What you have typed.
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(86.mpx)
                    .otDepth(CircleShape, false, elevation = 6.dp)
                    .clip(CircleShape)
                    .background(OtSoft)
                    .otRim(CircleShape)
                    .padding(horizontal = 30.mpx),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.mpx)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = OtInk2, modifier = Modifier.size(38.mpx))
                if (query.isEmpty()) {
                    Text(stringResource(R.string.onetube_search_hint), color = OtInk3, fontSize = 32.msp, maxLines = 1)
                } else {
                    Text(
                        query,
                        color = OtInk,
                        fontSize = 32.msp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )
                    Box(Modifier.width(3.mpx).height(40.mpx).background(OtInk))
                }
            }
            Spacer(Modifier.height(26.mpx))
            Column(verticalArrangement = Arrangement.spacedBy(10.mpx)) {
                KeyRows.forEachIndexed { rowIndex, row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.mpx)) {
                        row.forEachIndexed { colIndex, ch ->
                            OtKey(
                                label = ch.uppercaseChar().toString(),
                                width = 80.mpx,
                                modifier = if (rowIndex == 0 && colIndex == 0) Modifier.focusRequester(firstKey) else Modifier
                            ) { query += ch }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.mpx)) {
                    OtKey(label = stringResource(R.string.onetube_key_space), width = 170.mpx) { query += " " }
                    OtKey(icon = Icons.AutoMirrored.Filled.Backspace, width = 170.mpx) { query = query.dropLast(1) }
                    OtKey(label = stringResource(R.string.onetube_key_clear), width = 170.mpx) { query = "" }
                    OtKey(label = stringResource(R.string.onetube_search), width = 190.mpx, primary = true) {
                        if (query.isNotBlank()) onSearch(query.trim())
                    }
                }
            }
            Spacer(Modifier.height(22.mpx))
            Row(horizontalArrangement = Arrangement.spacedBy(14.mpx)) {
                OtChip(label = stringResource(R.string.onetube_use_tv_keyboard), selected = false, onClick = onUseTvKeyboard)
            }
        }
        // Recent searches, or suggestions for what is typed.
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(
                if (query.isBlank()) stringResource(R.string.onetube_recent_searches) else stringResource(R.string.onetube_suggestions),
                color = OtInk2,
                fontSize = 30.msp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 12.mpx)
            )
            if (suggestions.isEmpty()) {
                Text(
                    stringResource(if (query.isBlank()) R.string.onetube_no_recent_searches else R.string.onetube_no_suggestions),
                    color = OtInk3,
                    fontSize = 25.msp
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.mpx)) {
                    itemsIndexed(suggestions) { _, text ->
                        OtSuggestionRow(
                            text = text,
                            icon = if (query.isBlank()) Icons.Default.History else Icons.Default.Search
                        ) { onSearch(text) }
                    }
                    if (query.isBlank()) {
                        item {
                            Spacer(Modifier.height(10.mpx))
                            OtChip(
                                label = stringResource(R.string.onetube_clear_search_history),
                                selected = false,
                                onClick = { viewModel.clearSearchHistory() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OtKey(
    width: Dp,
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.mpx)
    Box(
        modifier
            .graphicsLayer { scaleX = if (focused) 1.06f else 1f; scaleY = if (focused) 1.06f else 1f }
            .width(width)
            .height(78.mpx)
            .otDepth(shape, focused)
            .clip(shape)
            .background(if (focused) OtFocusFill else if (primary) OtCur else OtSoft)
            .otRim(shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = if (focused) OtFocusInk else OtInk, modifier = Modifier.size(34.mpx))
        } else if (label != null) {
            Text(
                label,
                color = if (focused) OtFocusInk else OtInk,
                fontSize = if (label.length > 1) 24.msp else 28.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun OtSuggestionRow(text: String, icon: ImageVector, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.mpx)
    Row(
        Modifier
            .fillMaxWidth()
            .height(68.mpx)
            .otDepth(shape, focused)
            .clip(shape)
            .background(if (focused) OtFocusFill else OtSoft)
            .otRim(shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.mpx)
    ) {
        Icon(icon, contentDescription = null, tint = if (focused) OtFocusInk else OtInk3, modifier = Modifier.size(30.mpx))
        Text(
            text,
            color = if (focused) OtFocusInk else OtInk,
            fontSize = 26.msp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
