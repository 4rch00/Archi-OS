package com.nuvio.app.features.player.seekpreview

internal actual fun openSeekPreviewFrameSource(
    url: String,
    headers: Map<String, String>,
): SeekPreviewFrameSource? = null

internal actual fun openSeekPreviewFeed(
    url: String,
    headers: Map<String, String>,
    onThumbnail: (positionMs: Long, bitmap: androidx.compose.ui.graphics.ImageBitmap?, error: String?) -> Unit,
): SeekPreviewFeed? = null
