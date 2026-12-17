package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the current device has an output that can carry lossless audio.
 *
 * This is deliberately conservative, and it is not a bit-perfect claim: standard Android audio
 * still passes through the system mixer. It answers the narrower question an addon's
 * `checkValidLossless` asks — can the attached output accept a lossless stream at all?
 *
 * HDMI, USB audio, wired/line-out and docks count. Bluetooth counts only when Android names a
 * lossless codec; plain A2DP (SBC/AAC) does not. TV speakers do not. iOS has no equivalent
 * output probe yet, so it reports not capable.
 */
object MusicLosslessOutput {
    enum class Kind(val label: String) {
        HDMI("HDMI"),
        USB("USB audio"),
        WIRED("wired output"),
        DOCK("dock"),
        BLUETOOTH("Bluetooth")
    }

    data class State(
        val capable: Boolean = false,
        val via: Kind? = null
    ) {
        val label: String
            get() = when {
                capable && via != null -> "Lossless-capable output: ${via.label}"
                capable -> "Lossless-capable output"
                else -> "Current output can't carry lossless audio"
            }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    val capable: Boolean get() = _state.value.capable

    fun init() {
        ensureLosslessOutputWatcher()
        refresh()
    }

    fun refresh() {
        _state.value = currentLosslessOutputState()
    }

    internal fun publish(state: State) {
        _state.value = state
    }
}

/** Starts listening for output-device changes where the platform supports it. */
internal expect fun ensureLosslessOutputWatcher()

/** Current lossless-output capability of the attached audio devices. */
internal expect fun currentLosslessOutputState(): MusicLosslessOutput.State
