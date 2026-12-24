package com.nuvio.app.music

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** Installing a module that lives on a server: the link rules, the manifest checks and the one-file zip the store takes. */
class MusicModuleServiceInstallTest {
    private val temp: File = Files.createTempDirectory("music-service-install").toFile()

    @After
    fun cleanUp() {
        temp.deleteRecursively()
    }

    private fun built(text: String, link: String = "https://my-flac.example/manifest.json"): MusicModuleServiceInstall.Built.Ok {
        val result = MusicModuleServiceInstall.build(text, link)
        assertTrue("expected a build, got a problem: ${(result as? MusicModuleServiceInstall.Built.Failed)?.problem}", result is MusicModuleServiceInstall.Built.Ok)
        return result as MusicModuleServiceInstall.Built.Ok
    }

    private fun problem(text: String, link: String = "https://my-flac.example/manifest.json"): MusicModuleProblem {
        val result = MusicModuleServiceInstall.build(text, link)
        assertTrue("expected a refusal, got $result", result is MusicModuleServiceInstall.Built.Failed)
        return (result as MusicModuleServiceInstall.Built.Failed).problem
    }

    // ---- which link is a service ----

    @Test
    fun aLinkToAManifestIsDefinitelyAService() {
        val plan = MusicModuleServiceInstall.plan("https://my-flac.example/manifest.json")!!
        assertEquals("https://my-flac.example/manifest.json", plan.manifestUrl)
        assertTrue(plan.definite)
        assertTrue(MusicModuleServiceInstall.plan("https://host.example/api/v2/service.json")!!.definite)
    }

    @Test
    fun aPlainAddressLooksForAManifestBelowIt() {
        val root = MusicModuleServiceInstall.plan("https://my-flac.example")!!
        assertEquals("https://my-flac.example/manifest.json", root.manifestUrl)
        assertFalse(root.definite)
        assertEquals("https://my-flac.example/manifest.json", MusicModuleServiceInstall.plan("https://my-flac.example/")!!.manifestUrl)
        assertEquals("https://host.example/api/manifest.json", MusicModuleServiceInstall.plan("https://host.example/api/")!!.manifestUrl)
    }

    @Test
    fun linksThatCanOnlyBeZipsAreLeftToTheZipRoute() {
        assertNull(MusicModuleServiceInstall.plan("https://host.example/pack.zip"))
        assertNull(MusicModuleServiceInstall.plan("https://host.example/pack.ZIP"))
        assertNull(MusicModuleServiceInstall.plan("https://host.example/download?id=3"))
        assertNull(MusicModuleServiceInstall.plan("https://host.example/page#frag"))
        assertNull(MusicModuleServiceInstall.plan("http://my-flac.example"))
        assertNull(MusicModuleServiceInstall.plan("not a link"))
    }

    @Test
    fun aZipIsToldFromJsonByItsFirstBytes() {
        assertTrue(MusicModuleServiceInstall.isZip(MusicModuleTestZips.lookZip()))
        assertFalse(MusicModuleServiceInstall.isZip("{\"id\": 1}".toByteArray()))
        assertFalse(MusicModuleServiceInstall.isZip(ByteArray(2)))
    }

    // ---- turning a manifest into a module ----

    @Test
    fun aServiceManifestBecomesAWebModuleTheStoreInstalls() {
        val result = built(
            """{"id": "my-flac", "name": "My FLAC", "version": "1.2", "resources": ["search", "stream"], "domains": ["audio.example.org"]}"""
        )
        assertEquals("web.my-flac", result.id)
        assertEquals("https://my-flac.example", result.base)

        val store = MusicModuleStore(File(temp, "modules"), File(temp, "state.json"), "1.2.0", setOf(MusicModuleKinds.SOURCE))
        val installed = store.install(ByteArrayInputStream(result.zip), MusicModuleSource(MusicModuleSourceType.LINK, url = "https://my-flac.example"))
        assertTrue("got $installed", installed is MusicModuleInstallResult.Installed)
        val module = (installed as MusicModuleInstallResult.Installed).module
        assertEquals("web.my-flac", module.id)
        assertEquals(listOf(MusicModuleKinds.SOURCE), module.kinds)
        // it arrives switched off, like every module, and the manifest lives in the store
        assertFalse(module.enabled)
        val stored = store.readFile(module.id, "manifest.json")
        assertNotNull(stored)
        val service = (MusicSourceManifestParser.parse(module.id, module.name, module.kinds, stored!!.toString(Charsets.UTF_8)) as MusicSourceParse.Ok).service
        assertEquals(listOf("my-flac.example", "audio.example.org"), service.hosts.toList())
        assertTrue(service.playsSongs)
    }

    @Test
    fun theServiceLinkComesFromTheManifestOrFromWhereItWasFetched() {
        val fromLink = built("""{"id": "x", "resources": ["search"]}""", "https://host.example/api/manifest.json")
        assertEquals("https://host.example/api", fromLink.base)
        val declared = built("""{"id": "x", "url": "https://service.example", "resources": ["search"]}""", "https://raw.example.net/x/manifest.json")
        assertEquals("https://service.example", declared.base)
    }

    @Test
    fun theIdIsPrefixedSoItCannotReplaceAZipModule() {
        assertEquals("web.look-pack", built("""{"id": "look-pack", "resources": ["search"]}""").id)
        assertEquals("web.already", built("""{"id": "web.already", "resources": ["search"]}""").id)
        assertEquals("web.my-flac", built("""{"name": "My Flac", "resources": ["search"]}""").id)
        assertEquals("web.my-flac.example", built("""{"resources": ["search"]}""").id)
    }

