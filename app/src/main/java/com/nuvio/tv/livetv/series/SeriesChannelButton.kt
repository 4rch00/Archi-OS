package com.nuvio.tv.livetv.series

/** A detail page's "add to a 24/7 channel" button state (the card it opens lives in the extras). */
data class SeriesChannelButton(
    val on: Boolean,
    val pending: Boolean,
    val toggle: () -> Unit,
    val dialogVisible: Boolean = false,
    val openDialog: () -> Unit = {},
    val dismissDialog: () -> Unit = {}
)
