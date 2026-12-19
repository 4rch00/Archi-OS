package com.nuvio.app.livetv.sync

import com.nuvio.app.livetv.record.RecordingResumeCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

class LiveTvDriveMergeRecordingWatchedTest {
    private val now = RecordingResumeCodec.nowMs()

    private fun entry(blob: String): JsonObject = buildJsonObject {
        put("t", "str")
        put("v", blob)
    }

    private fun setup(blob: String): JsonObject = buildJsonObject {
        put("recording_watched", entry(blob))
    }

    @Test
    fun recordingWatchedMergesNewestPerRecordingInTheSharedSetupMerge() {
        val baseBlob = RecordingResumeCodec.encodeBlob(
            mapOf("a" to "100,60000,${now - 2_000}")
        )
        val localBlob = RecordingResumeCodec.encodeBlob(
            mapOf(
                "a" to "200,60000,${now - 100}",
                "b" to "X,${now - 50}",
            )
        )
        val remoteBlob = RecordingResumeCodec.encodeBlob(
            mapOf(
                "a" to "300,60000,${now - 10}",
                "b" to "W,${now - 500}",
                "c" to "400,60000,${now - 20}",
            )
        )

        val merged = mergeLiveTvSetups(
            base = setup(baseBlob),
            local = setup(localBlob),
            remote = setup(remoteBlob),
            localWinsWithoutBase = false,
            removedHere = emptySet(),
        )
        val mergedBlob = ((merged["recording_watched"] as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull
        val values = RecordingResumeCodec.decodeBlob(mergedBlob)

        assertEquals("300,60000,${now - 10}", values["a"])
        assertEquals("X,${now - 50}", values["b"])
        assertEquals("400,60000,${now - 20}", values["c"])
    }

    @Test
    fun recordingWatchedIsKeptWhenOnlyLocalChangedAndRemoteLacksIt() {
        val localBlob = RecordingResumeCodec.encodeBlob(
            mapOf("a" to "W,${now - 10}")
        )
        val merged = mergeLiveTvSetups(
            base = setup(RecordingResumeCodec.encodeBlob(mapOf("a" to "100,60000,${now - 1_000}"))),
            local = setup(localBlob),
            remote = buildJsonObject { },
            localWinsWithoutBase = false,
            removedHere = emptySet(),
        )
        val mergedBlob = ((merged["recording_watched"] as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull
        assertEquals("W,${now - 10}", RecordingResumeCodec.decodeBlob(mergedBlob)["a"])
    }
}
