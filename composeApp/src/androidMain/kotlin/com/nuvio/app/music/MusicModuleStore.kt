package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream

@Serializable
enum class MusicModuleSourceType { LINK, GITHUB, FILE, CATALOG }

/** Where a module came from, so an update can be fetched from the same place. */
@Serializable
data class MusicModuleSource(
    val type: MusicModuleSourceType,
    /** The https zip link, the GitHub project link, or the catalog entry's link. */
    val url: String? = null,
    val owner: String? = null,
    val repo: String? = null,
    /** The GitHub release tag that was installed. */
    val tag: String? = null,
    /** Changes whenever the release file is uploaded again, even under the same tag. */
    val stamp: String? = null,
    /** For a catalog install: the catalog source's id. */
    val catalogId: String? = null,
    /** For a file install: the picked file's name, for display only. */
    val fileName: String? = null,
) {
    /** A short line saying where it came from. */
    val label: String
        get() = when (type) {
            MusicModuleSourceType.GITHUB -> "github.com/$owner/$repo" + (tag?.let { " · $it" } ?: "")
            MusicModuleSourceType.LINK, MusicModuleSourceType.CATALOG -> url?.substringAfter("://").orEmpty()
            MusicModuleSourceType.FILE -> fileName.orEmpty()
        }

    val canUpdate: Boolean get() = type != MusicModuleSourceType.FILE
}

/** One installed module, as other stages see it through [MusicModuleHost]. */
@Serializable
data class InstalledModule(
    val id: String,
    val name: String,
    val version: String,
    val author: String? = null,
    val description: String = "",
    val category: String = MusicModuleCategories.TOOLS,
    val flairs: List<String> = emptyList(),
    val kinds: List<String> = emptyList(),
    val minAppVersion: String? = null,
    val capabilities: List<String> = emptyList(),
    val unknownFields: List<String> = emptyList(),
    val source: MusicModuleSource,
    val installedAt: Long,
    val updatedAt: Long,
    /** The listener's switch. Every module starts off. */
    val enabled: Boolean = false,
    /** Lower comes first when several modules of one kind are on. */
    val order: Int = 0,
    /** The newer version waiting, when an update check found one ("" when it changed without a new number). */
    val updateVersion: String? = null,
    /** Kinds this module has that no part of Nuvio handles yet. Worked out on every load, not saved. */
    @Transient val unsupportedKinds: List<String> = emptyList(),
    /** True when the module asks for a newer Nuvio than this one. Worked out on every load, not saved. */
    @Transient val appTooOld: Boolean = false,
) {
    val updateAvailable: Boolean get() = updateVersion != null

    /** True when the module needs a newer version of Nuvio: an unknown kind, or a minimum version above this one. */
    val needsNewerApp: Boolean get() = appTooOld || unsupportedKinds.isNotEmpty()

    /** On, and something in this version can use it. */
    val active: Boolean get() = enabled && !needsNewerApp

    val folderName: String get() = id
}

@Serializable
internal data class MusicModuleStoreState(
    val modules: List<InstalledModule> = emptyList(),
)

sealed interface MusicModuleInstallResult {
    data class Installed(val module: InstalledModule, val replaced: Boolean) : MusicModuleInstallResult
    data class Failed(val problem: MusicModuleProblem) : MusicModuleInstallResult
}

/**
 * The installed modules: their files under [root]/<id>/ and their list in [stateFile]. No Android in here, so the
 * install, switch, update and remove rules can be tested against a temp folder. All changes are serialised.
 */
