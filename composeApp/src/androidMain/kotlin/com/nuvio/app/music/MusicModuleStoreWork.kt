package com.nuvio.app.music

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource

/** A line the store says after something finished: a resource and, when it has one, its argument. */
internal data class MusicStoreNotice(
    val res: StringResource,
    val arg: String? = null,
    /** True when it reports something that went wrong. */
    val problem: Boolean = false,
)

/**
 * What the store is adding or updating right now, and what failed last time. It lives apart from the screen, so
 * closing the store while a module downloads neither stops the download nor loses its result. Every install goes
 * through [MusicModuleInstaller], so the zip checks, the Data saver gate and the switched-off start all apply.
 */
internal object MusicModuleStoreWork {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _working = MutableStateFlow<Set<String>>(emptySet())
    /** Keys (see [MusicStoreLogic.key] and [MusicStoreLogic.updateKey]) of work in progress or waiting its turn. */
    val working: StateFlow<Set<String>> = _working.asStateFlow()

    private val _failed = MutableStateFlow<Map<String, MusicModuleProblem>>(emptyMap())
    /** The reason the last try failed, by item key. Cleared when a try works. */
    val failed: StateFlow<Map<String, MusicModuleProblem>> = _failed.asStateFlow()

    private val _notice = MutableStateFlow<MusicStoreNotice?>(null)
    val notice: StateFlow<MusicStoreNotice?> = _notice.asStateFlow()

    fun clearNotice() {
        _notice.value = null
    }

    /** Adds one module or pack. It arrives switched off. Does nothing when it is already being added. */
    fun add(context: Context, item: MusicStoreItem) {
        val app = context.applicationContext
        if (!begin(listOf(item.key))) return
        scope.launch {
            try {
                installItem(app, item)
            } finally {
                finish(listOf(item.key))
            }
        }
    }

    /** Adds several in turn. Stops early when Data saver holds downloads, as every next one would be refused too. */
    fun addAll(context: Context, items: List<MusicStoreItem>) {
        val app = context.applicationContext
        val keys = items.map { it.key }
        val started = keys.filter { it !in _working.value }
        if (started.isEmpty()) return
        val queue = items.filter { it.key in started }
        if (!begin(started)) return
        scope.launch {
            var done = 0
            var held = false
            try {
                for (item in queue) {
                    val result = installItem(app, item, quiet = true)
                    finish(listOf(item.key))
                    if (result is MusicModuleInstallResult.Installed) {
                        done++
                    } else if (result is MusicModuleInstallResult.Failed && result.problem == MusicModuleProblem.DATA_SAVER) {
                        held = true
                        break
                    }
                }
            } finally {
                finish(started)
            }
            _notice.value = when {
                held -> MusicStoreNotice(moduleProblemText(MusicModuleProblem.DATA_SAVER), problem = true)
                done == 0 -> MusicStoreNotice(Res.string.music_mstore_batch_none, problem = true)
                else -> MusicStoreNotice(Res.string.music_mstore_batch_done, done.toString(), problem = done < queue.size)
            }
        }
    }

    /** Fetches the newer copy of one installed module. */
    fun update(context: Context, module: InstalledModule) {
        val app = context.applicationContext
        val key = MusicStoreLogic.updateKey(module.id)
        if (!begin(listOf(key))) return
        scope.launch {
            try {
                runUpdate(app, module, quiet = false)
            } finally {
                finish(listOf(key))
            }
        }
    }

    /** Updates every module in [modules] in turn. */
    fun updateAll(context: Context, modules: List<InstalledModule>) {
        val app = context.applicationContext
        val queue = modules.filter { MusicStoreLogic.updateKey(it.id) !in _working.value }
        if (queue.isEmpty()) return
        val keys = queue.map { MusicStoreLogic.updateKey(it.id) }
        if (!begin(keys)) return
        scope.launch {
            var done = 0
            var held = false
            try {
                for (module in queue) {
                    val result = runUpdate(app, module, quiet = true)
                    finish(listOf(MusicStoreLogic.updateKey(module.id)))
                    if (result is MusicModuleInstallResult.Installed) {
                        done++
                    } else if (result is MusicModuleInstallResult.Failed && result.problem == MusicModuleProblem.DATA_SAVER) {
                        held = true
                        break
                    }
                }
            } finally {
                finish(keys)
            }
            _notice.value = when {
                held -> MusicStoreNotice(moduleProblemText(MusicModuleProblem.DATA_SAVER), problem = true)
                done == 0 -> MusicStoreNotice(Res.string.music_mstore_update_all_none, problem = true)
                else -> MusicStoreNotice(Res.string.music_mstore_update_all_done, done.toString(), problem = done < queue.size)
            }
        }
    }

    /** Marks keys as working; false when every one of them already was. */
    private fun begin(keys: List<String>): Boolean {
        var any = false
        _working.update { current ->
            any = keys.any { it !in current }
            current + keys
        }
        if (any) {
            _failed.update { it - keys.toSet() }
            _notice.value = null
        }
        return any
    }

    private fun finish(keys: List<String>) {
        _working.update { it - keys.toSet() }
    }

    private suspend fun installItem(context: Context, item: MusicStoreItem, quiet: Boolean = false): MusicModuleInstallResult {
        val result = try {
            val essential = item.essential
            val entry = item.entry
            when {
                essential != null -> MusicModuleInstaller.installEssential(context, essential)
                entry != null -> MusicModuleInstaller.installFromCatalog(context, entry)
                else -> MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_A_LINK)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
        }
        when (result) {
            is MusicModuleInstallResult.Installed -> {
                _failed.update { it - item.key }
                if (!quiet) _notice.value = MusicStoreNotice(Res.string.music_modules_added, result.module.name)
            }
            is MusicModuleInstallResult.Failed -> {
                _failed.update { it + (item.key to result.problem) }
                if (!quiet) _notice.value = MusicStoreNotice(moduleProblemText(result.problem), problem = true)
            }
        }
        return result
    }

    private suspend fun runUpdate(context: Context, module: InstalledModule, quiet: Boolean): MusicModuleInstallResult {
        val result = try {
            MusicModuleInstaller.update(context, module.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
        }
        if (!quiet) {
            _notice.value = when (result) {
                is MusicModuleInstallResult.Installed -> MusicStoreNotice(Res.string.music_modules_updated, result.module.name)
                is MusicModuleInstallResult.Failed -> MusicStoreNotice(moduleProblemText(result.problem), problem = true)
            }
        }
        return result
    }
}
