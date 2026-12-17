package com.nuvio.app.core.drive

/**
 * Key-value storage for the Google Drive features (OAuth tokens, file/folder ids, sync state).
 *
 * [name] is the Android SharedPreferences file name; the Android implementation opens that exact
 * file with the same keys earlier builds used, so existing sign-ins stay valid. On iOS each name
 * is a namespace in NSUserDefaults.
 */
interface DriveKeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getLong(key: String, default: Long): Long
    fun putLong(key: String, value: Long)
    fun remove(key: String)
    fun clear()
}

expect fun createDriveKeyValueStore(name: String): DriveKeyValueStore

/** A human-readable device name for backup metadata ("Pixel 8", "iPhone", ...). */
expect fun driveDeviceName(): String

/** Opens a URL outside the app (the Google device sign-in page). */
expect fun openDriveUrlExternally(url: String)
