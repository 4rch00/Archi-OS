package com.nuvio.app.music.engine.data

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

internal actual fun platformLocaleTag(): String = Locale.getDefault().toLanguageTag()

internal actual fun platformSha1Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-1").digest(bytes)
        .joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }

internal actual fun platformMd5Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("MD5").digest(bytes)
        .joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }

internal actual fun platformNormalizeNfd(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD)

internal actual fun platformNormalizeNfkc(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC)

internal actual fun createMusicHttpClientEngine(): HttpClientEngine =
    OkHttp.create { preconfigured = Http.client }

internal actual val musicIoDispatcher: CoroutineDispatcher = Dispatchers.IO

internal actual fun innertubeCurrentLanguage(): String =
    com.nuvio.app.music.engine.data.innertube.Innertube.currentLanguage

internal actual fun innertubeCurrentRegion(): String =
    com.nuvio.app.music.engine.data.innertube.Innertube.currentRegion
