package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinThemeTest {
    private fun skinOf(json: String): SkinModule = checkNotNull(MusicSkinParser.parse("test-theme", json)) { "no skin" }

    @Test
    fun theThemeObjectIsRead() {
        val skin = skinOf(
            """
            {
              "name": "Test",
              "theme": {
                "corners": "square",
                "outline": 2,
                "colors": { "ink": "#FF7ADFA0", "press": "#FFDFF7E8" },
                "press": { "style": "flicker", "when": "tap" },
                "motion": { "style": "glitch", "fps": 12, "when": "key" },
                "blur": "false",
                "coverTint": false,
                "topBar": "hidden",
                "dropdown": { "style": "outlined", "chevron": "[v]", "chevronOpen": "[^]" },
                "lyrics": { "style": "terminal" },
                "queue": "tree",
                "detailLayout": "Compact"
              },
              "player": { "blocks": [ { "type": "title" } ] }
            }
            """.trimIndent(),
        )
        val theme = skin.theme
        assertTrue(theme.isSet)
        assertEquals(SkinCorners.Square, theme.corners)
        assertEquals(2f, theme.outlineDp, 0f)
        assertEquals(SkinColor.Fixed(0xFF7ADFA0.toInt()), theme.colors.ink)
        assertEquals(SkinColor.Fixed(0xFFDFF7E8.toInt()), theme.colors.press)
        assertNull(theme.colors.accent)
        assertEquals(SkinPressStyle.Flicker, theme.press.style)
        assertEquals("tap", theme.press.condition?.key)
        assertEquals(SkinMotionStyle.Glitch, theme.motion.style)
        assertEquals(12, theme.motion.fps)
        assertEquals("key", theme.motion.condition?.key)
        assertFalse(theme.blur)
        assertFalse(theme.coverTint)
        assertTrue(theme.topBarHidden)
        assertTrue(theme.dropdown.outlined)
        assertEquals("[v]", theme.dropdown.chevron)
        assertEquals("[^]", theme.dropdown.chevronOpen)
        assertEquals("terminal", theme.lyricsStyle)
        assertEquals("tree", theme.queueStyle)
        assertEquals("compact", theme.detailLayout)
    }

    @Test
    fun wordFormsOfTheThemeAreRead() {
        val skin = skinOf("""{"theme": {"motion": "flicker", "press": "flicker", "dropdown": "outlined", "tint": false}}""")
        assertEquals(SkinMotionStyle.Flicker, skin.theme.motion.style)
        assertNull(skin.theme.motion.fps)
        assertEquals(SkinPressStyle.Flicker, skin.theme.press.style)
        assertTrue(skin.theme.dropdown.outlined)
        assertFalse(skin.theme.coverTint)
    }

    @Test
    fun aModuleWithOnlyAThemeIsNotEmpty() {
        val skin = checkNotNull(MusicSkinParser.parse("theme-only", """{"theme": {"corners": "square"}}"""))
        assertEquals(SkinCorners.Square, skin.theme.corners)
        assertNull(skin.player)
    }

    @Test
    fun aModuleWithoutAThemeSetsNothing() {
        val skin = skinOf("""{"player": {"blocks": [ { "type": "title" } ]}}""")
        assertFalse(skin.theme.isSet)
        assertEquals(SkinTheme(), skin.theme)
        assertEquals(SkinCorners.Default, skin.theme.corners)
        assertTrue(skin.theme.blur)
        assertTrue(skin.theme.coverTint)
    }

    @Test
    fun stylesResolveTypeThenClassesThenTheBlock() {
        val skin = skinOf(
            """
            {
              "player": {
                "styles": {
                  "title": { "size": 30, "weight": "black", "x": 4 },
                  ".glow": { "color": "#FFFF0000", "size": 18, "type": "artist" },
                  ".sink": { "y": 16, "size": 12 }
                },
                "blocks": [
                  { "type": "title", "class": "glow sink", "size": 10 },
                  { "type": "title", "class": "sink" },
                  { "type": "text", "text": "hi", "class": "glow" },
                  { "type": "row", "class": "sink", "blocks": [ { "type": "title" } ] }
                ]
              }
            }
            """.trimIndent(),
        )
        val blocks = skin.player!!.blocks

        // the block's own size beats both classes and the type's rule; the type's weight and x come through
        val first = blocks[0] as SkinBlock.Title
        assertEquals(10f, first.text.sizeSp ?: -1f, 0f)
        assertEquals(900, first.text.weight)
        assertEquals(SkinColor.Fixed(0xFFFF0000.toInt()), first.text.color)
        assertEquals(4f, first.place.x, 0f)
        assertEquals(16f, first.place.y, 0f)

        // a class beats the type's rule, and a rule's type field never changes the block's type
        val second = blocks[1] as SkinBlock.Title
        assertEquals(12f, second.text.sizeSp ?: -1f, 0f)
        assertEquals(16f, second.place.y, 0f)

        val label = blocks[2] as SkinBlock.Label
        assertEquals(18f, label.text.sizeSp ?: -1f, 0f)
        assertEquals(SkinColor.Fixed(0xFFFF0000.toInt()), label.text.color)

        // a row's class reaches the row, and the rule reaches the blocks inside it
        val row = blocks[3] as SkinBlock.Row
        assertEquals(16f, row.place.y, 0f)
        val inner = row.blocks[0] as SkinBlock.Title
        assertEquals(30f, inner.text.sizeSp ?: -1f, 0f)
        assertEquals(4f, inner.place.x, 0f)
    }

    @Test
    fun aBlockWithoutRulesIsReadAsBefore() {
        val skin = skinOf("""{"player": {"styles": {".unused": { "size": 40 }}, "blocks": [ { "type": "title", "size": 22 } ]}}""")
        assertEquals(22f, (skin.player!!.blocks[0] as SkinBlock.Title).text.sizeSp ?: -1f, 0f)
    }

    @Test
    fun variantsLayOverTheirPlayerAndKeepTheRest() {
        val skin = skinOf(
            """
            {
              "player": {
                "id": "neon",
                "name": "Neon Night",
                "dim": 0.2,
                "styles": { "title": { "size": 30 }, ".glow": { "color": "#FFFF0000" } },
                "blocks": [ { "type": "title" }, { "type": "text", "text": "x", "class": "glow" } ],
                "variants": [
                  { "id": "pink", "name": "Pink", "values": { "glow": "#FF5CA8", "kick": 1 }, "dim": 0.5,
                    "styles": { ".glow": { "color": "#FF00FF00" } } },
                  { "id": "still", "name": "Still", "background": { "type": "color", "color": "#FF000000" },
                    "blocks": [ { "type": "title", "size": 40 } ] },
                  { "id": "pink", "name": "Duplicate" },
                  { "name": "No id" },
                  { "id": "bad id!", "name": "Bad" }
                ]
              }
            }
            """.trimIndent(),
        )
        val player = skin.player!!
        assertEquals("Neon Night", player.name)
        assertEquals(2, player.variants.size)
        assertTrue(player.variants.all { it.player.variants.isEmpty() })

        val pink = player.variants[0]
        assertEquals("pink", pink.id)
        assertEquals("Pink", pink.name)
        assertEquals(mapOf("glow" to "#FF5CA8", "kick" to "1"), pink.values)
        assertEquals(0.5f, pink.player.dim, 0.0001f)
        assertEquals("Neon Night", pink.player.name)
        assertEquals(2, pink.player.blocks.size)
        // the variant's styles merge by name: the glow colour changes, the title rule stays
        assertEquals(SkinColor.Fixed(0xFF00FF00.toInt()), (pink.player.blocks[1] as SkinBlock.Label).text.color)
        assertEquals(30f, (pink.player.blocks[0] as SkinBlock.Title).text.sizeSp ?: -1f, 0f)

        val still = player.variants[1]
        assertEquals("Still", still.name)
        assertEquals(0.2f, still.player.dim, 0.0001f)
        assertEquals(1, still.player.background.size)
        assertTrue(still.player.background[0] is SkinBackground.Color)
        assertEquals(1, still.player.blocks.size)
        assertEquals(40f, (still.player.blocks[0] as SkinBlock.Title).text.sizeSp ?: -1f, 0f)

        // the base player is untouched by its variants
        assertEquals(0.2f, player.dim, 0.0001f)
        assertEquals(2, player.blocks.size)
    }

    @Test
    fun variantsAreCappedAtEight() {
        val items = (0 until 10).joinToString(",") { """{"id": "v$it"}""" }
        val skin = skinOf("""{"player": {"blocks": [ { "type": "title" } ], "variants": [ $items ]}}""")
        assertEquals(8, skin.player!!.variants.size)
        assertEquals("v0", skin.player!!.variants.first().id)
        assertEquals("v0", skin.player!!.variants.first().name)
    }

    @Test
    fun variantsReadTheSubstylesAlias() {
        val skin = skinOf("""{"player": {"blocks": [ { "type": "title" } ], "substyles": [ {"id": "a", "name": "A"} ]}}""")
        assertEquals(listOf("a"), skin.player!!.variants.map { it.id })
    }

    @Test
    fun heldSettingsTakeTheVariantsValuesWhilePicked() {
        val skin = skinOf(
            """
            {
              "player": {
                "blocks": [ { "type": "title" } ],
                "variants": [ { "id": "pink", "values": { "glow": "#FF5CA8" } } ]
              }
            }
            """.trimIndent(),
        )
        val variants = skin.player!!.variants
        val settings = mapOf("glow" to "#FFFFFF", "kick" to "1")
        assertEquals(settings, MusicSkinStyles.heldSettings(settings, null))
        val picked = MusicSkinStyles.pickedVariant(variants, "pink")
        assertNotNull(picked)
        assertEquals(mapOf("glow" to "#FF5CA8", "kick" to "1"), MusicSkinStyles.heldSettings(settings, picked))
        assertNull(MusicSkinStyles.pickedVariant(variants, null))
        assertNull(MusicSkinStyles.pickedVariant(variants, "missing"))
    }

    @Test
    fun customiseAsAnObjectKeepsItsOrderTitleAndLimit() {
        val skin = skinOf(
            """
            {
              "player": {
                "customise": { "title": "Neon", "settings": ["glow", "kick", "", " bad key!", "glow"] },
                "blocks": [ { "type": "title" } ]
              }
            }
            """.trimIndent(),
        )
        assertEquals(SkinCustomise("Neon", listOf("glow", "kick")), skin.player!!.customise)
    }

    @Test
    fun customiseAsAListHasNoTitleAndIsCapped() {
        val keys = (1..14).joinToString(",") { "\"k$it\"" }
        val skin = skinOf("""{"player": {"customise": [ $keys ], "blocks": [ { "type": "title" } ]}}""")
        val customise = checkNotNull(skin.player!!.customise)
        assertNull(customise.title)
        assertEquals(MusicSkinStyles.MAX_CUSTOMISE, customise.settings.size)
        assertEquals("k1", customise.settings.first())
    }

    @Test
    fun anEmptyCustomiseIsNone() {
        val skin = skinOf("""{"player": {"customise": [], "blocks": [ { "type": "title" } ]}}""")
        assertNull(skin.player!!.customise)
    }
}
