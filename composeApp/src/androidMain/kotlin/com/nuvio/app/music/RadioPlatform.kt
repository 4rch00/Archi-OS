package com.nuvio.app.music

import android.content.Context
import androidx.compose.material3.Text
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService
import com.nuvio.app.music.engine.data.model.Song
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/** What the radio needs from this device. */
internal object RadioPlatform {
    private var app: Context? = null
    fun start(context: Context) { app = context.applicationContext }
    private val store get() = app?.getSharedPreferences("archi_radio", Context.MODE_PRIVATE)
    fun load(key: String): String? = store?.getString(key, null)
    fun save(key: String, text: String) { store?.edit()?.putString(key, text)?.apply() }
    suspend fun fromAccount(key: String): String? = HomeCatalogSettingsSyncService.loadShared(key)
    suspend fun toAccount(key: String, text: String) { HomeCatalogSettingsSyncService.saveShared(key, text) }
}

internal fun RadioStation.asSong() = Song(
    videoId = "radio:$id", title = name, artist = about.ifEmpty { "Radio" }, thumbnailUrl = picture.ifEmpty { null }, localUri = url,
)

@Composable
internal fun RadioText(text: String, size: Int, color: Color, modifier: Modifier = Modifier, bold: Boolean = false, lines: Int = 1) =
    Text(text, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
internal fun RadioPicture(address: String, modifier: Modifier) = AsyncImage(model = address, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)

@Composable
internal fun RadioField(value: String, hint: String, modifier: Modifier, onChange: (String) -> Unit) =
    MusicTextField(label = "", value = value, placeholder = hint, onValueChange = onChange, modifier = modifier)
