package com.nuvio.app.features.iptv.sync

import com.nuvio.app.core.sync.SharedPlugins
import kotlin.test.Test
import kotlin.test.assertEquals

class SharedLookTest {
    @Test
    fun aPluginHasTheSameNameInEveryApp() {
        assertEquals("https://host.example/p|one", SharedPlugins.nameOf("https://Host.example/p/manifest.json", "one"))
        assertEquals(SharedPlugins.nameOf("https://host.example/p", "one"), SharedPlugins.nameOf("https://host.example/p/manifest.json?x=1", "one"))
    }
}
