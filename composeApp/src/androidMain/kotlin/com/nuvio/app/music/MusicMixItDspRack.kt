package com.nuvio.app.music

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.tanh

/**
 * Supplies the effect settings for one stretch of the transition. [paramsAt] fills [out] for the
 * transition [beat] and returns the level (0..1) of the echo and reverb returns, which the rack uses to
 * let the tails ring out and then die.
 */
fun interface MixItParamSource {
    fun paramsAt(beat: Float, out: MusicMixItFxParams): Float
}

/**
 * The whole Mix It effect chain for one song, working on interleaved float frames in place.
 *
 * Order per frame: capture ring and deck (backspin, tape stop, loop roll), bass hand-off, three-band
 * stems, centre and side cuts, low and high cut, phaser, crusher, gate, width / pan / orbit, then the dry
 * gain; echo, reverb and the riser noise are added after the dry gain so their tails outlive it.
 * Every parameter glides across the 64-frame block it changes in. Nothing here allocates once built.
 */
class MixItFxRack(private val sampleRate: Int, channels: Int) {
    private val stereo = channels >= 2
    private val p = MusicMixItFxParams()

    // bass hand-off crossover (4th order) and stem bands
    private val bassA = arrayOf(MixItBiquad(), MixItBiquad())
    private val bassB = arrayOf(MixItBiquad(), MixItBiquad())
    private val lowSplit = arrayOf(MixItBiquad(), MixItBiquad())
    private val highSplit = arrayOf(MixItBiquad(), MixItBiquad())
    private val vocHp = MixItBiquad()
    private val vocLp = MixItBiquad()
    private val sideHp = MixItBiquad()
    private val sideLp = MixItBiquad()

    // the sweepable cuts
    private val mainHp = arrayOf(MixItBiquad(), MixItBiquad())
    private val mainLp = arrayOf(MixItBiquad(), MixItBiquad())
    private var lastHpHz = -1f
    private var lastHpQ = -1f
    private var lastLpHz = -1f
    private var lastLpQ = -1f

    private val phaser = MixItPhaser(sampleRate)
    private val crusher = MixItCrusher()
    private val gate = MixItGate(sampleRate)
    private val echo = MixItEcho(sampleRate, (2.0 * sampleRate).toInt())
    private val reverb = MixItReverb(sampleRate)
    private val noise = MixItRiserNoise(sampleRate)
    private val deck = MixItDeck(DeckSeconds * sampleRate)
    private val orbit = MixItOrbitPosition()

    private val gainR = MixItRamp(1f)
    private val lowBandR = MixItRamp(1f)
    private val midBandR = MixItRamp(1f)
    private val highBandR = MixItRamp(1f)
    private val bassCutR = MixItRamp(0f)
    private val voiceR = MixItRamp(0f)
    private val sideR = MixItRamp(0f)
    private val hpWeightR = MixItRamp(0f)
    private val lpWeightR = MixItRamp(0f)
    private val phaserR = MixItRamp(0f)
    private val gateDepthR = MixItRamp(0f)
    private val widthR = MixItRamp(1f)
    private val panR = MixItRamp(0f)
    private val orbitR = MixItRamp(0f)
    private val echoSendR = MixItRamp(0f)
    private val reverbSendR = MixItRamp(0f)
    private val noiseR = MixItRamp(0f)
    private val wetR = MixItRamp(1f)
    private val deckMixR = MixItRamp(0f)
    private val deckRateR = MixItRamp(1f)

    private var fresh = true
    private var poisoned = false
    private var gateDivision = 4f
    private var gateDuty = 0.5f
    private var orbitBeats = 8f
    private var crushAmount = 0f
    private var deckKind = DeckNone
    private var loopWanted = false
    private var lastMark = -1f
    private var darkL = 0f
    private var darkR = 0f

    init {
        for (i in 0..1) {
            bassA[i].setHighPass(sampleRate, 200f, 0.707f)
            bassB[i].setHighPass(sampleRate, 200f, 0.707f)
            lowSplit[i].setLowPass(sampleRate, 250f, 0.707f)
            highSplit[i].setLowPass(sampleRate, 4_000f, 0.707f)
            mainHp[i].setPassThrough()
            mainLp[i].setPassThrough()
        }
        vocHp.setHighPass(sampleRate, 300f, 0.707f)
        vocLp.setLowPass(sampleRate, 4_000f, 0.707f)
        sideHp.setHighPass(sampleRate, 300f, 0.707f)
        sideLp.setLowPass(sampleRate, 4_000f, 0.707f)
    }

