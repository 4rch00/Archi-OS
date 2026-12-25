package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppUpdaterRepositoryTest {
    @Test
    fun channelsUseTheSameReleaseEndpointsAsTv() {
        assertEquals("releases?per_page=100", AppUpdaterRepository.releasePath(UpdateChannel.STABLE))
        assertEquals("releases?per_page=100", AppUpdaterRepository.releasePath(UpdateChannel.BETA))
    }

    @Test
    fun stableAcceptsReleasesFromAnyBranch() {
        listOf("main", "master", "cmp-rewrite", "1234567").forEach { branch ->
            val response = """{
                "tag_name": "v1.1.0", "target_commitish": "$branch",
                "assets": [{"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/app.apk"}]
            }"""
            assertEquals("v1.1.0", select(response, UpdateChannel.STABLE)?.tag)
        }
    }

    @Test
    fun stableRejectsLegacyBetaNamesEvenIfGithubMarksThemStable() {
        val response = """{
            "tag_name": "1.1.0", "name": "Beta 1.1.0 Hotfix",
            "assets": [{"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/app.apk"}]
        }"""
        assertNull(select(response, UpdateChannel.STABLE))
    }

    @Test
    fun betaSkipsReleasesWithoutAnApkAndSortsByVersion() {
        val response = """[
            {"tag_name": "1.1.0-beta.9", "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/beta9.apk"}]},
            {"tag_name": "1.2.0", "assets": [
                {"name": "app.ipa", "browser_download_url": "https://example.com/app.ipa"}]},
            {"tag_name": "1.1.0-beta.10", "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/beta10.apk"}]}
        ]"""
        assertEquals("1.1.0-beta.10", select(response, UpdateChannel.BETA)?.tag)
    }

    @Test
    fun betaNumbersWithoutADotCompareNumerically() {
        val response = """[
            {"tag_name": "0.6.6-beta9", "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/beta9.apk"}]},
            {"tag_name": "0.6.6-beta10", "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/beta10.apk"}]}
        ]"""
        assertEquals("0.6.6-beta10", select(response, UpdateChannel.BETA)?.tag)
    }

    @Test
    fun beta10IsNewerThanBeta9WithoutADot() {
        assertTrue(VersionUtils.isRemoteNewer("0.6.6-beta10", "0.6.6-beta9"))
        assertFalse(VersionUtils.isRemoteNewer("0.6.6-beta9", "0.6.6-beta10"))
        assertFalse(VersionUtils.isRemoteNewer("0.6.6-beta10", "0.6.6-beta10"))
    }

    @Test
    fun betaReceivesFinalPromotion() {
        val response = """[
            {"tag_name": "1.1.0-beta.10", "prerelease": true, "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/beta.apk"}]},
            {"tag_name": "1.1.0", "assets": [
                {"name": "Archi-OS-Mobile-1.apk", "browser_download_url": "https://example.com/stable.apk"}]}
        ]"""
        assertEquals("1.1.0", select(response, UpdateChannel.BETA)?.tag)
    }

    @Test
    fun apkSelectionPreservesDeviceAbiPreference() {
        val response = """{
            "tag_name": "1.1.0", "assets": [
                {"name": "Archi-OS-Mobile-universal.apk", "browser_download_url": "https://example.com/universal.apk"},
                {"name": "Archi-OS-Mobile-arm64-v8a.apk", "browser_download_url": "https://example.com/arm64.apk"},
                {"name": "Archi-OS-Mobile-x86_64.apk", "browser_download_url": "https://example.com/x86.apk"}
            ]
        }"""
        assertEquals("Archi-OS-Mobile-arm64-v8a.apk", select(response, UpdateChannel.STABLE)?.assetName)
        assertEquals(
            "Archi-OS-Mobile-universal.apk",
            AppUpdaterRepository.selectUpdate("[$response]", UpdateChannel.STABLE, listOf("armeabi-v7a"))?.assetName,
        )
    }

    @Test
    fun ignoresTheOtherAppsInTheSharedRepository() {
        val response = """[
            {"tag_name": "9.0.0", "assets": [
                {"name": "Archi-OS-TV-9.0.0-arm64-v8a-release.apk", "browser_download_url": "https://example.com/tv.apk"},
                {"name": "Archi-OS-Windows-x64-9.0.0.msi", "browser_download_url": "https://example.com/pc.msi"}]},
            {"tag_name": "1.0.0", "assets": [
                {"name": "Archi-OS-Mobile-1.0.0-arm64-v8a.apk", "browser_download_url": "https://example.com/phone.apk"}]}
        ]"""
        assertEquals("1.0.0", select(response, UpdateChannel.STABLE)?.tag)
    }

    /** GitHub answers with a list; a test about one release may write just that one. */
    private fun select(response: String, channel: UpdateChannel): AppUpdate? = AppUpdaterRepository.selectUpdate(
        if (response.trimStart().startsWith("{")) "[$response]" else response,
        channel,
        listOf("arm64-v8a"),
    )
}