    @Test
    fun aManifestWithoutResourcesIsASongSource() {
        val result = built("""{"id": "plain"}""")
        val manifest = (MusicModuleManifestParser.parse(String(zipText(result.zip))) as MusicModuleManifestResult.Ok).manifest
        assertEquals(listOf(MusicModuleKinds.SOURCE), manifest.kinds)
    }

    private fun zipText(zip: ByteArray): ByteArray {
        java.util.zip.ZipInputStream(ByteArrayInputStream(zip)).use { input ->
            val entry = input.nextEntry!!
            assertEquals("manifest.json", entry.name)
            return input.readBytes()
        }
    }

    @Test
    fun badServiceLinksAndSitesAreRefusedBeforeInstalling() {
        assertEquals(MusicModuleProblem.NOT_HTTPS, problem("""{"id": "x", "url": "http://service.example", "resources": ["search"]}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id": "x", "url": "https://192.168.1.5", "resources": ["search"]}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id": "x", "url": "https://localhost", "resources": ["search"]}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id": "x", "resources": ["search"], "domains": ["10.0.0.1"]}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id": "x", "resources": ["search"], "domains": ["*.example.org"]}"""))
        // a manifest fetched from a private address names no service of its own
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id": "x", "resources": ["search"]}""", "https://10.0.0.5/manifest.json"))
    }

    @Test
    fun theZipRulesStillApply() {
        assertEquals(MusicModuleProblem.RUNS_CODE, problem("""{"id": "x", "resources": ["search"], "code": "x.apk"}"""))
        assertEquals(MusicModuleProblem.RUNS_CODE, problem("""{"id": "x", "resources": ["search"], "scripts": ["a.js"]}"""))
        assertEquals(MusicModuleProblem.TOUCHES_PROTECTED, problem("""{"id": "x", "resources": ["search"], "capabilities": ["account:read"]}"""))
        assertEquals(MusicModuleProblem.MISSING_FILES, problem("""{"id": "x", "resources": ["search"], "files": ["icon.png"]}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("this is not json"))
        assertEquals(MusicModuleProblem.NOT_A_MODULE, problem("""{"name": "Site", "start_url": "/", "display": "standalone", "icons": []}"""))
        assertEquals(MusicModuleProblem.MANIFEST_TOO_BIG, problem("""{"id": "x", "description": "${"y".repeat(300_000)}"}"""))
    }

    @Test
    fun aManifestThatIsNotAServiceIsLeftAlone() {
        // a look has no service to check
        assertNull(MusicModuleServiceInstall.manifestProblem(MusicModuleTestZips.manifest()))
        // a source module without a link of its own is the store's business
        assertNull(MusicModuleServiceInstall.manifestProblem("""{"id": "x", "resources": ["search"], "domains": ["cdn.example.org"]}"""))
        // a look that happens to carry a link is not a service
        assertNull(MusicModuleServiceInstall.manifestProblem("""{"id": "x", "look": {"accent": "#fff"}, "url": "http://not-a-service.example"}"""))
    }

    // ---- a zip that names a service gets the same checks ----

    @Test
    fun aZipNamingAnUnsafeServiceIsRefusedBeforeInstalling() {
        fun zipFile(manifest: String): File {
            val file = File(temp, "m-${System.nanoTime()}.zip")
            file.writeBytes(MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", manifest)))
            return file
        }
        assertEquals(
            MusicModuleProblem.NOT_HTTPS,
            MusicModuleServiceInstall.zipProblem(zipFile("""{"id": "z", "url": "http://svc.example", "resources": ["search", "stream"]}""")),
        )
        assertEquals(
            MusicModuleProblem.BAD_MANIFEST,
            MusicModuleServiceInstall.zipProblem(zipFile("""{"id": "z", "url": "https://svc.example", "resources": ["search"], "domains": ["127.0.0.1"]}""")),
        )
        assertNull(MusicModuleServiceInstall.zipProblem(zipFile("""{"id": "z", "url": "https://svc.example", "resources": ["search"]}""")))
        // a zip in a wrapper folder is read too
        val wrapped = File(temp, "wrapped.zip")
        wrapped.writeBytes(MusicModuleTestZips.zip(MusicModuleTestZips.text("pack/manifest.json", """{"id": "z", "url": "http://svc.example", "resources": ["search"]}""")))
        assertEquals(MusicModuleProblem.NOT_HTTPS, MusicModuleServiceInstall.zipProblem(wrapped))
        // a look zip and a file that is not a zip are not this check's business
        val look = File(temp, "look.zip")
        look.writeBytes(MusicModuleTestZips.lookZip())
        assertNull(MusicModuleServiceInstall.zipProblem(look))
        val junk = File(temp, "junk.zip")
        junk.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(MusicModuleServiceInstall.zipProblem(junk))
    }

    @Test
    fun theProblemsMapToSentencesThePageAlreadyHas() {
        for (reason in MusicSourceInvalid.values()) assertNotNull(MusicModuleServiceInstall.problemOf(reason))
        assertEquals(MusicModuleProblem.MANIFEST_TOO_BIG, MusicModuleServiceInstall.problemOf(MusicFetchResult.Failed(MusicSourceFailure.TOO_BIG)))
        assertEquals(MusicModuleProblem.UNREACHABLE, MusicModuleServiceInstall.problemOf(MusicFetchResult.Failed(MusicSourceFailure.TIMEOUT)))
        assertEquals(MusicModuleProblem.UNREACHABLE, MusicModuleServiceInstall.problemOf(MusicFetchResult.Failed(MusicSourceFailure.HTTP_ERROR, code = 404)))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, MusicModuleServiceInstall.problemOf(MusicFetchResult.Failed(MusicSourceFailure.BLOCKED_REQUEST)))
    }
}
