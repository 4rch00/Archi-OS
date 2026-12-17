package com.nuvio.app.livetv.sync

import android.content.Context
import com.nuvio.app.livetv.data.AddonMergeReport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONObject

private val bridgeJson = Json { isLenient = true; ignoreUnknownKeys = true }

internal fun JSONObject.toDriveJsonObject(): JsonObject =
    bridgeJson.parseToJsonElement(toString()) as JsonObject

internal fun JsonObject.toOrgJson(): JSONObject = JSONObject(toString())

/**
 * `org.json` bridges for the Android-only Nuvio account setup sync (`LiveTvCloudSync`), which
 * still works with `JSONObject`s while the shared Drive sync/merge works with kotlinx JSON.
 */
internal suspend fun LiveTvDriveSync.applyLocally(data: JSONObject) {
    this.applyLocally(data.toDriveJsonObject())
}

internal fun LiveTvDriveSync.merge(
    base: JSONObject?,
    local: JSONObject,
    remote: JSONObject,
    localWinsWithoutBase: Boolean,
    removedHere: Set<String>,
    report: AddonMergeReport? = null,
): JSONObject {
    val baseJson: JsonObject? = base?.toDriveJsonObject()
    val localJson: JsonObject = local.toDriveJsonObject()
    val remoteJson: JsonObject = remote.toDriveJsonObject()
    return mergeLiveTvSetups(baseJson, localJson, remoteJson, localWinsWithoutBase, removedHere, report).toOrgJson()
}

/**
 * Forgets the Google account connected for sync on this device: the sign-in is revoked at Google and what was
 * saved here is cleared. The backup itself stays in the person's Google Drive. Used when the Nuvio account is
 * signed out, so the next person (or no account at all) doesn't inherit it.
 */
fun forgetDriveSyncConnection(context: Context) {
    val store = context.applicationContext.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE)
    val refresh = store.getString("refresh_token", null)
    store.edit().clear().commit()
    runCatching { java.io.File(context.applicationContext.filesDir, "livetv_drive_base.json").delete() }
    if (refresh != null) Thread {
        runCatching {
            val c = java.net.URL("https://oauth2.googleapis.com/revoke").openConnection() as java.net.HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 8_000
            c.outputStream.use { it.write(("token=" + java.net.URLEncoder.encode(refresh, "UTF-8")).toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }.start()
}
