package com.nuvio.app.core.youtube

import android.content.Context
import com.nuvio.app.music.MusicPrefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YtVisitorStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        MusicPrefs.initialize(context)
        YtVisitorStore.initialize(context)
        YtVisitorStore.remove("test:key")
    }

    @After
    fun tearDown() {
        YtVisitorStore.remove("test:key")
    }

    @Test
    fun `visitor credentials persist and can be removed`() {
        assertNull(YtVisitorStore.get("test:key"))
        YtVisitorStore.put("test:key", "visitor-value|1700000000000")
        assertEquals("visitor-value|1700000000000", YtVisitorStore.get("test:key"))
        YtVisitorStore.remove("test:key")
        assertNull(YtVisitorStore.get("test:key"))
    }
}
