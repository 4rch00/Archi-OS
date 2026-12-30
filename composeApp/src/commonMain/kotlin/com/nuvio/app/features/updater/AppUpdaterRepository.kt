package com.nuvio.app.features.updater

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_github_api_error
import org.jetbrains.compose.resources.getString

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String? = null,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long? = null,
    @SerialName("content_type") val contentType: String? = null,
)

internal class NoChannelReleaseException : IllegalStateException()

internal const val GITHUB_API_BASE = "https://api.github.com"
internal const val APK_PREFIX = "Archi-OS-Mobile-"
/** By the repository's number, which stays the same when the repository is renamed. */
internal const val GITHUB_RELEASES_REPO = "repositories/1511286193"
/** The newest release in the same form, as a file on the release itself: without GitHub's limit of requests per hour. */
internal const val ARCHI_RELEASE_FILE = "https://github.com/4rch00/Archi-OS/releases/latest/download/releases.json"
internal const val GITHUB_OWNER = "4rch00"
internal const val GITHUB_REPO = "Archi-OS"

internal object AppUpdaterRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getLatestChannelUpdate(channel: UpdateChannel): Result<AppUpdate> = runCatching {
        val list = httpRequestRaw(
            method = "GET",
            url = "$GITHUB_API_BASE/$GITHUB_RELEASES_REPO/${releasePath(channel)}",
            headers = mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to "NuvioMobile",
            ),
            body = "",
        )
        // GitHub answers 60 of these an hour per internet connection, for all apps on it together.
        val response = if (list.status == 403 || list.status == 429) {
            runCatching {
                httpRequestRaw(
                    method = "GET",
                    url = ARCHI_RELEASE_FILE,
                    headers = mapOf("User-Agent" to "NuvioMobile"),
                    body = "",
                )
            }.getOrNull()?.takeIf { it.status in 200..299 } ?: list
        } else {
            list
        }
        currentCoroutineContext().ensureActive()
        if (response.status == 404) throw NoChannelReleaseException()
        if (response.status !in 200..299) {
            error(getString(Res.string.updates_github_api_error, response.status))
        }
        selectUpdate(response.body, channel, AppUpdaterPlatform.getSupportedAbis())
            ?: throw NoChannelReleaseException()
    }

    internal fun releasePath(channel: UpdateChannel): String = when (channel) {
        // Windows, TV and phone share one repository, so the newest release need not hold a phone APK.
        UpdateChannel.STABLE, UpdateChannel.BETA -> "releases?per_page=100"
    }

    internal fun selectUpdate(
        responseBody: String,
        channel: UpdateChannel,
        supportedAbis: List<String>,
    ): AppUpdate? {
        val releases = json.decodeFromString<List<GitHubReleaseDto>>(responseBody)
        return ReleaseSelector.eligibleReleases(releases, channel).firstNotNullOfOrNull { release ->
            val asset = chooseBestApkAsset(release.assets, supportedAbis) ?: return@firstNotNullOfOrNull null
            val tag = release.tagName?.takeIf { VersionUtils.parse(it) != null }
                ?: release.name.orEmpty()
            AppUpdate(
                tag = tag,
                title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                // Below this line stands what is only for the web page.
                notes = release.body.orEmpty().substringBefore("<!-- page -->").trim(),
                releaseUrl = release.htmlUrl,
                assetName = asset.name,
                assetUrl = asset.browserDownloadUrl,
                assetSizeBytes = asset.size,
            )
        }
    }

    private fun chooseBestApkAsset(
        assets: List<GitHubAssetDto>,
        supportedAbis: List<String>,
    ): GitHubAssetDto? {
        // The TV app is published in the same place and must never be offered here.
        val apkAssets = assets.filter { asset ->
            asset.name.startsWith(APK_PREFIX, ignoreCase = true) && asset.name.endsWith(".apk", ignoreCase = true)
        }
        for (abi in supportedAbis) {
            apkAssets.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it }
        }
        return apkAssets.firstOrNull { asset ->
            val name = asset.name.lowercase()
            name.contains("universal") || name.contains("all")
        } ?: apkAssets.firstOrNull()
    }
}
