package com.nuvio.app.music

/** No output capability probe on iOS yet; report not lossless-capable. */
internal actual fun ensureLosslessOutputWatcher() = Unit

internal actual fun currentLosslessOutputState(): MusicLosslessOutput.State =
    MusicLosslessOutput.State()
