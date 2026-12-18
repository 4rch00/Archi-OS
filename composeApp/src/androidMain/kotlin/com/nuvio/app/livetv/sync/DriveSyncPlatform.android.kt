package com.nuvio.app.livetv.sync

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Forgets the Google account connected for sync on this device: the sign-in is revoked at Google and what was
 * saved here is cleared. The backup itself stays in the person's Google Drive. Used when the Nuvio account is
 * signed out, so the next person (or no account at all) doesn't inherit it.
 */
fun forgetDriveSyncConnection(context: Context) {
    val store = context.applicationContext.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE)
    val refresh = store.getString("refresh_token", null)
    store.edit().clear().commit()
    runCatching { File(context.applicationContext.filesDir, "livetv_drive_base.json").delete() }
    if (refresh != null) Thread {
        runCatching {
            val c = URL("https://oauth2.googleapis.com/revoke").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 8_000
            c.outputStream.use { it.write(("token=" + URLEncoder.encode(refresh, "UTF-8")).toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }.start()
}
