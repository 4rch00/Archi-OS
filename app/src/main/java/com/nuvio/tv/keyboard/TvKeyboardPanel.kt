package com.nuvio.tv.keyboard

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.remote.PhoneRemote
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.delay

/** One key: what it writes or does, how wide it is (1 = a letter). */
internal data class Key(val face: String, val width: Float = 1f, val does: Does = Does.TYPE)
internal enum class Does { TYPE, SHIFT, SIGNS, DELETE, CLEAR, LEFT, RIGHT, DONE }

internal object Keys {
    private fun letters(line: String) = line.map { Key(it.toString()) }

    fun rows(signs: Boolean, number: Boolean, address: Boolean, german: Boolean, done: String): List<List<Key>> {
        val end = Key(done, 2f, Does.DONE)
        if (number) return listOf(
            letters("123") + Key("⌫", 1.4f, Does.DELETE), letters("456") + Key("◀", 1.4f, Does.LEFT),
            letters("789") + Key("▶", 1.4f, Does.RIGHT), listOf(Key("."), Key("0"), Key(":"), end.copy(width = 1.4f))
        )
        val last = listOf(
            Key("⇧", 1.5f, Does.SHIFT), Key(if (signs) "abc" else "#+=", 1.5f, Does.SIGNS), Key(if (address) "/" else ","), Key(" ", 2.9f), Key("."),
            Key("◀", 1.3f, Does.LEFT), Key("▶", 1.3f, Does.RIGHT), end
        )
        if (signs) return listOf(letters("1234567890") + Key("⌫", 1.5f, Does.DELETE), letters("!\"§$%&/()=") + Key(tr("Clear"), 1.5f, Does.CLEAR), letters("?*+-_#'~^|\\"), letters("@€<>[]{}:;°"), last)
        val (a, b, c) = if (german) Triple("qwertzuiopü", "asdfghjklöä", "yxcvbnmß") else Triple("qwertyuiop", "asdfghjkl", "zxcvbnm")
        return listOf(
            letters("1234567890") + Key("⌫", 1.5f, Does.DELETE), letters(a), letters(b),
            letters(c) + (if (address) listOf("@", "-", "_", ":") else listOf("-", "'", "!", "?")).map { Key(it) } .take(if (german) 2 else 4) + Key(tr("Clear"), 1.5f, Does.CLEAR), last
        )
    }

    /** The key of another row that lies above or below the middle of this one. */
    fun below(from: List<Key>, at: Int, to: List<Key>): Int {
        fun total(r: List<Key>) = r.sumOf { it.width.toDouble() }
        val middle = (from.take(at).sumOf { it.width.toDouble() } + from[at].width / 2) / total(from)
        var x = 0.0
        to.forEachIndexed { i, k -> x += k.width / total(to); if (middle <= x) return i }
        return to.lastIndex
    }
}

