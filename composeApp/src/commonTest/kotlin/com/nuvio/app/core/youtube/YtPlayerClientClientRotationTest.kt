package com.nuvio.app.core.youtube

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class YtPlayerClientClientRotationTest {
    @BeforeTest
    fun setUp() = YtPlayerClient.resetSessionStateForTest()

    @AfterTest
    fun tearDown() = YtPlayerClient.resetSessionStateForTest()

    @Test
    fun `a refused client is skipped for the next one in request order`() {
        assertEquals("ANDROID", YtPlayerClient.nextClientAfter("VISIONOS"))

        YtPlayerClient.markClientRefused("VISIONOS")
        assertEquals("ANDROID", YtPlayerClient.nextClientAfter("VISIONOS"))
        assertEquals("IOS", YtPlayerClient.nextClientAfter("ANDROID"))
        // An unknown client name falls back to the first client that hasn't been refused.
        assertEquals("ANDROID", YtPlayerClient.nextClientAfter(null))
    }

    @Test
    fun `when every client was refused the rotation still moves on`() {
        listOf("VISIONOS", "ANDROID", "IOS", "ANDROID_VR").forEach(YtPlayerClient::markClientRefused)

        assertEquals("VISIONOS", YtPlayerClient.nextClientAfter("ANDROID_VR"))
        assertEquals("ANDROID", YtPlayerClient.nextClientAfter("VISIONOS"))
    }

    @Test
    fun `client names match regardless of case`() {
        YtPlayerClient.markClientRefused("visionos")
        assertEquals("ANDROID", YtPlayerClient.nextClientAfter("VISIONOS"))
    }
}
