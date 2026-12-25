package com.nuvio.tv.music

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.livetv.sync.LiveTvCloudSync
import com.nuvio.tv.livetv.sync.LiveTvDriveSync
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface MusicSyncEntryPoint {
    fun cloudSync(): LiveTvCloudSync
    fun driveSync(): LiveTvDriveSync
}

/** What the Sync page shows, whichever way this device syncs: the Nuvio account, or else Google Drive. */
internal class MusicSyncStatus(
    val on: Boolean,
    /** A Nuvio account is there and only has to be switched on. */
    val canTurnOn: Boolean,
    val busy: Boolean,
    val lastSyncMs: Long,
    val message: String?,
)

internal object MusicSyncActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun engines(context: Context): MusicSyncEntryPoint? =
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, MusicSyncEntryPoint::class.java) }.getOrNull()

    fun syncNow(context: Context) {
        scope.launch {
            val engines = engines(context) ?: return@launch
            MusicLibrarySync.sendPlaysNow()
            val cloud = engines.cloudSync().state.value
            if (cloud.signedIn && cloud.enabled) engines.cloudSync().syncNow() else engines.driveSync().backUpNow()
        }
    }

    fun turnOn(context: Context) {
        engines(context)?.cloudSync()?.turnOn()
    }

    fun copySignedOut(context: Context) {
        scope.launch { MusicLibrarySync.copySignedOut(context) }
    }

    fun keepApart(context: Context) {
        scope.launch { MusicLibrarySync.declineCopy(context) }
    }
}

@Composable
internal fun rememberMusicSyncStatus(): MusicSyncStatus? {
    val context = LocalContext.current
    val engines = remember(context) { MusicSyncActions.engines(context) } ?: return null
    val cloud by remember(engines) { engines.cloudSync().state }.collectAsState()
    val drive by remember(engines) { engines.driveSync().state }.collectAsState()
    val account = cloud.signedIn && cloud.enabled
    return MusicSyncStatus(
        on = account || drive.connected,
        canTurnOn = cloud.available && cloud.signedIn && !cloud.enabled,
        busy = cloud.busy || drive.busy,
        lastSyncMs = if (account) cloud.lastSyncMs else drive.lastSyncMs,
        message = if (account) cloud.message else drive.message
    )
}

@Composable
internal fun musicSyncSummary(status: MusicSyncStatus): String = when {
    status.busy -> stringResource(R.string.music_sync_busy)
    status.lastSyncMs <= 0L -> stringResource(R.string.music_sync_sub_never)
    else -> stringResource(
        R.string.music_sync_sub_last,
        DateUtils.getRelativeTimeSpanString(status.lastSyncMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
    )
}