    /** Clears every filter, delay and ring, and the settings, so the next stretch starts from silence. */
    fun reset() {
        for (i in 0..1) {
            bassA[i].reset(); bassB[i].reset(); lowSplit[i].reset(); highSplit[i].reset()
            mainHp[i].reset(); mainLp[i].reset()
        }
        vocHp.reset(); vocLp.reset(); sideHp.reset(); sideLp.reset()
        phaser.reset()
        crusher.reset()
        gate.reset()
        echo.reset()
        reverb.reset()
        noise.reset()
        deck.reset()
        deckKind = DeckNone
        loopWanted = false
        lastMark = -1f
        darkL = 0f
        darkR = 0f
        lastHpHz = -1f
        lastLpHz = -1f
        fresh = true
        poisoned = false
    }

    /**
     * Runs [frames] interleaved frames of [io] through the chain. [startBeat] is the transition beat of the
     * first frame, [beatPerFrame] how far the beat moves per frame, [beatFrames] how many frames one beat
     * lasts (for the tempo-synced delays and loops).
     */
    fun process(
        io: FloatArray,
        frames: Int,
        startBeat: Double,
        beatPerFrame: Double,
        beatFrames: Float,
        source: MixItParamSource,
    ) {
        var done = 0
        var beat = startBeat
        while (done < frames) {
            val n = min(BlockFrames, frames - done)
            val endBeat = beat + n * beatPerFrame
            val wet = source.paramsAt(endBeat.toFloat(), p)
            prepare(n, beatFrames, wet)
            run(io, done, n, beat, beatPerFrame)
            if (poisoned) reset()
            beat = endBeat
            done += n
        }
    }

    private fun prepare(n: Int, beatFrames: Float, wet: Float) {
        val fr = if (fresh) 0 else n
        fresh = false
        val q = p

        gainR.set(fin(q.gain, 0f, 2f, 0f), fr)
        lowBandR.set(fin(q.lowBand, 0f, 2f, 1f), fr)
        midBandR.set(fin(q.midBand, 0f, 2f, 1f), fr)
        highBandR.set(fin(q.highBand, 0f, 2f, 1f), fr)
        bassCutR.set(fin(q.bassCut, 0f, 1f, 0f), fr)
        voiceR.set(if (stereo) fin(q.vocalCenterCut, 0f, 1f, 0f) else 0f, fr)
        sideR.set(if (stereo) fin(q.sideCut, 0f, 1f, 0f) else 0f, fr)

        // low cut: below ~30 Hz it is the same as no filter
        val lowHz = fin(q.lowCutHz, 0f, 20_000f, 0f)
        val hpQ = fin(q.resonance, 0.3f, 2f, 0.707f)
        if (lowHz > 30f) {
            if (MixItFilterMath.differs(lowHz, lastHpHz) || abs(hpQ - lastHpQ) > 0.01f) {
                for (b in mainHp) b.setHighPass(sampleRate, lowHz, hpQ)
                lastHpHz = lowHz
                lastHpQ = hpQ
            }
        }
        hpWeightR.set(MixItFilterMath.openWeight(lowHz, 30f, 45f), fr)

        // high cut: near the top of the band it is the same as no filter
        val highHz = fin(q.highCutHz, 20f, 24_000f, MusicMixItFxParams.OpenHz)
        val openLimit = min(19_000f, sampleRate * 0.43f)
        val closedLimit = openLimit * 0.78f
        if (highHz < openLimit) {
            if (MixItFilterMath.differs(highHz, lastLpHz) || abs(hpQ - lastLpQ) > 0.01f) {
                for (b in mainLp) b.setLowPass(sampleRate, highHz, hpQ)
                lastLpHz = highHz
                lastLpQ = hpQ
            }
        }
        lpWeightR.set(MixItFilterMath.closedWeight(highHz, closedLimit, openLimit), fr)

        phaser.setRateHz(fin(q.flangerRateHz, 0.05f, 10f, 0.3f))
        phaserR.set(fin(q.flangerMix, 0f, 1f, 0f), fr)
        crushAmount = fin(q.crush, 0f, 1f, 0f)
        crusher.configure(crushAmount)
        gateDepthR.set(fin(q.gateDepth, 0f, 1f, 0f), fr)
        gateDivision = fin(q.gateDivision, 0.5f, 16f, 4f)
        gateDuty = fin(q.gateDuty, 0.05f, 0.95f, 0.5f)
        widthR.set(if (stereo) fin(q.width, 0f, 2f, 1f) else 1f, fr)
        panR.set(if (stereo) fin(q.pan, -1f, 1f, 0f) else 0f, fr)
        orbitR.set(if (stereo) fin(q.orbit, 0f, 1f, 0f) else 0f, fr)
        orbitBeats = fin(q.orbitBeats, 1f, 64f, 8f)

        echo.feedback = fin(q.echoFeedback, 0f, 0.92f, 0.45f)
        echo.pingPong = q.echoPingPong
        echo.setTone(q.echoTone)
        echo.setDelayFrames(fin(q.echoBeats, 0.05f, 4f, 0.75f) * beatFrames, immediate = echoSendR.value <= 0.0001f)
        reverb.setRoom(q.reverbSize, fin(q.reverbFreeze / 0.55f, 0f, 1f, 0f))
        echoSendR.set(fin(q.echoSend, 0f, 1.5f, 0f), fr)
        reverbSendR.set(fin(q.reverbSend, 0f, 1.5f, 0f), fr)
        noiseR.set(fin(q.noiseLevel, 0f, 1f, 0f) * NoiseTrim, fr)
        noise.setCentre(q.noiseHz)
        wetR.set(fin(wet, 0f, 1f, 0f), fr)

        prepareDeck(n, beatFrames)
    }

