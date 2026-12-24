package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinShaderTest {

    private val small = """
        uniform float2 size;
        uniform float time;
        half4 main(float2 coord) {
            float2 uv = coord / size;
            return half4(uv, 0.5 + 0.5 * sin(time), 1.0);
        }
    """.trimIndent()

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    // ---- guard ----

    @Test
    fun acceptsSmallValidProgram() {
        assertTrue(MusicSkinShaderGuard.check(small))
    }

    @Test
    fun refusesOversizedProgram() {
        val big = small + "\n// " + "x".repeat(MusicSkinShaderGuard.MaxBytes)
        assertFalse(MusicSkinShaderGuard.check(big))
    }

    @Test
    fun refusesLoopBoundedByUniform() {
        val src = """
            uniform float n;
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < n; i++) { s += 1.0; }
                return half4(s);
            }
        """.trimIndent()
        assertFalse(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun acceptsLoopBoundedByLiteralAndConst() {
        val src = """
            const int N = 8;
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < N; i++) { s += 1.0; }
                for (int j = 0; j <= 16; j++) { s += 0.5; }
                return half4(s);
            }
        """.trimIndent()
        assertTrue(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun refusesLoopOverSixtyFourIterations() {
        val src = """
            half4 main(float2 coord) {
                float s = 0.0;
                for (int i = 0; i < 100; i++) { s += 1.0; }
                return half4(s);
            }
        """.trimIndent()
        assertFalse(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun refusesFourDeepNest() {
        val src = """
            half4 main(float2 coord) {
                float s = 0.0;
                for (int a = 0; a < 2; a++) {
                    for (int b = 0; b < 2; b++) {
                        for (int d = 0; d < 2; d++) {
                            for (int e = 0; e < 2; e++) { s += 1.0; }
                        }
                    }
                }
                return half4(s);
            }
        """.trimIndent()
        assertFalse(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun acceptsThreeDeepNest() {
        val src = """
            half4 main(float2 coord) {
                float s = 0.0;
                for (int a = 0; a < 2; a++) {
                    for (int b = 0; b < 2; b++) {
                        for (int d = 0; d < 2; d++) { s += 1.0; }
                    }
                }
                return half4(s);
            }
        """.trimIndent()
        assertTrue(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun refusesWhileLoop() {
        val src = """
            half4 main(float2 coord) {
                float s = 0.0;
                while (s < 4.0) { s += 1.0; }
                return half4(s);
            }
        """.trimIndent()
        assertFalse(MusicSkinShaderGuard.check(src))
    }

    @Test
    fun refusesInclude() {
        assertFalse(MusicSkinShaderGuard.check("#include <shaders/x.agsl>\n" + small))
    }

    @Test
    fun refusesExtension() {
        assertFalse(MusicSkinShaderGuard.check("#extension GL_OES_standard_derivatives : enable\n" + small))
    }

    @Test
    fun refusesProgramWithoutMain() {
        assertFalse(MusicSkinShaderGuard.check("uniform float time;\nhalf4 shade(float2 c) { return half4(time); }"))
    }

    // ---- parse ----

    @Test
    fun parseDropsReservedNamesAndKeepsBindings() {
        val json = "{\"file\":\"shaders/x.agsl\",\"uniforms\":{" +
            "\"speed\":1.5,\"time\":2,\"size\":3,\"resolution\":4,\"progress\":5,\"playing\":6," +
            "\"tint\":\"\$glow\",\"hot\":\"true\",\"text\":\"abc\"}}"
        val source = parseSkinShaderSource(obj(json))
        assertNotNull(source)
        assertEquals("shaders/x.agsl", source!!.file)
        assertEquals(mapOf("speed" to 1.5f, "hot" to 1f), source.uniforms)
        assertEquals(mapOf("tint" to "glow"), source.bindings)
    }

    @Test
    fun parseReadsTextNumbers() {
        val source = parseSkinShaderSource(obj("{\"file\":\"shaders/x.agsl\",\"uniforms\":{\"amount\":\"0.25\"}}"))
        assertEquals(0.25f, source!!.uniforms["amount"]!!, 0.0001f)
    }

    @Test
    fun parseRefusesPathWithDotDot() {
        assertNull(parseSkinShaderSource(obj("{\"file\":\"shaders/../x.agsl\"}")))
        assertNull(parseSkinShaderSource(obj("{\"file\":\"../x.agsl\"}")))
    }

    @Test
    fun parseRefusesNonAgslFile() {
        assertNull(parseSkinShaderSource(obj("{\"file\":\"shaders/x.glsl\"}")))
    }

    @Test
    fun parseBlockNeedsAShader() {
        assertNull(parseSkinShaderBlock(obj("{\"type\":\"shader\",\"height\":120}"), SkinPlace()))
        val block = parseSkinShaderBlock(
            obj("{\"type\":\"shader\",\"file\":\"shaders/x.agsl\",\"height\":120,\"corner\":12}"),
            SkinPlace(),
        )
        assertNotNull(block)
        assertEquals("shaders/x.agsl", block!!.source.file)
        assertEquals(120f, block.heightDp, 0.0001f)
        assertEquals(12f, block.cornerDp, 0.0001f)
    }
}
