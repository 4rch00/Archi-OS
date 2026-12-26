package com.nuvio.app.core.ui

import com.nuvio.app.features.addons.desktopHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

// The standard client loads only five pictures of one server at a time, too few for a wide start page.
internal actual fun imageHttpClient(): HttpClient = HttpClient(OkHttp) {
    engine { preconfigured = desktopHttpClient }
}
