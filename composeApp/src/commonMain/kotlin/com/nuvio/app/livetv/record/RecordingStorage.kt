package com.nuvio.app.livetv.record

import com.nuvio.app.livetv.record.platform.RecordingPlatform
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The places recordings can be saved: this device, USB drives (or SD cards) that are plugged in
 * (Android), and the network share once one is set up (Android SMB). Each drive uses the app's
 * own folder on it. The platform scan lives behind [RecordingPlatform.storageChoices].
 */
object RecordingStorage {
    /** Saved-to id for the network share (as the TV app). */
    const val SMB_ID = "smb"

    data class Choice(
        /** "" for this device, else the drive's id (or [SMB_ID] for the network share). */
        val id: String,
        val label: String,
        /** The recordings folder on it, as an absolute path. For the network share, the phone's staging folder. */
        val dirPath: String,
        val freeBytes: Long,
        val totalBytes: Long,
        /** The network share: recordings are kept there, mirrored from the staging folder while they are made. */
        val isSmb: Boolean = false,
    ) {
        val isDevice: Boolean get() = id.isEmpty()
    }

    /** A drive the platform can see but recordings can't go to, and why (shown in the drive list). */
    data class Problem(val label: String, val reason: String)

    /** Every place recordings can go right now (this device first). */
    fun choices(): List<Choice> = RecordingPlatform.storageChoices().distinctBy { it.id }

    /** Drives plugged in that can't be used, with the reason. */
    fun problems(): List<Problem> = RecordingPlatform.storageProblems()

    /** The place for [id], or this device if that drive isn't plugged in. */
    fun resolve(id: String): Choice {
        val all = choices()
        return all.firstOrNull { it.id == id }
            ?: all.firstOrNull { it.isDevice }
            ?: Choice("", "This Device", RecordingPlatform.defaultRecordingsDir(), 0L, 0L)
    }

    fun sizeLabel(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> decimal1(bytes / (1024.0 * 1024 * 1024)) + " GB"
        bytes >= 1024L * 1024 -> decimal0(bytes / (1024.0 * 1024)) + " MB"
        else -> "${bytes / 1024} KB"
    }

    private fun decimal1(value: Double): String {
        val tenths = (value * 10.0).roundToLong()
        return "${tenths / 10}.${abs(tenths % 10)}"
    }

    private fun decimal0(value: Double): String = (value.roundToLong()).toString()
}
