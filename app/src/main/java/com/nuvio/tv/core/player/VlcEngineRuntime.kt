package com.nuvio.tv.core.player

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.nuvio.tv.BuildConfig
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import org.videolan.libvlc.LibVLC

/**
 * Loads the optional VLC engine add-on when the user has installed it.
 *
 * The base APK keeps libVLC's Java wrapper but ships none of its native libraries. Android only
 * lets an app load native libraries from an installed APK's native library folder (never from a
 * writable data/cache download), so the engine lives in a separate signed add-on package.
 *
 * Every load verifies the add-on package name, signing certificate, version, ABI and the native
 * files' canonical location before loading them. The libraries are loaded with [System.load] from
 * the main app's class loader (not a separate plugin class loader): Android associates each native
 * library with the class loader that loaded it, and the native methods live on the main app's
 * [LibVLC] wrapper class. Loading them from a plugin loader leaves `nativeNew`/the JNI callbacks
 * unresolved and breaks playback. Absolute paths under /data are whitelisted by the linker for
 * this case on Android 7+.
 */
object VlcEngineRuntime {
    private const val TAG = "VlcEngine"
    private const val LIB_VLC = "libvlc.so"
    private const val LIB_VLC_JNI = "libvlcjni.so"

    @Volatile
    private var loadedPackage: String? = null

    @Volatile
    private var lastError: String? = null

    private data class InstalledEngine(
        val info: PackageInfo,
        val nativeDir: File,
        val libVlc: File,
        val libVlcJni: File
    )

    val packageName: String
        get() = BuildConfig.VLC_ENGINE_PACKAGE

    val isLoaded: Boolean
        get() = loadedPackage == packageName

    val lastLoadError: String?
        get() = lastError

    fun isInstalled(context: Context): Boolean = verifiedInstalledEngine(context).isSuccess

    fun installedVersionName(context: Context): String? =
        verifiedInstalledEngine(context).getOrNull()?.info?.versionName

    fun engineSourceSummary(context: Context): String? {
        val engine = verifiedInstalledEngine(context).getOrNull() ?: return null
        val info = engine.info
        return runCatching {
            "pkg=${BuildConfig.VLC_ENGINE_PACKAGE} version=${info.versionName} " +
                "lib=${engine.nativeDir.absolutePath}"
        }.getOrNull()
    }

