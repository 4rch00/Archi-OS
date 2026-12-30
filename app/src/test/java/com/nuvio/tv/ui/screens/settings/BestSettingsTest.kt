package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestSettingsTest {
    @Test
    fun aSetThatFitsChangesNothing() {
        for (set in SettingsSet.entries) {
            val fits = BestSetting.entries.associateWith { false } + set.values(SettingsSet.BALANCED)
            assertTrue(set.name, set.changes(fits, SettingsSet.BALANCED).isEmpty())
        }
    }

    @Test
    fun autoFollowsTheDevice() {
        assertEquals(SettingsSet.MINIMAL, SettingsSet.forThisDevice(lowMemory = true, memoryMb = 4_000))
        assertEquals(SettingsSet.MINIMAL, SettingsSet.forThisDevice(lowMemory = false, memoryMb = 1_400))
        assertEquals(SettingsSet.BALANCED, SettingsSet.forThisDevice(lowMemory = false, memoryMb = 1_950))
        assertEquals(SettingsSet.MAXIMUM, SettingsSet.forThisDevice(lowMemory = false, memoryMb = 3_800))
        assertEquals(SettingsSet.MINIMAL.values(SettingsSet.MAXIMUM), SettingsSet.AUTO.values(SettingsSet.MINIMAL))
    }

    @Test
    fun everySwitchKnowsItsOwnValues() {
        for (setting in BestSetting.entries) {
            assertTrue(setting.name, BestSettingsStore.isOn(setting, BestSettingsStore.valueFor(setting, true)))
            assertFalse(setting.name, BestSettingsStore.isOn(setting, BestSettingsStore.valueFor(setting, false)))
        }
        assertTrue(BestSettingsStore.isOn(BestSetting.LIVE_LARGE_BUFFER, "xlarge"))
        assertFalse(BestSettingsStore.isOn(BestSetting.SUBTITLES_OFF, "de"))
    }
}
