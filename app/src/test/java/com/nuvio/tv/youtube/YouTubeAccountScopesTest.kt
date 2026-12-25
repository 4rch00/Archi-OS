package com.nuvio.tv.youtube

import android.app.Application
import android.content.Context
import com.liskovsoft.sharedutils.helpers.Helpers
import com.liskovsoft.sharedutils.prefs.GlobalPreferences
import com.liskovsoft.youtubeapi.service.YouTubeServiceManager
import com.liskovsoft.youtubeapi.service.YouTubeSignInService
import com.liskovsoft.youtubeapi.service.internal.YouTubeAccountManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** OneTube and Music each keep their saved sign-in across launches, whatever the engine holds when it starts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class YouTubeAccountScopesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("youtube_account_scopes_v3", Context.MODE_PRIVATE)

    /** What the stand-in engine holds. A launch starts with the engine's "no accounts" export. */
    private var engine = NO_ACCOUNTS

    @Before
    fun setUp() {
        val signIn = mockk<YouTubeSignInService>(relaxed = true)
        every { signIn.exportAccounts() } answers { engine }
        every { signIn.importAccounts(any()) } answers { engine = firstArg() }
        every { signIn.accounts } returns emptyList()
        val manager = mockk<YouTubeServiceManager>(relaxed = true)
        every { manager.signInService } returns signIn
        mockkStatic(YouTubeServiceManager::class)
        every { YouTubeServiceManager.instance() } returns manager
        newLaunch()
        YouTubeAccountScopes.setProfile(1)
    }

    @After
    fun tearDown() {
        prefs.edit().clear().commit()
        unmockkAll()
    }

    private fun newLaunch() {
        engine = NO_ACCOUNTS
        YouTubeAccountScopes::class.java.getDeclaredField("engineHolder")
            .apply { isAccessible = true }.set(YouTubeAccountScopes, null)
    }

    private fun seed(active: String, vararg blobs: Pair<String, String>) {
        prefs.edit().clear().putBoolean("initialised", true).putBoolean("profile_keys", true)
            .putString("active", active).apply { blobs.forEach { (k, v) -> putString("blob_$k", v) } }.commit()
    }

    private fun saved(holder: String) = prefs.getString("blob_$holder", null)

    @Test
    fun `an engine without accounts exports a space`() {
        assertEquals(NO_ACCOUNTS, Helpers.mergeArray(*emptyArray<Any>()))
    }

    @Test
    fun `opening the other part before the engine has loaded keeps both sign-ins`() {
        seed("music.1", "music.1" to "music-login", "onetube.1" to "onetube-login")

        YouTubeAccountScopes.ensure(context, AccountScope.ONETUBE)
        assertEquals("music-login", saved("music.1"))
        assertEquals("onetube-login", engine)

        newLaunch()
        YouTubeAccountScopes.ensure(context, AccountScope.MUSIC)
        assertEquals("onetube-login", saved("onetube.1"))
        assertEquals("music-login", engine)
    }

    @Test
    fun `starting on the placeholder profile keeps the real profile's sign-in`() {
        seed("onetube.2", "onetube.2" to "second-profile")

        YouTubeAccountScopes.ensure(context, AccountScope.ONETUBE)
        YouTubeAccountScopes.setProfile(2)
        YouTubeAccountScopes.ensure(context, AccountScope.ONETUBE)

        assertEquals("second-profile", saved("onetube.2"))
        assertEquals("second-profile", engine)
    }

    @Test
    fun `an empty engine is refilled from the saved copy of the same part`() {
        seed("music.1", "music.1" to "music-login")

        YouTubeAccountScopes.ensure(context, AccountScope.MUSIC)

        assertEquals("music-login", engine)
    }

    @Test
    fun `an export before the engine's own restore reads the saved accounts`() {
        val prefs = GlobalPreferences.instance(context)
        val first = Helpers.mergeData(0, "First", null, true, "token-1", null, true, null, null)
        prefs.mediaServiceAccountData = first
        val accounts = YouTubeAccountManager::class.java.getDeclaredConstructor(YouTubeSignInService::class.java)
            .apply { isAccessible = true }.newInstance(mockk<YouTubeSignInService>(relaxed = true))

        assertTrue(accounts.exportAccounts().contains("token-1"))

        // The launch thread arriving late must not load over what the engine holds by then.
        prefs.mediaServiceAccountData = first.replace("token-1", "token-2")
        accounts.init()
        assertTrue(accounts.exportAccounts().contains("token-1"))
    }

    private companion object {
        const val NO_ACCOUNTS = " "
    }
}
