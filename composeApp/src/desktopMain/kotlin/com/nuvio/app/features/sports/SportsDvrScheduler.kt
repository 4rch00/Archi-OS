package com.nuvio.app.features.sports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.iptv.IptvRecorder
import com.nuvio.app.features.iptv.LiveChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Base64

internal data class SportsRecordRequest(
    val eventId: String,
    val title: String,
    val channelKey: String,
    val channelName: String,
    val url: String,
    val headers: Map<String, String>,
    val startMs: Long,
    val stopMs: Long,
)

/** A small persisted scheduler for Sports' event recordings. Desktop DVR supports direct URLs. */
internal object SportsDvrScheduler {
    private val store = DesktopStorage.store("nuvio_sports")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopStarted = false

    var requests by mutableStateOf(load())
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var activeEventId by mutableStateOf<String?>(null)
        private set

    fun requestFor(eventId: String): SportsRecordRequest? = requests.firstOrNull { it.eventId == eventId }

    fun start() = ensureLoop()

    fun schedule(event: SportsEvent, channel: LiveChannel, minutes: Int, now: Long = System.currentTimeMillis()) {
        val start = event.startEpochMs ?: now
        val preMs = maxOf(5 * 60_000L, IptvRecordingPadding.preMinutes() * 60_000L)
        val postMs = IptvRecordingPadding.postMinutes() * 60_000L
        val startAt = if (event.isLive) now else (start - preMs).coerceAtLeast(now)
        val request = SportsRecordRequest(
            eventId = event.id,
            title = event.title,
            channelKey = channel.key,
            channelName = channel.name,
            url = channel.url,
            headers = channel.headers,
            startMs = startAt,
            stopMs = start + minutes * 60_000L + postMs,
        )
        requests = (requests.filterNot { it.eventId == event.id } + request).sortedBy { it.startMs }
        persist()
        message = if (startAt <= now) "Recording started for ${event.title}" else "Recording scheduled for ${event.title}"
        ensureLoop()
    }

    fun cancel(eventId: String) {
        requests = requests.filterNot { it.eventId == eventId }
        persist()
        if (activeEventId == eventId && IptvRecorder.recording) {
            IptvRecorder.stop()
            activeEventId = null
        }
        message = "Scheduled recording cancelled"
    }

    private fun ensureLoop() {
        if (loopStarted) return
        loopStarted = true
        scope.launch {
            while (true) {
                delay(1_000)
                val now = System.currentTimeMillis()
                val due = requests.firstOrNull { it.startMs <= now } ?: continue
                requests = requests - due
                persist()
                if (due.stopMs <= now) continue
                if (IptvRecorder.recording) {
                    message = "Couldn't start ${due.title}: another recording is already in progress"
                    continue
                }
                activeEventId = due.eventId
                IptvRecorder.start(
                    due.title,
                    com.nuvio.app.features.iptv.IptvStreamLinks.toRecord(due.url, due.channelKey),
                    due.headers,
                )
                val expectedName = due.title
                scope.launch {
                    delay(2_000L)
                    IptvRecorder.error?.let { failure -> message = "Couldn't record ${due.title}: $failure" }
                }
                scope.launch {
                    delay((due.stopMs - System.currentTimeMillis()).coerceAtLeast(0L))
                    if (IptvRecorder.recording && IptvRecorder.activeName == expectedName) {
                        IptvRecorder.stop()
                        message = "Recording finished for $expectedName"
                    }
                    if (activeEventId == due.eventId) activeEventId = null
                }
            }
        }
    }

    private fun persist() {
        store.putString("sportsRecordings", requests.joinToString("\n", transform = ::encode))
    }

    private fun load(): List<SportsRecordRequest> = store.getString("sportsRecordings").orEmpty()
        .lineSequence().mapNotNull { runCatching { decode(it) }.getOrNull() }.toList()

    private fun encode(request: SportsRecordRequest): String {
        val headers = request.headers.entries.joinToString("\n") { "${b64(it.key)}:${b64(it.value)}" }
        return listOf(
            request.eventId, request.title, request.channelKey, request.channelName, request.url,
            headers, request.startMs.toString(), request.stopMs.toString(),
        ).joinToString("\t", transform = ::b64)
    }

    private fun decode(line: String): SportsRecordRequest {
        val fields = line.split('\t').map(::unb64)
        require(fields.size == 8)
        val headers = fields[5].lineSequence().filter { it.isNotBlank() }.mapNotNull { row ->
            val pair = row.split(':', limit = 2)
            if (pair.size != 2) null else unb64(pair[0]) to unb64(pair[1])
        }.toMap()
        return SportsRecordRequest(
            eventId = fields[0], title = fields[1], channelKey = fields[2], channelName = fields[3],
            url = fields[4], headers = headers, startMs = fields[6].toLong(), stopMs = fields[7].toLong(),
        )
    }

    private fun b64(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.toByteArray(Charsets.UTF_8))
    private fun unb64(value: String): String = String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)
}

/** Read the same early/late padding users set in Live TV's recording settings. */
private object IptvRecordingPadding {
    fun preMinutes(): Int = com.nuvio.app.features.iptv.IptvSettingsStore.load().recordPreMinutes
    fun postMinutes(): Int = com.nuvio.app.features.iptv.IptvSettingsStore.load().recordPostMinutes
}
