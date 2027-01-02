package com.nuvio.app.features.youtube

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService

/** What the radio needs from this device. */
internal object RadioPlatform {
    private val store = DesktopStorage.store("archi_radio")
    fun load(key: String): String? = store.getString(key)
    fun save(key: String, text: String) { store.putString(key, text) }
    suspend fun fromAccount(key: String): String? = HomeCatalogSettingsSyncService.loadShared(key)
    suspend fun toAccount(key: String, text: String) { HomeCatalogSettingsSyncService.saveShared(key, text) }
}

internal fun playRadio(station: RadioStation) = MusicPlaybackQueue.play(
    listOf(YouTubeVideoItem(
        videoId = "radio:" + station.id, title = station.name, author = station.about.ifEmpty { "Radio" }, thumbnailUrl = station.picture.ifEmpty { null },
        durationMs = 0L, isLive = true, kind = YouTubeItemKind.VIDEO, isMusic = true, localUrl = station.url,
    )), 0,
)

@Composable
internal fun RadioText(text: String, size: Int, color: Color, modifier: Modifier = Modifier, bold: Boolean = false, lines: Int = 1) =
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun RadioPicture(address: String, modifier: Modifier) = NuvioAsyncImage(model = address, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)

@Composable
internal fun RadioField(value: String, hint: String, modifier: Modifier, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, modifier, placeholder = { Text(hint) }, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
