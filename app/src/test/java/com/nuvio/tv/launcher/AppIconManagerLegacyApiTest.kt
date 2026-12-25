package com.nuvio.tv.launcher

import android.content.pm.PackageManager
import com.nuvio.tv.domain.model.AppIconOption
import io.mockk.every
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppIconManagerLegacyApiTest {
    @Test
    fun `api 24 to 32 enables target first checks launchability then disables others`() {
        val pkg = fakeFullManifest()
        // API 28 has no atomic setComponentEnabledSettings; add individual setting recorder.
        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)

        val target = IPTV_CLASSES.getValue(AppIconOption.COPPER)
        assertTrue(manager.select(AppIconOption.COPPER))
        assertEquals(AppIconOption.COPPER, manager.state.value.selected)

        val settingEvents = pkg.events.filter { it.startsWith("set:") }
        assertTrue(settingEvents.isNotEmpty())
        assertEquals("set:$target=${PackageManager.COMPONENT_ENABLED_STATE_ENABLED}", settingEvents.first())
        val enableIndex = pkg.events.indexOf("set:$target=${PackageManager.COMPONENT_ENABLED_STATE_ENABLED}")
        val tail = pkg.events.drop(enableIndex + 1)
        val launchCheckOffset = tail.indexOfFirst { it == "query:0" }
        val firstDisableOffset = tail.indexOfFirst {
            it.startsWith("set:") && it.endsWith("=${PackageManager.COMPONENT_ENABLED_STATE_DISABLED}")
        }
        val launchCheckIndex = if (launchCheckOffset >= 0) enableIndex + 1 + launchCheckOffset else -1
        val firstDisableIndex = if (firstDisableOffset >= 0) enableIndex + 1 + firstDisableOffset else -1
        assertTrue("launchability check must happen after enable", launchCheckIndex > enableIndex)
        assertTrue("others may be disabled only after launchability check", firstDisableIndex > launchCheckIndex)
        assertTrue(pkg.events.none { it.startsWith("atomic:") })
        assertEquals(listOf(target), pkg.activeClasses())
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pkg.setting(target)
        )
    }

    @Test
    fun `api 24 to 32 repairs zero entries with deterministic original plain`() {
        val pkg = fakeFullManifest()
        ALL_CLASSES.forEach { className ->
            pkg.settings[className] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        // Add a setter mock that also records (the relaxed default already records via installMocks).
        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)
        val expected = PLAIN_CLASSES.getValue(AppIconOption.ORIGINAL)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pkg.setting(expected))
        assertEquals(listOf(expected), pkg.activeClasses())
        assertTrue(pkg.events.any { it == "query:0" })
    }
}
