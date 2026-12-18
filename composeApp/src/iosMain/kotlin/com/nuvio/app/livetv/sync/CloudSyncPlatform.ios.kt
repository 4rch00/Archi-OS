package com.nuvio.app.livetv.sync

import platform.Foundation.NSUserDefaults
import platform.UIKit.UIDevice

actual fun createCloudSyncKeyValueStore(name: String): CloudSyncKeyValueStore = IosCloudSyncKeyValueStore(name)

private class IosCloudSyncKeyValueStore(private val name: String) : CloudSyncKeyValueStore {
    private val prefix = "nuvio_cloud_sync.$name."
    private fun defaults(): NSUserDefaults = NSUserDefaults.standardUserDefaults
    private fun fullKey(key: String): String = prefix + key

    override fun getString(key: String): String? = defaults().stringForKey(fullKey(key))

    override fun putString(key: String, value: String) {
        defaults().setObject(value, forKey = fullKey(key))
    }

    override fun getBoolean(key: String, default: Boolean): Boolean {
        val store = defaults()
        val full = fullKey(key)
        if (store.objectForKey(full) == null) return default
        return store.boolForKey(full)
    }

    override fun putBoolean(key: String, value: Boolean) {
        defaults().setBool(value, forKey = fullKey(key))
    }

    override fun getLong(key: String, default: Long): Long =
        defaults().stringForKey(fullKey(key))?.toLongOrNull() ?: default

    override fun putLong(key: String, value: Long) {
        defaults().setObject(value.toString(), forKey = fullKey(key))
    }

    override fun remove(key: String) {
        defaults().removeObjectForKey(fullKey(key))
    }

    override fun clear() {
        val store = defaults()
        for (key in store.dictionaryRepresentation().keys) {
            val full = key as? String ?: continue
            if (full.startsWith(prefix)) store.removeObjectForKey(full)
        }
    }
}

actual fun cloudSyncDeviceName(): String {
    val model = runCatching { UIDevice.currentDevice.model }.getOrNull()
    return model?.trim()?.takeIf { it.isNotEmpty() } ?: "iPhone"
}
