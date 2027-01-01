package com.nuvio.app.core.auth

import io.github.jan.supabase.auth.user.UserSession
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class OwnSessionTest {
    private fun session(token: String) = UserSession(accessToken = "a", refreshToken = token, expiresIn = 3600, tokenType = "bearer", user = null)

    @Test
    fun theOldSignInIsTakenOverOnceAndThenItsOwnPlaceCounts() = runBlocking {
        val folder = Files.createTempDirectory("archi-login")
        try {
            var old = "first"
            val own = OwnSession(folder) { session(old) }
            assertEquals("first", own.loadSession()?.refreshToken)
            old = "somebody else's"
            assertEquals("first", own.loadSession()?.refreshToken)
            own.saveSession(session("second"))
            assertEquals("second", own.loadSession()?.refreshToken)
            own.deleteSession()
            assertNull(own.loadSession(), "signed out is signed out")
        } finally {
            folder.toFile().deleteRecursively()
        }
    }
}
