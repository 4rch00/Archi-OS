package com.nuvio.tv.franchise

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FranchisePackStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val files = HashMap<String, String>()
    private val asked = CopyOnWriteArrayList<String>()
    private var shas = LinkedHashMap<String, String>()

    @Before fun start() {
        val o = JSONObject(File(assets, "packs.json").readText()).getJSONObject("shas")
        o.keys().forEach { shas[it] = o.getString(it) }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.removePrefix("/")
                asked += path
                if (path == "list") {
                    val tag = "\"${shas.hashCode()}\""
                    if (request.getHeader("If-None-Match") == tag) return MockResponse().setResponseCode(304)
                    val a = JSONArray()
                    shas.forEach { (id, sha) -> a.put(JSONObject().put("name", "$id.json").put("sha", sha).put("type", "file")) }
                    return MockResponse().setHeader("ETag", tag).setBody(a.toString())
                }
                return files[path]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun store() = FranchisePackStore(
        tmp.root, { File(assets, it).inputStream() }, OkHttpClient(), server.url("/list").toString(), server.url("/").toString()
    )

    private fun packJson(id: String): JSONObject {
        val a = JSONObject(File(assets, "packs.json").readText()).getJSONArray("packs")
        return (0 until a.length()).map(a::getJSONObject).first { it.getString("id") == id }
    }

    @Test fun nothingNewDownloadsNothing() = runBlocking {
        assertFalse(store().update())
        assertFalse(store().update())
        assertEquals(listOf("list", "list"), asked.toList())
    }

    @Test fun newChangedAndBrokenPacks() = runBlocking {
        val ids = shas.keys.toList()
        files["packs/brand-new.json"] = packJson(ids[0]).put("id", "brand-new").put("name", "Brand New").toString()
        files["packs/${ids[1]}.json"] = packJson(ids[1]).put("name", "Renamed").toString()
        files["packs/${ids[2]}.json"] = "{ broken"
        shas["brand-new"] = "n1"; shas[ids[1]] = "n2"; shas[ids[2]] = "n3"
        val s = store()
        assertTrue(s.update())
        val l = store().load()
        assertEquals(34, l.packs.size)
        assertEquals(setOf("brand-new"), l.added)
        assertEquals("Renamed", l.packs.first { it.id == ids[1] }.name)
        assertTrue(l.packs.any { it.id == ids[2] })
        asked.clear()
        assertFalse(s.update())
        assertEquals(listOf("list"), asked.toList())
    }

    @Test fun aLostConnectionKeepsWhatIsSavedAndTriesAgain() = runBlocking {
        shas["brand-new"] = "n1"
        assertTrue(runCatching { store().update() }.isFailure)
        assertEquals(33, store().load().packs.size)
        files["packs/brand-new.json"] = packJson(shas.keys.first()).put("id", "brand-new").toString()
        assertTrue(store().update())
        assertEquals(34, store().load().packs.size)
    }
}
