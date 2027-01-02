package com.nuvio.tv.music

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.music.bitchord.data.model.BrowseItem
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

@Composable
internal fun MusicSearchScreen(
    state: MusicSearchState,
    onQueryChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onTrackClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    onLoadMore: () -> Unit,
    moods: List<String> = emptyList(),
    voiceTrigger: Int = 0,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val playback by MusicPlayer.stableState.collectAsState()
    val playingId = playback.song?.videoId
    val isPlaying = playback.isPlaying
    val history by MusicSearchHistory.items.collectAsState()
    val phone by MusicSearchPhone.state.collectAsState()
    var phoneOpen by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }
    var voiceMessage by remember { mutableStateOf<String?>(null) }
    var listening by remember { mutableStateOf(false) }
    var dictating by remember { mutableStateOf(false) }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val firstKeyFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) { MusicSearchHistory.init(context) }

    val submit: (String) -> Unit = { query ->
        val q = query.trim()
        if (q.isNotEmpty()) {
            MusicSearchHistory.add(q)
            onSubmit(q)
        }
    }
    // Voice: the platform recognizer where the TV has one. Without it (some Fire TVs), the Voice button
    // opens a text field with the system keyboard, where the remote's mic button dictates.
    val noCatch = stringResource(R.string.music_search_voice_no_catch)
    val voiceFailed = stringResource(R.string.music_search_voice_failed)
    val micDenied = stringResource(R.string.music_search_voice_mic_denied)
    val dictateHint = stringResource(R.string.music_search_dictate_hint)
    val recognizer = remember(context) {
        if (android.speech.SpeechRecognizer.isRecognitionAvailable(context)) {
            runCatching { android.speech.SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull()
        } else {
            null
        }
    }
    val startListening: () -> Unit = {
        voiceMessage = null
        runCatching {
            recognizer?.cancel()
            recognizer?.startListening(
                android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                }
            )
            listening = true
        }.onFailure {
            listening = false
            voiceMessage = voiceFailed
        }
    }
    val micPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) startListening() else voiceMessage = micDenied }
    DisposableEffect(recognizer) {
        recognizer?.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
            override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
            override fun onError(error: Int) {
                listening = false
                voiceMessage = when (error) {
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                    android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> noCatch
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> micDenied
                    android.speech.SpeechRecognizer.ERROR_CLIENT -> null
                    else -> voiceFailed
                }
            }
            override fun onResults(results: android.os.Bundle?) {
                listening = false
                val heard = results
                    ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (heard.isNullOrBlank()) {
                    voiceMessage = noCatch
                } else {
                    onQueryChange(heard)
                    submit(heard)
                }
            }
        })
        onDispose {
            recognizer?.setRecognitionListener(null)
            runCatching { recognizer?.destroy() }
        }
    }
    androidx.activity.compose.BackHandler(enabled = dictating) {
        dictating = false
        keyboard?.hide()
        runCatching { firstKeyFocus.requestFocus() }
    }

    // Results follow the typing, as in the mockup: a short pause, then the full search.
    var lastSubmitted by remember { mutableStateOf(if (state.submitted) state.query else "") }
    LaunchedEffect(state.query) {
        val q = state.query.trim()
        if (q.length >= 2 && q != lastSubmitted) {
            delay(700)
            lastSubmitted = q
            submit(q)
        }
    }
    // Words typed on the phone arrive here.
    LaunchedEffect(phone.seq) {
        if (phoneOpen && phone.seq > 0) onQueryChange(phone.query)
    }
    DisposableEffect(phoneOpen) {
        if (phoneOpen) MusicSearchPhone.start(context)
        onDispose { MusicSearchPhone.stop() }
    }

    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    LaunchedEffect(nearEnd, state.rows.size) {
        if (nearEnd && state.submitted) onLoadMore()
    }

    var washSeed by remember { mutableStateOf<String?>("search") }
    StageWashEffect("search") { washSeed }
    val onWash: (String?) -> Unit = { washSeed = it ?: "search" }

    // The Voice button, and the mic key on the remote, start the same thing.
    val startVoice: () -> Unit = {
        voiceMessage = null
        if (listening) {
            runCatching { recognizer?.stopListening() }
        } else if (recognizer != null) {
            val granted = androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (granted) startListening()
            else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        } else {
            phoneOpen = false
            dictating = true
            voiceMessage = dictateHint
        }
    }
    // Arriving here from the mic key elsewhere in Music starts it straight away.
    LaunchedEffect(voiceTrigger) {
        if (voiceTrigger > 0) startVoice()
    }

    Row(
        modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                // Once the field is open, the keyboard's own dictation owns the mic key.
                if (!dictating && event.type == KeyEventType.KeyDown && isMusicVoiceKey(event.nativeKeyEvent.keyCode)) {
                    startVoice()
                    true
                } else {
                    false
                }
            }
            .padding(start = StageFrameX, end = StageFrameX, top = 14.mpx),
        horizontalArrangement = Arrangement.spacedBy(48.mpx)
    ) {
        // ---- left: what is typed, the phone and voice buttons, the on-screen keyboard ----
        Column(Modifier.width(900.mpx)) {
            // Where the next letter goes. What comes from elsewhere (the phone, the voice) puts it at the end.
            var cursor by remember { androidx.compose.runtime.mutableIntStateOf(state.query.length) }
            var written by remember { mutableStateOf(state.query) }
            LaunchedEffect(state.query) { if (written != state.query) { written = state.query; cursor = state.query.length } }
            fun write(front: String, behind: String) {
                written = front + behind
                cursor = front.length
                onQueryChange(written)
            }
            SearchQueryBox(
                query = state.query,
                cursor = cursor.coerceIn(0, state.query.length),
                listening = listening,
                dictating = dictating,
                onQueryChange = onQueryChange,
                onDictationDone = {
                    dictating = false
                    keyboard?.hide()
                    voiceMessage = null
                    submit(state.query)
                    runCatching { firstKeyFocus.requestFocus() }
                }
            )
            Spacer(Modifier.height(18.mpx))
            Row(horizontalArrangement = Arrangement.spacedBy(12.mpx)) {
                StageButton(
                    label = stringResource(R.string.music_search_use_phone),
                    icon = Icons.Default.PhoneAndroid,
                    primary = phoneOpen,
                    onClick = { phoneOpen = !phoneOpen }
                )
                StageButton(
                    label = stringResource(R.string.music_search_voice),
                    icon = Icons.Default.Mic,
                    primary = listening || dictating,
                    onClick = { startVoice() }
                )
            }
            voiceMessage?.let {
                Text(
                    text = it,
                    color = StageInk3,
                    fontSize = 24.msp,
                    modifier = Modifier.padding(top = 12.mpx)
                )
            }
            Spacer(Modifier.height(16.mpx))
            if (phoneOpen) {
                SearchPhonePanel(url = phone.url, error = phone.error, onBack = { phoneOpen = false })
            } else {
                SearchKeyboard(
                    numbers = numbers,
                    firstFocus = firstKeyFocus,
                    onKey = { ch -> write(state.query.take(cursor) + ch, state.query.drop(cursor)) },
                    onBackspace = { write(state.query.take(cursor).dropLast(1), state.query.drop(cursor)) },
                    onMove = { by -> cursor = (cursor + by).coerceIn(0, state.query.length) },
                    onClear = { write("", "") },
                    onToggleNumbers = { numbers = !numbers }
                )
            }
        }

        // ---- right: filters, then recent searches and moods, typeahead or the results ----
        Column(Modifier.weight(1f).fillMaxHeight()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 4.mpx, vertical = 6.mpx),
                horizontalArrangement = Arrangement.spacedBy(12.mpx),
                modifier = Modifier.padding(bottom = 10.mpx)
            ) {
                itemsIndexed(SearchFilter.entries.toList(), key = { _, filter -> "filter-${filter.name}" }) { _, filter ->
                    SearchChip(
                        label = filter.label,
                        selected = state.filter == filter,
                        onClick = { onFilterChange(filter) }
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.query.isBlank() -> SearchIdle(
                        history = history,
                        moods = moods,
                        onPick = { q ->
                            onQueryChange(q)
                            lastSubmitted = q
                            submit(q)
                        }
                    )
                    // Addon answers can arrive before YouTube's; show them instead of hiding the list.
                    state.loading && state.rows.isEmpty() -> MusicLoading(Modifier.fillMaxSize())
                    !state.submitted -> {
                        if (state.typeahead.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize().stageFadeMask(top = 10.mpx),
                                contentPadding = PaddingValues(bottom = 80.mpx),
                                verticalArrangement = Arrangement.spacedBy(2.mpx)
                            ) {
                                itemsIndexed(
                                    items = state.typeahead,
                                    key = { index, row -> searchKey(row, index) }
                                ) { _, row ->
                                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                                }
                            }
                        } else {
                            MusicLoading(Modifier.fillMaxSize())
                        }
                    }
                    state.error != null && state.rows.isEmpty() -> StageEmpty(
                        icon = Icons.Default.Refresh,
                        title = stringResource(R.string.music_error_something),
                        message = state.error,
                        actions = {
                            StageButton(
                                label = stringResource(R.string.music_p2_scan_again),
                                primary = true,
                                onClick = { submit(state.query) }
                            )
                        }
                    )
                    state.rows.isEmpty() -> StageEmpty(
                        icon = Icons.Default.Search,
                        title = stringResource(R.string.music_p2_no_results),
                        message = stringResource(R.string.music_search_no_match, state.query),
                        actions = {
                            StageButton(
                                label = stringResource(R.string.music_search_clear),
                                icon = Icons.Default.Close,
                                primary = true,
                                onClick = { onQueryChange("") }
                            )
                        }
                    )
                    else -> SearchResults(
                        state = state,
                        listState = listState,
                        playingId = playingId,
                        isPlaying = isPlaying,
                        onWash = onWash,
                        onFilterChange = onFilterChange,
                        onTrackClick = onTrackClick,
                        onBrowseClick = onBrowseClick
                    )
                }
            }
        }
    }
}

