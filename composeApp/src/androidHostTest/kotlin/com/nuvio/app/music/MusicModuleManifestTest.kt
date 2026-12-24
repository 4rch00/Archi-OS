package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading manifest.json in Mochy's format, loosely, plus the version rules. */
class MusicModuleManifestTest {

    private fun ok(text: String): MusicModuleManifest {
        val result = MusicModuleManifestParser.parse(text)
        assertTrue("expected Ok, got $result", result is MusicModuleManifestResult.Ok)
        return (result as MusicModuleManifestResult.Ok).manifest
    }

    private fun problem(text: String): MusicModuleProblem {
        val result = MusicModuleManifestParser.parse(text)
        assertTrue("expected Invalid, got $result", result is MusicModuleManifestResult.Invalid)
        return (result as MusicModuleManifestResult.Invalid).problem
    }

    @Test
    fun aMochyLookManifestReadsAsALook() {
        val m = ok("""{"id":"com.maker.Glass Look","name":"Glass","version":"1.2.0","author":"Maker","description":"Shiny","player":{"style":"x"},"category":"theme"}""")
        assertEquals("com.maker.glass-look", m.id)
        assertEquals("Glass", m.name)
        assertEquals("1.2.0", m.version)
        assertEquals("Maker", m.author)
        assertEquals(listOf(MusicModuleKinds.LOOK), m.kinds)
        assertEquals(MusicModuleCategories.LOOKS, m.category)
        assertFalse(m.runsCode)
    }

    @Test
    fun kindsAreWorkedOutFromMochyParts() {
        assertEquals(listOf(MusicModuleKinds.AUDIO_FX), ok("""{"id":"fx","audio":{"eel":"a.eel"}}""").kinds)
        assertEquals(
            listOf(MusicModuleKinds.SOURCE, MusicModuleKinds.LYRICS),
            ok("""{"id":"src","resources":["search","lyrics"]}""").kinds,
        )
        assertEquals(listOf(MusicModuleKinds.INFO), ok("""{"id":"meta","resources":[{"name":"metadata"}]}""").kinds)
        assertEquals(listOf(MusicModuleKinds.SOURCE), ok("""{"id":"svc","url":"https://example.com"}""").kinds)
        // a setting with a look of its own makes a look
        assertEquals(
            listOf(MusicModuleKinds.LOOK),
            ok("""{"id":"opt","settings":[{"key":"k","options":[{"value":"a","look":{"accent":"#fff"}}]}]}""").kinds,
        )
    }

    @Test
    fun declaredKindsWinAndAliasesAreMapped() {
        val m = ok("""{"id":"x","kind":"skin","kinds":["nav-bar","Mini Player"],"player":{}}""")
        assertEquals(listOf(MusicModuleKinds.LOOK, MusicModuleKinds.BAR, MusicModuleKinds.MINI), m.kinds)
        assertEquals(listOf(MusicModuleKinds.SOURCE), ok("""{"id":"y","type":"songs"}""").kinds)
    }

    @Test
    fun unknownKindsAndFieldsAreKeptNotRefused() {
        val m = ok("""{"id":"future","kind":"hologram","sparkles":true,"look":{},"nested":{"a":1}}""")
        assertEquals(listOf("hologram"), m.kinds)
        assertEquals(listOf("nested", "sparkles"), m.unknownFields)
    }

    @Test
    fun oddValueTypesDoNotSinkTheManifest() {
        val m = ok("""{"id":"odd","name":["not","text"],"version":3,"author":{"name":"Obj Author"},"description":null,"look":{}}""")
        assertEquals("odd", m.name)
        assertEquals("3", m.version)
        assertEquals("Obj Author", m.author)
        assertEquals("", m.description)
    }

    @Test
    fun minimumVersionCapabilitiesAndFilesAreRead() {
        val m = ok("""{"id":"c","look":{},"minAppVersion":"2.0.0","capabilities":["route:home","Setting:accent"],"needs":"look","files":["art/a.png","fonts/b.ttf"]}""")
        assertEquals("2.0.0", m.minAppVersion)
        assertEquals(listOf("route:home", "setting:accent", "look"), m.capabilities)
        assertEquals(listOf("art/a.png", "fonts/b.ttf"), m.files)
    }

    @Test
    fun codeIsFlagged() {
        assertTrue(ok("""{"id":"c1","code":"module.apk","look":{}}""").runsCode)
        assertTrue(ok("""{"id":"c2","scripts":["a.js"],"look":{}}""").runsCode)
        assertTrue(ok("""{"id":"c3","kind":"script"}""").runsCode)
    }

    @Test
    fun brokenManifestsAreRefusedWithAReason() {
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("not json"))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""["array"]"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"look":{}}"""))
        // ids of Nuvio's own and ids with nothing usable left
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id":"settings","look":{}}"""))
        assertEquals(MusicModuleProblem.BAD_MANIFEST, problem("""{"id":"../..","look":{}}"""))
        assertEquals(MusicModuleProblem.NOT_A_MODULE, problem("""{"id":"empty","name":"Empty"}"""))
        assertEquals(MusicModuleProblem.UNSAFE_ZIP, problem("""{"id":"f","look":{},"files":["../outside.png"]}"""))
        assertEquals(MusicModuleProblem.UNSAFE_ZIP, problem("""{"id":"f","look":{},"files":["/abs.png"]}"""))
    }

    @Test
    fun aHugeManifestIsRefused() {
        val padding = "x".repeat(MusicModuleSecurity.MAX_MANIFEST_BYTES + 1)
        assertEquals(MusicModuleProblem.MANIFEST_TOO_BIG, problem("""{"id":"big","look":{},"description":"$padding"}"""))
    }

    @Test
    fun longTextIsCut() {
        val m = ok("""{"id":"long","name":"${"n".repeat(500)}","description":"${"d".repeat(5000)}","look":{}}""")
        assertEquals(MusicModuleManifestParser.MAX_NAME, m.name.length)
        assertEquals(MusicModuleManifestParser.MAX_DESCRIPTION, m.description.length)
    }

    // ---- versions ----

    @Test
    fun versionsCompareByNumberNotText() {
        assertTrue(MusicModuleVersions.isNewer("1.10", "1.9"))
        assertTrue(MusicModuleVersions.isNewer("v2.0.0", "1.99.99"))
        assertEquals(0, MusicModuleVersions.compare("1.0", "1.0.0"))
        assertEquals(0, MusicModuleVersions.compare("v1.2", "1.2"))
        assertFalse(MusicModuleVersions.isNewer("1.0", "1.0"))
        assertTrue(MusicModuleVersions.isNewer("2024.10.2", "2024.9.30"))
    }

    @Test
    fun preReleasesSortBeforeTheRelease() {
        assertTrue(MusicModuleVersions.compare("1.0-beta", "1.0") < 0)
        assertTrue(MusicModuleVersions.compare("1.0-beta.2", "1.0-beta.10") < 0)
        assertTrue(MusicModuleVersions.compare("1.0-alpha", "1.0-beta") < 0)
        assertTrue(MusicModuleVersions.isNewer("1.0.1-beta", "1.0"))
    }

    @Test
    fun minimumVersionCheck() {
        assertTrue(MusicModuleVersions.satisfies("1.2.0", null))
        assertTrue(MusicModuleVersions.satisfies("1.2.0", ""))
        assertTrue(MusicModuleVersions.satisfies("1.2.0-beta.5", "1.1"))
        assertFalse(MusicModuleVersions.satisfies("1.2.0", "1.3"))
    }
}
