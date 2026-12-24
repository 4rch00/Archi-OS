package com.nuvio.app.music

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinParserTest {
    private fun <T : Any> need(value: T?): T = checkNotNull(value)

    private fun fixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/skins/$name.json")) { "missing fixture $name" }
            .bufferedReader().use { it.readText() }

    private fun flatten(blocks: List<SkinBlock>): List<SkinBlock> = blocks.flatMap { b ->
        listOf(b) + when (b) {
            is SkinBlock.Row -> flatten(b.blocks)
            is SkinBlock.Column -> flatten(b.blocks)
            is SkinBlock.Stack -> flatten(b.blocks)
            is SkinBlock.Scroll -> flatten(b.blocks)
            is SkinBlock.Box -> flatten(b.blocks)
            else -> emptyList()
        }
    }

    @Test
    fun aThemeWithAPlayerAndBackgroundsIsRead() {
        val skin = need(MusicSkinParser.parse("bocchi-theme", fixture("bocchi-theme")))
        val player = need(skin.player)
        assertEquals("Bocchi", player.name)
        // image, the song's cover blurred, and a grain picture, back to front
        assertEquals(3, player.background.size)
        assertTrue(player.background[0] is SkinBackground.Image)
        assertTrue(player.background[1] is SkinBackground.CoverBlur)
        assertEquals(3, skin.appBackground.size)
        assertEquals("app", skin.fontScope)
    }

    @Test
    fun theBlocksOfTheBocchiPlayerAreKnown() {
        val skin = need(MusicSkinParser.parse("bocchi-theme", fixture("bocchi-theme")))
        val all = flatten(need(skin.player).blocks)
        val cover = all.filterIsInstance<SkinBlock.Cover>().first()
        assertTrue(cover.spin)
        assertEquals(SkinCoverShape.Circle, cover.shape)
        assertTrue(all.any { it is SkinBlock.Image })
        assertTrue(all.any { it is SkinBlock.Title })
        assertTrue(all.any { it is SkinBlock.Controls })
        assertTrue(all.any { it is SkinBlock.Progress })
        assertTrue(all.any { it is SkinBlock.Lyrics })
    }

    @Test
    fun aModuleSettingKeepsTheLookEachChoiceAsks() {
        val skin = need(MusicSkinParser.parse("bocchi-theme", fixture("bocchi-theme")))
        val accent = skin.settings.first { it.key == "accent" }
        assertEquals(SkinSettingType.Select, accent.type)
        assertEquals("#FF8FB8", accent.default)
        assertTrue(accent.options.size >= 2)
        val first = accent.options.first()
        need(first.look)
        need(first.look?.accent)
    }

    @Test
    fun aPlayerOnlyThemeIsRead() {
        val skin = need(MusicSkinParser.parse("wiki-theme", fixture("wiki-theme")))
        val all = flatten(need(skin.player).blocks)
        assertTrue(all.any { it is SkinBlock.Queue })
        assertTrue(all.any { it is SkinBlock.Visualizer })
        assertTrue(skin.appBackground.isEmpty())
        assertTrue(skin.settings.isNotEmpty())
    }

    @Test
    fun aManifestWithNoSkinPartsGivesNothing() {
        assertNull(MusicSkinParser.parse("x", """{"id":"x","name":"X","look":{"accentColor":"#FF0000"}}"""))
        assertNull(MusicSkinParser.parse("x", "not json"))
    }

    @Test
    fun pathsAndNumbersAreHeldToSafeValues() {
        val text = """
            {"id":"x","player":{"padding":9999,"dim":5,"blocks":[
              {"type":"image","image":"../secret.png"},
              {"type":"image","image":"images/a.png","x":99999,"rotate":720,"width":50000},
              {"type":"mystery","size":3}
            ]}}
        """.trimIndent()
        val player = need(need(MusicSkinParser.parse("x", text)).player)
        assertEquals(64f, player.paddingDp, 0f)
        assertEquals(0.9f, player.dim, 0f)
        // the path with ".." and the unknown block are dropped
        assertEquals(1, player.blocks.size)
        val image = player.blocks.single() as SkinBlock.Image
        assertEquals("images/a.png", image.path)
        assertEquals(600f, image.place.x, 0f)
        assertEquals(360f, image.place.rotate, 0f)
        assertEquals(900f, image.place.widthDp)
    }

    @Test
    fun colourWordsAreRead() {
        assertEquals(SkinColor.Fixed(0xFFFF8FB8.toInt()), MusicSkinParser.color("#FF8FB8"))
        assertEquals(SkinColor.Fixed(0xB3190F1E.toInt()), MusicSkinParser.color("#B3190F1E"))
        assertEquals(SkinColor.Cover, MusicSkinParser.color("cover"))
        assertEquals(
            SkinColor.Setting("accent", SkinColor.Fixed(0xFFFF8FB8.toInt())),
            MusicSkinParser.color("\$accent|#FF8FB8")
        )
        assertNull(MusicSkinParser.color("not a colour"))
    }

    // ---- animations ----

    private fun json(text: String): JsonElement = Json.parseToJsonElement(text)

    private fun jsonObject(text: String): JsonObject = json(text) as JsonObject

    /** A condition source with fixed flags and settings. */
    private class FakeSource(
        private val flags: Set<SkinFlag> = emptySet(),
        private val settings: Map<String, String> = emptyMap(),
    ) : SkinConditionSource {
        override fun flag(flag: SkinFlag): Boolean = flag in flags
        override fun setting(key: String): String? = settings[key]
    }

    private fun timeline(repeat: SkinRepeat, delayMs: Int = 0, durationMs: Int = 1000) = SkinTimeline(
        frames = SkinKeyframes(emptyList()),
        durationMs = durationMs,
        delayMs = delayMs,
        repeat = repeat,
        clock = SkinClock.Time,
        easing = LinearEasing,
        always = false,
    )

    @Test
    fun timelinePositionFollowsItsRepeat() {
        val once = timeline(SkinRepeat.Once, delayMs = 500)
        assertEquals(0f, once.position(100f), 0f)
        assertEquals(0f, once.position(500f), 0f)
        assertEquals(0.5f, once.position(1000f), 1e-6f)
        assertEquals(1f, once.position(5000f), 0f)

        val loop = timeline(SkinRepeat.Loop, delayMs = 500)
        assertEquals(0.25f, loop.position(1750f), 1e-6f)
        assertEquals(0f, loop.position(2500f), 1e-6f)

        val pingPong = timeline(SkinRepeat.PingPong, delayMs = 500)
        assertEquals(1f, pingPong.position(1500f), 1e-6f)
        assertEquals(0.5f, pingPong.position(2000f), 1e-6f)
        assertEquals(0f, pingPong.position(2500f), 1e-6f)
    }

    @Test
    fun trackInterpolatesThroughItsEasing() {
        val track = SkinTrack(PoseProp.X, floatArrayOf(0f, 1f), floatArrayOf(0f, 100f), listOf(null, null))
        assertEquals(50f, track.valueAt(0.5f, LinearEasing), 1e-4f)
        assertEquals(25f, track.valueAt(0.5f, Easing { it * it }), 1e-4f)
        // outside the frames the track holds its end values
        assertEquals(0f, track.valueAt(-1f, LinearEasing), 0f)
        assertEquals(100f, track.valueAt(2f, LinearEasing), 0f)
    }

    @Test
    fun keyframesReadInArrayAndPercentForms() {
        val array = need(MusicSkinAnimationParser.keyframes(json("""[{"at":0,"scale":0.5},{"at":1,"scale":1}]""")))
        val scale = array.tracks.single { it.prop == PoseProp.Scale }
        assertEquals(0.75f, scale.valueAt(0.5f, LinearEasing), 1e-4f)

        val percent = need(MusicSkinAnimationParser.keyframes(json("""{"0%":{"x":0},"100%":{"x":10}}""")))
        val x = percent.tracks.single { it.prop == PoseProp.X }
        assertEquals(5f, x.valueAt(0.5f, LinearEasing), 1e-4f)

        // a frame that only sets a property in the middle starts and ends that property on its neutral value
        val middle = need(MusicSkinAnimationParser.keyframes(json("""[{"at":"50%","x":10}]""")))
        val track = middle.tracks.single()
        assertEquals(0f, track.valueAt(0f, LinearEasing), 0f)
        assertEquals(10f, track.valueAt(0.5f, LinearEasing), 1e-4f)
        assertEquals(0f, track.valueAt(1f, LinearEasing), 0f)
    }

    @Test
    fun libraryNamesAreLowerCasedAndBadEntriesLeftOut() {
        val library = MusicSkinAnimationParser.library(
            json("""{"Pop":[{"at":0,"scale":0.5},{"at":1,"scale":1}],"broken":3}""")
        )
        assertTrue(library.containsKey("pop"))
        assertEquals(1, library.size)
    }

    @Test
    fun conditionsParseTheWayTheyAreWritten() {
        assertEquals(SkinCondition("@lyrics", null, true), MusicSkinAnimationParser.condition("!@lyrics"))
        assertEquals(SkinCondition("fakeSmile", null, false), MusicSkinAnimationParser.condition("\$fakeSmile"))
        assertEquals(SkinCondition("mode", "dark", true), MusicSkinAnimationParser.condition("mode!=dark"))
        assertEquals(SkinCondition("accent", "#FF8FB8", false), MusicSkinAnimationParser.condition("accent=#FF8FB8"))
        assertNull(MusicSkinAnimationParser.condition("   "))
    }

    @Test
    fun conditionsHoldForThePlayerAndTheSettings() {
        val playing = FakeSource(flags = setOf(SkinFlag.Playing))
        assertTrue(need(MusicSkinAnimationParser.condition("@playing")).holds(playing))
        assertFalse(need(MusicSkinAnimationParser.condition("@paused")).holds(playing))
        assertTrue(need(MusicSkinAnimationParser.condition("!@lyrics")).holds(playing))
        assertFalse(need(MusicSkinAnimationParser.condition("!@lyrics")).holds(FakeSource(flags = setOf(SkinFlag.Lyrics))))

        // a setting is on when it reads true, on, yes or 1; a bare key and a $key read the same way
        val on = FakeSource(settings = mapOf("fakeSmile" to "true"))
        val off = FakeSource(settings = mapOf("fakeSmile" to "false"))
        assertTrue(need(MusicSkinAnimationParser.condition("fakeSmile")).holds(on))
        assertTrue(need(MusicSkinAnimationParser.condition("\$fakeSmile")).holds(on))
        assertFalse(need(MusicSkinAnimationParser.condition("fakeSmile")).holds(off))
        assertFalse(need(MusicSkinAnimationParser.condition("fakeSmile")).holds(FakeSource()))
        assertTrue(need(MusicSkinAnimationParser.condition("!fakeSmile")).holds(off))

        // key=value compares the text ignoring case; a key that is not set is not equal to anything
        val accent = FakeSource(settings = mapOf("accent" to "#ff8fb8"))
        assertTrue(need(MusicSkinAnimationParser.condition("accent=#FF8FB8")).holds(accent))
        assertTrue(need(MusicSkinAnimationParser.condition("mode!=dark")).holds(FakeSource()))

        // an unknown built-in never holds, so its negation always does
        assertFalse(need(MusicSkinAnimationParser.condition("@landscape")).holds(playing))
        assertTrue(need(MusicSkinAnimationParser.condition("!@landscape")).holds(playing))
    }

    @Test
    fun statesAcceptTheArrayAndObjectForms() {
        val array = MusicSkinAnimationParser.states(json("""[{"when":"!@shuffle","opacity":0.5}]"""))
        assertEquals(1, array.size)
        assertEquals("@shuffle", array[0].condition.key)
        assertEquals(0.5f, need(array[0].values[PoseProp.Opacity]), 1e-6f)

        val obj = MusicSkinAnimationParser.states(json("""{"@paused":{"scale":0.98}}"""))
        assertEquals(1, obj.size)
        assertEquals(0.98f, need(obj[0].values[PoseProp.Scale]), 1e-6f)
    }

    @Test
    fun transitionsAcceptANumberSpringOrObject() {
        assertEquals(300, MusicSkinAnimationParser.transition(json("300"))?.durationMs)
        assertTrue(need(MusicSkinAnimationParser.transition(json("\"spring\""))).spring)
        assertEquals(500, MusicSkinAnimationParser.transition(json("""{"duration":500,"easing":"ease"}"""))?.durationMs)
    }

    @Test
    fun animationNumbersAreHeldToRange() {
        val library = mapOf(
            "spin" to need(MusicSkinAnimationParser.keyframes(json("""[{"at":0,"rotate":9999},{"at":1,"rotate":0}]"""))),
        )
        val timeline = need(
            MusicSkinAnimationParser.timeline(
                jsonObject("""{"keyframes":"spin","duration":999999,"delay":-5}"""),
                library,
                SkinRepeat.Loop,
                2000,
            )
        )
        assertEquals(120_000, timeline.durationMs)
        assertEquals(0, timeline.delayMs)
        assertEquals(SkinRepeat.Loop, timeline.repeat)
        assertEquals(3600f, timeline.frames.tracks.single().valueAt(0f, LinearEasing), 0f)
    }

    @Test
    fun wikiThemeAnimationsStatesAndEntrancesAreRead() {
        val skin = need(MusicSkinParser.parse("wiki-theme", fixture("wiki-theme")))
        val player = need(skin.player)
        val blocks = flatten(player.blocks + player.header)
        val motions = blocks.map { it.place.motion }

        assertTrue(motions.count { it.animations.isNotEmpty() } > 0)
        assertTrue(motions.count { it.states.isNotEmpty() } > 0)
        assertTrue(motions.count { it.enter != null } > 0)
        assertTrue(motions.any { it.triggers.any { trigger -> trigger.event == SkinEvent.Song } })
        assertTrue(motions.any { it.transition?.spring == true })
        // the entrance names "stkIn" from the player's own keyframes, so it brings its frames with it
        val enter = need(motions.first { it.enter != null }.enter)
        assertTrue(enter.frames.tracks.isNotEmpty())
        // the module setting that a block's "when" names is read as a condition
        assertTrue(blocks.any { it.place.condition?.key == "fakeSmile" })
    }

    @Test
    fun bocchiLyricsStateAndTransitionAreRead() {
        val skin = need(MusicSkinParser.parse("bocchi-theme", fixture("bocchi-theme")))
        val lyrics = flatten(need(skin.player).blocks).filterIsInstance<SkinBlock.Lyrics>().first()
        val motion = lyrics.place.motion
        val state = motion.states.single()
        assertEquals(SkinCondition("@lyrics", null, true), state.condition)
        assertEquals(0f, need(state.values[PoseProp.Opacity]), 0f)
        assertEquals(500, motion.transition?.durationMs)
    }

    @Test
    fun aBlockWithoutMotionHasNone() {
        assertTrue(SkinMotion.None.isEmpty)
        val plain = need(MusicSkinParser.parse("x", """{"id":"x","player":{"blocks":[{"type":"title"}]}}"""))
        assertTrue(need(plain.player).blocks.single().place.motion.isEmpty)
    }
}
