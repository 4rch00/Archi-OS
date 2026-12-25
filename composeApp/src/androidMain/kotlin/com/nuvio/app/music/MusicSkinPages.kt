package com.nuvio.app.music

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull

/**
 * The sheet look a theme sets for the More sheets and the song menu: the sheet's colours, its shape and its scrim.
 * Only what the theme names is kept; the rest is Music's own.
 */
internal data class SkinSheetLook(
    val surface: SkinColor?,
    val rowSurface: SkinColor?,
    val ink: SkinColor?,
    val accent: SkinColor?,
    val corner: Float,
    val rowCorner: Float,
    val dim: Float?,
    val stroke: Float,
    val strokeColor: SkinColor?,
)

/** The menu look a theme sets for the large tiles at the top of the More sheet and the song menu. */
internal data class SkinMenuLook(
    val fill: SkinColor?,
    val activeFill: SkinColor?,
    val ink: SkinColor?,
    val labelColor: SkinColor?,
    val corner: Float,
    val stroke: Float,
    val strokeColor: SkinColor?,
    val columns: Int,
    val gap: Float,
)

/** The colours and shape the sheets draw with. [SheetChrome] built from Music's own values when no theme sets any. */
internal class SheetChrome(
    val surface: Color,
    val rowSurface: Color,
    val ink: Color,
    val accent: Color?,
    val corner: Dp,
    val rowCorner: Dp,
    val scrim: Float,
    val stroke: Dp,
    val strokeColor: Color,
)

/** The colours and shape of the menu tiles. Built from Music's own values when no theme sets any. */
internal class MenuChrome(
    val fill: Color?,
    val activeFill: Color?,
    val ink: Color,
    val labelColor: Color,
    val corner: Dp,
    val stroke: Dp,
    val strokeColor: Color,
    val columns: Int,
    val gap: Dp,
)

/**
 * Reads the pages a theme adds beyond its player: the mini player, the sheet look and the menu look. Forgiving like the
 * rest of the skin reader: an unknown key is left out and every number is held to a safe range. Nothing here runs code.
 */
internal object MusicSkinPages {
    /** The look's mini player: a layout of blocks read like a player's, with its own padding (12 dp when not set). */
    fun mini(element: JsonElement?): SkinPlayer? {
        val o = element as? JsonObject ?: return null
        val layout = MusicSkinParser.playerLayout(o) ?: return null
        return layout.copy(paddingDp = (skinPageNumber(o, "padding") ?: 12f).coerceIn(0f, 40f))
    }

    /** The sheet look: the surface, rows, ink, accent, corner and scrim of the More and song menus. */
    fun sheet(element: JsonElement?): SkinSheetLook? {
        val o = element as? JsonObject ?: return null
        return SkinSheetLook(
            surface = MusicSkinParser.color(skinPageText(o, "surface")),
            rowSurface = MusicSkinParser.color(skinPageText(o, "rowSurface")),
            ink = MusicSkinParser.color(skinPageText(o, "ink")),
            accent = MusicSkinParser.color(skinPageText(o, "accent")),
            corner = (skinPageNumber(o, "corner") ?: 34f).coerceIn(0f, 60f),
            rowCorner = (skinPageNumber(o, "rowCorner") ?: 18f).coerceIn(0f, 40f),
            dim = skinPageNumber(o, "dim")?.coerceIn(0f, 0.9f),
            stroke = (skinPageNumber(o, "stroke") ?: 0f).coerceIn(0f, 8f),
            strokeColor = MusicSkinParser.color(skinPageText(o, "strokeColor")),
        )
    }

    /** The menu look: the fill, active fill, ink, corner and columns of the More sheet's tiles. */
    fun menu(element: JsonElement?): SkinMenuLook? {
        val o = element as? JsonObject ?: return null
        return SkinMenuLook(
            fill = MusicSkinParser.color(skinPageFirstText(o, "fill")),
            activeFill = MusicSkinParser.color(skinPageText(o, "activeFill")),
            ink = MusicSkinParser.color(skinPageText(o, "ink")),
            labelColor = MusicSkinParser.color(skinPageText(o, "labelColor")),
            corner = (skinPageNumber(o, "corner") ?: 20f).coerceIn(0f, 40f),
            stroke = (skinPageNumber(o, "stroke") ?: 0f).coerceIn(0f, 8f),
            strokeColor = MusicSkinParser.color(skinPageText(o, "strokeColor")),
            columns = (skinPageNumber(o, "columns") ?: 2f).toInt().coerceIn(1, 3),
            gap = (skinPageNumber(o, "gap") ?: 10f).coerceIn(0f, 32f),
        )
    }
}

