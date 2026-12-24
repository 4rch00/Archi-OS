package com.nuvio.app.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.music.engine.data.model.Song

/** What the player does when a block asks for one of its actions. Each is optional: a missing one does nothing. */
internal data class SkinActions(
    val onClose: () -> Unit = {},
    val onMore: () -> Unit = {},
    val onToggleLike: () -> Unit = {},
    val onQueue: () -> Unit = {},
    val onOpenLyrics: () -> Unit = {},
    val onRadio: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onSignalPath: () -> Unit = {},
)

/**
 * Everything a block needs to draw itself: which module it belongs to (for its picture files and settings), what is
 * playing, the song's colour and the actions it can start. One is made per frame of the player and passed down.
 */
internal data class SkinEnv(
    val moduleId: String,
    /** The module's settings values in use, key to value. */
    val values: Map<String, String>,
    val song: Song?,
    val state: MusicPlayer.State,
    val artworkUrl: String?,
    /** A colour taken from the cover, for `cover` coloured blocks. */
    val songColor: Color,
    val accent: Color,
    val liked: Boolean,
    val lyricsState: MusicLyricsViewModel.State,
    val lyricsPositionMs: Long,
    val actions: SkinActions,
) : SkinConditionSource {
    /** The built-in flags a condition can name, read from what the player is doing now. */
    override fun flag(flag: SkinFlag): Boolean = when (flag) {
        SkinFlag.Playing -> state.isPlaying
        SkinFlag.Paused -> !state.isPlaying
        SkinFlag.Liked -> liked
        SkinFlag.Shuffle -> state.shuffle
        SkinFlag.Repeat -> state.repeatMode != RepeatMode.OFF
        SkinFlag.RepeatOne -> state.repeatMode == RepeatMode.ONE
        SkinFlag.Lyrics -> (lyricsState as? MusicLyricsViewModel.State.Ready)?.lyrics?.lines?.isNotEmpty() == true
        SkinFlag.HasNext -> state.index >= 0 && state.index < state.queue.lastIndex
        SkinFlag.HasPrev -> state.index > 0
        SkinFlag.Lossless -> state.audioBitDepth != null
    }

    /** A module setting's value as the player holds it now. */
    override fun setting(key: String): String? = values[key]
}

/** The colour a block asked for, or [fallback] when it asked for none. */
internal fun SkinColor?.resolve(env: SkinEnv, fallback: Color): Color = when (this) {
    null -> fallback
    is SkinColor.Fixed -> Color(argb)
    SkinColor.Ink -> Color.White
    SkinColor.InkSoft -> Color.White.copy(alpha = 0.66f)
    SkinColor.Cover -> env.songColor
    SkinColor.Accent -> env.accent
    is SkinColor.Setting -> {
        val chosen = env.values[key]?.let { MusicSkinParser.hex(it) }
        if (chosen != null) Color(chosen) else this.fallback.resolve(env, fallback)
    }
}

/** True while the block should show: no condition, or its condition holds for the player and the module's settings now. */
internal fun SkinPlace.isVisible(env: SkinEnv): Boolean = condition?.holds(env) ?: true

/** Shifts, turns and fades a block as its [SkinPlace] says. */
internal fun Modifier.skinPlace(place: SkinPlace): Modifier = this
    .offset(place.x.dp, place.y.dp)
    .rotate(place.rotate)
    .alpha(place.opacity)

/**
 * Draws a list of blocks, one under another, each shown only while its condition holds. Containers call this to draw
 * their children; it is the one place that sends each block to its drawing function.
 */
@Composable
internal fun SkinBlocks(blocks: List<SkinBlock>, env: SkinEnv, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        blocks.forEach { block -> SkinBlockHost(block, env) }
    }
}

/**
 * Sends one block to the function that draws it, with the block's own motion added to its modifier. A block whose
 * condition does not hold draws nothing.
 */
@Composable
internal fun SkinBlockHost(block: SkinBlock, env: SkinEnv, modifier: Modifier = Modifier) {
    if (!block.place.isVisible(env)) return
    val moved = modifier.skinMotion(block.place.motion, env)
    when (block) {
        is SkinBlock.Title -> SkinTitleBlock(block, env, moved)
        is SkinBlock.Artist -> SkinArtistBlock(block, env, moved)
        is SkinBlock.Album -> SkinAlbumBlock(block, env, moved)
        is SkinBlock.Label -> SkinLabelBlock(block, env, moved)
        is SkinBlock.Cover -> SkinCoverBlock(block, env, moved)
        is SkinBlock.Image -> SkinImageBlock(block, env, moved)
        is SkinBlock.Space -> SkinSpaceBlock(block, moved)
        is SkinBlock.Row -> SkinRowBlock(block, env, moved)
        is SkinBlock.Column -> SkinColumnBlock(block, env, moved)
        is SkinBlock.Stack -> SkinStackBlock(block, env, moved)
        is SkinBlock.Scroll -> SkinScrollBlock(block, env, moved)
        is SkinBlock.Box -> SkinBoxBlock(block, env, moved)
        is SkinBlock.BottomBar -> SkinBottomBarBlock(block, env, moved)
        is SkinBlock.Controls -> SkinControlsBlock(block, env, moved)
        is SkinBlock.Button -> SkinButtonBlock(block, env, moved)
        is SkinBlock.Progress -> SkinProgressBlock(block, env, moved)
        is SkinBlock.Lyrics -> SkinLyricsBlock(block, env, moved)
        is SkinBlock.Queue -> SkinQueueBlock(block, env, moved)
        is SkinBlock.Visualizer -> SkinVisualizerBlock(block, env, moved)
        is SkinShaderBlock -> SkinShaderBlockContent(block, env, moved)
        // the blocks in MusicSkinExtraBlocks.kt; it reports false for anything else
        else -> if (!SkinMoreBlockHost(block, env, moved)) SkinExtraBlockHost(block, env, moved)
    }
}

/**
 * A module's player: its background layers, a dim, then its header and blocks laid out in a padded column. This is
 * the whole player page, so it fills what it is given.
 */
@Composable
internal fun SkinPlayerPage(skin: ActiveSkin, env: SkinEnv, modifier: Modifier = Modifier) {
    val player = skin.module.player ?: return
    Box(modifier.fillMaxSize()) {
        SkinBackdrop(
            moduleId = skin.moduleId,
            layers = player.background,
            dim = player.dim,
            coverUrl = env.artworkUrl,
            env = env,
            modifier = Modifier.fillMaxSize(),
        )
        val horizontal = when (player.align) {
            SkinAlign.Start -> Alignment.Start
            SkinAlign.Center -> Alignment.CenterHorizontally
            SkinAlign.End -> Alignment.End
        }
        val content: @Composable ColumnScope.() -> Unit = {
            player.header.forEach { SkinBlockHost(it, env) }
            player.blocks.forEach { child ->
                // a page that does not scroll as a whole: a grow space or a scroll box takes what is left, which
                // keeps the controls and the bar at the bottom of the screen instead of stacked under the cover
                when {
                    player.scroll -> SkinBlockHost(child, env)
                    child is SkinBlock.Space && child.grow -> {
                        if (child.place.isVisible(env)) Spacer(Modifier.weight(1f))
                    }
                    child is SkinBlock.Scroll && child.place.heightDp == null ->
                        SkinBlockHost(child, env, Modifier.weight(1f))
                    else -> SkinBlockHost(child, env)
                }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = player.paddingDp.dp)
                .then(if (player.scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
            horizontalAlignment = horizontal,
            content = content,
        )
    }
}
