package com.nuvio.app.music.engine.data

import com.nuvio.app.features.plugins.cryptointerop.CC_MD5
import com.nuvio.app.features.plugins.cryptointerop.CC_MD5_DIGEST_LENGTH
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA1
import com.nuvio.app.features.plugins.cryptointerop.CC_SHA1_DIGEST_LENGTH
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.refTo
import platform.Foundation.NSString
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.precomposedStringWithCompatibilityMapping

internal actual fun platformLocaleTag(): String {
    val languages = NSUserDefaults.standardUserDefaults.arrayForKey("AppleLanguages")
    return (languages?.firstOrNull() as? String)?.takeIf { it.isNotBlank() } ?: "en"
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformSha1Hex(bytes: ByteArray): String {
    val output = UByteArray(CC_SHA1_DIGEST_LENGTH.toInt())
    CC_SHA1(bytes.refTo(0), bytes.size.toUInt(), output.refTo(0))
    return output.joinToString("") { b -> b.toString(16).padStart(2, '0') }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformMd5Hex(bytes: ByteArray): String {
    val output = UByteArray(CC_MD5_DIGEST_LENGTH.toInt())
    CC_MD5(bytes.refTo(0), bytes.size.toUInt(), output.refTo(0))
    return output.joinToString("") { b -> (b.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformNormalizeNfd(text: String): String =
    NSString.create(string = text).decomposedStringWithCanonicalMapping

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformNormalizeNfkc(text: String): String =
    NSString.create(string = text).precomposedStringWithCompatibilityMapping

internal actual fun createMusicHttpClientEngine(): HttpClientEngine = Darwin.create()

/** On Native, `kotlinx.coroutines.IO` is a separate extension property on Dispatchers. */
internal actual val musicIoDispatcher: CoroutineDispatcher = Dispatchers.IO
