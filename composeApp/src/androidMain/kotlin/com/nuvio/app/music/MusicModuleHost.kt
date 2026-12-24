package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.core.build.AppVersionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The one place the rest of Music reaches modules through. Later stages (Looks, Sources, player blocks, shaders)
 * plug in here:
 *
 * 1. Call [init] once, early (any thread).
 * 2. Register the kinds the stage can handle with [registerKinds], e.g. `registerKinds(setOf(MusicModuleKinds.LOOK))`.
 *    Until a kind is registered, modules of that kind show "needs a newer version of Nuvio" and cannot be switched
 *    on, and catalog entries of that kind read [MusicModuleCompatibility.NEEDS_NEWER_APP].
 * 3. Read [enabledOfKind] (or collect [enabled]) to know which modules to apply, in order, and [readFile] to load
 *    their assets. Collect [revision] to react to any change.
 * 4. Before letting a module touch a route or a setting, ask [mayOverride] / [mayTouchSetting]. The Modules screen,
 *    accounts, tokens and backup always answer no.
 *
 * Adding and updating modules goes through [MusicModuleInstaller]; the store's sources through [MusicModuleCatalogs].
 * No module ever runs code: zips carrying programs are refused at install.
 */
object MusicModuleHost {
    /** This app's version, compared with a module's `minAppVersion`. */
    val appVersion: String = runCatching { AppVersionConfig.VERSION_NAME }.getOrDefault("").ifBlank { "0" }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    internal var store: MusicModuleStore? = null
        private set

    private val _installed = MutableStateFlow<List<InstalledModule>>(emptyList())
    /** Every installed module, in the listener's order. */
    val installed: StateFlow<List<InstalledModule>> = _installed.asStateFlow()

    private val _enabled = MutableStateFlow<List<InstalledModule>>(emptyList())
    /** Modules that are switched on and usable in this version, in order. */
    val enabled: StateFlow<List<InstalledModule>> = _enabled.asStateFlow()

    private val _revision = MutableStateFlow(0L)
    /** Goes up on every change: install, update, remove, a switch, the order, or a newly supported kind. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _supportedKinds = MutableStateFlow<Set<String>>(emptySet())
    /** The kinds some part of Nuvio handles right now. Empty in the manager-only stage. */
    val supportedKinds: StateFlow<Set<String>> = _supportedKinds.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (store != null) return
        val app = context.applicationContext
        val created = MusicModuleStore(
            root = File(app.filesDir, "music-modules"),
            stateFile = File(app.filesDir, "music-modules-state.json"),
            appVersion = appVersion,
            supportedKinds = _supportedKinds.value,
        )
        store = created
        mirror(created.modules.value)
        scope.launch {
            created.revision.collect {
                mirror(created.modules.value)
                _revision.value = _revision.value + 1
            }
        }
        MusicModuleCatalogs.init(app)
        MusicLook.init(app)
        MusicModuleSources.init(app)
    }

    /** Adds kinds a stage can now handle. Modules and catalog entries of those kinds start to count as working. */
    @Synchronized
    fun registerKinds(kinds: Set<String>) {
        val clean = kinds.mapNotNull(MusicModuleKinds::normalize).filterNot(MusicModuleKinds::isCode).toSet()
        val next = _supportedKinds.value + clean
        if (next == _supportedKinds.value) return
        _supportedKinds.value = next
        store?.setSupportedKinds(next)
        MusicModuleCatalogs.onSupportedKindsChanged()
        _revision.value = _revision.value + 1
    }

    /** Enabled, usable modules of [kind], in order. */
    fun enabledOfKind(kind: String): List<InstalledModule> {
        val k = MusicModuleKinds.normalize(kind) ?: return emptyList()
        val list = store?.modules?.value ?: return emptyList()
        return list.filter { it.active && k in it.kinds }.sortedBy { it.order }
    }

    /**
     * Bytes of one file from [moduleId]'s own folder. The path is checked for traversal again on every call; null
     * when the module is not installed, or the file is missing, unsafe or too big.
     */
    fun readFile(moduleId: String, relativePath: String): ByteArray? = store?.readFile(moduleId, relativePath)

    /** Switches one module on or off. False when it cannot be switched on (it needs a newer Nuvio) or is unknown. */
    fun setEnabled(moduleId: String, on: Boolean): Boolean = store?.setEnabled(moduleId, on) ?: false

    /** Switches every module off: the one-tap way back to Nuvio's original interface. */
    fun disableAll() {
        store?.disableAll()
    }

    fun move(moduleId: String, up: Boolean): Boolean = store?.move(moduleId, up) ?: false

    /** Takes a module and its files away for good. */
    fun remove(moduleId: String): Boolean = store?.remove(moduleId) ?: false

    fun find(moduleId: String): InstalledModule? = store?.find(moduleId)

    /** Whether a module may replace or cover the screen at [route]. The Modules screen always answers no. */
    fun mayOverride(route: String): Boolean = MusicModulePermissions.mayOverride(route)

    /** Whether a module may read or change the settings key [key]. Accounts, tokens and backup always answer no. */
    fun mayTouchSetting(key: String): Boolean = MusicModulePermissions.mayTouchSetting(key)

    private fun mirror(list: List<InstalledModule>) {
        _installed.value = list
        _enabled.value = list.filter { it.active }
    }
}
