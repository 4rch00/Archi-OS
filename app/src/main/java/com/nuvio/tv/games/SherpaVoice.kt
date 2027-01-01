package com.nuvio.tv.games

import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts

// The speech library is already part of this app (Audio Sync); these make it read like the one on the PC and the phone.

internal val OfflineTts.works: Boolean get() = true

internal fun OfflineTts.generate(text: String, config: GenerationConfig): GeneratedAudio? = runCatching { generateWithConfig(text, config) }.getOrNull()

internal fun OfflineTts.close() = release()
