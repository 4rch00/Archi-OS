package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSkinExtraBlocksTest {
    private fun obj(text: String): JsonObject = checkNotNull(Json.parseToJsonElement(text) as? JsonObject)

    private fun <T : Any> need(value: T?): T = checkNotNull(value)

    private val place = SkinPlace(x = 3f, y = 4f)

    // ---- shape ----

    @Test
    fun anUnknownShapeKindFallsBackToARect() {
        val shape = need(parseSkinShapeBlock(obj("""{"kind":"hexagon"}"""), place))
        assertEquals(SkinShapeKind.Rect, shape.kind)
    }

    @Test
    fun theKnownShapeKindsAreRead() {
        assertEquals(SkinShapeKind.Circle, need(parseSkinShapeBlock(obj("""{"kind":"circle"}"""), place)).kind)
        assertEquals(SkinShapeKind.Line, need(parseSkinShapeBlock(obj("""{"kind":"line"}"""), place)).kind)
        assertEquals(SkinShapeKind.Ring, need(parseSkinShapeBlock(obj("""{"kind":"ring"}"""), place)).kind)
        assertEquals(SkinShapeKind.Rect, need(parseSkinShapeBlock(obj("""{"kind":"rect"}"""), place)).kind)
    }

    @Test
    fun aShapeWithOneColourIsFlat() {
        val shape = need(parseSkinShapeBlock(obj("""{"colors":["#FF112233"]}"""), place))
        assertEquals(1, shape.colors.size)
        assertTrue(shape.colors[0] is SkinColor.Fixed)
    }

    @Test
    fun aShapeWithTwoColoursKeepsBothForAGradient() {
        val shape = need(parseSkinShapeBlock(obj("""{"colors":["#FF112233","#FF445566"],"angle":450}"""), place))
        assertEquals(2, shape.colors.size)
        // 450 degrees reads as 90
        assertEquals(90f, shape.angleDeg, 0.001f)
    }

    @Test
    fun aShapeWithNoReadableColourIsWhiteInk() {
        val shape = need(parseSkinShapeBlock(obj("""{"colors":["not a colour"]}"""), place))
        assertEquals(listOf<SkinColor>(SkinColor.Ink), shape.colors)
    }

    @Test
    fun aSingleColourKeyIsReadWhenThereIsNoList() {
        val shape = need(parseSkinShapeBlock(obj("""{"color":"accent"}"""), place))
        assertEquals(listOf<SkinColor>(SkinColor.Accent), shape.colors)
    }

    @Test
    fun shapeNumbersAreClampedToTheirRanges() {
        val shape = need(parseSkinShapeBlock(obj("""{"corner":999,"stroke":-4,"angle":-90}"""), place))
        assertEquals(200f, shape.cornerDp, 0.001f)
        assertEquals(0f, shape.strokeDp, 0.001f)
        assertEquals(270f, shape.angleDeg, 0.001f)
    }

    @Test
    fun shapeNumbersWrittenAsTextStillCount() {
        val shape = need(parseSkinShapeBlock(obj("""{"corner":"12","stroke":"2.5"}"""), place))
        assertEquals(12f, shape.cornerDp, 0.001f)
        assertEquals(2.5f, shape.strokeDp, 0.001f)
    }

    @Test
    fun theShapeDefaultAngleIsNinetyDegrees() {
        val shape = need(parseSkinShapeBlock(obj("""{}"""), place))
        assertEquals(90f, shape.angleDeg, 0.001f)
    }

    // ---- time ----

    @Test
    fun theTimeKindsAreRead() {
        assertEquals(SkinTimeKind.Elapsed, need(parseSkinTimeBlock(obj("""{"kind":"elapsed"}"""), place)).kind)
        assertEquals(SkinTimeKind.Remaining, need(parseSkinTimeBlock(obj("""{"kind":"remaining"}"""), place)).kind)
        assertEquals(SkinTimeKind.Duration, need(parseSkinTimeBlock(obj("""{"kind":"duration"}"""), place)).kind)
    }

    @Test
    fun anUnknownTimeKindFallsBackToElapsed() {
        assertEquals(SkinTimeKind.Elapsed, need(parseSkinTimeBlock(obj("""{"kind":"when"}"""), place)).kind)
    }

    @Test
    fun theTimeSizeIsClampedAndTheWeightReadsAName() {
        val time = need(parseSkinTimeBlock(obj("""{"size":500,"weight":"bold","align":"end"}"""), place))
        assertEquals(96f, time.text.sizeSp ?: -1f, 0.001f)
        assertEquals(700, time.text.weight)
        assertEquals(SkinAlign.End, time.text.align)
    }

    // ---- divider ----

    @Test
    fun theDividerThicknessIsClampedAndHasADefault() {
        assertEquals(0.5f, need(parseSkinDividerBlock(obj("""{"height":0}"""), place)).heightDp, 0.001f)
        assertEquals(24f, need(parseSkinDividerBlock(obj("""{"height":100}"""), place)).heightDp, 0.001f)
        assertEquals(1f, need(parseSkinDividerBlock(obj("""{}"""), place)).heightDp, 0.001f)
    }

    @Test
    fun theDividerInsetIsClampedAtZero() {
        assertEquals(0f, need(parseSkinDividerBlock(obj("""{"inset":-5}"""), place)).insetDp, 0.001f)
    }

    // ---- badge ----

    @Test
    fun theBadgeKindsAreRead() {
        assertEquals(SkinBadgeKind.Quality, need(parseSkinBadgeBlock(obj("""{"kind":"quality"}"""), place)).kind)
        assertEquals(SkinBadgeKind.Source, need(parseSkinBadgeBlock(obj("""{"kind":"source"}"""), place)).kind)
        assertEquals(SkinBadgeKind.Shuffle, need(parseSkinBadgeBlock(obj("""{"kind":"shuffle"}"""), place)).kind)
        assertEquals(SkinBadgeKind.Repeat, need(parseSkinBadgeBlock(obj("""{"kind":"repeat"}"""), place)).kind)
    }

    @Test
    fun aBadgeWithAnUnknownOrMissingKindIsLeftOut() {
        assertNull(parseSkinBadgeBlock(obj("""{"kind":"lyrics"}"""), place))
        assertNull(parseSkinBadgeBlock(obj("""{}"""), place))
    }

    // ---- dispatch ----

    @Test
    fun parseSkinExtraBlockReturnsNullForUnknownTypes() {
        assertNull(parseSkinExtraBlock("slider", obj("""{}"""), place))
        assertNull(parseSkinExtraBlock("title", obj("""{}"""), place))
        assertNull(parseSkinExtraBlock("", obj("""{}"""), place))
    }

    @Test
    fun parseSkinExtraBlockDispatchesIgnoringCaseAndKeepsThePlace() {
        val block = parseSkinExtraBlock(" SHAPE ", obj("""{"kind":"ring"}"""), place)
        assertTrue(block is SkinShapeBlock)
        assertEquals(place, block!!.place)
        assertTrue(parseSkinExtraBlock("Time", obj("""{}"""), place) is SkinTimeBlock)
        assertTrue(parseSkinExtraBlock("divider", obj("""{}"""), place) is SkinDividerBlock)
        assertTrue(parseSkinExtraBlock("badge", obj("""{"kind":"shuffle"}"""), place) is SkinBadgeBlock)
    }
}
