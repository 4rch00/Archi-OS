package com.nuvio.app.livetv.record.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.livetv.player.LiveWatching
import com.nuvio.app.livetv.record.LiveTvRecording
import com.nuvio.app.livetv.record.LiveTvRecordingScheduler
import com.nuvio.app.livetv.record.LiveTvRecordingServer
import com.nuvio.app.livetv.record.LiveTvRecordingService
import com.nuvio.app.livetv.record.RecordingAlarmReceiver
import com.nuvio.app.livetv.record.RecordingStorage
import com.nuvio.app.livetv.record.SmbSettings
import com.nuvio.app.livetv.record.shareDir
import com.nuvio.app.music.MusicPrefs
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.concurrent.Volatile
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_ui_smb_share
import org.jetbrains.compose.resources.getString

/**
 * Android side of [RecordingPlatform]:
 *  - files under `<filesDir>/recordings` and the app's folders on USB drives / SD cards (same
 *    locations as before, so existing recordings stay visible);
 *  - foreground service ([LiveTvRecordingService]) while anything records, AlarmManager alarms to
 *    [RecordingAlarmReceiver], connectivity callbacks, media mount broadcasts;
 *  - playback through the local recordings server ([LiveTvRecordingServer]);
 *  - SMB through [AndroidRecordingSmbHost].
 */
