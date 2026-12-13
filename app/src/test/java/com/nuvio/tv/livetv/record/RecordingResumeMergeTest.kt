package com.nuvio.tv.livetv.record

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RecordingResumeMergeTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val resumePrefs get() = context.getSharedPreferences("livetv_recording_resume", Context.MODE_PRIVATE)

    @Before
    fun clearResumePrefs() {
        resumePrefs.edit().clear().commit()
    }

    @Test
    fun `a legacy local spot adopts the account value on both passes`() {
        resumePrefs.edit().putString("rec", "1200000,3600000").commit()
        val accountValue = "W,${System.currentTimeMillis() - 60_000}"
        val account = JSONObject().put("rec", accountValue).toString()

        val first = RecordingResume.merged(context, account)

        // The untimed legacy spot is older than anything the account holds.
        assertEquals(accountValue, resumePrefs.getString("rec", null))
        assertEquals(accountValue, JSONObject(first).getString("rec"))

        RecordingResume.applySynced(context, first)
        assertEquals(accountValue, resumePrefs.getString("rec", null))

        val second = RecordingResume.merged(context, first)
        assertEquals(accountValue, JSONObject(second).getString("rec"))
        assertEquals(accountValue, resumePrefs.getString("rec", null))
    }

    @Test
    fun `a legacy local spot with an empty account is pushed with an old stamp`() {
        resumePrefs.edit().putString("rec", "900000,3600000").commit()

        val out = JSONObject(RecordingResume.merged(context, "{}"))

        // Never "now": an untimed spot may be months old, and a now stamp would beat every device.
        assertEquals("900000,3600000,1", out.getString("rec"))
        assertEquals("900000,3600000,1", resumePrefs.getString("rec", null))
    }

    @Test
    fun `a long-abandoned spot is pruned locally and from the synced copy`() {
        val old = System.currentTimeMillis() - 181L * 24 * 60 * 60 * 1000
        resumePrefs.edit().putString("rec", "500,1000,$old").commit()

        val out = JSONObject(RecordingResume.merged(context, "{}"))

        assertFalse(out.has("rec"))
        org.junit.Assert.assertNull(resumePrefs.getString("rec", null))
    }

    @Test
    fun `a future stamp in the account is compared clamped`() {
        val now = System.currentTimeMillis()
        resumePrefs.edit().putString("rec", "500,1000,$now").commit()
        val farFuture = now + 24L * 60 * 60 * 1000
        val account = JSONObject().put("rec", "W,$farFuture").toString()

        val out = JSONObject(RecordingResume.merged(context, account))

        val stored = out.getString("rec")
        assertFalse(stored.endsWith(farFuture.toString()))

        RecordingResume.applySynced(context, out.toString())
        assertEquals(stored, resumePrefs.getString("rec", null))
    }
}