    private fun prepareDeck(n: Int, beatFrames: Float) {
        loopWanted = false
        when (p.deck) {
            MusicMixItFxParams.Deck.SpinBack, MusicMixItFxParams.Deck.TapeStop -> {
                if (deckKind != DeckSpin) {
                    deck.engageSpin()
                    deckKind = DeckSpin
                    deckMixR.snap(1f)
                    deckRateR.snap(1f)
                }
                val amount = fin(p.deckAmount, 0f, 1f, 0f)
                val rate = if (p.deck == MusicMixItFxParams.Deck.SpinBack) {
                    MixItDeckCurves.spinBackRate(amount)
                } else {
                    MixItDeckCurves.tapeStopRate(amount)
                }
                deckRateR.set(rate, n)
            }

            MusicMixItFxParams.Deck.Loop -> {
                loopWanted = true
                val mark = fin(p.deckMark, 0f, 1_000f, 0f)
                if (deckKind != DeckLoop || mark != lastMark) {
                    deck.startLoop((fin(p.deckAmount, 0.05f, 4f, 1f) * beatFrames).toInt())
                    lastMark = mark
                    if (deckKind != DeckLoop) {
                        deckKind = DeckLoop
                        deckMixR.snap(0f)
                        deckMixR.set(1f, LoopBlendFrames)
                    }
                } else {
                    deckMixR.set(1f, n)
                }
            }

            MusicMixItFxParams.Deck.Live -> {
                if (deckKind == DeckLoop) deckMixR.set(0f, LoopBlendFrames) else deckKind = DeckNone
                lastMark = -1f
            }
        }
    }

