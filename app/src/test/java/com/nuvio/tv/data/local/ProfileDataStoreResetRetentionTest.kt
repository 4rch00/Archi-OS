package com.nuvio.tv.data.local

import android.app.Application
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class ProfileDataStoreResetRetentionTest {
    @Test
    fun `sign out clear keeps live tv datastore files`() = runTest {
        val tempDir = Files.createTempDirectory("profile_reset_retention_test").toFile()
        try {
            val context = mockk<Context>(relaxed = true) {
                every { applicationContext } returns this
                every { filesDir } returns tempDir
                every { cacheDir } returns File(tempDir, "cache").apply { mkdirs() }
                every { noBackupFilesDir } returns File(tempDir, "no_backup").apply { mkdirs() }
            }
            val factory = ProfileDataStoreFactory(context)
            val dir = File(tempDir, "datastore").apply { mkdirs() }
            val liveTv = File(dir, "live_tv.preferences_pb").apply { writeText("x") }
            val liveTvDevice = File(dir, "live_tv_device.preferences_pb").apply { writeText("x") }
            val profileScoped = File(dir, "theme_settings.preferences_pb").apply { writeText("x") }

            factory.clearProfileScopedData()

            assertTrue(liveTv.exists())
            assertTrue(liveTvDevice.exists())
            assertFalse(profileScoped.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
