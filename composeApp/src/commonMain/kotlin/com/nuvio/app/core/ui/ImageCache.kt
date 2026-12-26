package com.nuvio.app.core.ui

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.request.Options
import io.ktor.client.HttpClient
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/** Pictures that were loaded in the last days come from the disk at once, without asking the server. */
@OptIn(ExperimentalCoilApi::class)
internal class PosterCacheStrategy(
    private val fallback: CacheStrategy = CacheControlCacheStrategy(),
) : CacheStrategy by fallback {
    override suspend fun read(
        cacheResponse: NetworkResponse,
        networkRequest: NetworkRequest,
        options: Options,
    ): CacheStrategy.ReadResult {
        val age = Clock.System.now().toEpochMilliseconds() - cacheResponse.responseMillis
        return if (age in 0..FRESH_MS) {
            CacheStrategy.ReadResult(cacheResponse)
        } else {
            fallback.read(cacheResponse, networkRequest, options)
        }
    }

    private companion object {
        val FRESH_MS = 3.days.inWholeMilliseconds
    }
}

/** The client that loads pictures. */
internal expect fun imageHttpClient(): HttpClient
