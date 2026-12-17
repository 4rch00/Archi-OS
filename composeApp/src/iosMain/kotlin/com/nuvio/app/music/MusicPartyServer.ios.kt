package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Party Mode hosting is not available on iOS yet: the manager keeps its default stopped state
 * and every action is a no-op so the shared screens can call it safely.
 */
actual object MusicPartyManager {
    private val _state = MutableStateFlow(MusicPartyState())
    actual val state: StateFlow<MusicPartyState> = _state.asStateFlow()

    actual val isLocked: Boolean get() = _state.value.locked
    actual val needsApproval: Boolean get() = _state.value.requireApproval

    actual fun start() {
        // The LAN party server is Android-only for now.
    }

    actual fun stop() {
        _state.value = MusicPartyState()
    }

    actual fun setLocked(locked: Boolean) {
        _state.value = _state.value.copy(locked = locked)
    }

    actual fun setRequireApproval(required: Boolean) {
        _state.value = _state.value.copy(requireApproval = required)
    }

    actual fun approvePending(id: String) {
        // No pending requests can exist without a running party server.
    }

    actual fun rejectPending(id: String) {
        // No pending requests can exist without a running party server.
    }

    actual fun clearAdditions() {
        _state.value = _state.value.copy(additions = 0)
    }

    actual fun addedBy(videoId: String): String? = null

    internal actual fun forgetAddition(videoId: String) {
        // Nothing is recorded without a running party server.
    }
}
