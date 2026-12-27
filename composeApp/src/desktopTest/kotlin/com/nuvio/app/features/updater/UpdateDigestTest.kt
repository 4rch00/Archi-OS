package com.nuvio.app.features.updater

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdateDigestTest {
    private val hash = MessageDigest.getInstance("SHA-256").digest("abc".toByteArray())
    private val hex = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun onlyTheFileOfTheReleaseIsAccepted() {
        assertTrue(matchesUpdateDigest("sha256:$hex", hash))
        assertTrue(matchesUpdateDigest(hex.uppercase(), hash))
        assertFalse(matchesUpdateDigest("sha256:" + hex.replace('b', 'c'), hash))
        assertFalse(matchesUpdateDigest(null, hash))
        assertFalse(matchesUpdateDigest("", hash))
    }
}
