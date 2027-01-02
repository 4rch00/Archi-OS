package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.imageResource

/** One of the app's own PNG or WebP pictures, smooth also where it is drawn much smaller than it is. */
@Composable
internal fun sharpPainter(resource: DrawableResource): Painter {
    val image = imageResource(resource)
    return remember(image) { BitmapPainter(image, filterQuality = FilterQuality.Medium) }
}
