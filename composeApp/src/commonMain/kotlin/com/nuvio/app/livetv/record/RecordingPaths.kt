package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.platform.LiveTvPlatform
import com.nuvio.app.livetv.record.platform.RecordingPlatform
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Joins a folder and an entry name with a single '/'. */
internal fun pathJoin(dir: String, name: String): String =
    if (dir.isEmpty()) name.trimStart('/')
    else dir.trimEnd('/') + "/" + name.trimStart('/')

/** The folder holding [path], or "" when it has none. */
internal fun parentPath(path: String): String {
    val p = path.trimEnd('/')
    val i = p.lastIndexOf('/')
    return when {
        i < 0 -> ""
        i == 0 -> "/"
        else -> p.substring(0, i)
    }
}

/** A directory path without a trailing slash (the form the Android recorder compared). */
internal fun normalizeDirPath(path: String): String =
    if (path.length > 1) path.trimEnd('/') else path

/** The last segment of [path]. */
internal fun fileNameOf(path: String): String = path.trimEnd('/').substringAfterLast('/')

internal fun deleteQuietly(path: String) {
    runCatching { RecordingPlatform.delete(path) }
}

/** Total size of the files directly inside [dir] (what the recording folder holds on disk). */
internal fun dirSize(dir: String): Long = runCatching {
    var total = 0L
    for (name in RecordingPlatform.listDir(dir)) {
        val p = pathJoin(dir, name)
        if (RecordingPlatform.isFile(p)) total += LiveTvPlatform.fileLength(p)
    }
    total
}.getOrDefault(0L)

/** True when [path] starts with the MPEG-TS sync byte (0x47). */
internal fun startsWithTsSync(path: String): Boolean = runCatching {
    val buf = ByteArray(1)
    RecordingPlatform.readFileRange(path, 0L, buf, 0, 1) == 1 && buf[0] == 0x47.toByte()
}.getOrDefault(false)

/** "%.3f" for non-negative values (HLS durations and EXTINF lines). */
internal fun formatFixed3(value: Double): String {
    val v = (value * 1000.0).roundToLong()
    val whole = v / 1000
    val frac = kotlin.math.abs(v % 1000)
    return "$whole.${frac.toString().padStart(3, '0')}"
}

internal fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

/** Local time in the form "2026-11-21 21.00" (joined file names). */
internal fun localDateDotTime(epochMs: Long): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${four(dt.year)}-${two(dt.month.ordinal + 1)}-${two(dt.day)} ${two(dt.hour)}.${two(dt.minute)}"
}

/** Local time in the form "2026-11-21 21-00" (share folder names and exports). */
internal fun localDateDashTime(epochMs: Long): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${four(dt.year)}-${two(dt.month.ordinal + 1)}-${two(dt.day)} ${two(dt.hour)}-${two(dt.minute)}"
}

internal fun localDateKey(epochMs: Long): String {
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    return "${four(dt.year)}${two(dt.month.ordinal + 1)}${two(dt.day)}"
}

private fun two(value: Int): String = if (value in 0..9) "0$value" else value.toString()

private fun four(value: Int): String {
    val s = value.toString()
    return s.padStart(4, '0')
}
