package com.nuvio.app.livetv.platform

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.nuvio.app.music.MusicPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * One DataStore per file name: "live_tv" and "live_tv_device" are different files, and asking for
 * the same name twice (e.g. from a second LiveTvPreferences instance) must reuse the same DataStore,
 * or AndroidX throws "There are multiple DataStores active for the same file".
 */
private val stores = HashMap<String, LiveTvPrefsDataStore>()

actual fun liveTvPrefsDataStore(name: String): LiveTvPrefsDataStore =
    synchronized(stores) {
        stores.getOrPut(name) {
            val context = MusicPrefs.applicationContext()
                ?: error("Live TV preferences requested before the Android application started")
            val store = PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                produceFile = { context.preferencesDataStoreFile(name) }
            )
            AndroidLiveTvPrefsDataStore(store)
        }
    }

private class AndroidLiveTvPrefsDataStore(
    private val store: DataStore<Preferences>
) : LiveTvPrefsDataStore {
    override val data: Flow<LiveTvPrefsData> = store.data.map { prefs ->
        val values = HashMap<String, Any?>()
        for (entry in prefs.asMap().entries) {
            values[entry.key.name] = entry.value
        }
        LiveTvPrefsData(values)
    }

    override suspend fun edit(transform: (MutableMap<String, Any?>) -> Unit) {
        store.edit { prefs ->
            val original = HashMap<String, Any?>()
            val originalKeys = HashMap<String, Preferences.Key<*>>()
            for (entry in prefs.asMap().entries) {
                original[entry.key.name] = entry.value
                originalKeys[entry.key.name] = entry.key
            }
            val map = original.toMutableMap()
            transform(map)
            for (name in original.keys) {
                if (map[name] == null) {
                    val key = originalKeys[name] ?: continue
                    removePreference(prefs, key)
                }
            }
            for ((name, value) in map) {
                if (value == null || original[name] == value) continue
                when (value) {
                    is String -> prefs[stringPreferencesKey(name)] = value
                    is Boolean -> prefs[booleanPreferencesKey(name)] = value
                    is Int -> prefs[intPreferencesKey(name)] = value
                    is Long -> prefs[longPreferencesKey(name)] = value
                    is Set<*> -> prefs[stringSetPreferencesKey(name)] = value.mapNotNull { it as? String }.toSet()
                }
            }
        }
    }

    private fun <T> removePreference(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        key: Preferences.Key<T>,
    ) {
        prefs.remove(key)
    }
}
