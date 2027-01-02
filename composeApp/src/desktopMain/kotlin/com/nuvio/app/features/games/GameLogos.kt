package com.nuvio.app.features.games

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The games' own logos, with Alucard in every one. The phones get the same pictures over the network. */
internal enum class GameLogo(val file: String, val title: String) {
    QUIZ("quiz", QuizPage.TITLE),
    MUSIC("musikquiz", "Musikquiz"),
    MOVIES("filmquiz", "Filmquiz"),
    CARDS("karte", CardPage.TITLE),
    STACK("stapel", "Archi stapelt hoch"),
    DICE("wuerfel", "Alucards Würfelbecher"),
    TOWN("stadt", "Stadt, Land, Alucard"),
    LIES("luegen", "Wer lügt, gewinnt"),
    SKETCH("kritzel", "Kritzel im Dunkeln"),
    NIGHT("vollmond", "Vollmond über Archidorf"),
    WORD("wort", "Ein Wort zu viel");

    val bytes: ByteArray? get() = runCatching { GameLogo::class.java.getResourceAsStream("/assets/games/$file.webp")?.use { it.readBytes() } }.getOrNull()

    /** Kept, so coming back to the games shows it at once. */
    @Volatile var picture: ImageBitmap? = null
        private set

    fun load(): ImageBitmap? = picture ?: bytes?.let { runCatching { decodePicture(it) }.getOrNull() }?.also { picture = it }

    /** The world of the game, for behind everything. Only the last few are kept: they are large. */
    fun world(): ImageBitmap? = synchronized(worlds) { worlds[this] } ?: runCatching {
        GameLogo::class.java.getResourceAsStream("/assets/games/welt_$file.webp")?.use { decodePicture(it.readBytes()) }
    }.getOrNull()?.also { picture ->
        synchronized(worlds) {
            worlds[this] = picture
            while (worlds.size > 3) worlds.remove(worlds.keys.first())
        }
    }

    private companion object {
        val worlds = LinkedHashMap<GameLogo, ImageBitmap>()
    }
}

@Composable
internal fun World(logo: GameLogo, modifier: Modifier = Modifier) {
    val picture by androidx.compose.runtime.produceState<ImageBitmap?>(null, logo) { value = withContext(Dispatchers.IO) { logo.world() } }
    picture?.let { Image(it, contentDescription = null, modifier = modifier, contentScale = androidx.compose.ui.layout.ContentScale.Crop, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) }
        ?: androidx.compose.foundation.layout.Spacer(modifier)
}

@Composable
internal fun Logo(logo: GameLogo, width: Int, modifier: Modifier = Modifier) {
    var picture by remember(logo) { mutableStateOf(logo.picture) }
    var missing by remember(logo) { mutableStateOf(false) }
    LaunchedEffect(logo) {
        if (picture == null) picture = withContext(Dispatchers.IO) { logo.load() }
        missing = picture == null
    }
    // The room is kept while the picture loads, so nothing jumps.
    val shape = modifier.width(width.dp).aspectRatio(960f / 560f)
    val shown = picture
    when {
        shown != null -> Image(shown, contentDescription = logo.title, modifier = shape, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
        missing -> ShowText(logo.title, width / 10, color = Gold, weight = androidx.compose.ui.text.font.FontWeight.Black)
        else -> androidx.compose.foundation.layout.Spacer(shape)
    }
}

/** The dumb picture of a player; the little sign it stands for until it is there. */
@Composable
internal fun FacePicture(face: String, size: Int, modifier: Modifier = Modifier) {
    val picture by androidx.compose.runtime.produceState(QuizFaces.ready(face), face) { value = QuizFaces.ready(face) ?: withContext(Dispatchers.IO) { QuizFaces.picture(face) } }
    androidx.compose.foundation.layout.Box(modifier.width(size.dp).aspectRatio(1f), contentAlignment = androidx.compose.ui.Alignment.Center) {
        picture?.let { Image(it, contentDescription = QuizFaces.title(face), modifier = Modifier.width(size.dp).aspectRatio(1f), filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) } ?: ShowText(face, (size * 0.6f).toInt())
    }
}

/** Picture and text side by side. */
@Composable
internal fun FaceText(face: String, text: String, size: Int, modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color = Light, weight: androidx.compose.ui.text.font.FontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) {
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
        FacePicture(face, size * 2)
        ShowText(text, size, color = color, weight = weight, lines = 1)
    }
}
