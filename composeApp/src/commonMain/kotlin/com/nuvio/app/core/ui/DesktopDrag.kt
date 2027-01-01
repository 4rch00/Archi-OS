package com.nuvio.app.core.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier

/** On a PC rows can be pulled with the mouse; a finger does that by itself. Here so both apps share their pages. */
@Suppress("UNUSED_PARAMETER")
internal fun Modifier.nuvioDesktopDragScroll(state: ScrollableState): Modifier = this
