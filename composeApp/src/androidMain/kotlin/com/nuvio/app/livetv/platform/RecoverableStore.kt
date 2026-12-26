package com.nuvio.app.livetv.platform

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream

/**
 * A settings store that survives a damaged file. Cutting the power while the file is written can
 * leave it unreadable; without this the app then closed at every start, and only clearing its data
 * helped. A copy is kept next to the file and put back when the file can't be read.
 */
internal fun recoverablePreferencesStore(context: Context, name: String): DataStore<Preferences> {
    val app = context.applicationContext
    val file = app.preferencesDataStoreFile(name)
    val copy = settingsCopyOf(file)
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val store = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { damage ->
            val saved = readSettingsCopy(copy)
            Log.w("RecoverableStore", "$name can't be read (${damage.message}); from the copy: ${saved != null}")
            if (name == LIVE_TV_STORE) forgetSyncStart(app, startOver = saved == null)
            saved ?: emptyPreferences()
        },
        scope = scope,
        produceFile = {
            // A cut in power can also leave the file there but empty, which reads as "no settings".
            if (putBackEmptySettings(file, copy) && name == LIVE_TV_STORE) forgetSyncStart(app, startOver = false)
            file
        }
    )
    scope.launch {
        delay(FIRST_COPY_MS)
        // Reading failures belong to the screens that read the store; here they only mean no copy.
        runCatching {
            store.data.conflate().collect { settings ->
                if (settings.asMap().isNotEmpty()) runCatching { copySettings(file, copy) }
                delay(COPY_EVERY_MS)
            }
        }
    }
    return store
}

private const val LIVE_TV_STORE = "live_tv"
private const val FIRST_COPY_MS = 20_000L
private const val COPY_EVERY_MS = 60_000L

internal fun settingsCopyOf(file: File) = File(file.parentFile, file.name + ".copy")

/** Signing out: the old account's settings must not come back from the copies. */
internal fun deleteSettingsCopies(context: Context) {
    listOf(LIVE_TV_STORE, "live_tv_device").forEach { name ->
        runCatching { settingsCopyOf(context.applicationContext.preferencesDataStoreFile(name)).delete() }
    }
}

/** Writes the copy completely to the disk before it takes the place of the last one. */
internal fun copySettings(file: File, copy: File) {
    if (file.length() <= 0L) return
    val part = File(copy.parentFile, copy.name + ".part")
    FileOutputStream(part).use { out ->
        file.inputStream().use { it.copyTo(out) }
        out.fd.sync()
    }
    // Never replace a good copy with one that can't be read.
    if (readSettingsCopy(part) == null || !part.renameTo(copy)) part.delete()
}

internal fun readSettingsCopy(copy: File): Preferences? {
    if (copy.length() <= 0L) return null
    return runCatching {
        val source = okio.Buffer().apply { copy.inputStream().use { readFrom(it) } }
        runBlocking { PreferencesSerializer.readFrom(source) }
    }.getOrNull()?.takeIf { it.asMap().isNotEmpty() }
}

/** True when an empty file was replaced by its copy. */
internal fun putBackEmptySettings(file: File, copy: File): Boolean {
    if (!file.exists() || file.length() > 0L || readSettingsCopy(copy) == null) return false
    return runCatching { copy.copyTo(file, overwrite = true) }.isSuccess
}

/**
 * Sync compares with what the devices last agreed on. Next to older or missing settings that would
 * look as if the difference had been deleted here, and it would be deleted on every other device
 * too. Without that starting point both sides are combined instead. With [startOver] there are no
 * settings left at all: the saved setup is then taken from the account, as on a new device.
 */
internal fun forgetSyncStart(context: Context, startOver: Boolean) {
    context.filesDir.listFiles()?.forEach { f ->
        if (f.isFile && f.name.endsWith(".json") &&
            (f.name == "livetv_cloud_base.json" || f.name.startsWith("livetv_drive_base"))
        ) f.delete()
    }
    // commit: this has to be on the disk before the next sync looks at it.
    if (startOver) context.getSharedPreferences("livetv_cloud_sync", Context.MODE_PRIVATE).edit().clear().commit()
}
