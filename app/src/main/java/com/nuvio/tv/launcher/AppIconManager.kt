package com.nuvio.tv.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.nuvio.tv.domain.model.AppIconOption
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class AppIconSettingsState(
    val selected: AppIconOption = AppIconOption.ORIGINAL,
    val pending: AppIconOption? = null,
    val changeFailed: Boolean = false
)

internal enum class AppIconComponentFamily {
    PLAIN,
    LEGACY_IPTV
}

internal data class AppIconComponent(
    val option: AppIconOption,
    val family: AppIconComponentFamily,
    val className: String,
    val manifestEnabled: Boolean,
    val enabledSetting: Int
) {
    val explicitlyEnabled: Boolean
        get() = enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

    val enabled: Boolean
        get() = explicitlyEnabled ||
            (enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && manifestEnabled)
}

internal data class AppIconResolution(
    val selected: AppIconOption,
    val family: AppIconComponentFamily,
    val needsRepair: Boolean,
    val targetClass: String?
)

/**
 * Deterministic recovery for launcher component states.
 *
 * - Exactly one active component is left untouched.
 * - When several are active, explicitly enabled entries win over manifest defaults.
 * - With nothing active, the deterministic fallback is Original (then the first available
 *   option/family if a flavor or manifest omits Original).
 */
internal fun resolveAppIcon(entries: List<AppIconComponent>): AppIconResolution {
    if (entries.isEmpty()) {
        return AppIconResolution(
            selected = AppIconOption.ORIGINAL,
            family = AppIconComponentFamily.PLAIN,
            needsRepair = false,
            targetClass = null
        )
    }
    val active = entries.filter { it.enabled }
    if (active.size == 1) {
        val only = active.single()
        return AppIconResolution(
            selected = only.option,
            family = only.family,
            needsRepair = false,
            targetClass = only.className
        )
    }
    val chosen = if (active.isNotEmpty()) {
        val explicit = active.filter { it.explicitlyEnabled }
        deterministicPick(if (explicit.isNotEmpty()) explicit else active)
    } else {
        // Honor actual manifest defaults if any survived the active check above; otherwise fall
        // back deterministically to the first available launcher entry.
        val manifestDefaults = entries.filter {
            it.enabledSetting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && it.manifestEnabled
        }
        deterministicPick(if (manifestDefaults.isNotEmpty()) manifestDefaults else entries)
    }
    return AppIconResolution(
        selected = chosen.option,
        family = chosen.family,
        needsRepair = true,
        targetClass = chosen.className
    )
}

private fun deterministicPick(candidates: List<AppIconComponent>): AppIconComponent =
    candidates.minWith(
        compareBy<AppIconComponent>(
            { it.option.ordinal },
            { it.family.ordinal }
        )
    )

