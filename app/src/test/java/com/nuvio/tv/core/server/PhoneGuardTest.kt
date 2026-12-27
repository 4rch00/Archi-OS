package com.nuvio.tv.core.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGuardTest {
    @Test
    fun onlyWhoScannedTheCodeGetsIn() {
        val guard = PhoneGuard()
        val secret = guard.query.substringAfter("t=")
        assertTrue(guard.allows(secret, null))
        assertTrue(guard.allows(null, "other=1; archi=$secret"))
        assertFalse(guard.allows(null, null))
        assertFalse(guard.allows("", "archi="))
        assertFalse(guard.allows("wrong", "archi=wrong"))
        assertNotEquals(guard.query, PhoneGuard().query)
    }
}
