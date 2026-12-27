package com.nuvio.tv.livetv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.R
import com.nuvio.tv.livetv.model.LiveChannel
import kotlinx.coroutines.delay

/**
 * Moving one or several channels inside the list itself, the same in the channel list over the
 * picture and in the guide. In hand ([carrying]): Up / Down moves them, OK puts them down.
 * Choosing: OK ticks channels, Right asks what to do with them.
 */
@Stable
internal class ChannelArranger {
    enum class Result { NONE, MOVED, SAVE, CANCEL }

    var active by mutableStateOf(false)
        private set
    var list by mutableStateOf(emptyList<LiveChannel>())
        private set
    var picked by mutableStateOf(emptySet<String>())
        private set
    var carrying by mutableStateOf(false)
        private set
    var cursor by mutableIntStateOf(0)
        private set
    /** "What to do with the ticked channels" is open. */
    var asking by mutableStateOf(false)

    // OK counts from its press: the release of the press that opened this must not act.
    private var okDown = false

    /** The channel the highlight is on, to find it again when the list is redrawn. */
    val leadKey: String? get() = list.getOrNull(cursor)?.key

    fun start(channels: List<LiveChannel>, key: String, several: Boolean) {
        list = channels
        picked = setOf(key)
        cursor = channels.indexOfFirst { it.key == key }.coerceAtLeast(0)
        carrying = !several
        asking = false
        okDown = false
        active = true
    }

    /** Takes the ticked channels in hand: from now on they sit together. */
    fun carry() {
        asking = false
        if (picked.isEmpty()) picked = setOfNotNull(leadKey)
        carrying = true
        shift(0)
    }

    fun stop() {
        active = false
        carrying = false
        asking = false
        picked = emptySet()
    }

    private fun shift(delta: Int) {
        list = moveTogether(list, picked, delta)
        val rows = list.indices.filter { list[it].key in picked }
        cursor = (if (delta > 0) rows.lastOrNull() else rows.firstOrNull()) ?: cursor
    }

    private fun step(delta: Int) {
        if (carrying) shift(delta) else cursor = (cursor + delta).coerceIn(0, (list.size - 1).coerceAtLeast(0))
    }

    fun onKey(e: KeyEvent): Result {
        val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        val first = e.nativeKeyEvent.repeatCount == 0
        if (e.type == KeyEventType.KeyUp) {
            if (!isOk || !okDown) return Result.NONE
            okDown = false
            if (carrying) return Result.SAVE
            leadKey?.let { picked = if (it in picked) picked - it else picked + it }
            return Result.NONE
        }
        if (e.type != KeyEventType.KeyDown) return Result.NONE
        when {
            isOk -> { if (first) okDown = true; return Result.NONE }
            e.key == Key.Back -> return if (first) Result.CANCEL else Result.NONE
            e.key == Key.DirectionUp -> step(-1)
            e.key == Key.DirectionDown -> step(1)
            e.key == Key.PageUp || e.key == Key.ChannelUp -> step(-8)
            e.key == Key.PageDown || e.key == Key.ChannelDown -> step(8)
            e.key == Key.DirectionLeft && first -> step(-list.size)
            e.key == Key.DirectionRight && first -> if (carrying) step(list.size) else { asking = true; return Result.NONE }
            else -> return Result.NONE
        }
        return Result.MOVED
    }

    companion object {
        /** [list] with the [keys] together, [delta] places from where the first of them was. */
        fun moveTogether(list: List<LiveChannel>, keys: Set<String>, delta: Int): List<LiveChannel> {
            val (moved, rest) = list.partition { it.key in keys }
            if (moved.isEmpty()) return list
            val at = list.indexOfFirst { it.key in keys }
            val to = (at + delta).coerceIn(0, rest.size)
            return rest.subList(0, to) + moved + rest.subList(to, rest.size)
        }
    }
}

/** What the remote does right now, for the bottom of the list. */
@Composable
internal fun arrangerHint(arranger: ChannelArranger): String =
    if (arranger.carrying) stringResource(R.string.channel_bar_moving_hint)
    else stringResource(R.string.channel_bar_picking_hint, arranger.picked.size)

/** The ticked channels: move, star, unstar or hide them all. */
@Composable
internal fun ArrangerDialog(
    arranger: ChannelArranger,
    onFavorites: (channels: List<LiveChannel>, add: Boolean) -> Unit,
    onHide: (channels: List<LiveChannel>) -> Unit
) {
    if (!arranger.asking) return
    val first = remember { FocusRequester() }
    fun chosen(): List<LiveChannel> {
        val keys = arranger.picked.ifEmpty { setOfNotNull(arranger.leadKey) }
        arranger.asking = false
        return arranger.list.filter { it.key in keys }
    }
    LiveDialog(onDismiss = { arranger.asking = false }, width = 460.dp) {
        LiveText(stringResource(R.string.channel_bar_chosen, arranger.picked.size.coerceAtLeast(1)), size = 20.sp, weight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MenuItem(stringResource(R.string.channel_bar_move), Modifier.focusRequester(first)) { arranger.carry() }
            MenuItem(stringResource(R.string.channel_bar_star)) { onFavorites(chosen(), true) }
            MenuItem(stringResource(R.string.channel_bar_unstar)) { onFavorites(chosen(), false) }
            MenuItem(stringResource(R.string.channel_menu_hide_several)) { onHide(chosen()) }
            MenuItem(stringResource(R.string.action_close)) { arranger.asking = false }
        }
    }
    LaunchedEffect(Unit) { delay(60); runCatching { first.requestFocus() } }
}
