package com.nuvio.app.core.sync

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Whether somebody is looking at the app. Everything that asks again every now and then waits
 * here first, so that nothing uses battery or data while the app is in a pocket, even when music
 * or a download keeps it alive.
 */
internal object AppOnScreen {
    private val visible: StateFlow<Boolean> by lazy {
        AppForegroundMonitor.events()
            .map { it == AppVisibility.Foreground }
            .flowOn(Dispatchers.Main)
            .stateIn(CoroutineScope(SupervisorJob() + Dispatchers.Default), SharingStarted.Eagerly, true)
    }

    /** Set by the platform: paid mobile data rather than Wi-Fi. */
    @Volatile var onMobileData: () -> Boolean = { false }

    /** Goes on straight away while the app is open, otherwise when it is opened again. */
    suspend fun wait() {
        visible.first { it }
    }
}
