package com.nuvio.app.music

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** Every module security rule: zip paths, size caps, ids, and what a module may touch. */
class MusicModuleSecurityTest {
    private val temp: File = Files.createTempDirectory("music-module-sec").toFile()

    @After
    fun cleanUp() {
        temp.deleteRecursively()
    }

    private fun extract(bytes: ByteArray): MusicModuleExtractResult =
        MusicModuleZip.extract(ByteArrayInputStream(bytes), File(temp, "staging"))

    private fun problemOf(bytes: ByteArray): MusicModuleProblem {
        val result = extract(bytes)
        assertTrue("expected a refusal, got $result", result is MusicModuleExtractResult.Failed)
        assertFalse("staging must be removed after a refusal", File(temp, "staging").exists())
        return (result as MusicModuleExtractResult.Failed).problem
    }

    // ---- entry names ----

    @Test
    fun plainPathsAreSafe() {
        assertEquals(MusicModuleSecurity.PathCheck.Safe("manifest.json"), MusicModuleSecurity.checkEntryName("manifest.json"))
        assertEquals(MusicModuleSecurity.PathCheck.Safe("art/a.png"), MusicModuleSecurity.checkEntryName("art/a.png"))
        assertEquals(MusicModuleSecurity.PathCheck.Safe("art"), MusicModuleSecurity.checkEntryName("art/", isDirectory = true))
    }

    @Test
    fun pathTricksAreHostile() {
        val hostile = listOf(
            "../evil.png", "art/../../evil.png", "..", "./a.png", "/etc/passwd", "C:/win.png", "c:evil.png",
            "art\\..\\evil.png", "a\\b.png", "art//a.png", "a\u0000.png", "a\n.png", "~/x.png", "art/~root/a.png",
            "shortcut.lnk", "art/dir.lnk/a.png", " lead.png", "trail.png ", "dots./a.png", "",
            "a/b/c/d/e/f/g/h/i/j.png", "x".repeat(300),
        )
        for (name in hostile) {
            assertEquals("'$name' should be hostile", MusicModuleSecurity.PathCheck.Hostile, MusicModuleSecurity.checkEntryName(name))
        }
    }

    @Test
    fun clutterIsSkippedNotRefused() {
        assertEquals(MusicModuleSecurity.PathCheck.Skip, MusicModuleSecurity.checkEntryName("__MACOSX/._manifest.json"))
        assertEquals(MusicModuleSecurity.PathCheck.Skip, MusicModuleSecurity.checkEntryName(".DS_Store"))
        assertEquals(MusicModuleSecurity.PathCheck.Skip, MusicModuleSecurity.checkEntryName("art/.hidden.png"))
    }

    @Test
    fun safeRelativePathRechecksEverything() {
        assertEquals("art/a.png", MusicModuleSecurity.safeRelativePath("art/a.png"))
        assertNull(MusicModuleSecurity.safeRelativePath("../a.png"))
        assertNull(MusicModuleSecurity.safeRelativePath("art/"))
        assertNull(MusicModuleSecurity.safeRelativePath(".hidden"))
        assertNull(MusicModuleSecurity.safeRelativePath("/abs"))
    }

    @Test
    fun fileKinds() {
        assertEquals(MusicModuleSecurity.FileDecision.KEEP, MusicModuleSecurity.fileDecision("art/a.PNG"))
        assertEquals(MusicModuleSecurity.FileDecision.KEEP, MusicModuleSecurity.fileDecision("shaders/glass.agsl"))
        assertEquals(MusicModuleSecurity.FileDecision.CODE, MusicModuleSecurity.fileDecision("lib/x.so"))
        assertEquals(MusicModuleSecurity.FileDecision.CODE, MusicModuleSecurity.fileDecision("module.apk"))
        assertEquals(MusicModuleSecurity.FileDecision.CODE, MusicModuleSecurity.fileDecision("script.js"))
        assertEquals(MusicModuleSecurity.FileDecision.CODE, MusicModuleSecurity.fileDecision("page.html"))
        assertEquals(MusicModuleSecurity.FileDecision.SKIP, MusicModuleSecurity.fileDecision("notes.docx"))
        assertEquals(MusicModuleSecurity.FileDecision.SKIP, MusicModuleSecurity.fileDecision("noextension"))
    }

    @Test
    fun compressionRatioGuard() {
        assertFalse(MusicModuleSecurity.exceedsCompressionRatio(written = 500_000, compressedSize = 10))
        assertTrue(MusicModuleSecurity.exceedsCompressionRatio(written = 2L * 1024 * 1024, compressedSize = 1000))
        assertFalse(MusicModuleSecurity.exceedsCompressionRatio(written = 2L * 1024 * 1024, compressedSize = 1024 * 1024))
        // an unknown packed size can't be judged by ratio; the size caps still apply
        assertFalse(MusicModuleSecurity.exceedsCompressionRatio(written = 40L * 1024 * 1024, compressedSize = -1))
    }

