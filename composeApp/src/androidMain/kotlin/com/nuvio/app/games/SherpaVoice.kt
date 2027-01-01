@file:Suppress("unused")

package com.k2fsa.sherpa.onnx

/*
 * The part of sherpa-onnx's own interface that is needed to speak (https://github.com/k2-fsa/sherpa-onnx, Apache 2.0).
 * The library looks these classes and their fields up by name, so none of them may be renamed.
 */
class OfflineTtsVitsModelConfig(var model: String = "", var lexicon: String = "", var tokens: String = "", var dataDir: String = "", var dictDir: String = "", var noiseScale: Float = 0.667f, var noiseScaleW: Float = 0.8f, var lengthScale: Float = 1f)
class OfflineTtsMatchaModelConfig(var acousticModel: String = "", var vocoder: String = "", var lexicon: String = "", var tokens: String = "", var dataDir: String = "", var dictDir: String = "", var noiseScale: Float = 1f, var lengthScale: Float = 1f)
class OfflineTtsKokoroModelConfig(var model: String = "", var voices: String = "", var tokens: String = "", var dataDir: String = "", var lexicon: String = "", var lang: String = "", var dictDir: String = "", var lengthScale: Float = 1f)
class OfflineTtsZipVoiceModelConfig(var tokens: String = "", var encoder: String = "", var decoder: String = "", var vocoder: String = "", var dataDir: String = "", var lexicon: String = "", var featScale: Float = 0.1f, var tShift: Float = 0.5f, var targetRms: Float = 0.1f, var guidanceScale: Float = 1f)
class OfflineTtsKittenModelConfig(var model: String = "", var voices: String = "", var tokens: String = "", var dataDir: String = "", var lengthScale: Float = 1f, var lexicon: String = "")
class OfflineTtsPocketModelConfig(var lmFlow: String = "", var lmMain: String = "", var encoder: String = "", var decoder: String = "", var textConditioner: String = "", var vocabJson: String = "", var tokenScoresJson: String = "", var voiceEmbeddingCacheCapacity: Int = 50)
class OfflineTtsSupertonicModelConfig(var durationPredictor: String = "", var textEncoder: String = "", var vectorEstimator: String = "", var vocoder: String = "", var ttsJson: String = "", var unicodeIndexer: String = "", var voiceStyle: String = "")

class OfflineTtsModelConfig(
    var vits: OfflineTtsVitsModelConfig = OfflineTtsVitsModelConfig(), var matcha: OfflineTtsMatchaModelConfig = OfflineTtsMatchaModelConfig(), var kokoro: OfflineTtsKokoroModelConfig = OfflineTtsKokoroModelConfig(),
    var zipvoice: OfflineTtsZipVoiceModelConfig = OfflineTtsZipVoiceModelConfig(), var kitten: OfflineTtsKittenModelConfig = OfflineTtsKittenModelConfig(), var pocket: OfflineTtsPocketModelConfig = OfflineTtsPocketModelConfig(),
    var supertonic: OfflineTtsSupertonicModelConfig = OfflineTtsSupertonicModelConfig(), var numThreads: Int = 1, var debug: Boolean = false, var provider: String = "cpu",
)
class OfflineTtsConfig(var model: OfflineTtsModelConfig = OfflineTtsModelConfig(), var ruleFsts: String = "", var ruleFars: String = "", var maxNumSentences: Int = 1, var silenceScale: Float = 0.2f)

class GenerationConfig(
    var silenceScale: Float = 0.2f, var speed: Float = 1f, var sid: Int = 0, var referenceAudio: FloatArray? = null, var referenceSampleRate: Int = 0, var referenceText: String? = null,
    var numSteps: Int = 5, var extra: Map<String, String>? = null, var phonemeCodepoints: Array<IntArray>? = null, var tokens: Array<Array<String>>? = null,
)
class GeneratedAudio(val samples: FloatArray, val sampleRate: Int)

/** One open model. The library has to be loaded before. */
class OfflineTts(config: OfflineTtsConfig) {
    private var ptr = newFromFile(config)
    val works: Boolean get() = ptr != 0L

    fun generate(text: String, config: GenerationConfig): GeneratedAudio? = if (ptr == 0L) null else generateWithConfigImpl(ptr, text, config, null)

    fun close() {
        if (ptr != 0L) delete(ptr)
        ptr = 0
    }

    private external fun newFromFile(config: OfflineTtsConfig): Long
    private external fun delete(ptr: Long)
    private external fun generateWithConfigImpl(ptr: Long, text: String, config: GenerationConfig, callback: ((FloatArray) -> Int)?): GeneratedAudio?
}