/** The typed words with a blinking accent caret, or a hint while nothing is typed. */
@Composable
private fun SearchQueryBox(
    query: String,
    cursor: Int,
    listening: Boolean,
    dictating: Boolean,
    onQueryChange: (String) -> Unit,
    onDictationDone: () -> Unit
) {
    val caret = androidx.compose.animation.core.rememberInfiniteTransition(label = "searchCaret")
    val alpha by caret.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.keyframes {
                durationMillis = 1000
                1f at 0
                0f at 500
            }
        ),
        label = "searchCaretAlpha"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .height(92.mpx)
            .clip(RoundedCornerShape(22.mpx))
            .background(StageCur)
            .padding(horizontal = 28.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.mpx)
    ) {
        Icon(Icons.Default.Search, contentDescription = null, tint = StageInk2, modifier = Modifier.size(40.mpx))
        if (dictating) {
            val focus = remember { FocusRequester() }
            val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            LaunchedEffect(Unit) {
                delay(150)
                runCatching { focus.requestFocus() }
                keyboard?.show()
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = StageInk,
                    fontSize = 40.msp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = MusicSans
                ),
                cursorBrush = SolidColor(MusicPalette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onDictationDone() }),
                modifier = Modifier.weight(1f).focusRequester(focus)
            )
        } else if (listening) {
            Text(
                text = stringResource(R.string.music_search_listening),
                color = MusicPalette.accent,
                fontSize = 40.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        } else if (query.isEmpty()) {
            Text(
                text = stringResource(R.string.music_p2_search_songs_albums_artists_and),
                color = StageInk3,
                fontSize = 40.msp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(query.take(cursor).takeLast(30), color = StageInk, fontSize = 40.msp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Box(
                    Modifier
                        .width(3.dp)
                        .height(44.mpx)
                        .background(MusicPalette.accent.copy(alpha = alpha))
                )
                Text(query.drop(cursor), color = StageInk, fontSize = 40.msp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Clip)
            }
        }
    }
}

