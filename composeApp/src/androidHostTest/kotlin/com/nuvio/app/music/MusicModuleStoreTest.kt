package com.nuvio.app.music

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/** The store's install, switch, order, update and remove rules, against a temp folder. */
class MusicModuleStoreTest {
    private val temp: File = Files.createTempDirectory("music-module-store").toFile()
    private val root = File(temp, "music-modules")
    private val state = File(temp, "music-modules-state.json")
    private var now = 1_000L

    private fun store(app: String = "1.2.0", kinds: Set<String> = setOf(MusicModuleKinds.LOOK)) =
        MusicModuleStore(root, state, app, kinds, clock = { now++ })

    private val fileSource = MusicModuleSource(MusicModuleSourceType.FILE, fileName = "look.zip")
    private val linkSource = MusicModuleSource(MusicModuleSourceType.LINK, url = "https://example.com/look.zip")

    private fun MusicModuleStore.add(bytes: ByteArray, source: MusicModuleSource = fileSource): InstalledModule {
        val result = install(ByteArrayInputStream(bytes), source)
        assertTrue("expected an install, got $result", result is MusicModuleInstallResult.Installed)
        return (result as MusicModuleInstallResult.Installed).module
    }

    @After
    fun cleanUp() {
        temp.deleteRecursively()
    }

    @Test
    fun aNewModuleInstallsSwitchedOff() {
        val s = store()
        val m = s.add(MusicModuleTestZips.lookZip())
        assertFalse(m.enabled)
        assertFalse(m.active)
        assertEquals("test.look", m.id)
        assertEquals(1, s.modules.value.size)
        assertTrue(File(root, "test.look/manifest.json").isFile)
        assertTrue(File(root, "test.look/art/cover.png").isFile)
        // nothing left behind from staging
        assertTrue(root.listFiles()!!.none { it.name.startsWith(".") })
    }