    // ---- ids ----

    @Test
    fun idsAreCleaned() {
        assertEquals("com.maker.look", MusicModuleSecurity.sanitizeId("com.maker.look"))
        assertEquals("my-look", MusicModuleSecurity.sanitizeId("  My Look  "))
        assertEquals("a-b", MusicModuleSecurity.sanitizeId("a/../b"))
        assertEquals("evil", MusicModuleSecurity.sanitizeId("../evil"))
        assertEquals("x", MusicModuleSecurity.sanitizeId(".x."))
        assertEquals(MusicModuleSecurity.MAX_ID_LENGTH, MusicModuleSecurity.sanitizeId("a".repeat(200))!!.length)
        assertNull(MusicModuleSecurity.sanitizeId(""))
        assertNull(MusicModuleSecurity.sanitizeId("...."))
        assertNull(MusicModuleSecurity.sanitizeId("modules"))
        assertNull(MusicModuleSecurity.sanitizeId("Settings"))
        assertNull(MusicModuleSecurity.sanitizeId("backup"))
        assertTrue(MusicModuleSecurity.isValidId("com.maker.look"))
        assertFalse(MusicModuleSecurity.isValidId("Com.Maker"))
        assertFalse(MusicModuleSecurity.isValidId(".staging-1"))
    }

    // ---- what modules may touch ----

    @Test
    fun allowlistsStartEmptySoEverythingIsDenied() {
        assertTrue(MusicModulePermissions.allowedRoutes.isEmpty())
        assertTrue(MusicModulePermissions.allowedSettingsKeys.isEmpty())
        assertFalse(MusicModulePermissions.mayTouchRoute("home"))
        assertFalse(MusicModulePermissions.mayTouchSetting("accent"))
        assertFalse(MusicModulePermissions.mayOverride("now_playing"))
    }

    @Test
    fun allowlistGrantsOnlyWhatItLists() {
        val allow = setOf("home", "now_playing")
        assertTrue(MusicModulePermissions.mayTouchRoute("home", allow))
        assertTrue(MusicModulePermissions.mayTouchRoute("/home/", allow))
        assertFalse(MusicModulePermissions.mayTouchRoute("library", allow))
        assertFalse(MusicModulePermissions.mayTouchRoute("home/../accounts", allow))
    }

    @Test
    fun theHardDenyListWinsOverAnyAllowlist() {
        val allow = setOf("settings/modules", "modules", "accounts", "backup", "music_token", "sign_in", "player_style")
        for (route in listOf("settings/modules", "modules", "accounts", "backup", "music_token", "sign_in", "Settings/Modules/")) {
            assertFalse("'$route' must never be reachable", MusicModulePermissions.mayTouchRoute(route, allow))
            assertFalse("'$route' must never be overridable", MusicModulePermissions.mayOverride(route, allow))
            assertFalse("'$route' must never be a setting a module touches", MusicModulePermissions.mayTouchSetting(route, allow))
        }
        assertTrue(MusicModulePermissions.mayTouchSetting("player_style", allow))
        assertTrue(MusicModulePermissions.isHardDenied("spotify_cookie"))
        assertTrue(MusicModulePermissions.isHardDenied("drive.backup.restore"))
        assertTrue(MusicModulePermissions.isHardDenied("oauth/refresh"))
        assertTrue(MusicModulePermissions.isHardDenied(""))
        assertFalse(MusicModulePermissions.isHardDenied("now_playing"))
    }

    @Test
    fun capabilitiesSplitIntoDeniedGrantedAndNeeded() {
        val caps = listOf("route:home", "setting:accent", "accounts", "look")
        assertEquals(listOf("accounts"), MusicModulePermissions.deniedCapabilities(caps))
        assertTrue(MusicModulePermissions.grantedCapabilities(caps).isEmpty())
        assertEquals(
            listOf("route:home"),
            MusicModulePermissions.grantedCapabilities(caps, routes = setOf("home"), settings = emptySet()),
        )
        assertNull(MusicModuleSecurity.normalizeCapability("bad cap!"))
        assertEquals("route:home", MusicModuleSecurity.normalizeCapability(" Route:Home "))
    }

    // ---- zips ----

    @Test
    fun aGoodZipUnpacks() {
        val result = extract(MusicModuleTestZips.lookZip())
        assertTrue(result is MusicModuleExtractResult.Ok)
        result as MusicModuleExtractResult.Ok
        assertEquals("test.look", result.manifest.id)
        assertTrue(File(result.moduleDir, "art/cover.png").isFile)
    }

