package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinPagesTest {
    private val pagesLook = """
        {
          "id": "look-pages",
          "name": "Pages look",
          "mini": {
            "padding": 6,
            "background": {"type": "gradient", "colors": ["#990E1F3C", "#66103F79"]},
            "blocks": [
              {"type": "column", "gap": 0, "blocks": [{"type": "title", "size": 14}]},
              {"type": "button", "action": "like", "size": 34}
            ]
          },
          "sheet": {
            "surface": "#C40D1B33", "rowSurface": "#22FFFFFF", "ink": "#FFFFFF", "accent": "#F3B229",
            "corner": 30, "rowCorner": 18, "dim": 0.6, "stroke": 1, "strokeColor": "#40F3B229"
          },
          "menu": {
            "layout": "grid", "columns": 3, "fill": ["#B30C1B33"], "activeFill": "accent",
            "ink": "#FFFFFF", "corner": 22, "gap": 12
          }
        }
    """.trimIndent()

    @Test
    fun aMiniPlayerIsReadWithItsPaddingBackgroundAndBlocks() {
        val mini = checkNotNull(checkNotNull(MusicSkinParser.parse("look-pages", pagesLook)).mini)
        assertEquals(6f, mini.paddingDp, 0.001f)
        assertEquals(1, mini.background.size)
        assertEquals(2, mini.blocks.size)
        assertTrue(mini.blocks[0] is SkinBlock.Column)
        assertTrue(mini.blocks[1] is SkinBlock.Button)
    }

    @Test
    fun aMiniPlayerWithoutPaddingGetsTwelve() {
        val module = checkNotNull(
            MusicSkinParser.parse("mini-only", """{"id":"mini-only","mini":{"blocks":[{"type":"title","size":14}]}}""")
        )
        assertEquals(12f, checkNotNull(module.mini).paddingDp, 0.001f)
    }

    @Test
    fun aMiniPlayerWithNoBlockMusicKnowsIsLeftOut() {
        val module = MusicSkinParser.parse("mini-empty", """{"id":"mini-empty","mini":{"blocks":[{"type":"nothing"}]}}""")
        assertNull(module)
    }

    @Test
    fun aSheetLookSetsItsShapeScrimAndColours() {
        val sheet = checkNotNull(checkNotNull(MusicSkinParser.parse("look-pages", pagesLook)).sheet)
        assertEquals(30f, sheet.corner, 0.001f)
        assertEquals(18f, sheet.rowCorner, 0.001f)
        assertEquals(0.6f, checkNotNull(sheet.dim), 0.001f)
        assertEquals(1f, sheet.stroke, 0.001f)
        assertEquals(MusicSkinParser.hex("#F3B229"), (sheet.accent as SkinColor.Fixed).argb)
        assertEquals(MusicSkinParser.hex("#C40D1B33"), (sheet.surface as SkinColor.Fixed).argb)
    }

    @Test
    fun aMenuLookSetsTheTilesAndHoldsColumnsToThree() {
        val menu = checkNotNull(checkNotNull(MusicSkinParser.parse("look-pages", pagesLook)).menu)
        assertEquals(3, menu.columns)
        assertEquals(22f, menu.corner, 0.001f)
        assertEquals(12f, menu.gap, 0.001f)
        assertEquals(SkinColor.Accent, menu.activeFill)
        assertEquals(MusicSkinParser.hex("#B30C1B33"), (menu.fill as SkinColor.Fixed).argb)
    }

    @Test
    fun aMenuStyleOnThePlayerIsReadAndTooManyColumnsAreHeldToThree() {
        val module = checkNotNull(
            MusicSkinParser.parse(
                "player-menu",
                """{"id":"player-menu","player":{"blocks":[{"type":"space","size":4}],"menuStyle":{"columns":9,"corner":40}}}""",
            )
        )
        val menu = checkNotNull(module.menu)
        assertEquals(3, menu.columns)
        assertEquals(40f, menu.corner, 0.001f)
        assertEquals(10f, menu.gap, 0.001f)
    }

    @Test
    fun aLookWithoutTheseKeysLeavesMusicsOwnPagesAlone() {
        val module = checkNotNull(
            MusicSkinParser.parse("plain", """{"id":"plain","appBackground":[{"type":"color","color":"#101012"}]}""")
        )
        assertNull(module.mini)
        assertNull(module.sheet)
        assertNull(module.menu)
    }

    @Test
    fun aModuleWithOnlyASheetLookIsKept() {
        val module = MusicSkinParser.parse("sheet-only", """{"id":"sheet-only","sheet":{"surface":"#101012"}}""")
        assertNotNull(module)
        assertEquals(
            SkinColor.Fixed(0xFF101012.toInt()),
            checkNotNull(checkNotNull(module).sheet).surface,
        )
    }
}
