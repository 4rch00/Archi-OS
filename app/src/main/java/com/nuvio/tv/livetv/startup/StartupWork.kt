package com.nuvio.tv.livetv.startup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Only speculative work waits here. A missing window or interrupted launch cannot block it forever. */
internal class StartupWindow {
    private val owner = MutableStateFlow<Any?>(null)

    fun begin(token: Any) { owner.value = token }
    fun finish(token: Any) { owner.compareAndSet(token, null) }

    suspend fun awaitReveal(limitMs: Long) {
        val token = owner.value ?: return
        withTimeoutOrNull(limitMs) { owner.first { it !== token } }
    }
}

internal val startupWork = StartupWindow()
