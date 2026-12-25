package com.nuvio.tv.launcher

import android.content.Context
import android.content.pm.PackageManager
import com.nuvio.tv.domain.model.AppIconOption
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppIconManagerTest {
    private fun addAtomicRecorder(pkg: FakeLauncherPackage) {
        every { pkg.pm.setComponentEnabledSettings(any()) } answers {
            val list = firstArg<List<PackageManager.ComponentEnabledSetting>>()
            val encoded = list.joinToString(",") { "${it.componentName?.className}=${it.enabledState}" }
            pkg.events += "atomic:$encoded"
            list.forEach { setting ->
                setting.componentName?.className?.let { pkg.settings[it] = setting.enabledState }
            }
            Unit
        }
    }

    @Test
    fun `full manifest default entry is left untouched and stale badge preference is never read`() {
        val pkg = fakeFullManifest()
        addAtomicRecorder(pkg)
        val stalePrefs = mockk<android.content.SharedPreferences>(relaxed = true) {
            every { getBoolean("iptv_branding", any()) } returns true
            every { getBoolean("iptv_branding", any()) } returns false
        }
        every { pkg.context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE) } returns stalePrefs

        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            pkg.setting(IPTV_CLASSES.getValue(AppIconOption.ORIGINAL))
        )
        assertEquals(listOf(IPTV_CLASSES.getValue(AppIconOption.ORIGINAL)), pkg.activeClasses())
        assertTrue(pkg.events.none { it.startsWith("atomic:") || it.startsWith("set:") })
        verify(exactly = 0) { pkg.context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE) }
        verify(exactly = 0) { stalePrefs.getBoolean(any(), any()) }
    }

    @Test
    fun `previously badged non-default preserves legacy family and ignores stale badge preference true and false`() {
        listOf(true, false).forEach { stale ->
            val pkg = fakeFullManifest()
            addAtomicRecorder(pkg)
            pkg.setExplicitOnly(IPTV_CLASSES.getValue(AppIconOption.ARCTIC_BLUE))
            val stalePrefs = mockk<android.content.SharedPreferences>(relaxed = true) {
                every { getBoolean("iptv_branding", any()) } returns stale
            }
            every { pkg.context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE) } returns stalePrefs

            val manager = AppIconManager(pkg.context)
            assertEquals(AppIconOption.ARCTIC_BLUE, manager.state.value.selected)
            // Exactly one active entry is left untouched on startup.
            assertEquals(
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                pkg.setting(IPTV_CLASSES.getValue(AppIconOption.ARCTIC_BLUE))
            )
            assertTrue(pkg.events.none { it.startsWith("atomic:") || it.startsWith("set:") })
            assertFalse(manager.select(AppIconOption.ARCTIC_BLUE))

            assertTrue(manager.select(AppIconOption.EMERALD))
            assertEquals(AppIconOption.EMERALD, manager.state.value.selected)
            assertEquals(
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                pkg.setting(IPTV_CLASSES.getValue(AppIconOption.EMERALD))
            )
            assertEquals(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                pkg.setting(IPTV_CLASSES.getValue(AppIconOption.ARCTIC_BLUE))
            )
            assertEquals(
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                pkg.setting(PLAIN_CLASSES.getValue(AppIconOption.EMERALD))
            )
            assertEquals(listOf(IPTV_CLASSES.getValue(AppIconOption.EMERALD)), pkg.activeClasses())
            assertTrue(pkg.events.any { it.startsWith("atomic:") })
            verify(exactly = 0) { pkg.context.getSharedPreferences("livetv_app_icon", Context.MODE_PRIVATE) }
        }
    }

    @Test
    fun `previously plain non-default preserves plain family across color changes`() {
        val pkg = fakeFullManifest()
        addAtomicRecorder(pkg)
        pkg.setExplicitOnly(PLAIN_CLASSES.getValue(AppIconOption.EMERALD))

        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.EMERALD, manager.state.value.selected)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pkg.setting(PLAIN_CLASSES.getValue(AppIconOption.EMERALD))
        )
        assertTrue(pkg.events.none { it.startsWith("atomic:") || it.startsWith("set:") })

        assertTrue(manager.select(AppIconOption.COPPER))
        assertEquals(AppIconOption.COPPER, manager.state.value.selected)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pkg.setting(PLAIN_CLASSES.getValue(AppIconOption.COPPER))
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pkg.setting(IPTV_CLASSES.getValue(AppIconOption.COPPER))
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pkg.setting(PLAIN_CLASSES.getValue(AppIconOption.EMERALD))
        )
        assertEquals(listOf(PLAIN_CLASSES.getValue(AppIconOption.COPPER)), pkg.activeClasses())
    }

    @Test
    fun `multiple entries prefer explicit enabled choice over manifest default`() {
        val pkg = fakeFullManifest()
        addAtomicRecorder(pkg)
        // IptvIconDefault stays active through its manifest default (DEFAULT + enabled=true).
        val explicit = PLAIN_CLASSES.getValue(AppIconOption.ARCTIC_BLUE)
        val manifestDefault = IPTV_CLASSES.getValue(AppIconOption.ORIGINAL)
        ALL_CLASSES.forEach { className ->
            when (className) {
                explicit -> pkg.settings[className] = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                manifestDefault -> Unit
                else -> pkg.settings[className] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        }
        assertEquals(
            setOf(explicit, manifestDefault).toList().sorted(),
            pkg.activeClasses().sorted()
        )

        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ARCTIC_BLUE, manager.state.value.selected)
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pkg.setting(explicit)
        )
        assertEquals(
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pkg.setting(manifestDefault)
        )
        assertEquals(listOf(explicit), pkg.activeClasses())
        assertTrue(pkg.events.count { it.startsWith("atomic:") } == 1)
    }

    @Test
    fun `zero enabled entries recover one deterministic original plain entry atomically`() {
        val pkg = fakeFullManifest()
        addAtomicRecorder(pkg)
        ALL_CLASSES.forEach { className ->
            pkg.settings[className] = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        assertTrue(pkg.activeClasses().isEmpty())

        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)
        val expected = PLAIN_CLASSES.getValue(AppIconOption.ORIGINAL)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pkg.setting(expected))
        assertEquals(listOf(expected), pkg.activeClasses())
        val atomicEvents = pkg.events.filter { it.startsWith("atomic:") }
        assertEquals(1, atomicEvents.size)
        assertTrue(atomicEvents.single().contains("$expected=1"))
    }

    @Test
    fun `missing flavor entries fall back to the available plain family`() {
        val pkg = fakePlainManifest()
        addAtomicRecorder(pkg)
        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)
        assertEquals(listOf(PLAIN_CLASSES.getValue(AppIconOption.ORIGINAL)), pkg.activeClasses())

        assertTrue(manager.select(AppIconOption.EMERALD))
        assertEquals(AppIconOption.EMERALD, manager.state.value.selected)
        assertEquals(listOf(PLAIN_CLASSES.getValue(AppIconOption.EMERALD)), pkg.activeClasses())
        // No historical Iptv component is referenced when the flavor manifest does not have it.
        assertTrue(pkg.events.none { it.contains("IptvIcon") })
    }

    @Test
    fun `all six colors select one active entry and keep legacy family from full default`() {
        val pkg = fakeFullManifest()
        addAtomicRecorder(pkg)
        val manager = AppIconManager(pkg.context)
        assertEquals(AppIconOption.ORIGINAL, manager.state.value.selected)
        var atomicCount = 0
        AppIconOption.entries.forEach { option ->
            if (option == AppIconOption.ORIGINAL) return@forEach
            assertTrue(manager.select(option))
            atomicCount++
            assertEquals(option, manager.state.value.selected)
            val expectedClass = IPTV_CLASSES.getValue(option)
            assertEquals(
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                pkg.setting(expectedClass)
            )
            assertEquals(listOf(expectedClass), pkg.activeClasses())
            assertEquals(atomicCount, pkg.events.count { it.startsWith("atomic:") })
        }
        assertEquals(5, atomicCount)
    }

    @Test
    fun `api 33 atomic failure falls back to enable first ordering`() {
        val pkg = fakeFullManifest()
        every { pkg.pm.setComponentEnabledSettings(any()) } throws IllegalStateException("atomic unavailable")
        val manager = AppIconManager(pkg.context)
        assertTrue(manager.select(AppIconOption.EMERALD))
        assertEquals(AppIconOption.EMERALD, manager.state.value.selected)
        val target = IPTV_CLASSES.getValue(AppIconOption.EMERALD)
        assertEquals(listOf(target), pkg.activeClasses())
        val settingEvents = pkg.events.filter { it.startsWith("set:") }
        assertEquals(
            "set:$target=${PackageManager.COMPONENT_ENABLED_STATE_ENABLED}",
            settingEvents.first()
        )
        // Enabling one new color and disabling the single active sibling is sufficient.
        assertEquals(2, settingEvents.size)
        assertEquals("set:" + IPTV_CLASSES.getValue(AppIconOption.ORIGINAL) + "=" +
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, settingEvents.last())
        assertTrue(pkg.events.any { it == "query:0" })
    }

    @Test
    fun `resolution handles missing flavor entries and empty sets deterministically`() {
        val empty = resolveAppIcon(emptyList())
        assertEquals(AppIconOption.ORIGINAL, empty.selected)
        assertFalse(empty.needsRepair)
        assertNull(empty.targetClass)

        val subset = listOf(
            AppIconComponent(
                option = AppIconOption.GRAPHITE,
                family = AppIconComponentFamily.PLAIN,
                className = "graphite",
                manifestEnabled = false,
                enabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            ),
            AppIconComponent(
                option = AppIconOption.COPPER,
                family = AppIconComponentFamily.LEGACY_IPTV,
                className = "copper",
                manifestEnabled = false,
                enabledSetting = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            )
        )
        val subsetResolution = resolveAppIcon(subset)
        assertEquals(AppIconOption.COPPER, subsetResolution.selected)
        assertEquals(AppIconComponentFamily.LEGACY_IPTV, subsetResolution.family)
        assertTrue(subsetResolution.needsRepair)
        assertEquals("copper", subsetResolution.targetClass)

        val multiple = listOf(
            AppIconComponent(
                option = AppIconOption.EMERALD,
                family = AppIconComponentFamily.PLAIN,
                className = "plainEmerald",
                manifestEnabled = false,
                enabledSetting = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            ),
            AppIconComponent(
                option = AppIconOption.ARCTIC_BLUE,
                family = AppIconComponentFamily.LEGACY_IPTV,
                className = "iptvArctic",
                manifestEnabled = false,
                enabledSetting = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            )
        )
        val multipleResolution = resolveAppIcon(multiple)
        assertEquals(AppIconOption.ARCTIC_BLUE, multipleResolution.selected)
        assertEquals("iptvArctic", multipleResolution.targetClass)
        assertTrue(multipleResolution.needsRepair)
    }
}
