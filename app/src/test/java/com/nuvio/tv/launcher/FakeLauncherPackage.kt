package com.nuvio.tv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import com.nuvio.tv.domain.model.AppIconOption
import io.mockk.every
import io.mockk.mockk

internal val PLAIN_CLASSES = mapOf(
    AppIconOption.ORIGINAL to "com.nuvio.tv.launcher.AppIconDefault",
    AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.launcher.AppIconArcticBlue",
    AppIconOption.EMERALD to "com.nuvio.tv.launcher.AppIconEmerald",
    AppIconOption.ROSE_GOLD to "com.nuvio.tv.launcher.AppIconRoseGold",
    AppIconOption.COPPER to "com.nuvio.tv.launcher.AppIconCopper",
    AppIconOption.GRAPHITE to "com.nuvio.tv.launcher.AppIconGraphite"
)

internal val IPTV_CLASSES = mapOf(
    AppIconOption.ORIGINAL to "com.nuvio.tv.livetv.branding.IptvIconDefault",
    AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.livetv.branding.IptvIconArcticBlue",
    AppIconOption.EMERALD to "com.nuvio.tv.livetv.branding.IptvIconEmerald",
    AppIconOption.ROSE_GOLD to "com.nuvio.tv.livetv.branding.IptvIconRoseGold",
    AppIconOption.COPPER to "com.nuvio.tv.livetv.branding.IptvIconCopper",
    AppIconOption.GRAPHITE to "com.nuvio.tv.livetv.branding.IptvIconGraphite"
)

internal val ALL_CLASSES = PLAIN_CLASSES.values + IPTV_CLASSES.values

/**
 * Mocked PackageManager harness so AppIconManager tests do not depend on Robolectric's
 * synthetic unit-test manifest (which intentionally has no app launcher activities).
 */
internal class FakeLauncherPackage private constructor(
    val packageName: String,
    val context: Context,
    val pm: PackageManager,
    val present: MutableSet<String>,
    val manifestEnabled: MutableMap<String, Boolean>,
    val settings: MutableMap<String, Int>,
    val events: MutableList<String>
) {
    private val activityInfos: MutableMap<String, ActivityInfo> by lazy {
        present.map { className ->
            className to ActivityInfo().apply {
                name = className
                enabled = manifestEnabled[className] == true
                exported = true
            }
        }.toMap().toMutableMap()
    }

    fun resetStatesToDefault() {
        settings.clear()
        events.clear()
    }

    fun setting(className: String): Int =
        settings[className] ?: PackageManager.COMPONENT_ENABLED_STATE_DEFAULT

    fun isActive(className: String): Boolean {
        val setting = setting(className)
        return when (setting) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> manifestEnabled[className] == true
            else -> false
        }
    }

    fun activeClasses(): List<String> = present.filter(::isActive)

    fun setExplicitOnly(targetClass: String) {
        ALL_CLASSES.forEach { className ->
            settings[className] = if (className == targetClass) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        }
    }

    companion object {
        fun create(
            packageName: String = "app.test",
            configure: FakeLauncherPackage.() -> Unit
        ): FakeLauncherPackage {
            val pm = mockk<PackageManager>(relaxed = true)
            val context = mockk<Context>(relaxed = true)
            val pkg = FakeLauncherPackage(
                packageName = packageName,
                context = context,
                pm = pm,
                present = linkedSetOf(),
                manifestEnabled = linkedMapOf(),
                settings = linkedMapOf(),
                events = mutableListOf()
            )
            every { context.packageName } returns packageName
            every { context.packageManager } returns pm
            pkg.configure()
            pkg.installMocks()
            return pkg
        }
    }

    private fun installMocks() {
        every { pm.getPackageInfo(packageName, PackageManager.GET_ACTIVITIES) } returns PackageInfo().apply {
            activities = present.mapNotNull { activityInfos[it] }.toTypedArray()
        }
        every { pm.getPackageInfo(any<String>(), any<Int>()) } answers {
            val flags = secondArg<Int>()
            PackageInfo().apply {
                activities = if (flags and PackageManager.GET_ACTIVITIES != 0) {
                    present.mapNotNull { activityInfos[it] }.toTypedArray()
                } else {
                    null
                }
            }
        }
        every { pm.getActivityInfo(any(), any<Int>()) } answers {
            val className = firstArg<ComponentName>().className
            val flags = secondArg<Int>()
            val includeDisabled = flags and (
                PackageManager.MATCH_DISABLED_COMPONENTS or
                    PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
                ) != 0
            val info = activityInfos[className]
            if (info == null || (!includeDisabled && !isActive(className))) {
                throw PackageManager.NameNotFoundException(className)
            }
            events += "info:$className:$flags"
            info
        }
        every { pm.getComponentEnabledSetting(any()) } answers {
            setting(firstArg<ComponentName>().className)
        }
        every { pm.setComponentEnabledSetting(any(), any(), any()) } answers {
            val className = firstArg<ComponentName>().className
            val state = secondArg<Int>()
            settings[className] = state
            events += "set:$className=$state"
            Unit
        }
        every { pm.queryIntentActivities(any(), any<Int>()) } answers {
            val intent = firstArg<Intent>()
            val flags = secondArg<Int>()
            events += "query:$flags"
            val includeDisabled = flags and (
                PackageManager.MATCH_DISABLED_COMPONENTS or
                    PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
                ) != 0
            val hasLauncherCategory = intent.hasCategory(Intent.CATEGORY_LAUNCHER) ||
                intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            if (!hasLauncherCategory) {
                emptyList()
            } else {
                present.filter { className ->
                    includeDisabled || isActive(className)
                }.map { className ->
                    ResolveInfo().apply { activityInfo = activityInfos.getValue(className) }
                }
            }
        }
    }
}

internal fun fakeFullManifest(packageName: String = "app.test"): FakeLauncherPackage =
    FakeLauncherPackage.create(packageName) {
        present += ALL_CLASSES
        // Mirrors app/src/full/AndroidManifest.xml defaults after badge removal.
        ALL_CLASSES.forEach { manifestEnabled[it] = false }
        manifestEnabled[IPTV_CLASSES.getValue(AppIconOption.ORIGINAL)] = true
    }

internal fun fakePlainManifest(packageName: String = "app.test"): FakeLauncherPackage =
    FakeLauncherPackage.create(packageName) {
        present += PLAIN_CLASSES.values
        PLAIN_CLASSES.values.forEach { manifestEnabled[it] = false }
        manifestEnabled[PLAIN_CLASSES.getValue(AppIconOption.ORIGINAL)] = true
    }
