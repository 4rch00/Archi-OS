package com.nuvio.app.core.network

import io.ktor.client.engine.HttpClientEngine

internal actual object DnsPlatform {
    actual val isSupported: Boolean = false

    actual fun load(): String? = null

    actual fun save(storageId: String) = Unit

    actual fun apply(provider: DnsProvider) = Unit
}

internal actual fun platformHttpEngine(): HttpClientEngine? = null
