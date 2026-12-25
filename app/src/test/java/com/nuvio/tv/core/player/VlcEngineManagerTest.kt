package com.nuvio.tv.core.player

import com.nuvio.tv.data.remote.dto.GitHubAssetDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VlcEngineManagerTest {
    private fun asset(name: String) = GitHubAssetDto(
        name = name,
        browserDownloadUrl = "https://example.test/$name"
    )

    @Test
    fun `picks engine apk matching installed abi and ignores app apks`() {
        val assets = listOf(
            asset("NuvioOne-1.2.0-beta.7-armeabi-v7a-release.apk"),
            asset("vlc-engine-armeabi-v7a-release.apk"),
            asset("vlc-engine-arm64-v8a-release.apk")
        )
        assertEquals(
            "vlc-engine-armeabi-v7a-release.apk",
            VlcEngineManager.chooseEngineAsset(assets, "armeabi-v7a")?.name
        )
        assertEquals(
            "vlc-engine-arm64-v8a-release.apk",
            VlcEngineManager.chooseEngineAsset(assets, "arm64-v8a")?.name
        )
    }

    @Test
    fun `does not pick another abi engine`() {
        val assets = listOf(
            asset("vlc-engine-arm64-v8a-release.apk"),
            asset("NuvioOne-1.2.0-beta.7-armeabi-v7a-release.apk")
        )
        assertNull(VlcEngineManager.chooseEngineAsset(assets, "armeabi-v7a"))
    }

    @Test
    fun `rejects an untagged engine apk instead of guessing abi`() {
        val assets = listOf(asset("vlc-engine-release.apk"))
        assertNull(VlcEngineManager.chooseEngineAsset(assets, "armeabi-v7a"))
    }

    @Test
    fun `rejects ambiguous duplicate assets for the same abi`() {
        val assets = listOf(
            asset("vlc-engine-armeabi-v7a-release.apk"),
            asset("vlc-engine-armeabi-v7a-2.apk")
        )
        assertNull(VlcEngineManager.chooseEngineAsset(assets, "armeabi-v7a"))
    }

    @Test
    fun `ignores companion assets that are not engine apks`() {
        val assets = listOf(
            asset("NuvioOne-armeabi-v7a-release.apk"),
            asset("vlc-engine-armeabi-v7a-release.apk.sha256")
        )
        assertNull(VlcEngineManager.chooseEngineAsset(assets, "armeabi-v7a"))
    }

    @Test
    fun `x86 does not match x86_64`() {
        val assets = listOf(
            asset("vlc-engine-x86_64-release.apk"),
            asset("vlc-engine-x86-release.apk")
        )
        assertEquals(
            "vlc-engine-x86-release.apk",
            VlcEngineManager.chooseEngineAsset(assets, "x86")?.name
        )
    }

    @Test
    fun `cached vlc installer directory is deleted`() {
        val cacheDir = java.nio.file.Files.createTempDirectory("vlc-engine-cache-test").toFile()
        try {
            val dir = java.io.File(cacheDir, "vlc-engine")
            dir.mkdirs()
            val installer = java.io.File(dir, "vlc-engine.apk")
            installer.writeText("apk")
            org.junit.Assert.assertTrue(VlcEngineManager.deleteCachedInstaller(cacheDir))
            org.junit.Assert.assertFalse(installer.parentFile.exists())
        } finally {
            cacheDir.deleteRecursively()
        }
    }
}
