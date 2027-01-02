package com.nuvio.app.livetv.data

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingGetTest {
    private val client = HttpClient(OkHttp) { followRedirects = false; expectSuccess = false }

    @Test
    fun `the answer can be read before all of it has come in`() = runBlocking {
        val part = ByteArray(64 * 1024) { 'a'.code.toByte() }
        val firstPartRead = CountDownLatch(1)
        val readInTime = AtomicBoolean(false)
        ServerSocket(0).use { server ->
            val sender = thread {
                server.accept().use { socket ->
                    val lines = socket.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    val out = socket.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${part.size * 2}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(part)
                    out.flush()
                    // The rest is only sent once the first part was handed over (or after giving up).
                    readInTime.set(firstPartRead.await(5, TimeUnit.SECONDS))
                    out.write(part)
                    out.flush()
                }
            }
            val total = client.getFollowingRedirects("http://127.0.0.1:${server.localPort}/guide.xml", {}) { response ->
                val channel = response.bodyAsChannel()
                val buf = ByteArray(8 * 1024)
                var read = 0
                while (true) {
                    val n = channel.readAvailable(buf, 0, buf.size)
                    if (n < 0) break
                    read += n
                    if (n > 0) firstPartRead.countDown()
                }
                read
            }
            sender.join(10_000)
            assertEquals(part.size * 2, total)
            assertTrue("the whole answer was loaded first", readInTime.get())
        }
    }

    @Test
    fun `redirects are followed with the same headers and reported once`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/two"))
            server.enqueue(MockResponse().setResponseCode(301).setHeader("Location", "/three"))
            server.enqueue(MockResponse().setBody("guide"))
            val seen = ArrayList<Int>()
            val body = client.getFollowingRedirects(
                server.url("/one").toString(), { header("X-Test", "yes") }, { code, _, _ -> seen += code },
            ) { response -> ByteArray(5).also { response.bodyAsChannel().readAvailable(it, 0, 5) }.decodeToString() }
            assertEquals("guide", body)
            assertEquals(listOf(302), seen)
            repeat(3) { assertEquals("yes", server.takeRequest().getHeader("X-Test")) }
        }
    }
}