internal actual object RecordingPlatform {
    private const val TAG = "RecordingPlatform"

    private val appContext: Context? get() = runCatching { MusicPrefs.applicationContext() }.getOrNull()

    actual val smb: RecordingSmbHost? = AndroidRecordingSmbHost

    actual fun defaultRecordingsDir(): String {
        val context = appContext ?: return ""
        val dir = File(context.filesDir, "recordings")
        runCatching { dir.mkdirs() }
        return dir.absolutePath
    }

    // ---- files and folders ----

    actual fun ensureDir(path: String): Boolean = runCatching {
        val file = File(path)
        file.isDirectory || file.mkdirs()
    }.getOrDefault(false)

    actual fun isDirectory(path: String): Boolean = runCatching { File(path).isDirectory }.getOrDefault(false)

    actual fun isFile(path: String): Boolean = runCatching { File(path).isFile }.getOrDefault(false)

    actual fun listDir(path: String): List<String> =
        runCatching { File(path).listFiles()?.map { it.name }.orEmpty() }.getOrDefault(emptyList())

    actual fun delete(path: String): Boolean = runCatching { File(path).deleteRecursively() }.getOrDefault(false)

    actual fun moveFile(fromPath: String, toPath: String): Boolean = runCatching {
        val from = File(fromPath)
        val to = File(toPath)
        if (!from.exists()) return@runCatching false
        to.parentFile?.let { if (!it.exists()) it.mkdirs() }
        if (to.exists()) to.deleteRecursively()
        if (from.renameTo(to)) return@runCatching true
        from.copyTo(to, overwrite = true)
        val ok = to.isFile && to.length() == from.length()
        if (ok) from.delete()
        ok
    }.getOrDefault(false)

    actual fun freeSpace(path: String): Long = runCatching {
        var file = File(path)
        var guard = 0
        while (!file.exists() && guard < 64) {
            file = file.parentFile ?: return@runCatching Long.MAX_VALUE
            guard++
        }
        file.usableSpace
    }.getOrDefault(Long.MAX_VALUE)

    actual fun totalSpace(path: String): Long = runCatching {
        var file = File(path)
        var guard = 0
        while (!file.exists() && guard < 64) {
            file = file.parentFile ?: return@runCatching 0L
            guard++
        }
        file.totalSpace
    }.getOrDefault(0L)

    actual fun openFileWriter(path: String, append: Boolean): RecordingFileWriter? = runCatching {
        val file = File(path)
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        AndroidFileWriter(FileOutputStream(file, append))
    }.getOrNull()

    actual fun openRandomAccessWriter(path: String): RecordingRandomAccessWriter? = runCatching {
        val file = File(path)
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        AndroidRandomAccessWriter(RandomAccessFile(file, "rw"))
    }.getOrNull()

    actual fun readFileRange(path: String, offset: Long, buffer: ByteArray, destOffset: Int, length: Int): Int = runCatching {
        RandomAccessFile(File(path), "r").use { raf ->
            if (offset > raf.length()) return@use 0
            raf.seek(offset)
            var total = 0
            while (total < length) {
                val n = raf.read(buffer, destOffset + total, length - total)
                if (n < 0) break
                total += n
            }
            total
        }
    }.getOrDefault(-1)

    // ---- storage choices (this device + USB drives/SD cards + SMB staging) ----

    actual fun storageChoices(): List<RecordingStorage.Choice> {
        val context = appContext ?: return listOf(
            RecordingStorage.Choice("", "This Device", defaultRecordingsDir(), 0L, 0L)
        )
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val dirs = runCatching { context.getExternalFilesDirs(null).toList() }.getOrDefault(emptyList())
        val out = ArrayList<RecordingStorage.Choice>()
        dirs.forEachIndexed { i, base ->
            if (base == null) return@forEachIndexed
            val mounted = runCatching { Environment.getExternalStorageState(base) == Environment.MEDIA_MOUNTED }.getOrDefault(i == 0)
            if (!mounted) return@forEachIndexed
            val vol = runCatching { sm?.getStorageVolume(base) }.getOrNull()
            val primary = i == 0 || vol?.isPrimary == true
            val id = if (primary) "" else (vol?.uuid ?: base.absolutePath)
            val label = if (primary) "This Device"
                else runCatching { vol?.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "USB Drive"
            out += RecordingStorage.Choice(
                id = id,
                label = label,
                dirPath = File(base, "recordings").absolutePath,
                freeBytes = runCatching { base.usableSpace }.getOrDefault(0L),
                totalBytes = runCatching { base.totalSpace }.getOrDefault(0L)
            )
        }
        // Drives Android has mounted but didn't hand the app a folder on in the list above. That
        // folder is made on first ask, and on some boxes the first ask after plugging a drive in
        // (or for big, slow-to-wake drives) comes back empty; asking for the drive's folder
        // directly usually works.
        for (vol in volumes(sm)) {
            if (vol.isPrimary || !vol.isRemovable) continue
            if (vol.state != Environment.MEDIA_MOUNTED) continue
            val id = vol.uuid ?: continue
            if (out.any { it.id == id }) continue
            val base = appFolderOn(context, vol) ?: continue
            out += RecordingStorage.Choice(
                id = id,
                label = runCatching { vol.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "USB Drive",
                dirPath = File(base, "recordings").absolutePath,
                freeBytes = runCatching { base.usableSpace }.getOrDefault(0L),
                totalBytes = runCatching { base.totalSpace }.getOrDefault(0L)
            )
        }
        if (out.none { it.isDevice }) {
            val f = File(context.filesDir, "recordings")
            out.add(
                0,
                RecordingStorage.Choice(
                    "", "This Device", f.absolutePath,
                    runCatching { context.filesDir.usableSpace }.getOrDefault(0L),
                    runCatching { context.filesDir.totalSpace }.getOrDefault(0L)
                )
            )
        }
        // The network share, once it is set up (listing it needs a network call, so its free space isn't shown here).
        SmbSettings.load(context)?.let { smb ->
            val shareName = runBlocking { getString(Res.string.live_tv_ui_smb_share) }
            out += RecordingStorage.Choice(
                id = RecordingStorage.SMB_ID,
                label = "$shareName · ${smb.label}",
                dirPath = File(context.filesDir, "recordings_smb").absolutePath,
                freeBytes = 0L,
                totalBytes = 0L,
                isSmb = true,
            )
        }
        return out.distinctBy { it.id }
    }

    actual fun storageProblems(): List<RecordingStorage.Problem> {
        val context = appContext ?: return emptyList()
        val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        val usable = storageChoices().map { it.id }.toSet()
        return volumes(sm).filter { it.isRemovable && !it.isPrimary && (it.uuid == null || it.uuid !in usable) }
            .mapNotNull { vol ->
                val label = runCatching { vol.getDescription(context) }.getOrNull()?.takeIf { it.isNotBlank() } ?: "USB Drive"
                val reason = when (vol.state) {
                    Environment.MEDIA_MOUNTED_READ_ONLY ->
                        "Read only. This box can read the drive but not write to it (usually an NTFS drive). Formatting it as exFAT lets you record to it."
                    Environment.MEDIA_UNMOUNTABLE, Environment.MEDIA_NOFS ->
                        "This box can't read the drive's format. Formatting it as exFAT usually fixes this."
                    Environment.MEDIA_CHECKING, Environment.MEDIA_UNMOUNTED, Environment.MEDIA_EJECTING ->
                        "Not ready yet. Wait a moment and open this list again."
                    Environment.MEDIA_MOUNTED ->
                        "Android didn't give the app a folder on it. Unplug the drive and plug it back in, or restart the box."
                    Environment.MEDIA_REMOVED, Environment.MEDIA_BAD_REMOVAL -> null
                    else -> "Not usable right now (${vol.state})."
                } ?: return@mapNotNull null
                RecordingStorage.Problem(label, reason)
            }
    }

    private fun volumes(sm: StorageManager?): List<StorageVolume> =
        runCatching { sm?.storageVolumes.orEmpty() }.getOrDefault(emptyList())

    /** The app's own folder on a drive (no permission needed), made if it isn't there yet. */
    private fun appFolderOn(context: Context, vol: StorageVolume): File? {
        // Asking again often makes the folder the first ask didn't.
        runCatching { context.getExternalFilesDirs(null).toList() }.getOrNull()?.forEach { base ->
            if (base != null && runCatching { (context.getSystemService(Context.STORAGE_SERVICE) as StorageManager).getStorageVolume(base)?.uuid }.getOrNull() == vol.uuid) {
                return base
            }
        }
        if (Build.VERSION.SDK_INT < 30) return null
        val root = runCatching { vol.directory }.getOrNull() ?: return null
        val dir = File(root, "Android/data/${context.packageName}/files")
        return dir.takeIf { runCatching { (it.isDirectory || it.mkdirs()) && it.canWrite() }.getOrDefault(false) }
    }

    // ---- media mount changes ----

    @Volatile private var storageReceiver: BroadcastReceiver? = null

    actual fun watchStorageChanges(onChange: () -> Unit) {
        val context = appContext ?: return
        runCatching {
            if (storageReceiver != null) return@runCatching
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addDataScheme("file")
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) { onChange() }
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            storageReceiver = receiver
        }
    }

    // ---- while recordings run ----

    actual fun startRecordingService() {
        appContext?.let { LiveTvRecordingService.start(it) }
    }

    actual fun stopRecordingService() {
        appContext?.let { LiveTvRecordingService.stop(it) }
    }

    actual fun watchingSourceId(): String? = LiveWatching.sourceId

    // ---- schedules ----

    private fun alarmPending(context: Context, scheduleId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, scheduleId.hashCode(),
            Intent(context, RecordingAlarmReceiver::class.java)
                .setAction(LiveTvRecordingScheduler.ACTION_FIRE)
                .putExtra(LiveTvRecordingScheduler.EXTRA_ID, scheduleId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    actual fun armAlarm(scheduleId: String, atMs: Long, title: String, channelName: String) {
        val context = appContext ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, alarmPending(context, scheduleId))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, alarmPending(context, scheduleId))
        }.onFailure { InAppLogger.warn(TAG, "Couldn't set the alarm for \"$title\" ($channelName): ${it.message}") }
    }

    actual fun disarmAlarm(scheduleId: String) {
        val context = appContext ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(alarmPending(context, scheduleId)) }
    }

    actual fun notifyRecordingStarted(title: String, channelName: String) {
        // The recording foreground service notification already tells the user; nothing extra here.
    }

    actual fun isOnline(): Boolean = runCatching {
        val context = appContext ?: return@runCatching true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching true
        val network = cm.activeNetwork ?: return@runCatching false
        cm.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    @Volatile private var watchingNetwork = false

    actual fun watchNetwork(onBackOnline: () -> Unit) {
        if (watchingNetwork) return
        watchingNetwork = true
        runCatching {
            val context = appContext ?: return@runCatching
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = onBackOnline()
                override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                    if (!blocked) onBackOnline()
                }
            })
        }.onFailure { InAppLogger.warn(TAG, "Couldn't watch the connection: ${it.message}") }
    }

    // ---- playback ----

    actual fun playUrl(rec: LiveTvRecording, dirPath: String, mediaName: String): String {
        val context = appContext
        return LiveTvRecordingServer.urlFor(
            id = rec.id,
            dir = File(dirPath),
            smb = if (rec.smb) context?.let { SmbSettings.load(it) } else null,
            remoteDir = if (rec.smb) rec.shareDir + "/" else null,
            fileName = mediaName,
        )
    }

    actual fun fileUrl(path: String): String =
        runCatching { File(path).toURI().toString() }.getOrDefault("file://$path")
}

private class AndroidFileWriter(private val out: FileOutputStream) : RecordingFileWriter {
    private var closed = false

    override fun write(bytes: ByteArray, offset: Int, length: Int): Boolean = runCatching {
        if (closed) return@runCatching false
        out.write(bytes, offset, length)
        true
    }.getOrDefault(false)

    override fun flush() {
        runCatching { if (!closed) out.flush() }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { out.close() }
    }
}

private class AndroidRandomAccessWriter(private val raf: RandomAccessFile) : RecordingRandomAccessWriter {
    private var closed = false

    override fun writeAt(offset: Long, bytes: ByteArray, offsetInBytes: Int, length: Int): Boolean = runCatching {
        if (closed) return@runCatching false
        raf.seek(offset)
        raf.write(bytes, offsetInBytes, length)
        true
    }.getOrDefault(false)

    override fun truncate(length: Long): Boolean = runCatching {
        if (closed) return@runCatching false
        raf.setLength(length)
        true
    }.getOrDefault(false)

    override fun length(): Long = runCatching { if (closed) -1L else raf.length() }.getOrDefault(-1L)

    override fun close() {
        if (closed) return
        closed = true
        runCatching { raf.close() }
    }
}