internal class MusicModuleStore(
    private val root: File,
    private val stateFile: File,
    private val appVersion: String,
    supportedKinds: Set<String> = emptySet(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
    private var supported: Set<String> = supportedKinds
    private var stagingCounter = 0

    private val _modules = MutableStateFlow<List<InstalledModule>>(emptyList())
    /** Every installed module, in order. */
    val modules: StateFlow<List<InstalledModule>> = _modules.asStateFlow()

    private val _revision = MutableStateFlow(0L)
    /** Goes up by one on every change to the list, a switch, an order or a module's files. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    init {
        load()
    }

    @Synchronized
    fun setSupportedKinds(kinds: Set<String>) {
        if (kinds == supported) return
        supported = kinds
        publish(_modules.value.map(::withSupport))
    }

    fun find(id: String): InstalledModule? = _modules.value.firstOrNull { it.id == id }

    /**
     * Adds a module from a zip. It always arrives switched off. A module with the id of one already installed
     * replaces it (files swapped atomically) and is switched off too, so a new file never silently inherits a
     * switch the listener turned on for the old one.
     */
    @Synchronized
    fun install(input: InputStream, source: MusicModuleSource): MusicModuleInstallResult =
        installInternal(input, source, expectedId = null)

    /**
     * Replaces an installed module's files with a newer zip. The new zip must carry the same id. The old files stay
     * until the new ones are checked and in place; on any failure the old module is left exactly as it was.
     * The switch and order are kept.
     */
    @Synchronized
    fun update(id: String, input: InputStream, source: MusicModuleSource): MusicModuleInstallResult {
        if (find(id) == null) return MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_INSTALLED)
        return installInternal(input, source, expectedId = id)
    }

    private fun installInternal(input: InputStream, source: MusicModuleSource, expectedId: String?): MusicModuleInstallResult {
        if (!root.isDirectory && !root.mkdirs()) return MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
        val staging = File(root, ".staging-${clock()}-${stagingCounter++}")
        val extracted = when (val r = MusicModuleZip.extract(input, staging)) {
            is MusicModuleExtractResult.Failed -> return MusicModuleInstallResult.Failed(r.problem)
            is MusicModuleExtractResult.Ok -> r
        }
        try {
            val manifest = extracted.manifest
            val id = manifest.id
            if (!MusicModuleSecurity.isValidId(id)) return MusicModuleInstallResult.Failed(MusicModuleProblem.BAD_MANIFEST)
            if (expectedId != null && id != expectedId) return MusicModuleInstallResult.Failed(MusicModuleProblem.ID_MISMATCH)
            val final = folderFor(id) ?: return MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
            val now = clock()
            val previous = find(id)
            val list = _modules.value
            val module = withSupport(
                InstalledModule(
                    id = id,
                    name = manifest.name,
                    version = manifest.version,
                    author = manifest.author,
                    description = manifest.description,
                    category = manifest.category,
                    flairs = manifest.flairs,
                    kinds = manifest.kinds,
                    minAppVersion = manifest.minAppVersion,
                    capabilities = manifest.capabilities,
                    unknownFields = manifest.unknownFields,
                    source = source,
                    installedAt = previous?.installedAt ?: now,
                    updatedAt = now,
                    enabled = if (expectedId != null) previous?.enabled == true else false,
                    order = previous?.order ?: ((list.maxOfOrNull { it.order } ?: -1) + 1),
                    updateVersion = null,
                )
            )
            val next = if (previous == null) list + module else list.map { if (it.id == id) module else it }
            if (!swapIn(extracted.moduleDir, final) { save(next) }) {
                return MusicModuleInstallResult.Failed(MusicModuleProblem.STORAGE)
            }
            publish(next)
            return MusicModuleInstallResult.Installed(module, replaced = previous != null)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Moves [fresh] to [final], keeping the old folder aside until [commit] succeeds. On failure the old folder
     * goes back where it was.
     */
    private fun swapIn(fresh: File, final: File, commit: () -> Boolean): Boolean {
        val backup = File(root, ".old-${final.name}")
        backup.deleteRecursively()
        val hadOld = final.exists()
        if (hadOld && !final.renameTo(backup)) return false
        if (!fresh.renameTo(final)) {
            final.deleteRecursively()
            if (hadOld) backup.renameTo(final)
            return false
        }
        if (!commit()) {
            final.deleteRecursively()
            if (hadOld) backup.renameTo(final)
            return false
        }
        backup.deleteRecursively()
        return true
    }

    /** Switches a module on or off. A module that needs a newer Nuvio cannot be switched on. */
    @Synchronized
    fun setEnabled(id: String, on: Boolean): Boolean {
        val module = find(id) ?: return false
        if (on && module.needsNewerApp) return false
        if (module.enabled == on) return true
        return change { list -> list.map { if (it.id == id) it.copy(enabled = on) else it } }
    }

    /** Turns every module off: the one-tap way back to Nuvio's own interface. */
    @Synchronized
    fun disableAll(): Boolean {
        if (_modules.value.none { it.enabled }) return true
        return change { list -> list.map { it.copy(enabled = false) } }
    }

    /** Moves a module one place earlier ([up]) or later in the order. */
    @Synchronized
    fun move(id: String, up: Boolean): Boolean {
        val sorted = _modules.value.sortedBy { it.order }
        val index = sorted.indexOfFirst { it.id == id }
        if (index < 0) return false
        val other = if (up) index - 1 else index + 1
        if (other !in sorted.indices) return false
        val a = sorted[index]
        val b = sorted[other]
        return change { list ->
            list.map {
                when (it.id) {
                    a.id -> it.copy(order = b.order)
                    b.id -> it.copy(order = a.order)
                    else -> it
                }
            }
        }
    }

    /** Records what an update check found; null clears the flag. */
    @Synchronized
    fun markUpdate(id: String, version: String?): Boolean {
        val module = find(id) ?: return false
        if (module.updateVersion == version) return true
        return change { list -> list.map { if (it.id == id) it.copy(updateVersion = version) else it } }
    }

    /** Takes a module and its files away for good. */
    @Synchronized
    fun remove(id: String): Boolean {
        if (find(id) == null) return false
        val ok = change { list -> list.filterNot { it.id == id } }
        if (ok) folderFor(id)?.deleteRecursively()
        return ok
    }

    /** The folder holding an installed module's files, or null. */
    fun moduleDir(id: String): File? = if (find(id) == null) null else folderFor(id)?.takeIf { it.isDirectory }

    /**
     * One of an installed module's own files, never anything outside its folder. The path is checked again here
     * on every read, whatever checked it before. Null when it is missing, unsafe or too big.
     */
    fun readFile(id: String, relativePath: String): ByteArray? {
        val dir = moduleDir(id) ?: return null
        val rel = MusicModuleSecurity.safeRelativePath(relativePath) ?: return null
        return runCatching {
            val base = dir.canonicalFile
            val file = File(base, rel).canonicalFile
            val prefix = base.path.trimEnd(File.separatorChar) + File.separatorChar
            if (!file.path.startsWith(prefix) || !file.isFile) return null
            if (file.length() > MusicModuleSecurity.MAX_FILE_BYTES) return null
            file.readBytes()
        }.getOrNull()
    }

    private fun folderFor(id: String): File? {
        if (!MusicModuleSecurity.isValidId(id)) return null
        return runCatching {
            val base = root.canonicalFile
            val dir = File(base, id).canonicalFile
            dir.takeIf { it.parentFile == base }
        }.getOrNull()
    }

    private fun withSupport(module: InstalledModule): InstalledModule = module.copy(
        unsupportedKinds = module.kinds.filter { it !in supported },
        appTooOld = !MusicModuleVersions.satisfies(appVersion, module.minAppVersion),
    )

    private fun change(transform: (List<InstalledModule>) -> List<InstalledModule>): Boolean {
        val next = transform(_modules.value)
        if (!save(next)) return false
        publish(next)
        return true
    }

    private fun publish(list: List<InstalledModule>) {
        _modules.value = list.sortedBy { it.order }
        _revision.value = _revision.value + 1
    }

    private fun save(list: List<InstalledModule>): Boolean = runCatching {
        stateFile.parentFile?.mkdirs()
        val tmp = File(stateFile.path + ".tmp")
        tmp.writeText(json.encodeToString(MusicModuleStoreState.serializer(), MusicModuleStoreState(list)), Charsets.UTF_8)
        // a rename over the old file is atomic on Android; where it is refused (Windows hosts) the old one goes first
        if (!tmp.renameTo(stateFile)) {
            stateFile.delete()
            if (!tmp.renameTo(stateFile)) {
                tmp.delete()
                return@runCatching false
            }
        }
        true
    }.getOrDefault(false)

    private fun load() {
        // leftovers from an install that was cut off: staging folders go, a set-aside old folder comes back
        root.listFiles().orEmpty().forEach { f ->
            when {
                f.name.startsWith(".staging-") -> f.deleteRecursively()
                f.name.startsWith(".old-") -> {
                    val original = File(root, f.name.removePrefix(".old-"))
                    if (!original.exists()) f.renameTo(original) else f.deleteRecursively()
                }
            }
        }
        val state = runCatching {
            if (!stateFile.isFile) MusicModuleStoreState()
            else json.decodeFromString(MusicModuleStoreState.serializer(), stateFile.readText(Charsets.UTF_8))
        }.getOrDefault(MusicModuleStoreState())
        val kept = state.modules
            .filter { MusicModuleSecurity.isValidId(it.id) && folderFor(it.id)?.isDirectory == true }
            .distinctBy { it.id }
            .map(::withSupport)
        _modules.value = kept.sortedBy { it.order }
    }
}
