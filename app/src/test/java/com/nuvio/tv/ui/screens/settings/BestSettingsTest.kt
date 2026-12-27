package com.nuvio.tv.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestSettingsTest {
    @Test
    fun `a set only lists what it changes`() {
        val fits = BestSetting.entries.associateWith { false } + SettingsSet.BALANCED.values
        assertTrue(SettingsSet.BALANCED.changes(fits).isEmpty())
        assertEquals(mapOf(BestSetting.PRESS_PLAY to true), SettingsSet.SIMPLE.changes(fits))
    }

    @Test
    fun `an old device gets the light set`() {
        assertEquals(SettingsSet.FAST, SettingsSet.forThisDevice(lowMemory = true))
        assertEquals(SettingsSet.BALANCED, SettingsSet.forThisDevice(lowMemory = false))
    }

    @Test
    fun `what a set writes is read back as on or off`() {
        BestSetting.entries.forEach { setting ->
            assertTrue(setting.name, BestSettingsStore.isOn(setting, BestSettingsStore.valueFor(setting, true)))
            assertFalse(setting.name, BestSettingsStore.isOn(setting, BestSettingsStore.valueFor(setting, false)))
        }
        assertTrue(BestSettingsStore.isOn(BestSetting.LIVE_LARGE_BUFFER, "xlarge"))
        assertFalse(BestSettingsStore.isOn(BestSetting.SUBTITLES_OFF, "de"))
    }
}