    @Test
    fun switchingOnAndOffAndTheWayBack() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one"))
        s.add(MusicModuleTestZips.lookZip("two"))
        assertTrue(s.setEnabled("one", true))
        assertTrue(s.setEnabled("two", true))
        assertEquals(2, s.modules.value.count { it.active })
        val before = s.revision.value
        assertTrue(s.disableAll())
        assertTrue(s.modules.value.none { it.enabled })
        assertTrue(s.revision.value > before)
        assertFalse(s.setEnabled("missing", true))
    }

    @Test
    fun aModuleOfAKindNothingHandlesCannotBeSwitchedOn() {
        val s = store(kinds = emptySet())
        val m = s.add(MusicModuleTestZips.lookZip())
        assertTrue(m.needsNewerApp)
        assertEquals(listOf(MusicModuleKinds.LOOK), m.unsupportedKinds)
        assertFalse(s.setEnabled(m.id, true))
        assertFalse(s.find(m.id)!!.enabled)
        // once a stage registers the kind, it can be switched on
        s.setSupportedKinds(setOf(MusicModuleKinds.LOOK))
        assertFalse(s.find(m.id)!!.needsNewerApp)
        assertTrue(s.setEnabled(m.id, true))
        assertTrue(s.find(m.id)!!.active)
    }

    @Test
    fun anUnknownKindNeedsANewerNuvio() {
        val s = store()
        val bytes = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", """{"id":"future","kind":"hologram"}"""))
        val m = s.add(bytes)
        assertEquals(listOf("hologram"), m.kinds)
        assertTrue(m.needsNewerApp)
        assertFalse(s.setEnabled("future", true))
    }

    @Test
    fun aMinimumVersionAboveThisAppNeedsANewerNuvio() {
        val s = store(app = "1.2.0")
        val m = s.add(MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", """{"id":"later","look":{},"minAppVersion":"9.0"}""")))
        assertTrue(m.appTooOld)
        assertFalse(s.setEnabled("later", true))
        // a newer app reading the same state lets it on
        val newer = store(app = "9.1")
        assertFalse(newer.find("later")!!.needsNewerApp)
    }

    @Test
    fun aRefusedZipLeavesNothingInstalled() {
        val s = store()
        val hostile = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest()), "../x.png" to byteArrayOf(1))
        val result = s.install(ByteArrayInputStream(hostile), fileSource)
        assertEquals(MusicModuleInstallResult.Failed(MusicModuleProblem.UNSAFE_ZIP), result)
        assertTrue(s.modules.value.isEmpty())
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun stateSurvivesARestart() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one"), linkSource)
        s.setEnabled("one", true)
        s.markUpdate("one", "2.0")
        val again = store()
        val m = again.find("one")
        assertNotNull(m)
        assertTrue(m!!.enabled)
        assertEquals("2.0", m.updateVersion)
        assertTrue(m.updateAvailable)
        assertEquals(MusicModuleSourceType.LINK, m.source.type)
        assertEquals("https://example.com/look.zip", m.source.url)
    }

    @Test
    fun aModuleWhoseFolderVanishedIsDroppedOnLoad() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("gone"))
        File(root, "gone").deleteRecursively()
        assertNull(store().find("gone"))
    }

    @Test
    fun updateSwapsFilesAndKeepsTheSwitch() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one", "1.0"), linkSource)
        s.setEnabled("one", true)
        s.markUpdate("one", "2.0")
        val newer = MusicModuleTestZips.lookZip("one", "2.0", arrayOf("art/new.png" to byteArrayOf(9)))
        val result = s.update("one", ByteArrayInputStream(newer), linkSource)
        assertTrue(result is MusicModuleInstallResult.Installed)
        val m = s.find("one")!!
        assertEquals("2.0", m.version)
        assertTrue(m.enabled)
        assertNull(m.updateVersion)
        assertTrue(File(root, "one/art/new.png").isFile)
        assertTrue(root.listFiles()!!.none { it.name.startsWith(".old-") || it.name.startsWith(".staging-") })
    }

    @Test
    fun aFailedUpdateKeepsTheOldModule() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one", "1.0"), linkSource)
        s.setEnabled("one", true)
        val broken = MusicModuleTestZips.zip(MusicModuleTestZips.text("manifest.json", MusicModuleTestZips.manifest("one", "2.0")), "lib/x.so" to byteArrayOf(1))
        assertEquals(
            MusicModuleInstallResult.Failed(MusicModuleProblem.RUNS_CODE),
            s.update("one", ByteArrayInputStream(broken), linkSource),
        )
        val m = s.find("one")!!
        assertEquals("1.0", m.version)
        assertTrue(m.enabled)
        assertTrue(File(root, "one/art/cover.png").isFile)
    }

    @Test
    fun anUpdateCarryingAnotherIdIsRefused() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one", "1.0"), linkSource)
        val other = MusicModuleTestZips.lookZip("someone.else", "9.0")
        assertEquals(
            MusicModuleInstallResult.Failed(MusicModuleProblem.ID_MISMATCH),
            s.update("one", ByteArrayInputStream(other), linkSource),
        )
        assertEquals("1.0", s.find("one")!!.version)
        assertNull(s.find("someone.else"))
        assertFalse(File(root, "someone.else").exists())
    }

    @Test
    fun updatingSomethingNotInstalledIsRefused() {
        val s = store()
        assertEquals(
            MusicModuleInstallResult.Failed(MusicModuleProblem.NOT_INSTALLED),
            s.update("nope", ByteArrayInputStream(MusicModuleTestZips.lookZip("nope")), linkSource),
        )
    }

    @Test
    fun addingTheSameIdAgainReplacesItAndSwitchesItOff() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one", "1.0"))
        s.setEnabled("one", true)
        val result = s.install(ByteArrayInputStream(MusicModuleTestZips.lookZip("one", "1.5")), fileSource)
        assertTrue((result as MusicModuleInstallResult.Installed).replaced)
        val m = s.find("one")!!
        assertEquals("1.5", m.version)
        assertFalse(m.enabled)
        assertEquals(1, s.modules.value.size)
    }

    @Test
    fun removeDeletesTheFiles() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one"))
        assertTrue(s.remove("one"))
        assertNull(s.find("one"))
        assertFalse(File(root, "one").exists())
        assertFalse(s.remove("one"))
        assertNull(store().find("one"))
    }

    @Test
    fun orderMovesOnePlaceAtATime() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("a"))
        s.add(MusicModuleTestZips.lookZip("b"))
        s.add(MusicModuleTestZips.lookZip("c"))
        assertEquals(listOf("a", "b", "c"), s.modules.value.map { it.id })
        assertTrue(s.move("c", up = true))
        assertEquals(listOf("a", "c", "b"), s.modules.value.map { it.id })
        assertFalse(s.move("a", up = true))
        assertTrue(s.move("a", up = false))
        assertEquals(listOf("c", "a", "b"), s.modules.value.map { it.id })
        assertEquals(listOf("c", "a", "b"), store().modules.value.map { it.id })
    }

    @Test
    fun readFileStaysInsideTheModuleFolder() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one"))
        s.add(MusicModuleTestZips.lookZip("two"))
        File(temp, "secret.txt").writeText("secret")
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), s.readFile("one", "art/cover.png"))
        assertNull(s.readFile("one", "../two/art/cover.png"))
        assertNull(s.readFile("one", "../../secret.txt"))
        assertNull(s.readFile("one", "/etc/passwd"))
        assertNull(s.readFile("one", "art\\cover.png"))
        assertNull(s.readFile("one", "art"))
        assertNull(s.readFile("one", "missing.png"))
        assertNull(s.readFile("nobody", "art/cover.png"))
        assertNull(s.readFile("../one", "art/cover.png"))
    }

    @Test
    fun leftoversFromACutOffInstallAreCleanedOnLoad() {
        val s = store()
        s.add(MusicModuleTestZips.lookZip("one"))
        File(root, ".staging-123/junk").apply { parentFile!!.mkdirs(); writeText("x") }
        // a swap cut off after the old folder was set aside: it comes back
        File(root, "one").renameTo(File(root, ".old-one"))
        val again = store()
        assertFalse(File(root, ".staging-123").exists())
        assertTrue(File(root, "one/manifest.json").isFile)
        assertNotNull(again.find("one"))
    }

    @Test
    fun aDamagedStateFileStartsEmptyInsteadOfCrashing() {
        root.mkdirs()
        state.writeText("{ not json")
        assertTrue(store().modules.value.isEmpty())
    }
}
