package com.nuvio.app.core.diagnostics

import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.currentDeviceClientMetadata
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.iosapp.liveTvReportText
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvPlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUUID
import platform.UIKit.UIDevice
import platform.UIKit.UIScreen

/** Wires the shared Settings "Send debug report" action to the iOS report builder. */
fun installIosDebugReportHost() {
    val configured = DebugReportConfig.DISCORD_WEBHOOK.isNotBlank()
    DebugReportHost.available = configured
    DebugReportHost.send = if (configured) {
        { runCatching { IosDebugReportBuilder.buildAndUpload() } }
    } else {
        null
    }
}

private object IosDebugReportBuilder {

    suspend fun buildAndUpload(): String = withContext(Dispatchers.Default) {
        val id = NSUUID().UUIDString.replace("-", "").take(8).uppercase()
        val raw = buildString {
            appendLine("Nuvio One M debug report")
            appendLine("ID: $id")
            appendLine("Generated: ${timestamp()}")

            section("APP")
            appendLine("version=${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})")
            appendLine("bundle=${bundleValue("CFBundleIdentifier")}")
            appendLine("bundleVersion=${bundleValue("CFBundleShortVersionString")} (${bundleValue("CFBundleVersion")})")
            appendLine("reportUpload=${if (DebugReportConfig.DISCORD_WEBHOOK.isBlank()) "not configured" else "configured"}")
            when (val auth = AuthRepository.state.value) {
                is AuthState.Authenticated -> {
                    appendLine("account=" + if (auth.isAnonymous) "local profile" else "signed in")
                    if (!auth.isAnonymous) {
                        appendLine("accountSupportCode=${supportCode(auth.userId)}")
                    }
                }
                AuthState.Unauthenticated -> appendLine("account=signed out")
                AuthState.Loading -> appendLine("account=loading")
            }

            section("LAST CRASH")
            appendLine("iOS crash logs are not readable from inside the app.")

            section("DEVICE")
            appendLine(deviceInfo())

            section("LIVE TV")
            appendLine(liveTvReportText().takeLast(24_000))

            section("RECENT LOG")
            appendLine(recentLog())
        }
        val report = DebugReport(
            id = id,
            fileName = "debug-report-$id.txt",
            text = DebugReportRedactor.redact(raw, DebugReportConfig.DISCORD_WEBHOOK),
        )
        // Keep a copy in Documents/livetv so it is visible in the Files app too.
        runCatching { LiveTvFiles.write("debug-report-${report.id}.txt", report.text) }
        upload(report)
        id
    }

    private fun supportCode(userId: String): String =
        LiveTvPlatform.sha256Hex(userId.trim().lowercase().encodeToByteArray()).take(10).uppercase()

    private fun StringBuilder.section(name: String) {
        appendLine()
        appendLine("== $name ==")
    }

    private fun timestamp(): String {
        val formatter = NSDateFormatter()
        formatter.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter.stringFromDate(NSDate())
    }

    private fun bundleValue(key: String): String =
        (NSBundle.mainBundle.objectForInfoDictionaryKey(key) as? String)?.takeIf { it.isNotBlank() } ?: "unknown"

    @OptIn(ExperimentalForeignApi::class)
    private fun deviceInfo(): String = buildString {
        val device = UIDevice.currentDevice
        val meta = currentDeviceClientMetadata()
        appendLine("platform=${meta.platform}")
        appendLine("model=${device.model}")
        appendLine("localizedModel=${device.localizedModel}")
        appendLine("idiom=${device.userInterfaceIdiom}")
        val screen = UIScreen.mainScreen.bounds.useContents {
            "${size.width.toInt()}x${size.height.toInt()}"
        }
        appendLine("screen=$screen @ ${UIScreen.mainScreen.scale}x")
        val process = NSProcessInfo.processInfo
        appendLine("physicalMemoryMb=${process.physicalMemory / 1_048_576uL}")
        appendLine("processorCount=${process.processorCount}")
    }

    private fun recentLog(maxLines: Int = 800): String {
        val lines = runCatching {
            InAppLogger.lines.value.takeLast(maxLines).joinToString("\n")
        }.getOrDefault("")
        return lines.ifBlank { "No recent log lines were available." }
    }

    private suspend fun upload(report: DebugReport) {
        val webhook = DebugReportConfig.DISCORD_WEBHOOK.trim()
        if (webhook.isBlank()) error("Debug reports are not configured in this build")
        val payload = "{\"content\":\"Debug report `${report.id}` - " +
            "${AppVersionConfig.VERSION_NAME} (${AppVersionConfig.VERSION_CODE})\"," +
            "\"username\":\"Nuvio One M Debug\",\"allowed_mentions\":{\"parse\":[]}}"
        val client = HttpClient(Darwin) {
            install(HttpTimeout) {
                requestTimeoutMillis = 45_000
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
            }
        }
        try {
            val response = client.post(webhook) {
                setBody(
                    MultiPartFormDataContent(
                        formData {
                            append("payload_json", payload)
                            append(
                                "file",
                                report.text.encodeToByteArray(),
                                Headers.build {
                                    append(HttpHeaders.ContentType, "text/plain; charset=utf-8")
                                    append(HttpHeaders.ContentDisposition, "filename=\"${report.fileName}\"")
                                },
                            )
                        },
                    ),
                )
            }
            runCatching { response.bodyAsText() }
            if (!response.status.isSuccess()) error("Upload failed (HTTP ${response.status.value})")
        } finally {
            client.close()
        }
    }
}
