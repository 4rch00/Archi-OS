package com.nuvio.app.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMixItDspTest {
    private val sampleRate = 48_000

    private fun sine(hz: Float, amp: Float, n: Int): FloatArray =
        FloatArray(n) { (amp * sin(2.0 * PI * hz * it / sampleRate)).toFloat() }

    private fun peak(x: FloatArray, from: Int, to: Int): Float {
        var m = 0f
        for (i in from until to) m = max(m, abs(x[i]))
        return m
    }

    // ---- biquad ----

    @Test
    fun lowPassImpulseResponseMatchesTheClosedForm() {
        // cut-off at a quarter of the sample rate with Q = 1/sqrt(2): w0 = pi/2, so cos = 0 and sin = 1
        val b = MixItBiquad()
        b.setLowPass(sampleRate, sampleRate / 4f, 0.70710678f)
        val y0 = b.process(1f)
        val y1 = b.process(0f)
        val y2 = b.process(0f)
        assertEquals(0.292893f, y0, 1e-4f)
        assertEquals(0.585786f, y1, 1e-4f)
        assertEquals(0.242641f, y2, 1e-4f)
    }

    @Test
    fun lowPassPassesDcAndHighPassBlocksIt() {
        val lp = MixItBiquad().apply { setLowPass(sampleRate, 1_000f, 0.707f) }
        val hp = MixItBiquad().apply { setHighPass(sampleRate, 1_000f, 0.707f) }
        var l = 0f
        var h = 0f
        repeat(4_000) {
            l = lp.process(1f)
            h = hp.process(1f)
        }
        assertEquals(1f, l, 1e-3f)
        assertEquals(0f, h, 1e-3f)
    }

    @Test
    fun lowPassIsDownThreeDecibelsAtItsCutOff() {
        val b = MixItBiquad().apply { setLowPass(sampleRate, 1_000f, 0.70710678f) }
        val input = sine(1_000f, 1f, 9_600)
        val out = FloatArray(input.size) { b.process(input[it]) }
        assertEquals(0.7071f, peak(out, 4_800, out.size), 0.01f)
    }

    @Test
    fun highPassRemovesAToneAWholeOctavesBelowItsCutOff() {
        val b = MixItBiquad().apply { setHighPass(sampleRate, 1_000f, 0.70710678f) }
        val input = sine(100f, 1f, 9_600)
        val out = FloatArray(input.size) { b.process(input[it]) }
        assertTrue(peak(out, 4_800, out.size) < 0.02f)
    }

    @Test
    fun bandPassHasUnitGainAtItsCentre() {
        val b = MixItBiquad().apply { setBandPass(sampleRate, 2_000f, 1f) }
        val input = sine(2_000f, 1f, 9_600)
        val out = FloatArray(input.size) { b.process(input[it]) }
        assertEquals(1f, peak(out, 4_800, out.size), 0.02f)
    }

    @Test
    fun aBiquadSurvivesAnAbsurdCutOffAndQ() {
        val b = MixItBiquad().apply { setLowPass(sampleRate, Float.NaN, -3f) }
        repeat(100) { assertTrue(b.process(0.5f).isFinite()) }
        b.setHighPass(sampleRate, 1e9f, 1e9f)
        repeat(100) { assertTrue(b.process(0.5f).isFinite()) }
    }

    // ---- delay, echo, reverb ----

    @Test
    fun delayLineReturnsTheSampleFromThatManyPushesAgo() {
        val d = MixItDelayLine(64)
        d.push(1f)
        repeat(4) { d.push(0f) }
        assertEquals(1f, d.tap(5f), 1e-6f)
        assertEquals(0f, d.tap(4f), 1e-6f)
        assertEquals(0f, d.tap(6f), 1e-6f)
    }

    @Test
    fun delayLineInterpolatesBetweenTwoSamples() {
        val d = MixItDelayLine(64)
        d.push(1f)
        d.push(0f)
        assertEquals(0.5f, d.tap(1.5f), 1e-6f)
        assertEquals(0.75f, d.tap(1.75f), 1e-6f)
    }

    @Test
    fun echoRepeatsAtTheDelayAndDecaysByTheFeedback() {
        val e = MixItEcho(sampleRate, 1_000)
        e.feedback = 0.5f
        e.setToneCoefficient(1f)
        e.setDelayFrames(10f, immediate = true)
        val out = FloatArray(40)
        for (n in out.indices) {
            e.process(if (n == 0) 1f else 0f, 0f)
            out[n] = e.outL
        }
        assertEquals(0f, out[9], 1e-6f)
        assertEquals(1f, out[10], 1e-5f)
        assertEquals(0.5f, out[20], 1e-5f)
        assertEquals(0.25f, out[30], 1e-5f)
    }

    @Test
    fun pingPongEchoAlternatesChannels() {
        val e = MixItEcho(sampleRate, 1_000)
        e.feedback = 0.5f
        e.pingPong = true
        e.setToneCoefficient(1f)
        e.setDelayFrames(10f, immediate = true)
        val left = FloatArray(40)
        val right = FloatArray(40)
        for (n in left.indices) {
            e.process(if (n == 0) 2f else 0f, 0f)
            left[n] = e.outL
            right[n] = e.outR
        }
        assertEquals(1f, left[10], 1e-5f)
        assertEquals(0f, right[10], 1e-5f)
        assertEquals(0.5f, right[20], 1e-5f)
        assertEquals(0f, left[20], 1e-5f)
        assertEquals(0.25f, left[30], 1e-5f)
    }

    @Test
    fun reverbRingsAndThenDies() {
        val r = MixItReverb(sampleRate)
        r.setRoom(0.84f, 0f)
        val n = sampleRate * 4
        val out = FloatArray(n)
        for (i in 0 until n) {
            r.process(if (i == 0) 1f else 0f)
            out[i] = r.outL
        }
        assertTrue(out.all { it.isFinite() })
        fun energy(from: Int, to: Int): Double {
            var s = 0.0
            for (i in from until to) s += out[i].toDouble() * out[i]
            return s
        }
        val early = energy(0, sampleRate / 2)
        val late = energy(sampleRate * 3, n)
        assertTrue("the room answers the impulse", early > 1e-6)
        assertTrue("and the tail is far quieter later", late < early * 0.1)
    }

    @Test
    fun frozenReverbKeepsItsTail() {
        val r = MixItReverb(sampleRate)
        r.setRoom(0.9f, 0f)
        for (i in 0 until sampleRate / 4) r.process(if (i % 97 == 0) 0.5f else -0.1f)
        r.setRoom(0.9f, 1f)
        var first = 0.0
        var second = 0.0
        for (i in 0 until sampleRate) {
            r.process(0f)
            val v = r.outL.toDouble()
            if (i < sampleRate / 2) first += v * v else second += v * v
        }
        assertTrue(first > 0.0)
        assertTrue("a frozen tail barely moves", second > first * 0.5)
    }

    // ---- modulation ----

    @Test
    fun lfoCompletesACycleInOnePeriod() {
        val lfo = MixItLfo(100)
        lfo.setRateHz(1f)
        assertEquals(0f, lfo.value(), 1e-6f)
        repeat(25) { lfo.advance() }
        assertEquals(1f, lfo.value(), 1e-4f)
        repeat(25) { lfo.advance() }
        assertEquals(0f, lfo.value(), 1e-4f)
        repeat(50) { lfo.advance() }
        assertEquals(0f, lfo.value(), 1e-4f)
    }

    @Test
    fun gateIsOpenForTheDutyOfEachStep() {
        assertTrue(MixItGateShape.isOpen(0.10, 4f, 0.5f))
        assertFalse(MixItGateShape.isOpen(0.15, 4f, 0.5f))
        assertTrue(MixItGateShape.isOpen(0.25, 4f, 0.5f))
        assertFalse(MixItGateShape.isOpen(1.9, 2f, 0.5f))
    }

    @Test
    fun gateGainFallsToTheDepthWhenShutAndRecoversWhenOpen() {
        val g = MixItGate(sampleRate)
        var v = 1f
        repeat(2_000) { v = g.next(false, 1f) }
        assertTrue(v < 0.01f)
        repeat(2_000) { v = g.next(true, 1f) }
        assertTrue(v > 0.99f)
        repeat(2_000) { v = g.next(false, 0.5f) }
        assertEquals(0.5f, v, 0.01f)
    }

    @Test
    fun crusherIsCleanAtZeroAndQuantisesAtFull() {
        val c = MixItCrusher()
        c.configure(0f)
        assertEquals(0.5f, c.process(0, 0.5f), 1e-6f)
        c.configure(1f)
        c.reset()
        // 6 bits: steps of 1/32, and the rate cut to an eighth holds each value for eight frames
        val out = FloatArray(16) { c.process(0, it * 0.01f) }
        for (i in 8..14) assertEquals(out[7], out[i], 0f)
        assertEquals(0.0625f, out[7], 1e-6f)
        assertEquals(0.15625f, out[15], 1e-6f)
    }

    @Test
    fun phaserWithNoMixLeavesTheSignalAlone() {
        val p = MixItPhaser(sampleRate)
        p.setRateHz(0.5f)
        val x = sine(300f, 0.5f, 2_000)
        for (i in x.indices) {
            p.process(x[i], x[i], 0f)
            assertEquals(x[i], p.outL, 1e-6f)
        }
    }

    @Test
    fun phaserWithMixChangesTheSoundAndStaysStable() {
        val p = MixItPhaser(sampleRate)
        p.setRateHz(0.5f)
        val x = sine(900f, 0.5f, 24_000)
        var diff = 0f
        for (i in x.indices) {
            p.process(x[i], x[i], 0.7f)
            assertTrue(p.outL.isFinite() && abs(p.outL) < 2f)
            diff = max(diff, abs(p.outL - x[i]))
        }
        assertTrue(diff > 0.05f)
    }

    @Test
    fun orbitSwingsFromCentreToOneSideAndBack() {
        val o = MixItOrbitPosition()
        o.update(0.0, 8f, 1f)
        assertEquals(0f, o.pan, 1e-5f)
        assertEquals(0f, o.behind, 1e-5f)
        o.update(2.0, 8f, 1f)
        assertEquals(0.9f, o.pan, 1e-4f)
        o.update(4.0, 8f, 1f)
        assertEquals(1f, o.behind, 1e-4f)
        o.update(6.0, 8f, 1f)
        assertEquals(-0.9f, o.pan, 1e-4f)
        assertEquals(1f, MixItBalance.left(0f), 1e-6f)
        assertEquals(0f, MixItBalance.left(1f), 1e-6f)
        assertEquals(1f, MixItBalance.left(-1f), 1e-6f)
    }

    @Test
    fun riserNoiseIsBoundedAndHasBody() {
        val n = MixItRiserNoise(sampleRate)
        n.setCentre(2_000f)
        var energy = 0.0
        var top = 0f
        repeat(48_000) {
            val v = n.next()
            assertTrue(v.isFinite())
            energy += v.toDouble() * v
            top = max(top, abs(v))
        }
        assertTrue(top < 3f)
        assertTrue(energy / 48_000 > 1e-3)
    }

    // ---- deck ----

    @Test
    fun deckCurvesShapeTheTwoMoves() {
        assertEquals(1f, MixItDeckCurves.spinBackRate(0f), 1e-4f)
        assertEquals(-2.6f, MixItDeckCurves.spinBackRate(0.1f), 1e-3f)
        assertTrue(MixItDeckCurves.spinBackRate(0.5f) < -0.5f)
        assertEquals(0f, MixItDeckCurves.spinBackRate(1f), 1e-4f)
        assertEquals(1f, MixItDeckCurves.tapeStopRate(0f), 1e-6f)
        assertEquals(0f, MixItDeckCurves.tapeStopRate(1f), 1e-6f)
        var last = 2f
        for (i in 0..20) {
            val r = MixItDeckCurves.tapeStopRate(i / 20f)
            assertTrue(r <= last)
            last = r
        }
    }

    private fun filledDeck(frames: Int): MixItDeck {
        val d = MixItDeck(4_096)
        for (i in 0 until frames) d.write(i / 10_000f, -i / 10_000f)
        return d
    }

    @Test
    fun deckSpinReadsBackwardsAtTheGivenRate() {
        val d = filledDeck(8_000)
        d.engageSpin()
        d.spin(-1f)
        assertEquals(0.7998f, d.outL, 1e-4f)
        assertEquals(-0.7998f, d.outR, 1e-4f)
        d.spin(-1f)
        assertEquals(0.7997f, d.outL, 1e-4f)
        d.spin(0.5f)
        assertEquals(0.79975f, d.outL, 1e-4f)
    }

    @Test
    fun deckSpinAtNormalRateFollowsTheLiveSignal() {
        val d = MixItDeck(4_096)
        for (i in 0 until 6_000) d.write(i / 10_000f, 0f)
        d.engageSpin()
        for (i in 6_000 until 6_100) {
            d.write(i / 10_000f, 0f)
            d.spin(1f)
            assertEquals(i / 10_000f, d.outL, 1e-4f)
        }
    }

    @Test
    fun deckLoopRepeatsTheLastStretchWithoutASeamJump() {
        val d = filledDeck(8_000)
        d.startLoop(1_000)
        val out = FloatArray(2_100)
        for (i in out.indices) {
            d.loopStep()
            out[i] = d.outL
        }
        // once the entry fade is over it plays the stretch from 7000 on
        assertEquals(0.7100f, out[100], 1e-3f)
        assertEquals(0.7500f, out[500], 1e-3f)
        // the seam folds in the audio before the loop start, so there is no jump
        assertEquals(0.7f, out[1_000], 2e-3f)
        assertTrue(abs(out[1_000] - out[999]) < 3e-3f)
        // and it goes round again
        assertEquals(0.7100f, out[1_100], 1e-3f)
    }

    // ---- rack ----

    private fun neutral() = MixItParamSource { _, out ->
        out.reset()
        1f
    }

    private fun stereo(x: FloatArray): FloatArray = FloatArray(x.size * 2) { x[it / 2] }

    private fun runRack(
        io: FloatArray,
        source: MixItParamSource,
        beatFrames: Float = 24_000f,
        startBeat: Double = 0.0,
        beatPerFrame: Double = 1.0 / 24_000.0,
        channels: Int = 2,
    ): FloatArray {
        val rack = MixItFxRack(sampleRate, channels)
        rack.process(io, io.size / channels, startBeat, beatPerFrame, beatFrames, source)
        return io
    }

    @Test
    fun rackWithNeutralSettingsDoesNotColourTheSound() {
        val x = sine(440f, 0.5f, 9_600)
        val io = stereo(x)
        runRack(io, neutral())
        for (i in x.indices) {
            assertEquals(x[i], io[i * 2], 1e-4f)
            assertEquals(x[i], io[i * 2 + 1], 1e-4f)
        }
    }

    @Test
    fun rackMonoPathAlsoPassesThroughWhenNeutral() {
        val x = sine(440f, 0.5f, 4_800)
        val io = x.copyOf()
        runRack(io, neutral(), channels = 1)
        for (i in x.indices) assertEquals(x[i], io[i], 1e-4f)
    }

    @Test
    fun rackLowPassRemovesTheHighsAndKeepsTheLows() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.highCutHz = 500f
            out.resonance = 0.707f
            1f
        }
        val high = stereo(sine(8_000f, 0.5f, 9_600))
        runRack(high, source)
        assertTrue(peak(high, 4_800, high.size) < 0.01f)
        val low = stereo(sine(100f, 0.5f, 9_600))
        runRack(low, source)
        assertEquals(0.5f, peak(low, 4_800, low.size), 0.03f)
    }

    @Test
    fun rackHighPassRemovesTheLows() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.lowCutHz = 2_000f
            out.resonance = 0.707f
            1f
        }
        val low = stereo(sine(100f, 0.5f, 9_600))
        runRack(low, source)
        assertTrue(peak(low, 4_800, low.size) < 0.01f)
    }

    @Test
    fun rackGainOfZeroSilencesTheDryAndStaysClean() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.gain = 0f
            1f
        }
        val io = stereo(sine(440f, 0.5f, 4_800))
        runRack(io, source)
        assertTrue(peak(io, 0, io.size) < 1e-6f)
    }

    @Test
    fun rackBassCutRemovesTheLowEndOnly() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.bassCut = 1f
            1f
        }
        val low = stereo(sine(50f, 0.5f, 19_200))
        runRack(low, source)
        assertTrue(peak(low, 9_600, low.size) < 0.02f)
        val mid = stereo(sine(2_000f, 0.5f, 19_200))
        runRack(mid, source)
        assertEquals(0.5f, peak(mid, 9_600, mid.size), 0.03f)
    }

    @Test
    fun rackVoiceCutRemovesTheCentredMidsAndKeepsWideSound() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.vocalCenterCut = 1f
            1f
        }
        val centred = stereo(sine(1_000f, 0.5f, 19_200))
        runRack(centred, source)
        assertTrue(peak(centred, 9_600, centred.size) < 0.1f)
        // the same tone in opposite phase on the two sides has no centre to remove
        val wide = FloatArray(19_200 * 2)
        val t = sine(1_000f, 0.5f, 19_200)
        for (i in t.indices) {
            wide[i * 2] = t[i]
            wide[i * 2 + 1] = -t[i]
        }
        runRack(wide, source)
        assertEquals(0.5f, peak(wide, 9_600 * 2, wide.size), 0.03f)
    }

    @Test
    fun rackEchoAnswersAfterItsDelayAndNotBefore() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.echoSend = 1f
            out.echoBeats = 0.5f
            out.echoFeedback = 0.5f
            out.echoTone = 1f
            1f
        }
        val io = FloatArray(4_000 * 2)
        io[0] = 1f
        io[1] = 1f
        // one beat is 1000 frames, so the repeat falls half a beat, 500 frames, later
        runRack(io, source, beatFrames = 1_000f)
        var before = 0f
        for (i in 100 until 450) before = max(before, abs(io[i * 2]))
        var near = 0f
        for (i in 495 until 520) near += abs(io[i * 2])
        assertTrue("silent before the repeat", before < 1e-3f)
        assertTrue("the repeat arrives", near > 0.5f)
    }

    @Test
    fun rackReverbAddsATailAfterTheDryHasStopped() {
        val source = MixItParamSource { beat, out ->
            out.reset()
            out.reverbSend = if (beat < 0.01f) 1f else 0f
            out.gain = if (beat < 0.01f) 1f else 0f
            1f
        }
        val n = 24_000
        val io = FloatArray(n * 2)
        for (i in 0 until 400) {
            io[i * 2] = (0.5 * sin(2.0 * PI * 300.0 * i / sampleRate)).toFloat()
            io[i * 2 + 1] = io[i * 2]
        }
        runRack(io, source, beatPerFrame = 1.0 / 24_000.0 * 0.5)
        var tail = 0f
        for (i in 12_000 until n) tail = max(tail, abs(io[i * 2]))
        assertTrue("the room is still sounding after the dry is gone", tail > 1e-4f)
    }

    @Test
    fun rackTapeStopSlowsToAHalt() {
        val n = 48_000
        val source = MixItParamSource { beat, out ->
            out.reset()
            if (beat >= 0.25f) {
                out.deck = MusicMixItFxParams.Deck.TapeStop
                out.deckAmount = ((beat - 0.25f) / 0.75f).coerceIn(0f, 1f)
            }
            1f
        }
        val io = stereo(sine(1_000f, 0.5f, n))
        runRack(io, source, beatPerFrame = 1.0 / n)
        assertTrue(io.all { it.isFinite() })
        var move = 0f
        for (i in n - 200 until n - 1) move = max(move, abs(io[i * 2] - io[(i + 1) * 2]))
        assertTrue("the last frames are all but still: $move", move < 0.005f)
        var early = 0f
        for (i in 2_000 until 2_200) early = max(early, abs(io[i * 2] - io[(i + 1) * 2]))
        assertTrue("and it moved freely before the stop", early > 0.05f)
    }

    @Test
    fun rackBackspinRunsTheSoundBackwards() {
        val n = 48_000
        val source = MixItParamSource { beat, out ->
            out.reset()
            if (beat >= 0.5f) {
                out.deck = MusicMixItFxParams.Deck.SpinBack
                out.deckAmount = ((beat - 0.5f) / 0.5f).coerceIn(0f, 1f)
            }
            1f
        }
        // a rising ramp: played backwards, the output must fall
        val ramp = FloatArray(n * 2) { ((it / 2) % 20_000) / 40_000f }
        runRack(ramp, source, beatPerFrame = 1.0 / n)
        assertTrue(ramp.all { it.isFinite() })
        val start = n / 2 + 6_000
        assertTrue("falling while it spins back", ramp[(start + 3_000) * 2] < ramp[start * 2])
    }

    @Test
    fun rackLoopRollRepeatsAShortStretch() {
        val n = 24_000
        val source = MixItParamSource { beat, out ->
            out.reset()
            if (beat >= 0.5f) {
                out.deck = MusicMixItFxParams.Deck.Loop
                out.deckAmount = 0.25f
                out.deckMark = 0.5f
            }
            1f
        }
        val x = sine(300f, 0.5f, n)
        val io = stereo(x)
        // one beat is 4000 frames, so the loop is 1000 frames long and starts at frame 12000
        runRack(io, source, beatFrames = 4_000f, beatPerFrame = 1.0 / n)
        // two passes of the loop, 1000 frames apart, are the same audio once the entry fade is over
        for (i in 14_000 until 14_500 step 50) {
            assertEquals(io[i * 2], io[(i + 1_000) * 2], 1e-3f)
        }
    }

    @Test
    fun rackPhaserOrbitCrushAndNoiseStayFiniteAndAudible() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.flangerMix = 0.6f
            out.flangerRateHz = 0.4f
            out.crush = 0.7f
            out.orbit = 0.8f
            out.orbitBeats = 4f
            out.width = 1.4f
            out.noiseLevel = 0.2f
            out.noiseHz = 3_000f
            out.gateDepth = 0.8f
            out.gateDivision = 4f
            out.gateDuty = 0.5f
            1f
        }
        val io = stereo(sine(440f, 0.5f, 48_000))
        runRack(io, source)
        assertTrue(io.all { it.isFinite() && abs(it) <= 1f })
        assertTrue(peak(io, 0, io.size) > 0.05f)
        // the orbit moves the sound between the sides: the two channels differ
        var diff = 0f
        for (i in 0 until 48_000) diff = max(diff, abs(io[i * 2] - io[i * 2 + 1]))
        assertTrue(diff > 0.05f)
    }

    @Test
    fun rackSurvivesNonsenseSettings() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.gain = Float.NaN
            out.highCutHz = Float.POSITIVE_INFINITY
            out.lowCutHz = -50f
            out.echoBeats = Float.NaN
            out.reverbSize = 7f
            out.crush = 4f
            out.deckAmount = Float.NaN
            Float.NaN
        }
        val io = stereo(sine(440f, 0.5f, 9_600))
        runRack(io, source)
        assertTrue(io.all { it.isFinite() })
    }

    @Test
    fun softClipKeepsTheOutputInRange() {
        val source = MixItParamSource { _, out ->
            out.reset()
            out.gain = 2f
            1f
        }
        val io = stereo(sine(440f, 0.9f, 4_800))
        runRack(io, source)
        assertTrue(peak(io, 0, io.size) <= 1.0001f)
        assertNotEquals(0f, peak(io, 0, io.size), 0f)
    }

    // ---- plan helpers ----

    private fun planFor(outEffect: MusicMixItEffect): MusicMixItPlan {
        val transition = MusicMixItTransition(
            fromSongId = "a",
            toSongId = "b",
            outStartMs = 60_000L,
            inStartMs = 4_000L,
            durationMs = 8_000L,
            outEffect = outEffect,
        )
        return MusicMixItPlanner.buildPlan(transition, 200_000L, 200_000L, null, null)
    }

    @Test
    fun planMapsMediaTimeToTransitionBeats() {
        val plan = planFor(MusicMixItEffect.ECHO)
        // no tempo data: a 120 BPM grid, half a second per beat
        assertEquals(0.0, plan.beatAtMediaMs(MusicMixItRole.Outgoing, 60_000.0), 1e-9)
        assertEquals(4.0, plan.beatAtMediaMs(MusicMixItRole.Outgoing, 62_000.0), 1e-9)
        assertEquals(3.0, plan.beatAtMediaMs(MusicMixItRole.Incoming, plan.inMediaAt(3f)), 1e-6)
        assertEquals(plan.exactSwapBeat.toDouble(), plan.beatAtMediaMs(MusicMixItRole.Incoming, plan.inCueMs.toDouble()), 1e-6)
    }

    @Test
    fun planEffectStateCarriesTheEchoAndLetsTheReturnsFade() {
        val plan = planFor(MusicMixItEffect.ECHO)
        val out = MusicMixItFxParams()
        val end = plan.effectEndBeat(MusicMixItRole.Outgoing)
        assertEquals(plan.exactLengthBeats + 10f + 1f, end, 1e-4f)
        assertEquals(1f, plan.effectState(MusicMixItRole.Outgoing, plan.exactLengthBeats * 0.9f, out), 1e-6f)
        assertTrue("the echo is being fed near the cut", out.echoSend > 0.3f)
        assertEquals(0.5f, plan.effectState(MusicMixItRole.Outgoing, end - 0.5f, out), 1e-4f)
        assertEquals(0f, plan.effectState(MusicMixItRole.Outgoing, end + 1f, out), 1e-6f)
        // after the window the dry is silent but nothing else is forced off
        plan.effectState(MusicMixItRole.Outgoing, plan.exactLengthBeats + 2f, out)
        assertEquals(0f, out.gain, 1e-6f)
    }

    @Test
    fun planEffectStateOfTheIncomingSideEndsAfterTheSettling() {
        val plan = planFor(MusicMixItEffect.CROSSFADE)
        val out = MusicMixItFxParams()
        val end = plan.effectEndBeat(MusicMixItRole.Incoming)
        assertEquals(plan.exactLengthBeats + 5f, end, 1e-4f)
        assertEquals(1f, plan.effectState(MusicMixItRole.Incoming, plan.exactLengthBeats, out), 1e-6f)
        assertEquals(0f, plan.effectState(MusicMixItRole.Incoming, end, out), 1e-6f)
    }
}