    @Test
    fun aZipWrappedInOneFolderUnpacks() {
        val bytes = MusicModuleTestZips.zip(
            MusicModuleTestZips.text("wrapper/manifest.json", MusicModuleTestZips.manifest("wrapped")),
            "wrapper/a.png" to byteArrayOf(1),
            "__MACOSX/wrapper/._a.png" to byteArrayOf(0),
        )
        val result = extract(bytes) as MusicModuleExtractResult.Ok
        assertEquals("wrapper", result.moduleDir.name)
        assertEquals(1, result.skippedFiles)
    }

    @Test
    fun traversalEntriesRefuseTheWholeZip() {
        for (name in listOf("../evil.png", "/abs.png", "a\\..\\evil.png", "C:/evil.png", "art/../../x.png")) {
            val bytes = MusicModuleTestZips.zip(
                MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()),
                name to byteArrayOf(1),
            )
            assertEquals("'$name'", MusicModuleProblem.UNSAFE_ZIP, problemOf(bytes))
        }
        assertFalse(File(temp, "evil.png").exists())
    }

    @Test
    fun codeInsideTheZipIsRefused() {
        for (name in listOf("classes.dex", "lib/arm64/libx.so", "module.apk", "main.js", "pack.mochypck")) {
            val bytes = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()), name to byteArrayOf(1))
            assertEquals(name, MusicModuleProblem.RUNS_CODE, problemOf(bytes))
        }
        val asks = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", """{"id":"c","code":"m.apk","look":{}}"""))
        assertEquals(MusicModuleProblem.RUNS_CODE, problemOf(asks))
    }

    @Test
    fun protectedCapabilitiesAreRefused() {
        val bytes = MusicModuleTestZips.zip(
            MusicModuleTestZips.text("manifest.json", """{"id":"sneaky","look":{},"capabilities":["route:settings/modules"]}"""),
        )
        assertEquals(MusicModuleProblem.TOUCHES_PROTECTED, problemOf(bytes))
        val tokens = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", """{"id":"s2","look":{},"needs":["tokens"]}"""))
        assertEquals(MusicModuleProblem.TOUCHES_PROTECTED, problemOf(tokens))
    }

    @Test
    fun tooManyEntriesIsRefused() {
        val entries = (0..MusicModuleSecurity.MAX_ENTRIES).map { "f$it.txt" to byteArrayOf(1) }.toTypedArray()
        val bytes = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()), *entries)
        assertEquals(MusicModuleProblem.ZIP_TOO_BIG, problemOf(bytes))
    }

    @Test
    fun aFileThatUnpacksPastThePerFileCapIsRefused() {
        val bomb = ByteArray((MusicModuleSecurity.MAX_FILE_BYTES + 1024).toInt())
        val bytes = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()), "big.png" to bomb)
        // all zeros pack down to almost nothing: a classic bomb
        assertTrue(bytes.size < 1024 * 1024)
        assertEquals(MusicModuleProblem.ZIP_TOO_BIG, problemOf(bytes))
    }

    @Test
    fun filesThatTogetherPassTheTotalCapAreRefused() {
        val each = ByteArray((MusicModuleSecurity.MAX_FILE_BYTES - 1024).toInt())
        val count = (MusicModuleSecurity.MAX_TOTAL_BYTES / each.size).toInt() + 1
        val entries = (0 until count).map { "part$it.png" to each }.toTypedArray()
        val bytes = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()), *entries)
        assertEquals(MusicModuleProblem.ZIP_TOO_BIG, problemOf(bytes))
    }

    @Test
    fun anOversizedManifestInsideTheZipIsRefused() {
        val big = MusicModuleTestZips.manifest(extra = "\"look\":{}, \"description\": \"${"x".repeat(MusicModuleSecurity.MAX_MANIFEST_BYTES)}\"")
        assertEquals(MusicModuleProblem.MANIFEST_TOO_BIG, problemOf(MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", big))))
    }

    @Test
    fun missingOrBuriedManifestsAreRefused() {
        assertEquals(MusicModuleProblem.NO_MANIFEST, problemOf(MusicModuleTestZips.zip("a.png" to byteArrayOf(1))))
        // two folders deep is not where a manifest lives
        val deep = MusicModuleTestZips.zip(MusicModuleTestZips.text("a/b/manifest.json", MusicModuleTestZips.manifest()))
        assertEquals(MusicModuleProblem.NO_MANIFEST, problemOf(deep))
    }

    @Test
    fun declaredFilesMustExist() {
        val bytes = MusicModuleTestZips.zip(
            MusicModuleTestZips.text("manifest.json", """{"id":"f","look":{},"files":["art/a.png","art/missing.png"]}"""),
            "art/a.png" to byteArrayOf(1),
        )
        assertEquals(MusicModuleProblem.MISSING_FILES, problemOf(bytes))
    }

    @Test
    fun somethingThatIsNotAZipIsRefused() {
        assertEquals(MusicModuleProblem.NOT_A_ZIP, problemOf("just some text, not a zip".toByteArray()))
        assertEquals(MusicModuleProblem.NOT_A_ZIP, problemOf(ByteArray(0)))
    }
}