private const val SEARCH_LETTER_ROWS = "qwertyuiop|asdfghjkl'|zxcvbnm.-&"
private const val SEARCH_NUMBER_ROWS = "1234567890|@#\$%*()+=/|!?:;\"_,.-&"

/** The on-screen keyboard: three rows of ten keys, then the 123 switch, Space, delete and Clear. */
@Composable
private fun SearchKeyboard(
    numbers: Boolean,
    firstFocus: FocusRequester,
    onKey: (String) -> Unit,
    onBackspace: () -> Unit,
    onMove: (Int) -> Unit,
    onClear: () -> Unit,
    onToggleNumbers: () -> Unit
) {
    val rows = (if (numbers) SEARCH_NUMBER_ROWS else SEARCH_LETTER_ROWS).split('|')
    Column(verticalArrangement = Arrangement.spacedBy(10.mpx)) {
        rows.forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.mpx)) {
                row.forEachIndexed { index, ch ->
                    SearchKey(
                        label = ch.toString(),
                        weight = 1f,
                        modifier = if (rowIndex == 0 && index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        onClick = { onKey(ch.toString()) }
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.mpx)) {
            SearchKey(label = if (numbers) "abc" else "123", weight = 1.7f, onClick = onToggleNumbers)
            SearchKey(label = stringResource(R.string.music_search_space), weight = 2.9f, onClick = { onKey(" ") })
            SearchKey(label = null, icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft, weight = 1.1f, onClick = { onMove(-1) })
            SearchKey(label = null, icon = Icons.AutoMirrored.Filled.KeyboardArrowRight, weight = 1.1f, onClick = { onMove(1) })
            SearchKey(label = null, icon = Icons.AutoMirrored.Filled.Backspace, weight = 1.7f, onClick = onBackspace)
            SearchKey(label = stringResource(R.string.music_search_clear), weight = 2.1f, onClick = onClear)
        }
    }
}