private fun skinPageText(o: JsonObject, name: String): String? =
    (o[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.takeIf { it.isNotBlank() }

/** The first colour of a list (`"fill": ["#..."]`), or the text itself when it is one. */
private fun skinPageFirstText(o: JsonObject, name: String): String? = when (val value = o[name]) {
    is JsonArray -> (value.firstOrNull() as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    else -> skinPageText(o, name)
}

private fun skinPageNumber(o: JsonObject, name: String): Float? =
    (o[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.let { it.floatOrNull ?: it.contentOrNull?.trim()?.toFloatOrNull() }
        ?.takeIf { it.isFinite() }

/**
 * A colour a sheet or menu names, drawn for the listener: a fixed one, the module's own tones, the accent, or the
 * module setting's choice. [default] when the theme names none.
 */
internal fun SkinColor?.chromeColor(skin: ActiveSkin?, default: Color): Color = when (this) {
    null -> default
    is SkinColor.Fixed -> Color(argb)
    SkinColor.Ink -> Color.White
    SkinColor.InkSoft -> Color.White.copy(alpha = 0.66f)
    SkinColor.Cover -> default
    SkinColor.Accent -> MusicPalette.accent
    is SkinColor.Setting -> {
        val chosen = skin?.values?.get(this.key)?.let { MusicSkinParser.hex(it) }
        if (chosen != null) Color(chosen) else this.fallback.chromeColor(skin, default)
    }
}

/** The sheet colours and shape in use: the theme's where it sets them, Music's own everywhere else. */
@Composable
internal fun rememberSheetChrome(): SheetChrome {
    val skin by MusicSkinHost.sheet.collectAsState()
    val look = skin?.module?.sheet
    return SheetChrome(
        surface = look?.surface.chromeColor(skin, NpColors.Sheet),
        rowSurface = look?.rowSurface.chromeColor(skin, Color.Transparent),
        ink = look?.ink.chromeColor(skin, Color.White),
        accent = look?.accent?.chromeColor(skin, MusicPalette.accent),
        corner = look?.corner?.dp ?: 34.dp,
        rowCorner = look?.rowCorner?.dp ?: musicCorner(18.dp),
        scrim = look?.dim ?: 0.55f,
        stroke = look?.stroke?.dp ?: 0.dp,
        strokeColor = look?.strokeColor.chromeColor(skin, Color.Transparent),
    )
}

/** The menu tile colours and shape in use: the theme's where it sets them, Music's own everywhere else. */
@Composable
internal fun rememberMenuChrome(): MenuChrome {
    val skin by MusicSkinHost.menu.collectAsState()
    val look = skin?.module?.menu
    return MenuChrome(
        fill = look?.fill?.chromeColor(skin, NpColors.Card),
        activeFill = look?.activeFill?.chromeColor(skin, NpColors.Pill),
        ink = look?.ink.chromeColor(skin, Color.White),
        labelColor = look?.labelColor.chromeColor(skin, Color.White),
        corner = look?.corner?.dp ?: musicCorner(20.dp),
        stroke = look?.stroke?.dp ?: 0.dp,
        strokeColor = look?.strokeColor.chromeColor(skin, Color.Transparent),
        columns = look?.columns ?: 2,
        gap = look?.gap?.dp ?: 10.dp,
    )
}

/** The theme whose mini player is in use, or null for Music's own mini player. */
@Composable
internal fun rememberSkinMini(): ActiveSkin? {
    val skin by MusicSkinHost.mini.collectAsState()
    return skin
}

/**
 * The theme's mini player, drawn in place of Music's own: its blocks in a row over the pill (or over its own background
 * layers when it names any). A tap on the bar opens the player, the same as Music's mini player.
 */
@Composable
internal fun MusicSkinMiniPlayer(
    skin: ActiveSkin,
    song: Song,
    playback: MusicPlayer.State,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mini = skin.module.mini ?: return
    val likedSongs by MusicLibrary.liked.collectAsState()
    val songColor = rememberSongColor(song.thumbnailUrl ?: song.title) ?: Color.White
    val env = SkinEnv(
        moduleId = skin.moduleId,
        values = skin.values,
        song = song,
        state = playback,
        artworkUrl = song.thumbnailUrl,
        songColor = songColor,
        accent = MusicPalette.accent,
        liked = MusicLibrary.isLiked(song.videoId, likedSongs),
        lyricsState = MusicLyricsViewModel.State.Idle,
        lyricsPositionMs = playback.positionMs,
        actions = SkinActions(
            onToggleLike = { MusicLibrary.toggleLike(song) },
            onOpenLyrics = onOpen,
            onQueue = onOpen,
            onMore = onOpen,
            onRadio = onOpen,
            onAdd = onOpen,
        ),
    )
    val shape = RoundedCornerShape(musicCorner(26.dp))
    Box(
        modifier
            .widthIn(max = MusicMiniPlayerMaxWidth)
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clip(shape)
            .background(if (mini.background.isEmpty()) Color(0xF5202024) else Color.Transparent)
            .clickable(onClick = onOpen)
    ) {
        if (mini.background.isNotEmpty()) {
            SkinBackdrop(
                moduleId = skin.moduleId,
                layers = mini.background,
                dim = mini.dim,
                coverUrl = song.thumbnailUrl,
                env = env,
                modifier = Modifier.matchParentSize(),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(mini.paddingDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            mini.blocks.forEach { block ->
                SkinBlockHost(
                    block = block,
                    env = env,
                    modifier = if (skinPageFillsRow(block)) Modifier.weight(1f) else Modifier,
                )
            }
        }
    }
}

/** The text-like blocks take the room a mini player has left, so a long title shortens rather than pushing the buttons out. */
private fun skinPageFillsRow(block: SkinBlock): Boolean = when (block) {
    is SkinBlock.Title, is SkinBlock.Artist, is SkinBlock.Album, is SkinBlock.Label,
    is SkinBlock.Column, is SkinBlock.Stack -> true
    else -> false
}
