package com.nuvio.tv.ui.screens.curio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.InterFamily

/** One hidden title: its key, its name and poster when Curio still knows them. */
internal data class HiddenTitleItem(val key: String, val name: String?, val poster: String?)

/**
 * The titles marked Not for me, lined up as posters in a card over Curio's settings. OK on a poster brings that title
 * back and the poster leaves the row, so a long list is a row to scroll, not a page of rows. Focus moves to the
 * neighbour of the poster that left; Back or Close shuts the card.
 */
@Composable
internal fun CurioHiddenTitlesCard(
    items: List<HiddenTitleItem>,
    onUnhide: (HiddenTitleItem) -> Unit,
    onClose: () -> Unit,
) {
    val closeFocus = remember { FocusRequester() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requesterFor(key: String) = requesters.getOrPut(key) { FocusRequester() }
    // The key focus should move to after a poster leaves; empty means the Close button.
    var pendingFocus by remember { mutableStateOf<String?>(null) }
    var lastBack by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        runCatching { items.firstOrNull()?.let { requesterFor(it.key).requestFocus() } ?: closeFocus.requestFocus() }
    }
    LaunchedEffect(pendingFocus) {
        val target = pendingFocus ?: return@LaunchedEffect
        pendingFocus = null
        withFrameNanos { }
        withFrameNanos { }
        runCatching { if (target.isEmpty()) closeFocus.requestFocus() else requesterFor(target).requestFocus() }
    }

    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(260, easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f))) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .width(780.dp)
                    .graphicsLayer {
                        alpha = enter.value
                        val s = 0.96f + 0.04f * enter.value
                        scaleX = s
                        scaleY = s
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1B1B1D))
                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 20.dp, vertical = 17.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(StudioAccent.copy(alpha = 0.26f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.VisibilityOff, null, tint = StudioInk, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.curio_settings_hidden_title),
                            color = StudioInk, fontFamily = InterFamily, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.01).em, maxLines = 1,
                        )
                        Text(
                            text = if (items.isEmpty()) {
                                stringResource(R.string.curio_settings_hidden_none)
                            } else {
                                pluralStringResource(R.plurals.curio_settings_hidden_card_count, items.size, items.size)
                            },
                            color = StudioInk3, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    StudioButton(
                        label = stringResource(R.string.curio_stats_rated_close),
                        onClick = onClose,
                        tone = StudioTone.Soft,
                        icon = Icons.Filled.Close,
                        iconSize = 14.dp,
                        focusRequester = closeFocus,
                        focusUp = closeFocus, focusLeft = closeFocus, focusRight = closeFocus,
                        focusDown = items.firstOrNull()?.let { requesterFor(it.key) } ?: closeFocus,
                    )
                }
                Spacer(Modifier.height(15.dp))
                if (items.isEmpty()) {
                    Text(
                        text = stringResource(R.string.curio_settings_hidden_empty_sub),
                        color = StudioInk3, fontFamily = InterFamily, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 34.dp),
                    )
                } else {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        // Room for the focused poster to grow without being cut off at the card's edge.
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    ) {
                        items(items, key = { it.key }) { item ->
                            HiddenPoster(
                                item = item,
                                focusRequester = requesterFor(item.key),
                                focusUp = closeFocus,
                                onClick = {
                                    val index = items.indexOfFirst { it.key == item.key }
                                    pendingFocus = items.getOrNull(index + 1)?.key ?: items.getOrNull(index - 1)?.key ?: ""
                                    lastBack = item.name
                                    onUnhide(item)
                                },
                            )
                        }
                    }
                    // What was just brought back, so the poster leaving the row is not a silent change.
                    Text(
                        text = lastBack?.let { stringResource(R.string.curio_settings_hidden_brought_back, it) }.orEmpty(),
                        color = StudioInk2, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp).height(16.dp),
                    )
                }
            }
        }
    }
}

/** One hidden poster with its name under it. Focus lifts it and shows what OK will do. */
@Composable
private fun HiddenPoster(
    item: HiddenTitleItem,
    focusRequester: FocusRequester,
    focusUp: FocusRequester,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(140), label = "hidden-poster")
    val shape = RoundedCornerShape(9.dp)
    Column(Modifier.width(124.dp)) {
        Box(
            Modifier
                .size(width = 124.dp, height = 186.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(shape)
                .background(Color.White.copy(alpha = 0.08f))
                .then(if (focused) Modifier.border(2.5.dp, Color.White, shape) else Modifier)
                .focusRequester(focusRequester)
                // Up from a poster goes to the Close button, and nothing else.
                .focusProperties { up = focusUp }
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (item.poster != null) {
                AsyncImage(model = item.poster, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                PosterFallback(item.name ?: "?", 24.sp, Modifier.fillMaxSize())
            }
            if (focused) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                        .padding(top = 22.dp, bottom = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Visibility, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            stringResource(R.string.curio_settings_hidden_unhide),
                            color = Color.White, fontFamily = InterFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        Text(
            text = item.name ?: stringResource(R.string.curio_settings_hidden_unknown_short),
            color = StudioInk, fontFamily = InterFamily, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp).height(15.dp),
        )
    }
}
