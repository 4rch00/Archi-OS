package com.nuvio.tv.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.nuvio.tv.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Verifies that a downloaded/session APK is a compatible, newer update for this installed app
 * before Android's installer is allowed to see it.
 */
internal object UpdateApkVerifier {

    fun verify(context: Context, apkFile: File): Result<Unit> = runCatching {
        if (!apkFile.isFile) error("The downloaded update file is missing.")
        val packageManager = context.packageManager
        val flags = signingFlags()
        val archive = packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: error("The downloaded file isn't a valid update package.")
        if (archive.packageName != context.packageName) {
            error("The downloaded update is for another app.")
        }
        val installed = currentPackageInfo(context, packageManager, flags)
            ?: error("Couldn't verify the installed app before updating.")
        if (longVersionCode(archive) <= longVersionCode(installed)) {
            error("The downloaded update isn't newer than the installed app.")
        }
        val archiveVersion = archive.versionName
        val installedVersion = installed.versionName ?: BuildConfig.VERSION_NAME
        if (!VersionUtils.isRemoteNewer(archiveVersion, installedVersion)) {
            error("The downloaded update version isn't newer than the installed app.")
        }
        if (!sameSigner(installed, archive)) {
            error("The downloaded update isn't signed by the installed app's signer.")
        }
        verifyAbi(context, apkFile)
    }

    private fun currentPackageInfo(
        context: Context,
        packageManager: PackageManager,
        flags: Int
    ): PackageInfo? =
        try {
            packageManager.getPackageInfo(context.packageName, flags)
        } catch (_: Throwable) {
            null
        }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun longVersionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signerDigests(info: PackageInfo): Set<String>? {
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: info.signatures
        } else {
            info.signatures
        } ?: return null
        if (certificates.isEmpty()) return null
        return certificates.mapTo(HashSet()) { certificate ->
            MessageDigest.getInstance("SHA-256")
                .digest(certificate.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
        }
    }

    private fun sameSigner(installed: PackageInfo, archive: PackageInfo): Boolean {
        val expected = signerDigests(installed) ?: return false
        val actual = signerDigests(archive) ?: return false
        return expected == actual
    }

    private fun verifyAbi(context: Context, apkFile: File) {
        val preferred = AbiSelector.deviceAbiInfo(context).preferredAbis()
        if (preferred.isEmpty()) error("This device's ABI couldn't be determined.")
        val apkAbis = ZipFile(apkFile).use { zip ->
            zip.entries().asSequence().mapNotNull { entry ->
                val match = LIB_ABI.find(entry.name) ?: return@mapNotNull null
                match.groupValues[1]
            }.toSet()
        }
        if (preferred.none { it in apkAbis }) {
            error("The downloaded update doesn't include this device's ABI.")
        }
    }

    private val LIB_ABI = Regex("^lib/([^/]+)/")
}
