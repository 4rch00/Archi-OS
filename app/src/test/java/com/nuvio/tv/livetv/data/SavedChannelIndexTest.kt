package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.CatchupInfo
import com.nuvio.tv.livetv.model.DrmInfo
import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile

class SavedChannelIndexTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun indexedAndSequentialReadsAgreeAcrossInterleavedGroups() {
        val file = temp.newFile()
        val rows = listOf(channel(1), channel(2), channel(3, "other"), channel(4))
        save(file, rows)
        val group = SavedChannelIndex.readGroup(file, "group")!!
        assertEquals(listOf(rows[0], rows[1], rows[3]), group.rows)
        assertEquals(listOf(rows[2]), SavedChannelIndex.readGroup(file, "other")?.rows)
        assertNull(SavedChannelIndex.readGroup(file, "missing"))
        assertNull(SavedChannelIndex.readGroup(file, "group", "previous lineup"))
        DataInputStream(file.inputStream()).use { input ->
            val version = input.readUTF().substringBefore('|').toInt()
            assertEquals(0, input.readInt())
            val strings = Array(input.readInt()) { input.readUTF() }
            assertEquals(rows, List(input.readInt()) { readSavedChannel(input, strings, version) })
        }
    }

    @Test fun pageAcrossCheckpointsAndRejectReplacement() {
        val file = temp.newFile()
        val rows = List(2000) { channel(it, if (it == 600) "other" else "group") }
        save(file, rows)
        val first = SavedChannelIndex.readGroup(file, "group", limit = 40)!!
        assertEquals(rows.take(40), first.rows)
        val next = SavedChannelIndex.readGroup(file, "group", first.generation, offset = 480, limit = 160)!!
        assertEquals(rows.filter { it.groupId == "group" }.drop(480).take(160), next.rows)
        save(file, rows.reversed())
        assertNull(SavedChannelIndex.readGroup(file, "group", first.generation, offset = 40))
    }

    @Test fun missingOrTruncatedIndexIsAnOrdinaryCacheMiss() {
        val file = temp.newFile()
        save(file, listOf(channel(1)), indexed = false)
        assertNull(SavedChannelIndex.readGroup(file, "group"))
        save(file, listOf(channel(1)))
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 5) }
        assertNull(SavedChannelIndex.readGroup(file, "group"))
    }

    private fun channel(number: Int, group: String = "group") = LiveChannel(
        key = "playlist|$number|channel-$number", sourceId = "playlist", sourceName = "Provider",
        name = "Channel $number", tvgId = "id-$number", tvgName = "Guide $number", logo = null,
        groupId = group, group = "Group $group", number = number, url = "https://example.invalid/$number",
        headers = mapOf("User-Agent" to "test-agent"), catchup = CatchupInfo("shift", null, 2, 0.5),
        drm = DrmInfo("clearkey", "test-license", mapOf("Authorization" to "test"), "mpd"),
        tvgShiftMinutes = 30, autoNumber = true, guideLanguage = "en",
    )

    private fun save(file: File, channels: List<LiveChannel>, indexed: Boolean = true) {
        val strings = channels.flatMap { row ->
            listOf(row.sourceId, row.sourceName, row.groupId, row.group) + row.headers.keys +
                listOfNotNull(row.catchup?.type, row.drm?.scheme)
        }.distinct().withIndex().associate { it.value to it.index }
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.writeUTF("$CHANNELS_CACHE_VERSION|fixture")
            out.writeInt(0)
            out.writeInt(strings.size)
            strings.keys.forEach(out::writeUTF)
            out.writeInt(channels.size)
            val index = SavedChannelIndex.Builder()
            for (channel in channels) {
                index.record(strings.getValue(channel.groupId), out.size())
                writeSavedChannel(out, channel, strings)
            }
            if (indexed) index.write(out)
        }
    }
}
