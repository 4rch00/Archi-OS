package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinMoreBlocksTest {
    private fun obj(text: String): JsonObject = checkNotNull(Json.parseToJsonElement(text) as? JsonObject)

    /** The player's blocks for a module whose player holds the given block JSON (a comma-free list of blocks). */
    private fun blocksOf(blocks: String): List<SkinBlock> {
        val module = checkNotNull(
            MusicSkinParser.parse("m", """{"player":{"blocks":[$blocks]}}"""),
        )
        return checkNotNull(module.player).blocks
    }

    // ---- backgrounds ----

    @Test
    fun aBlurredCoverLayerIsACoverBlur() {
        val module = checkNotNull(
            MusicSkinParser.parse(
                "m",
                """{"player":{"background":[{"type":"blurredCover"},{"type":"ambient","blur":90,"dim":0.5}],"blocks":[{"type":"space","size":4}]}}""",
            ),
        )
        val layers = checkNotNull(module.player).background
        assertEquals(2, layers.size)
        assertTrue(layers[0] is SkinBackground.CoverBlur)
        val ambient = layers[1] as SkinBackground.CoverBlur
        assertEquals(90f, ambient.blurDp, 0.001f)
        assertEquals(0.5f, ambient.dim, 0.001f)
    }

    // ---- boxes ----

    @Test
    fun aRowBoxWrapsItsChildrenInOneRowWithTheBoxGap() {
        val box = blocksOf(
            """{"type":"box","direction":"row","gap":6,"blocks":[{"type":"space","size":4},{"type":"space","size":4}]}""",
        ).single() as SkinBlock.Box
        assertEquals(1, box.blocks.size)
        val row = box.blocks.single() as SkinBlock.Row
        assertEquals(2, row.blocks.size)
        assertEquals(6f, row.gapDp, 0.001f)
    }

    @Test
    fun aBoxWithoutARowDirectionKeepsItsChildren() {
        val box = blocksOf(
            """{"type":"box","blocks":[{"type":"space","size":4},{"type":"space","size":4}]}""",
        ).single() as SkinBlock.Box
        assertEquals(2, box.blocks.size)
    }

    @Test
    fun aNumericBoxGlassIsGlass() {
        assertTrue((blocksOf("""{"type":"box","glass":24,"blocks":[{"type":"space"}]}""").single() as SkinBlock.Box).glass)
        assertFalse((blocksOf("""{"type":"box","glass":0,"blocks":[{"type":"space"}]}""").single() as SkinBlock.Box).glass)
        assertTrue((blocksOf("""{"type":"box","glass":true,"blocks":[{"type":"space"}]}""").single() as SkinBlock.Box).glass)
    }

    @Test
    fun aBoxTargetFoldsOntoTheNameThePlayerAnswersTo() {
        val streamInfo = blocksOf("""{"type":"box","action":"streamInfo","blocks":[{"type":"space"}]}""").single() as SkinBlock.Box
        assertEquals("signalpath", streamInfo.action)
        val album = blocksOf("""{"type":"box","action":"Album","blocks":[{"type":"space"}]}""").single() as SkinBlock.Box
        assertEquals("album", album.action)
    }

    // ---- buttons and targets ----

    @Test
    fun buttonTargetAliasesAreFolded() {
        assertEquals("prev", SkinButtonTargets.canonical("previous"))
        assertEquals("more", SkinButtonTargets.canonical("menu"))
        assertEquals("playpause", SkinButtonTargets.canonical("playPause"))
        assertEquals("add", SkinButtonTargets.canonical("addToPlaylist"))
        assertEquals("more", SkinButtonTargets.canonical("songDetails"))
        assertEquals("artist", SkinButtonTargets.canonical(" Artist "))
        assertNull(SkinButtonTargets.canonical("  "))
        assertNull(SkinButtonTargets.canonical(null))
    }

    @Test
    fun aButtonNamingAPreviousTargetIsPrev() {
        val button = blocksOf("""{"type":"button","action":"previous"}""").single() as SkinBlock.Button
        assertEquals("prev", button.action)
    }

    // ---- progress, visualizer, time ----

    @Test
    fun aPillProgressIsTheThickestLineTheSkinCanDraw() {
        val progress = blocksOf("""{"type":"progress","style":"pill"}""").single() as SkinBlock.Progress
        assertEquals(SkinProgressStyle.Thick, progress.style)
    }

    @Test
    fun aWaveVisualizerIsALine() {
        val wave = blocksOf("""{"type":"visualizer","style":"wave"}""").single() as SkinBlock.Visualizer
        assertEquals("line", wave.style)
        val ring = blocksOf("""{"type":"visualizer","style":"ring"}""").single() as SkinBlock.Visualizer
        assertEquals("ring", ring.style)
    }

    @Test
    fun aTimeBlockReadsItsShowKey() {
        val length = blocksOf("""{"type":"time","show":"length"}""").single() as SkinTimeBlock
        assertEquals(SkinTimeKind.Duration, length.kind)
        val remaining = blocksOf("""{"type":"time","show":"remaining"}""").single() as SkinTimeBlock
        assertEquals(SkinTimeKind.Remaining, remaining.kind)
        val elapsed = blocksOf("""{"type":"time","show":"elapsed"}""").single() as SkinTimeBlock
        assertEquals(SkinTimeKind.Elapsed, elapsed.kind)
    }

    // ---- shaders ----

    @Test
    fun aShaderNamedAsAPathTakesItsUniformsBesideIt() {
        val shader = blocksOf(
            """{"type":"shader","shader":"shaders/sky.agsl","uniforms":{"react":1.0,"tIdx":2.0},"height":120}""",
        ).single() as SkinShaderBlock
        assertEquals("shaders/sky.agsl", shader.source.file)
        assertEquals(1f, shader.source.uniforms["react"] ?: -1f, 0.001f)
        assertEquals(2f, shader.source.uniforms["tIdx"] ?: -1f, 0.001f)
    }

    @Test
    fun aShaderWithoutAProgramIsLeftOut() {
        assertNull(parseSkinShaderBlock(obj("""{"type":"shader","height":120}"""), SkinPlace()))
    }

    // ---- path pictures ----

    @Test
    fun aPathBlockReadsItsDataViewBoxFillAndSize() {
        val path = blocksOf(
            """{"type":"path","d":"M0 0L24 24","viewBox":"0 0 32 16","fill":"#FFFFFFFF","size":9}""",
        ).single() as SkinPathBlock
        assertEquals("M0 0L24 24", path.pathData)
        assertEquals(32f, path.viewBoxWidth, 0.001f)
        assertEquals(16f, path.viewBoxHeight, 0.001f)
        assertEquals(9f, path.sizeDp, 0.001f)
        assertTrue(path.fill is SkinColor.Fixed)
    }

    @Test
    fun aPathBlockWithoutDataIsLeftOut() {
        assertNull(parseSkinPathBlock(obj("""{"type":"path","size":9}"""), SkinPlace()))
    }
}
