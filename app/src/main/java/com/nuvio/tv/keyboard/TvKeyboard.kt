package com.nuvio.tv.keyboard

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.awaitCancellation

/**
 * The app's own keyboard. Every text field of the app writes through here, so the TV's keyboard (on a
 * Fire TV with a code of its own on it) never opens, and a phone can write at the same time.
 */
object TvKeyboard {
    /** The text field that is waiting for text. */
    internal class Field(val no: Int, private val link: InputConnection, info: EditorInfo) {
        private val kind = info.inputType and InputType.TYPE_MASK_CLASS
        private val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        val number = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE
        val secret = if (kind == InputType.TYPE_CLASS_NUMBER) variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else kind == InputType.TYPE_CLASS_TEXT && variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
        /** Addresses start small and need other keys close by. */
        val address = kind == InputType.TYPE_CLASS_TEXT && variation in listOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        private val lines = info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 && info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0

        private fun before() = link.getTextBeforeCursor(MAX, 0)?.toString().orEmpty()
        private fun after() = link.getTextAfterCursor(MAX, 0)?.toString().orEmpty()

        /** What stands in the field, in front of the cursor and behind it. */
        fun text(): Pair<String, String> = runCatching { before() to after() }.getOrDefault("" to "")

        private fun edit(change: InputConnection.() -> Unit) {
            runCatching {
                link.beginBatchEdit()
                try { link.finishComposingText(); link.change() } finally { link.endBatchEdit() }
            }
            edits++
        }

        fun type(text: String) = edit { commitText(text, 1) }

        fun delete() = edit {
            val text = before()
            when {
                !getSelectedText(0).isNullOrEmpty() -> commitText("", 1)
                // An emoji is two characters, half of one would be rubbish.
                text.isNotEmpty() -> deleteSurroundingText(if (text.length > 1 && text.last().isLowSurrogate()) 2 else 1, 0)
            }
        }

        /** The whole field becomes [text], in one go. */
        fun replace(text: String) = edit {
            if (!getSelectedText(0).isNullOrEmpty()) commitText("", 1)
            deleteSurroundingText(before().length, after().length)
            if (text.isNotEmpty()) commitText(text, 1)
        }

        fun move(by: Int) = edit {
            val at = before().length
            val to = (at + by).coerceIn(0, at + after().length)
            setSelection(to, to)
        }

        fun done() {
            if (lines) return type("\n")
            hide()
            runCatching { link.performEditorAction(if (action == EditorInfo.IME_ACTION_UNSPECIFIED || action == EditorInfo.IME_ACTION_NONE) EditorInfo.IME_ACTION_DONE else action) }
        }

        fun close() = runCatching { link.closeConnection() }

        private companion object { const val MAX = 4_000 }
    }

    private const val STORE = "tv_keyboard"
    private var count = 0

    internal var field by mutableStateOf<Field?>(null)
        private set
    internal var open by mutableStateOf(false)
        private set
    internal var edits by mutableIntStateOf(0)
        private set
    private var own by mutableStateOf<Boolean?>(null)

    /** Off: the TV's keyboard is used, for everybody who likes that one better. */
    fun isOwn(context: Context): Boolean = own ?: context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean("own", true).also { own = it }

    fun setOwn(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putBoolean("own", on).apply()
        own = on
        if (!on) hide()
    }

    internal fun show() { if (field != null) open = true }
    internal fun hide() { open = false }

    @OptIn(ExperimentalComposeUiApi::class)
    internal val interceptor = PlatformTextInputInterceptor { request, next ->
        if (own == false) next.startInputMethod(request)
        val info = EditorInfo()
        val link = request.createInputConnection(info)
        val mine = Field(++count, link, info)
        field = mine
        try {
            awaitCancellation()
        } finally {
            // The next field may already be there.
            if (field === mine) { field = null; open = false }
            mine.close()
        }
    }

    /** What the text fields call when somebody presses OK on them. */
    internal val controller = object : SoftwareKeyboardController {
        override fun show() = TvKeyboard.show()
        override fun hide() = TvKeyboard.hide()
    }
}

/** Around the whole app, once: its text fields use the app's keyboard. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvKeyboardHost(content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val controller = if (TvKeyboard.isOwn(context)) TvKeyboard.controller else LocalSoftwareKeyboardController.current
    InterceptPlatformTextInput(TvKeyboard.interceptor) {
        CompositionLocalProvider(LocalSoftwareKeyboardController provides controller, content = content)
        TvKeyboardPanel()
    }
}

/** A dialog like any other; only its text fields find the app's keyboard, which a window of its own would hide from them. */
@Composable
fun KeyboardDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    val own = TvKeyboard.isOwn(androidx.compose.ui.platform.LocalContext.current)
    androidx.compose.ui.window.Dialog(onDismissRequest, properties) {
        if (own) CompositionLocalProvider(LocalSoftwareKeyboardController provides TvKeyboard.controller, content = content) else content()
    }
}

/** A window of its own starts at full size and with the TV's own text size: this draws what is in it [scale] times as large. */
@Composable
fun WindowScale(scale: Float, content: @Composable () -> Unit) {
    val full = androidx.compose.ui.platform.LocalDensity.current
    val scaled = androidx.compose.runtime.remember(full, scale) { androidx.compose.ui.unit.Density(full.density * scale, full.fontScale.coerceAtMost(1.15f)) }
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides scaled, content = content)
}