@Singleton
class AppIconManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val familyClasses: Map<AppIconComponentFamily, Map<AppIconOption, String>> = mapOf(
        AppIconComponentFamily.PLAIN to mapOf(
            AppIconOption.ORIGINAL to "com.nuvio.tv.launcher.AppIconDefault",
            AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.launcher.AppIconArcticBlue",
            AppIconOption.EMERALD to "com.nuvio.tv.launcher.AppIconEmerald",
            AppIconOption.ROSE_GOLD to "com.nuvio.tv.launcher.AppIconRoseGold",
            AppIconOption.COPPER to "com.nuvio.tv.launcher.AppIconCopper",
            AppIconOption.GRAPHITE to "com.nuvio.tv.launcher.AppIconGraphite"
        ),
        // Historical Live TV fork component names. They stay in the manifest for in-place
        // upgrades and now point at the same plain Nuvio One artwork as the plain family.
        AppIconComponentFamily.LEGACY_IPTV to mapOf(
            AppIconOption.ORIGINAL to "com.nuvio.tv.livetv.branding.IptvIconDefault",
            AppIconOption.ARCTIC_BLUE to "com.nuvio.tv.livetv.branding.IptvIconArcticBlue",
            AppIconOption.EMERALD to "com.nuvio.tv.livetv.branding.IptvIconEmerald",
            AppIconOption.ROSE_GOLD to "com.nuvio.tv.livetv.branding.IptvIconRoseGold",
            AppIconOption.COPPER to "com.nuvio.tv.livetv.branding.IptvIconCopper",
            AppIconOption.GRAPHITE to "com.nuvio.tv.livetv.branding.IptvIconGraphite"
        )
    )

    private val _state = MutableStateFlow(AppIconSettingsState())
    val state: StateFlow<AppIconSettingsState> = _state.asStateFlow()

    /** Kept across color changes so existing launcher shortcuts keep their component family. */
    private var activeFamily: AppIconComponentFamily = AppIconComponentFamily.PLAIN

    init {
        val entries = runCatching { loadManifestComponents() }.getOrDefault(emptyList())
        val resolution = resolveAppIcon(entries)
        activeFamily = resolution.family
        if (resolution.needsRepair && resolution.targetClass != null) {
            activateClass(resolution.targetClass, entries)
        }
        val finalResolution = if (resolution.needsRepair && resolution.targetClass != null) {
            runCatching {
                resolveAppIcon(loadManifestComponents())
            }.getOrDefault(resolution)
        } else {
            resolution
        }
        activeFamily = finalResolution.family
        _state.value = AppIconSettingsState(selected = finalResolution.selected)
    }

    /**
     * Builds the set of launcher entries that actually exist in the merged manifest for this
     * flavor, including entries that are disabled right now. Historical IptvIcon* entries point
     * at plain artwork and are resolved together with the AppIcon* entries.
     */
    private fun loadManifestComponents(): List<AppIconComponent> {
        val packageManager = context.packageManager
        val disabledMatch = PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
        val launchableWithDisabled = mutableSetOf<String>()
        val enabledNow = mutableSetOf<String>()
        listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER).forEach { category ->
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(category)
                .setPackage(context.packageName)
            runCatching { packageManager.queryIntentActivities(intent, disabledMatch) }
                .onFailure { Log.w(TAG, "query disabled launcher entries failed", it) }
                .getOrDefault(emptyList())
                .forEach { resolved ->
                    resolved.activityInfo?.name?.let { launchableWithDisabled += it }
                }
            runCatching { packageManager.queryIntentActivities(intent, 0) }
                .getOrDefault(emptyList())
                .forEach { resolved ->
                    resolved.activityInfo?.name?.let { enabledNow += it }
                }
        }

        val packageActivities = runCatching {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_ACTIVITIES or disabledMatch
            ).activities.orEmpty()
        }.onFailure { Log.w(TAG, "getPackageInfo(GET_ACTIVITIES) failed", it) }
            .getOrDefault(emptyArray())
            .associateBy { it.name }

        val components = ArrayList<AppIconComponent>()
        for (family in AppIconComponentFamily.entries) {
            val classes = familyClasses.getValue(family)
            for (option in AppIconOption.entries) {
                val className = classes.getValue(option)
                val info = packageActivities[className] ?: runCatching {
                    packageManager.getActivityInfo(component(className), disabledMatch)
                }.getOrNull()
                if (info == null &&
                    className !in launchableWithDisabled &&
                    className !in enabledNow
                ) {
                    continue
                }
                // GET_ACTIVITIES/query with disabled flags should carry all flavor entries. If
                // an OEM omits the manifest flag, derive the default from the enabled query.
                val manifestEnabled = info?.enabled ?: (className in enabledNow)
                val setting = runCatching {
                    packageManager.getComponentEnabledSetting(component(className))
                }.getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                components += AppIconComponent(
                    option = option,
                    family = family,
                    className = className,
                    manifestEnabled = manifestEnabled,
                    enabledSetting = setting
                )
            }
        }
        return components
    }

    @Synchronized
    fun select(option: AppIconOption): Boolean {
        val current = _state.value
        if (current.pending != null || current.selected == option) return false

        _state.value = current.copy(pending = option, changeFailed = false)
        val entries = runCatching { loadManifestComponents() }.getOrDefault(emptyList())
        val target = entries.firstOrNull { it.option == option && it.family == activeFamily }
            ?: entries.firstOrNull { it.option == option }
        if (target == null) Log.w(TAG, "Missing launcher option $option in ${entries.size} manifest entries")
        val changed = target != null && activateClass(target.className, entries)
        _state.value = if (changed) {
            activeFamily = target!!.family
            AppIconSettingsState(selected = option)
        } else {
            val actual = runCatching { resolveAppIcon(loadManifestComponents()) }.getOrNull()
            if (actual != null) activeFamily = actual.family
            current.copy(selected = actual?.selected ?: current.selected, changeFailed = true)
        }
        return changed
    }

    fun clearFailure() {
        val current = _state.value
        if (!current.changeFailed) return
        _state.value = current.copy(changeFailed = false)
    }

    private fun activateClass(targetClassName: String, entries: List<AppIconComponent>): Boolean {
        if (entries.none { it.className == targetClassName }) {
            Log.w(TAG, "launcher target $targetClassName is not in the merged manifest entry set")
            return false
        }
        val packageManager = context.packageManager
        val targetComponent = component(targetClassName)
        // Change only active siblings. Some launchers omit disabled activities from
        // implicit MAIN queries even when the app explicitly enables them.
        val otherEntries = entries.filter { it.enabled && it.className != targetClassName }
        val target = entries.first { it.className == targetClassName }
        fun restorePrevious(): Boolean {
            // Never turn off the replacement unless an old launch route is available again.
            var restored = false
            for (entry in otherEntries) {
                runCatching {
                    packageManager.setComponentEnabledSetting(component(entry.className),
                        entry.enabledSetting, PackageManager.DONT_KILL_APP)
                    if (isComponentLaunchable(packageManager, entry.className)) restored = true
                }.onFailure { Log.w(TAG, "Launcher restore failed", it) }
            }
            if (restored && !target.enabled) runCatching {
                packageManager.setComponentEnabledSetting(targetComponent, target.enabledSetting,
                    PackageManager.DONT_KILL_APP)
            }.onFailure { Log.w(TAG, "Target rollback failed", it) }
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // API 33+: one atomic update; the target is enabled in the same transaction that
            // disables the other entries, so there is no moment with no launcher route.
            val settings = buildList {
                add(
                    PackageManager.ComponentEnabledSetting(
                        targetComponent,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                )
                otherEntries.forEach { entry ->
                    add(
                        PackageManager.ComponentEnabledSetting(
                            component(entry.className),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP
                        )
                    )
                }
            }
            val atomicResult = runCatching {
                packageManager.setComponentEnabledSettings(settings)
            }
            if (atomicResult.isSuccess) {
                if (isComponentLaunchable(packageManager, targetClassName)) return true
                Log.w(TAG, "Cannot verify atomic launcher change to $targetClassName")
                return restorePrevious()
            }
            Log.w(TAG, "atomic launcher update failed; using enable-first fallback", atomicResult.exceptionOrNull())
        }

        // API 24-32 (and API 33+ fallback): enable the target first, verify it is launchable,
        // then disable the others.
        val enabled = runCatching {
            packageManager.setComponentEnabledSetting(
                targetComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        }.onFailure { Log.w(TAG, "enabling $targetClassName failed", it) }.isSuccess
        if (!enabled) return false
        if (!isComponentLaunchable(packageManager, targetClassName)) {
            Log.w(TAG, "launcher target is not launchable after enable: $targetClassName")
            return restorePrevious()
        }

        otherEntries.forEach { entry ->
            val disabled = runCatching {
                packageManager.setComponentEnabledSetting(
                    component(entry.className),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }.onFailure { Log.w(TAG, "disabling ${entry.className} failed", it) }.isSuccess
            if (!disabled) return restorePrevious()
        }
        return true
    }

    private fun isComponentLaunchable(
        packageManager: PackageManager,
        className: String
    ): Boolean {
        val flags = 0
        return listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER).any { category ->
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(category)
                .setPackage(context.packageName)
            runCatching {
                packageManager.queryIntentActivities(intent, flags)
                    .any { it.activityInfo?.name == className }
            }.getOrDefault(false)
        } || runCatching {
            // Package-scoped implicit results can lag an enabled-state transition.
            // Only accept an explicitly enabled known entry returned without disabled flags.
            val target = component(className)
            packageManager.getComponentEnabledSetting(target) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                packageManager.getActivityInfo(target, 0).let { it.name == className && it.exported }
        }.getOrDefault(false)
    }

    private fun component(className: String): ComponentName =
        ComponentName(context.packageName, className)

    private companion object {
        const val TAG = "AppIconManager"
    }
}