    /** Loads the installed engine into this process after verifying it. Safe to call repeatedly. */
    @Synchronized
    fun ensureLoaded(context: Context): Result<Unit> {
        if (loadedPackage == packageName) return Result.success(Unit)

        val appContext = context.applicationContext ?: context
        val engine = verifiedInstalledEngine(appContext).getOrElse { failure ->
            val message = failure.message?.takeIf { it.isNotBlank() } ?: "VLC engine is not installed"
            lastError = message
            Log.i(TAG, "VLC engine unavailable: $message")
            return Result.failure(IllegalStateException(message))
        }

        return try {
            // Load in libVLC's normal order. libc++_shared is already in the base app's native
            // library folder, which the main app class loader puts on the linker search path.
            System.load(engine.libVlc.absolutePath)
            System.load(engine.libVlcJni.absolutePath)

            // libVLC's wrapper exits the process if it cannot find its libraries in the base
            // APK. They are already loaded into this process; mark the wrapper as loaded so its
            // constructor skips System.loadLibrary. ProGuard keeps this class and field.
            val loadedField = LibVLC::class.java.getDeclaredField("sLoaded")
            loadedField.isAccessible = true
            loadedField.setBoolean(null, true)

            loadedPackage = packageName
            lastError = null
            Log.i(
                TAG,
                "VLC engine loaded: ${engineSourceSummary(appContext)} native=${engine.nativeDir.absolutePath}"
            )
            Result.success(Unit)
        } catch (e: Throwable) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            lastError = message
            Log.e(TAG, "VLC engine load failed: $message", e)
            Result.failure(IllegalStateException("VLC engine couldn't be loaded: $message", e))
        }
    }

    /** Verifies a downloaded engine APK before handing it to Android's package installer. */
    fun validateDownloadedEngine(context: Context, apkFile: File): Result<Unit> {
        val info = archivePackageInfo(context, apkFile)
            ?: return Result.failure(IllegalStateException("The VLC engine package couldn't be read."))
        validateEngineIdentity(info).exceptionOrNull()?.let { return Result.failure(it) }
        val expectedAbi = VlcEngineManager.installedAbi(context)
            ?: return Result.failure(IllegalStateException("This device's ABI couldn't be determined."))
        return runCatching {
            ZipFile(apkFile).use { zip ->
                val vlc = zip.getEntry("lib/$expectedAbi/$LIB_VLC")
                val jni = zip.getEntry("lib/$expectedAbi/$LIB_VLC_JNI")
                if (vlc == null || jni == null) {
                    error("The VLC engine download doesn't match this device's ABI.")
                }
            }
        }
    }

    private fun verifiedInstalledEngine(context: Context): Result<InstalledEngine> {
        val info = installedPackageInfo(context)
            ?: return Result.failure(IllegalStateException("VLC engine is not installed"))
        validateEngineIdentity(info).exceptionOrNull()?.let { return Result.failure(it) }
        val appInfo = info.applicationInfo
            ?: return Result.failure(IllegalStateException("VLC engine package has no application info"))

        val expectedAbi = VlcEngineManager.installedAbi(context)
            ?: return Result.failure(IllegalStateException("This device's ABI couldn't be determined."))
        val sourceDir = appInfo.sourceDir?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("VLC engine package has no APK path"))
        val sourceParent = runCatching { File(sourceDir).canonicalFile.parentFile }.getOrNull()
            ?: return Result.failure(IllegalStateException("VLC engine package path couldn't be resolved"))
        val nativeDir = runCatching { File(appInfo.nativeLibraryDir.orEmpty()).canonicalFile }.getOrNull()
            ?: return Result.failure(IllegalStateException("VLC engine library path couldn't be resolved"))
        if (!nativeDir.path.startsWith(sourceParent.path + File.separator)) {
            return Result.failure(IllegalStateException("VLC engine libraries are outside its package"))
        }
        val nativeAbi = VlcEngineManager.normalizeAbi(
            when (nativeDir.name.lowercase()) {
                "arm64" -> "arm64-v8a"
                "arm" -> "armeabi-v7a"
                "x86_64" -> "x86_64"
                "x86" -> "x86"
                else -> null
            }
        )
        if (nativeAbi != expectedAbi) {
            return Result.failure(
                IllegalStateException("VLC engine ABI ${nativeAbi ?: "unknown"} doesn't match $expectedAbi")
            )
        }

        val libVlc = verifiedLibrary(nativeDir, LIB_VLC)
            ?: return Result.failure(IllegalStateException("VLC engine libraries are missing or unsafe"))
        val libVlcJni = verifiedLibrary(nativeDir, LIB_VLC_JNI)
            ?: return Result.failure(IllegalStateException("VLC engine libraries are missing or unsafe"))
        return Result.success(InstalledEngine(info, nativeDir, libVlc, libVlcJni))
    }

    private fun verifiedLibrary(nativeDir: File, name: String): File? {
        val raw = File(nativeDir, name)
        if (!raw.isFile || raw.length() <= 0L) return null
        val canonical = runCatching { raw.canonicalFile }.getOrNull() ?: return null
        if (canonical.parentFile != nativeDir) return null
        return canonical
    }

    private fun validateEngineIdentity(info: PackageInfo): Result<Unit> {
        if (info.packageName != packageName) {
            return Result.failure(
                IllegalStateException("VLC engine package mismatch: expected $packageName")
            )
        }
        if (!matchesExpectedSigner(info)) {
            return Result.failure(IllegalStateException("VLC engine signer isn't trusted"))
        }
        if (!matchesExpectedVersion(info)) {
            return Result.failure(IllegalStateException("VLC engine version isn't supported"))
        }
        return Result.success(Unit)
    }

    @Suppress("DEPRECATION")
    private fun matchesExpectedVersion(info: PackageInfo): Boolean {
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        return info.versionName == BuildConfig.VLC_ENGINE_VERSION_NAME &&
            versionCode >= BuildConfig.VLC_ENGINE_VERSION_CODE
    }

    @Suppress("DEPRECATION")
    private fun matchesExpectedSigner(info: PackageInfo): Boolean {
        val expected = BuildConfig.VLC_ENGINE_CERT_SHA256.trim().lowercase()
        if (expected.length != 64) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return false
            val signers = signingInfo.apkContentsSigners ?: return false
            return signers.size == 1 &&
                certSha256(signers[0].toByteArray()).equals(expected, ignoreCase = true)
        }
        val signatures = info.signatures ?: return false
        return signatures.size == 1 &&
            certSha256(signatures[0].toByteArray()).equals(expected, ignoreCase = true)
    }

    private fun certSha256(encoded: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(encoded)
            .joinToString("") { byte -> "%02x".format(byte) }

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(context: Context): PackageInfo? {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            context.packageManager.getPackageInfo(packageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (e: Throwable) {
            Log.w(TAG, "Couldn't read VLC engine package: ${e.message}")
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun archivePackageInfo(context: Context, apkFile: File): PackageInfo? {
        return try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } catch (e: Throwable) {
            Log.w(TAG, "Couldn't read VLC engine package archive: ${e.message}")
            null
        }
    }
}
