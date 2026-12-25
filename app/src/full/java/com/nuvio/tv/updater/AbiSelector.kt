package com.nuvio.tv.updater

import android.content.Context
import android.os.Build
import android.os.Process
import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import java.io.File

/**
 * The ABI of the install that is running, not just what the device could run.
 *
 * `Build.SUPPORTED_ABIS` describes every ABI the device/OS supports. On a 64-bit Fire TV it
 * starts with `arm64-v8a` even when the person installed the 32-bit `armeabi-v7a` APK, so
 * selecting an update from that list alone moved them to a 64-bit APK the running 32-bit
 * install cannot update into. The app's native library folder and process bitness describe the
 * install actually on the device.
 */
internal data class DeviceAbiInfo(
    val primaryCpuAbi: String?,
    val is64Bit: Boolean,
    val supportedAbis: List<String> = emptyList(),
    val supported64BitAbis: List<String> = emptyList(),
    val supported32BitAbis: List<String> = emptyList()
) {
    /** ABIs this installed app can actually receive as an in-place update, best first. */
    fun preferredAbis(): List<String> {
        val ordered = ArrayList<String>()
        fun add(abi: String?) {
            val normalized = normalize(abi) ?: return
            if (normalized !in ordered) ordered += normalized
        }

        add(primaryCpuAbi)
        val compat = if (is64Bit) {
            supported64BitAbis.ifEmpty { supportedAbis.filter(::is64BitAbi) }
        } else {
            supported32BitAbis.ifEmpty { supportedAbis.filterNot(::is64BitAbi) }
        }
        compat.forEach(::add)
        // Some old television builds only report the full list. Never fall back to the other
        // bitness: a 32-bit process cannot load the 64-bit native libraries.
        if (ordered.isEmpty()) {
            supportedAbis
                .filter { if (is64Bit) is64BitAbi(it) else !is64BitAbi(it) }
                .forEach(::add)
        }
        return ordered
    }

    private companion object {
        fun normalize(raw: String?): String? {
            val abi = raw?.trim()?.lowercase().orEmpty()
            return when (abi) {
                "arm64-v8a", "arm64" -> "arm64-v8a"
                "armeabi-v7a", "armeabi", "arm" -> "armeabi-v7a"
                "x86_64", "x64" -> "x86_64"
                "x86", "i386", "i686" -> "x86"
                else -> null
            }
        }

        fun is64BitAbi(raw: String): Boolean =
            raw.equals("arm64-v8a", ignoreCase = true) ||
                raw.equals("arm64", ignoreCase = true) ||
                raw.equals("x86_64", ignoreCase = true)
    }
}

internal object AbiSelector {

    // An ABI token surrounded by the separators versioned release asset names use, so "x86"
    // does not match "x86_64" and a version string cannot look like an ABI.
    private val abiToken = Regex(
        "(?:^|[-_.])(arm64-v8a|armeabi-v7a|x86_64|x86)(?=$|[-_.])",
        RegexOption.IGNORE_CASE
    )

    /** Only Archi OS TV release APKs (the same releases can hold the phone app); companion, test and debug packages are never updates. */
    private fun isMainAppAsset(name: String): Boolean {
        val lower = name.lowercase()
        if (!lower.endsWith(".apk")) return false
        if (!lower.startsWith("archi-os-tv-")) return false
        return listOf("vlc-engine", "companion", "test", "debug").none { it in lower }
    }

    fun deviceAbiInfo(context: Context): DeviceAbiInfo {
        val appInfo = context.applicationInfo
        return DeviceAbiInfo(
            primaryCpuAbi = nativeDirAbi(appInfo.nativeLibraryDir),
            is64Bit = Process.is64Bit(),
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
            supported64BitAbis = Build.SUPPORTED_64_BIT_ABIS?.toList().orEmpty(),
            supported32BitAbis = Build.SUPPORTED_32_BIT_ABIS?.toList().orEmpty()
        )
    }

    fun chooseBestApkAsset(assets: List<GitHubAssetDto>, context: Context): GitHubAssetDto? =
        chooseBestApkAsset(assets, deviceAbiInfo(context))

    fun chooseBestApkAsset(assets: List<GitHubAssetDto>, abi: DeviceAbiInfo): GitHubAssetDto? {
        val apkAssets = assets.filter { isMainAppAsset(it.name) }
        if (apkAssets.isEmpty()) return null

        val preferred = abi.preferredAbis()

        // Exact token match against the installed app's ABI, in preference order. Duplicate
        // candidates for the same ABI are ambiguous: fail safely rather than pick blindly.
        for (want in preferred) {
            val matching = apkAssets.filter { assetToken(it.name) == want }
            if (matching.size > 1) return null
            matching.firstOrNull()?.let { return it }
        }

        // A single main APK with no ABI token is the universal fallback. Again, ambiguity fails safely.
        val universal = apkAssets.filter { asset ->
            assetToken(asset.name) == null || "universal" in asset.name.lowercase().split('-', '_', '.')
        }
        return universal.singleOrNull()
    }

    private fun assetToken(name: String): String? =
        abiToken.find(name)?.groupValues?.getOrNull(1)?.lowercase()

    private fun nativeDirAbi(nativeLibraryDir: String?): String? {
        val dir = nativeLibraryDir?.takeIf { it.isNotBlank() }?.let { File(it).name } ?: return null
        return when (dir.lowercase()) {
            "arm64" -> "arm64-v8a"
            "arm" -> "armeabi-v7a"
            "x86_64" -> "x86_64"
            "x86" -> "x86"
            else -> null
        }
    }
}
