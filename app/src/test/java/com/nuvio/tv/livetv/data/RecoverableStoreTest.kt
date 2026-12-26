package com.nuvio.tv.livetv.data

import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecoverableStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val key = stringPreferencesKey("playlists")
    private val file by lazy { File(folder.root, "live_tv.preferences_pb") }
    private val copy by lazy { settingsCopyOf(file) }

    private fun write(value: String) = runBlocking {
        val buffer = okio.Buffer()
        PreferencesSerializer.writeTo(preferencesOf(key to value), buffer)
        file.writeBytes(buffer.readByteArray())
    }

    @Test fun `the copy gives the settings back`() {
        write("one")
        copySettings(file, copy)
        assertEquals("one", readSettingsCopy(copy)?.get(key))
    }

    @Test fun `a damaged file never replaces a good copy`() {
        write("one")
        copySettings(file, copy)
        file.writeBytes(ByteArray(64))
        copySettings(file, copy)
        assertEquals("one", readSettingsCopy(copy)?.get(key))
    }

    @Test fun `an emptied file is put back`() {
        write("one")
        copySettings(file, copy)
        val before = file.readBytes()
        file.writeBytes(ByteArray(0))
        assertTrue(putBackEmptySettings(file, copy))
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun `a new install and readable settings are left alone`() {
        assertFalse(putBackEmptySettings(file, copy))
        write("one")
        copySettings(file, copy)
        write("two")
        assertFalse(putBackEmptySettings(file, copy))
        assertNull(readSettingsCopy(File(folder.root, "missing")))
    }
}