@Composable
internal fun TvKeyboardPanel() {
    val field = TvKeyboard.field ?: return
    if (!TvKeyboard.open) return
    val activity = LocalActivity.current
    // A phone can write at once: its code stands next to the keys.
    LaunchedEffect(activity) {
        while (activity != null && PhoneRemote.address == null) { PhoneRemote.offer(activity); delay(1_500) }
    }
    Dialog(onDismissRequest = TvKeyboard::hide, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            window?.apply {
                setGravity(android.view.Gravity.BOTTOM)
                // The page behind stays readable, results come while you write.
                setDimAmount(0.25f)
                setWindowAnimations(0)
            }
        }
        Panel(field)
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun Panel(field: TvKeyboard.Field) {
    var shift by remember(field) { mutableStateOf(false) }
    var signs by remember(field) { mutableStateOf(false) }
    // -1: the text itself, where left and right go through the letters.
    var row by remember(field) { mutableIntStateOf(1) }
    var at by remember(field) { mutableIntStateOf(0) }
    val german = remember { java.util.Locale.getDefault().language == "de" || tr("Clear") != "Clear" }
    val done = when (field.action) { EditorInfo.IME_ACTION_SEARCH -> tr("Search"); EditorInfo.IME_ACTION_NEXT -> tr("Next"); else -> tr("Done") }
    val rows = remember(signs, field) { Keys.rows(signs, field.number, field.address, german, done) }
    // The phone writes into the same field, so what stands there is read again and again while this is open.
    var text by remember(field) { mutableStateOf(field.text()) }
    LaunchedEffect(field, TvKeyboard.edits) { while (true) { field.text().let { if (it != text) text = it }; delay(200) } }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { repeat(20) { if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect; delay(16) } }

    fun press(key: Key) {
        when (key.does) {
            Does.TYPE -> { field.type(if (shift) key.face.uppercase() else key.face); shift = false }
            Does.SHIFT -> shift = !shift
            Does.SIGNS -> { signs = !signs; shift = false }
            Does.DELETE -> field.delete()
            Does.CLEAR -> field.replace("")
            Does.LEFT -> field.move(-1)
            Does.RIGHT -> field.move(1)
            Does.DONE -> field.done()
        }
    }
    fun onKey(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE) {
            // On release, or the page behind would get the rest of the press and go back as well.
            if (event.action == KeyEvent.ACTION_UP) TvKeyboard.hide()
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (row == TEXT) when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { field.move(-1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { field.move(1); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { row = rows.lastIndex; return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A -> { row = 0; return true }
        }
        val line = rows[row.coerceIn(rows.indices)]
        val here = at.coerceIn(line.indices)
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> at = if (here == 0) line.lastIndex else here - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> at = if (here == line.lastIndex) 0 else here + 1
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                val to = row + if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                if (to in rows.indices) at = Keys.below(line, here, rows[to])
                row = if (to in rows.indices) to else TEXT
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A -> if (event.repeatCount == 0 || line[here].does in HELD) press(line[here])
            KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_BUTTON_X -> field.delete()
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (event.repeatCount == 0) field.done()
            KeyEvent.KEYCODE_MEDIA_REWIND -> field.move(-1)
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> field.move(1)
            KeyEvent.KEYCODE_MENU -> shift = !shift
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> return false
            else -> {
                // A real keyboard, or one on a remote.
                val sign = event.unicodeChar
                if (sign == 0 || event.isCtrlPressed) return false
                field.type(String(Character.toChars(sign)))
            }
        }
        return true
    }

    Row(
        Modifier.padding(bottom = 22.dp).focusRequester(focus).onPreviewKeyEvent { onKey(it.nativeKeyEvent) }.focusable(),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom
    ) {
        Column(
            Modifier.clip(SHAPE).background(PANEL).border(1.dp, LINE, SHAPE).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            val width = if (field.number) 240.dp else 500.dp
            val accent = NuvioTheme.colors.Secondary
            val (front, behind) = text
            fun shown(s: String) = if (field.secret) "•".repeat(s.length) else s.replace('\n', ' ')
            val inText = row == TEXT
            Row(
                Modifier.width(width).height(36.dp).clip(KEY).background(if (inText) PLAIN else SPECIAL).border(1.5.dp, if (inText) Color.White else Color.Transparent, KEY).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, Modifier.size(20.dp), tint = if (inText && front.isNotEmpty()) Color.White else SOFT.copy(alpha = 0.35f))
                Text(
                    // The end of a long text is what you are writing.
                    buildAnnotatedString { append(shown(front).takeLast(if (field.number) 14 else 36)); withStyle(SpanStyle(color = accent)) { append("|") }; append(shown(behind).take(if (field.number) 6 else 14)) },
                    style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.weight(1f)
                )
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = if (inText && behind.isNotEmpty()) Color.White else SOFT.copy(alpha = 0.35f))
            }
            rows.forEachIndexed { y, line ->
                val total = line.sumOf { it.width.toDouble() }.toFloat()
                Row(Modifier.width(width), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    line.forEachIndexed { x, key ->
                        val on = y == row && x == at.coerceIn(line.indices)
                        val lit = key.does == Does.SHIFT && shift
                        Box(
                            Modifier.weight(key.width / total).height(31.dp).clip(KEY)
                                .background(when { on -> Color.White; lit -> accent.copy(alpha = 0.45f); key.does == Does.TYPE -> PLAIN; else -> SPECIAL }),
                            contentAlignment = Alignment.Center
                        ) {
                            val sign = SIGNS[key.does]
                            if (sign != null) Icon(sign, null, Modifier.size(19.dp), tint = if (on) Color.Black else Color.White)
                            else Text(
                                when { key.face == " " -> tr("Space"); key.does == Does.TYPE && shift -> key.face.uppercase(); else -> key.face },
                                fontSize = if (key.face.length == 1) 16.sp else 13.sp, color = if (on) Color.Black else Color.White, maxLines = 1, textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
        PhoneBeside()
    }
}

/** The phone as the other way to write: its code, or that it is there. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun PhoneBeside() {
    val address = PhoneRemote.address ?: return
    Column(
        Modifier.width(150.dp).clip(SHAPE).background(PANEL).border(1.dp, LINE, SHAPE).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (PhoneRemote.connected) {
            Text(tr("Phone connected"), style = MaterialTheme.typography.labelLarge, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Text(tr("Write there or here."), fontSize = 12.sp, color = SOFT, textAlign = TextAlign.Center)
        } else {
            val code = remember(address) { runCatching { QrCodeGenerator.generate(address, 420, margin = 1) }.getOrNull() }
            if (code != null) Image(code.asImageBitmap(), contentDescription = null, modifier = Modifier.size(116.dp).clip(KEY))
            Text(tr("Type with the phone"), style = MaterialTheme.typography.labelMedium, color = Color.White, textAlign = TextAlign.Center)
            Text(tr("Scan with the camera and write. Only needed once."), fontSize = 11.sp, color = SOFT, textAlign = TextAlign.Center)
        }
    }
}

private const val TEXT = -1

/** Drawn, not written: some devices show these signs as coloured emojis. */
private val SIGNS = mapOf(
    Does.LEFT to Icons.AutoMirrored.Rounded.KeyboardArrowLeft, Does.RIGHT to Icons.AutoMirrored.Rounded.KeyboardArrowRight,
    Does.DELETE to Icons.AutoMirrored.Rounded.Backspace, Does.SHIFT to Icons.Rounded.KeyboardCapslock,
)
private val HELD = setOf(Does.DELETE, Does.LEFT, Does.RIGHT)
private val SHAPE = RoundedCornerShape(18.dp)
private val KEY = RoundedCornerShape(9.dp)
private val PANEL = Color(0xF2141417)
private val LINE = Color(0x1FFFFFFF)
private val PLAIN = Color(0x1AFFFFFF)
private val SPECIAL = Color(0x0FFFFFFF)
private val SOFT = Color(0xFFB4B4BC)