@Composable
private fun RowScope.SearchKey(
    label: String?,
    weight: Float,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, tween(120), label = "searchKeyScale")
    Box(
        modifier
            .weight(weight)
            .height(76.mpx)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .stageRaised(focused, RoundedCornerShape(16.mpx))
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val ink = if (focused) StageFocusInk else StageInk
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(36.mpx))
        } else {
            Text(
                text = label.orEmpty(),
                color = ink,
                fontSize = 32.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/** Shown in place of the keyboard: a code to scan, then type on the phone and it appears here. */
@Composable
private fun SearchPhonePanel(url: String?, error: String?, onBack: () -> Unit) {
    val qr = remember(url) {
        url?.let {
            runCatching {
                com.nuvio.tv.core.qr.QrCodeGenerator.generate(it, 480, margin = 1).asImageBitmap()
            }.getOrNull()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.mpx))
            .background(Color(0x14FFFFFF))
            .padding(28.mpx),
        horizontalArrangement = Arrangement.spacedBy(34.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (qr != null) {
            Image(
                bitmap = qr,
                contentDescription = stringResource(R.string.music_search_use_phone),
                modifier = Modifier
                    .size(300.mpx)
                    .clip(RoundedCornerShape(18.mpx))
                    .background(Color.White)
                    .padding(10.mpx)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.mpx)) {
            Text(
                text = error ?: stringResource(R.string.music_search_phone_help),
                color = if (error != null) MusicPalette.error else StageInk2,
                fontSize = 27.msp
            )
            if (url != null) {
                Text(text = url, color = StageInk3, fontSize = 22.msp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            StageButton(
                label = stringResource(R.string.music_search_phone_back),
                icon = Icons.Default.Keyboard,
                onClick = onBack
            )
        }
    }
}

@Composable
private fun SearchChip(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .height(56.mpx)
            .stageRaised(focused, RoundedCornerShape(50), strong = selected)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.mpx),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 25.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** Before anything is typed: the searches you ran lately and a few moods to try. */
@Composable
private fun SearchIdle(
    history: List<String>,
    moods: List<String>,
    onPick: (String) -> Unit
) {
    if (history.isEmpty() && moods.isEmpty()) {
        StageEmpty(
            icon = Icons.Default.Search,
            title = stringResource(R.string.music_p2_search_music),
            message = stringResource(R.string.music_p2_find_a_song_an_album)
        )
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().stageFadeMask(top = 10.mpx),
        contentPadding = PaddingValues(bottom = 80.mpx)
    ) {
        if (history.isNotEmpty()) {
            item(key = "recent-title") {
                Text(
                    text = stringResource(R.string.music_search_recent),
                    color = StageInk,
                    fontFamily = MusicDisplay,
                    fontSize = 30.msp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.mpx, top = 12.mpx, bottom = 10.mpx)
                )
            }
            itemsIndexed(history, key = { index, text -> "recent-$index-$text" }) { _, text ->
                SearchRecentRow(text = text, onClick = { onPick(text) })
            }
        }
        if (moods.isNotEmpty()) {
            item(key = "mood-title") {
                Text(
                    text = stringResource(R.string.music_search_try_mood),
                    color = StageInk,
                    fontFamily = MusicDisplay,
                    fontSize = 30.msp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.mpx, top = 26.mpx, bottom = 10.mpx)
                )
            }
            itemsIndexed(moods.chunked(2), key = { index, _ -> "mood-row-$index" }) { _, pair ->
                Row(
                    Modifier.padding(bottom = 12.mpx),
                    horizontalArrangement = Arrangement.spacedBy(12.mpx)
                ) {
                    pair.forEach { mood ->
                        SearchChip(label = mood, selected = false, onClick = { onPick(mood.lowercase()) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRecentRow(text: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(72.mpx)
            .clip(RoundedCornerShape(16.mpx))
            .background(if (focused) Color.White else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 18.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        Icon(
            Icons.Default.History,
            contentDescription = null,
            tint = if (focused) StageFocusInk else StageInk2,
            modifier = Modifier.size(34.mpx)
        )
        Text(
            text = text,
            color = if (focused) StageFocusInk else StageInk,
            fontSize = 28.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The finished search: the best match, then songs, videos, albums, artists and playlists. */
@Composable
private fun SearchResults(
    state: MusicSearchState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    playingId: String?,
    isPlaying: Boolean,
    onWash: (String?) -> Unit,
    onFilterChange: (SearchFilter) -> Unit,
    onTrackClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().stageFadeMask(top = 10.mpx),
        contentPadding = PaddingValues(bottom = 80.mpx),
        verticalArrangement = Arrangement.spacedBy(2.mpx)
    ) {
        if (state.filter == SearchFilter.ALL) {
            state.topResult?.let { top ->
                item(key = "search-top") {
                    SearchTopResult(
                        row = top,
                        onWash = onWash,
                        onTrackClick = onTrackClick,
                        onBrowseClick = onBrowseClick
                    )
                }
            }
            if (state.songResults.isNotEmpty()) {
                item(key = "search-songs-header") {
                    SearchSectionHeader(stringResource(R.string.music_search_songs)) {
                        onFilterChange(SearchFilter.SONGS)
                    }
                }
                itemsIndexed(
                    items = state.songResults.take(5),
                    key = { index, row -> searchKey(row, index) }
                ) { _, row ->
                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                }
            }
            if (state.videoResults.isNotEmpty()) {
                item(key = "search-videos-header") {
                    SearchSectionHeader(stringResource(R.string.music_search_videos)) {
                        onFilterChange(SearchFilter.VIDEOS)
                    }
                }
                itemsIndexed(
                    items = state.videoResults.take(5),
                    key = { index, row -> searchKey(row, index) }
                ) { _, row ->
                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                }
            }
            if (state.albumResults.isNotEmpty()) {
                item(key = "search-albums-header") {
                    SearchSectionHeader(stringResource(R.string.music_navidrome_albums)) {
                        onFilterChange(SearchFilter.ALBUMS)
                    }
                }
                itemsIndexed(
                    items = state.albumResults.take(5),
                    key = { index, row -> searchKey(row, index) }
                ) { _, row ->
                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                }
            }
            if (state.artistResults.isNotEmpty()) {
                item(key = "search-artists-header") {
                    SearchSectionHeader(stringResource(R.string.music_search_artists)) {
                        onFilterChange(SearchFilter.ARTISTS)
                    }
                }
                itemsIndexed(
                    items = state.artistResults.take(5),
                    key = { index, row -> searchKey(row, index) }
                ) { _, row ->
                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                }
            }
            if (state.playlistResults.isNotEmpty()) {
                item(key = "search-playlists-header") {
                    SearchSectionHeader(stringResource(R.string.music_section_playlists)) {
                        onFilterChange(SearchFilter.PLAYLISTS)
                    }
                }
                itemsIndexed(
                    items = state.playlistResults.take(5),
                    key = { index, row -> searchKey(row, index) }
                ) { _, row ->
                    SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
                }
            }
        } else {
            itemsIndexed(
                items = state.rows,
                key = { index, row -> searchKey(row, index) }
            ) { _, row ->
                SearchResultRow(row, playingId, isPlaying, onWash, onTrackClick, onBrowseClick)
            }
        }
        if (state.loadingMore) {
            item(key = "search-loading-more") {
                Box(
                    Modifier.fillMaxWidth().padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = MusicPalette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
    }
}

private fun searchKey(row: SearchResult, index: Int): String = when (row) {
    is SearchResult.TopTrack -> "t:${row.song.videoId}#$index"
    is SearchResult.Track -> "t:${row.song.videoId}#$index"
    is SearchResult.Browse -> "b:${row.item.browseId}#$index"
}

/** One result line: a song plays, anything else opens. */
@Composable
private fun SearchResultRow(
    row: SearchResult,
    playingId: String?,
    isPlaying: Boolean,
    onWash: (String?) -> Unit,
    onTrackClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit
) {
    when (row) {
        is SearchResult.TopTrack -> SearchSongRow(row.song, playingId, isPlaying, onWash, onTrackClick)
        is SearchResult.Track -> SearchSongRow(row.song, playingId, isPlaying, onWash, onTrackClick)
        is SearchResult.Browse -> StageTrackRow(
            title = row.item.title,
            artist = row.item.subtitle,
            artUrl = row.item.thumbnailUrl,
            right = null,
            menuItem = row.item.toShelfItem(),
            onFocus = { onWash(row.item.thumbnailUrl) },
            onClick = { onBrowseClick(row.item) }
        )
    }
}

@Composable
private fun SearchSongRow(
    song: Song,
    playingId: String?,
    isPlaying: Boolean,
    onWash: (String?) -> Unit,
    onTrackClick: (Song) -> Unit
) {
    StageTrackRow(
        title = song.title,
        artist = song.artist,
        artUrl = song.thumbnailUrl,
        right = song.durationText,
        playing = isPlaying && playingId == song.videoId,
        menuSong = song,
        onFocus = { onWash(song.thumbnailUrl) },
        onClick = { onTrackClick(song) }
    )
}

/** The best match: a big card with its cover, name and what pressing OK does. */
@Composable
private fun SearchTopResult(
    row: SearchResult,
    onWash: (String?) -> Unit,
    onTrackClick: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit
) {
    val song = when (row) {
        is SearchResult.TopTrack -> row.song
        is SearchResult.Track -> row.song
        is SearchResult.Browse -> null
    }
    val browse = (row as? SearchResult.Browse)?.item
    val title = song?.title ?: browse?.title ?: return
    val subtitle = (song?.artist ?: browse?.subtitle.orEmpty()).withoutChannelHandles()
    val artwork = song?.thumbnailUrl ?: browse?.thumbnailUrl
    val action: () -> Unit = {
        when (row) {
            is SearchResult.TopTrack -> onTrackClick(row.song)
            is SearchResult.Track -> onTrackClick(row.song)
            is SearchResult.Browse -> onBrowseClick(row.item)
        }
    }
    var focused by remember { mutableStateOf(false) }
    val selfFocus = remember { FocusRequester() }
    val menuHost = LocalStageCardMenu.current
    val onHold: (() -> Unit)? = if (menuHost != null) {
        {
            menuHost(
                StageCardMenuRequest(
                    title = title,
                    subtitle = subtitle,
                    shelfItem = browse?.toShelfItem(),
                    song = song,
                    onOpen = action,
                    restoreFocus = { runCatching { selfFocus.requestFocus() } }
                )
            )
        }
    } else {
        null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.mpx)
            .clip(RoundedCornerShape(22.mpx))
            .background(if (focused) Color.White else StageSoft)
            .focusRequester(selfFocus)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onWash(artwork)
            }
            .musicHoldOk(onHold, onClick = action)
            .padding(20.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(28.mpx)
    ) {
        MusicArtwork(
            url = artwork,
            modifier = Modifier.size(200.mpx),
            cornerRadius = 16.mpx,
            iconSize = 64.mpx,
            artworkPx = 600
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.music_search_top_result),
                color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk3,
                fontSize = 22.msp,
                letterSpacing = 2.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.mpx))
            Text(
                text = title,
                color = if (focused) StageFocusInk else StageInk,
                fontFamily = MusicDisplay,
                fontSize = 46.msp,
                lineHeight = 50.msp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(6.mpx))
                Text(
                    text = subtitle,
                    color = if (focused) StageFocusInk.copy(alpha = 0.64f) else StageInk2,
                    fontSize = 28.msp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(14.mpx))
            Text(
                text = if (song != null) stringResource(R.string.music_play) else stringResource(R.string.music_p2_open),
                color = if (focused) StageFocusInk else StageInk,
                fontSize = 26.msp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    onShowAll: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.mpx, top = 22.mpx, bottom = 8.mpx),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = StageInk,
            fontFamily = MusicDisplay,
            fontSize = 34.msp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        Box(
            Modifier
                .stageRaised(focused, RoundedCornerShape(50))
                .onFocusChanged { focused = it.isFocused }
                .clickable(onClick = onShowAll)
                .padding(horizontal = 26.mpx, vertical = 10.mpx)
        ) {
            Text(
                text = stringResource(R.string.music_search_show_all),
                color = if (focused) StageFocusInk else StageInk,
                fontSize = 24.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

/** The microphone button on a TV remote arrives as one of these keys, depending on the remote. */
internal fun isMusicVoiceKey(keyCode: Int): Boolean =
    keyCode == android.view.KeyEvent.KEYCODE_SEARCH ||
        keyCode == android.view.KeyEvent.KEYCODE_VOICE_ASSIST ||
        keyCode == android.view.KeyEvent.KEYCODE_ASSIST
