package com.nuvio.tv.updater

import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AbiSelectorTest {
    private fun asset(name: String) = GitHubAssetDto(
        name = name,
        browserDownloadUrl = "https://example.test/$name"
    )

    private val releaseAssets = listOf(
        asset("Archi-OS-TV-1.2.0-beta.7-arm64-v8a-release.apk"),
        asset("Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk"),
        asset("Archi-OS-TV-1.2.0-beta.7-universal-release.apk")
    )

    @Test
    fun `32-bit install on a 64-bit capable device gets the v7a asset`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = "armeabi-v7a",
            is64Bit = false,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
            supported64BitAbis = listOf("arm64-v8a"),
            supported32BitAbis = listOf("armeabi-v7a", "armeabi")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk",
            AbiSelector.chooseBestApkAsset(releaseAssets, abi)?.name
        )
    }

    @Test
    fun `64-bit install gets arm64`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = "arm64-v8a",
            is64Bit = true,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            supported64BitAbis = listOf("arm64-v8a"),
            supported32BitAbis = listOf("armeabi-v7a")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-arm64-v8a-release.apk",
            AbiSelector.chooseBestApkAsset(releaseAssets, abi)?.name
        )
    }

    @Test
    fun `pure 32-bit device gets v7a`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = null,
            is64Bit = false,
            supportedAbis = listOf("armeabi-v7a", "armeabi"),
            supported32BitAbis = listOf("armeabi-v7a", "armeabi")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk",
            AbiSelector.chooseBestApkAsset(releaseAssets, abi)?.name
        )
    }

    @Test
    fun `missing ABI asset falls back to universal`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = "armeabi-v7a",
            is64Bit = false,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        val assets = listOf(
            asset("Archi-OS-TV-1.2.0-beta.7-arm64-v8a-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.7-universal-release.apk")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-universal-release.apk",
            AbiSelector.chooseBestApkAsset(assets, abi)?.name
        )
    }

    @Test
    fun `only an incompatible ABI is offered means no update`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = "armeabi-v7a",
            is64Bit = false,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        val assets = listOf(asset("Archi-OS-TV-1.2.0-beta.7-arm64-v8a-release.apk"))
        assertNull(AbiSelector.chooseBestApkAsset(assets, abi))
    }

    @Test
    fun `x86 does not match x86_64`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = "x86",
            is64Bit = false,
            supportedAbis = listOf("x86_64", "x86")
        )
        val assets = listOf(
            asset("Archi-OS-TV-1.2.0-beta.7-x86_64-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.7-x86-release.apk")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-x86-release.apk",
            AbiSelector.chooseBestApkAsset(assets, abi)?.name
        )
    }

    @Test
    fun `single universal asset works`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(asset("Archi-OS-TV-1.2.0-beta.7-universal-release.apk"))
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-universal-release.apk",
            AbiSelector.chooseBestApkAsset(assets, abi)?.name
        )
    }

    @Test
    fun `vlc engine add-on asset is never chosen as an app update`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(
            asset("vlc-engine-armeabi-v7a-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk")
        )
        assertEquals(
            "Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk",
            AbiSelector.chooseBestApkAsset(assets, abi)?.name
        )
    }

    @Test
    fun `only vlc engine asset means no app update`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(asset("vlc-engine-armeabi-v7a-release.apk"))
        assertNull(AbiSelector.chooseBestApkAsset(assets, abi))
    }

    @Test
    fun `companion and non main apk names are never updates`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(
            asset("Archi-OS-TV-1.2.0-beta.7-vlc-engine-armeabi-v7a-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.7-test-armeabi-v7a-release.apk"),
            asset("OtherApp-1.2.0-armeabi-v7a-release.apk")
        )
        assertNull(AbiSelector.chooseBestApkAsset(assets, abi))
    }

    @Test
    fun `duplicate compatible assets fail safely`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(
            asset("Archi-OS-TV-1.2.0-beta.7-armeabi-v7a-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.8-armeabi-v7a-release.apk")
        )
        assertNull(AbiSelector.chooseBestApkAsset(assets, abi))
    }

    @Test
    fun `duplicate universal fallback assets fail safely`() {
        val abi = DeviceAbiInfo(primaryCpuAbi = "armeabi-v7a", is64Bit = false)
        val assets = listOf(
            asset("Archi-OS-TV-1.2.0-beta.7-universal-release.apk"),
            asset("Archi-OS-TV-1.2.0-beta.8-universal-release.apk")
        )
        assertNull(AbiSelector.chooseBestApkAsset(assets, abi))
    }

    @Test
    fun `fallback never adds the other bitness from a full supported list`() {
        val abi = DeviceAbiInfo(
            primaryCpuAbi = null,
            is64Bit = false,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals(listOf("armeabi-v7a"), abi.preferredAbis())
        assertNull(
            AbiSelector.chooseBestApkAsset(
                listOf(asset("Archi-OS-TV-1.2.0-beta.7-arm64-v8a-release.apk")),
                abi
            )
        )
    }
}