    private fun run(io: FloatArray, offset: Int, n: Int, beat: Double, beatPerFrame: Double) {
        val ch = if (stereo) 2 else 1
        var f = 0
        while (f < n) {
            val base = (offset + f) * ch
            var l = io[base]
            var r = if (stereo) io[base + 1] else l
            val beatNow = beat + f * beatPerFrame

            // capture and deck
            deck.write(l, r)
            if (deckKind == DeckSpin) {
                deck.spin(deckRateR.next())
                l = deck.outL
                r = deck.outR
            } else if (deckKind == DeckLoop) {
                deck.loopStep()
                val m = deckMixR.next()
                l += (deck.outL - l) * m
                r += (deck.outR - r) * m
            }

            // bass hand-off: the song moves from its full sound to a steep 24 dB/oct cut at 200 Hz (and back)
            val bc = bassCutR.next()
            val hiL = bassB[0].process(bassA[0].process(l))
            l += bc * (hiL - l)
            if (stereo) {
                val hiR = bassB[1].process(bassA[1].process(r))
                r += bc * (hiR - r)
            }

            // low / mid / high stems
            val lb = lowBandR.next()
            val mb = midBandR.next()
            val hb = highBandR.next()
            val loL = lowSplit[0].process(l)
            val lpL4 = highSplit[0].process(l)
            l = loL * lb + (lpL4 - loL) * mb + (l - lpL4) * hb
            if (stereo) {
                val loR = lowSplit[1].process(r)
                val lpR4 = highSplit[1].process(r)
                r = loR * lb + (lpR4 - loR) * mb + (r - lpR4) * hb
            }

            // voice (centre) and instrument (side) cuts in the mid band
            val vc = voiceR.next()
            val sc = sideR.next()
            if (stereo) {
                val mid = 0.5f * (l + r)
                val side = 0.5f * (l - r)
                val bm = vocLp.process(vocHp.process(mid))
                val bs = sideLp.process(sideHp.process(side))
                val cut = vc * bm
                val sideCut = sc * bs
                l -= cut + sideCut
                r -= cut - sideCut
            }

            // sweepable cuts
            val hw = hpWeightR.next()
            val hpL = mainHp[0].process(l)
            val hpOutL = l + (hpL - l) * hw
            var hpOutR = r
            if (stereo) {
                val hpR = mainHp[1].process(r)
                hpOutR = r + (hpR - r) * hw
            }
            val lw = lpWeightR.next()
            val lpL = mainLp[0].process(hpOutL)
            l = hpOutL + (lpL - hpOutL) * lw
            if (stereo) {
                val lpR = mainLp[1].process(hpOutR)
                r = hpOutR + (lpR - hpOutR) * lw
            } else {
                r = l
            }

            // phaser, crusher, gate
            val pm = phaserR.next()
            if (pm > 0.0005f) {
                phaser.process(l, r, pm)
                l = phaser.outL
                r = phaser.outR
            }
            if (crushAmount > 0.001f) {
                l = crusher.process(0, l)
                r = crusher.process(1, r)
            }
            val gd = gateDepthR.next()
            if (gd > 0.001f) {
                val chop = gate.next(MixItGateShape.isOpen(beatNow, gateDivision, gateDuty), gd)
                l *= chop
                r *= chop
            } else {
                gate.reset()
            }

            // width, pan and the orbit
            if (stereo) {
                val w = widthR.next()
                if (w != 1f) {
                    val mid = 0.5f * (l + r)
                    val side = 0.5f * (l - r) * w
                    l = mid + side
                    r = mid - side
                }
                var pan = panR.next()
                val ob = orbitR.next()
                var behind = 0f
                if (ob > 0.001f) {
                    orbit.update(beatNow, orbitBeats, ob)
                    pan += orbit.pan
                    behind = orbit.behind
                }
                if (behind > 0.001f) {
                    // behind the listener the sound is duller and a little quieter
                    darkL += DarkCoef * (l - darkL)
                    darkR += DarkCoef * (r - darkR)
                    val dark = 0.7f * behind
                    val level = 1f - 0.2f * behind
                    l = (l + (darkL - l) * dark) * level
                    r = (r + (darkR - r) * dark) * level
                } else {
                    darkL = l
                    darkR = r
                }
                if (pan != 0f) {
                    val pc = pan.coerceIn(-1f, 1f)
                    l *= MixItBalance.left(pc)
                    r *= MixItBalance.right(pc)
                }
            }

            // dry, then the returns
            val g = gainR.next()
            var oL = l * g
            var oR = r * g
            val es = echoSendR.next()
            echo.process(l * es, r * es)
            val rs = reverbSendR.next()
            reverb.process((l + r) * 0.5f * rs)
            val wl = wetR.next()
            oL += (echo.outL + reverb.outL) * wl
            oR += (echo.outR + reverb.outR) * wl
            val nl = noiseR.next()
            if (nl > 0.0001f) {
                val nz = noise.next() * nl
                oL += nz
                oR += nz
            }

            if (!oL.isFinite() || !oR.isFinite()) {
                poisoned = true
                oL = 0f
                oR = 0f
            }
            io[base] = softClip(oL)
            if (stereo) io[base + 1] = softClip(oR)
            f++
        }
        if (deckKind == DeckLoop && !loopWanted && deckMixR.value <= 0.0005f) deckKind = DeckNone
    }

    private fun fin(x: Float, lo: Float, hi: Float, fallback: Float): Float =
        if (x.isFinite()) x.coerceIn(lo, hi) else fallback

    private fun softClip(x: Float): Float {
        val a = abs(x)
        if (a <= ClipKnee) return x
        val y = ClipKnee + (1f - ClipKnee) * tanh((a - ClipKnee) / (1f - ClipKnee))
        return if (x < 0f) -y else y
    }

    private companion object {
        const val BlockFrames = 64
        const val DeckSeconds = 6
        const val LoopBlendFrames = 96
        const val DeckNone = 0
        const val DeckSpin = 1
        const val DeckLoop = 2
        const val NoiseTrim = 0.8f
        const val DarkCoef = 0.22f
        const val ClipKnee = 0.92f
    }
}
