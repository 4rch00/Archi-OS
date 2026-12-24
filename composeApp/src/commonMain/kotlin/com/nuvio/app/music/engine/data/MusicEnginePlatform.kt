package com.nuvio.app.music.engine.data

import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineDispatcher

/** Platform pieces of the shared Music engine. */

/** Dispatcher for blocking/IO work. `Dispatchers.IO` is not public on Kotlin/Native. */
internal expect val musicIoDispatcher: CoroutineDispatcher

/** The device's language tag, in BCP-47 form (e.g. "en-US"). */
internal expect fun platformLocaleTag(): String

/** Lowercase SHA-1 hex of [bytes]. */
internal expect fun platformSha1Hex(bytes: ByteArray): String

/** Lowercase MD5 hex of [bytes]. */
internal expect fun platformMd5Hex(bytes: ByteArray): String

/** Unicode NFD normalization. */
internal expect fun platformNormalizeNfd(text: String): String

/** Unicode NFKC normalization. */
internal expect fun platformNormalizeNfkc(text: String): String

/** The Ktor engine for Innertube requests; each platform shares its own connection stack. */
internal expect fun createMusicHttpClientEngine(): HttpClientEngine

/** Current InnerTube language/region, used by the shared YouTube account client. */
internal expect fun innertubeCurrentLanguage(): String
internal expect fun innertubeCurrentRegion(): String
