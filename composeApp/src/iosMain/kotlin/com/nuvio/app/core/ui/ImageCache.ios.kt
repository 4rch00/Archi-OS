package com.nuvio.app.core.ui

import io.ktor.client.HttpClient

internal actual fun imageHttpClient(): HttpClient = HttpClient()
