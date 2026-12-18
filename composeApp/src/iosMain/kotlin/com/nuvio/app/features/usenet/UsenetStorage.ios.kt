package com.nuvio.app.features.usenet

import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.refTo
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.serialization.json.Json
import platform.CoreFoundation.*
import platform.Foundation.NSUserDefaults
import platform.Security.*

/**
 * Profile-local sources (provider passwords and indexer keys), kept as generic-password items
 * in the iOS Keychain: encrypted at rest by the system and readable on this device only. The
 * Android build keeps the same JSON AES-GCM encrypted with an Android Keystore key.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosUsenetSourceStorage {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    // Reading from the keychain on the main thread is avoided: each profile is read once and
    // every later read is this copy.
    private val lock = SynchronizedObject()
    private val cached = HashMap<Int, UsenetSourceConfiguration>()

    fun read(profileId: Int): UsenetSourceConfiguration = synchronized(lock) {
        cached[profileId]?.let { return it }
        val stored = keychainRead(profileId) ?: return UsenetSourceConfiguration()
        // Do not silently overwrite credentials if the keychain entry becomes unreadable.
        json.decodeFromString(UsenetSourceConfiguration.serializer(), stored).also { cached[profileId] = it }
    }

    fun update(profileId: Int, value: UsenetSourceConfiguration) = synchronized(lock) {
        value.validate()
        keychainWrite(profileId, json.encodeToString(UsenetSourceConfiguration.serializer(), value))
        cached[profileId] = value
    }

    fun removeProfile(profileId: Int) = synchronized(lock) {
        // Dropped first: a failed write must not leave removed credentials readable.
        cached.remove(profileId)
        keychainWrite(profileId, null)
    }

    fun clear() = synchronized(lock) {
        cached.clear()
        deleteAll()
    }

    private fun keychainRead(profileId: Int): String? = query(profileId) { query ->
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
        memScoped {
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query, result.ptr)
            if (status == errSecItemNotFound) return@memScoped null
            check(status == errSecSuccess) { "Unable to read Usenet sources (OSStatus $status)" }
            val data: CFDataRef = result.value?.reinterpret() ?: return@memScoped null
            try {
                val bytes = CFDataGetBytePtr(data) ?: return@memScoped null
                ByteArray(CFDataGetLength(data).toInt()) { bytes[it].toByte() }.decodeToString()
            } finally {
                CFRelease(data)
            }
        }
    }

    private fun keychainWrite(profileId: Int, value: String?) = query(profileId) { query ->
        if (value == null) {
            checkDelete(SecItemDelete(query))
        } else {
            val bytes = value.encodeToByteArray().toUByteArray()
            require(bytes.isNotEmpty())
            val data = CFDataCreate(null, bytes.refTo(0), bytes.size.toLong())
                ?: error("Unable to encode Usenet sources")
            val attributes = dictionary()
            try {
                CFDictionarySetValue(attributes, kSecValueData, data)
                val update = SecItemUpdate(query, attributes)
                if (update == errSecItemNotFound) {
                    CFDictionarySetValue(query, kSecValueData, data)
                    CFDictionarySetValue(query, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
                    val added = SecItemAdd(query, null)
                    check(added == errSecSuccess) { "Unable to save Usenet sources (OSStatus $added)" }
                } else {
                    check(update == errSecSuccess) { "Unable to update Usenet sources (OSStatus $update)" }
                }
            } finally {
                CFRelease(attributes)
                CFRelease(data)
            }
        }
    }

    private fun deleteAll() {
        val service = CFStringCreateWithCString(null, SERVICE, kCFStringEncodingUTF8)
            ?: error("Unable to encode Usenet source service")
        val query = dictionary()
        try {
            CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionarySetValue(query, kSecAttrService, service)
            checkDelete(SecItemDelete(query))
        } finally {
            CFRelease(query)
            CFRelease(service)
        }
    }

    private fun checkDelete(status: Int) {
        check(status == errSecSuccess || status == errSecItemNotFound) { "Unable to clear Usenet sources (OSStatus $status)" }
    }

    private fun dictionary() = CFDictionaryCreateMutable(
        null, 0L, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr,
    ) ?: error("Unable to create Usenet source query")

    private inline fun <T> query(profileId: Int, block: (CFMutableDictionaryRef) -> T): T {
        val service = CFStringCreateWithCString(null, SERVICE, kCFStringEncodingUTF8)
            ?: error("Unable to encode Usenet source service")
        val account = CFStringCreateWithCString(null, "profile.$profileId", kCFStringEncodingUTF8)
        val query = dictionary()
        try {
            CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
            CFDictionarySetValue(query, kSecAttrService, service)
            account?.let { CFDictionarySetValue(query, kSecAttrAccount, it) }
            return block(query)
        } finally {
            CFRelease(query)
            account?.let { CFRelease(it) }
            CFRelease(service)
        }
    }

    private companion object {
        const val SERVICE = "com.nuvio.usenet.sources"
    }
}

/** Device-local engine tuning, shared by profiles; never holds credentials or NZB URLs. */
internal class IosUsenetEngineSettingsStorage {
    private val preferences = NSUserDefaults(suiteName = SUITE)
    private val json = Json { ignoreUnknownKeys = true }

    fun read(): UsenetConfiguration = preferences.stringForKey(KEY)
        ?.let { runCatching { json.decodeFromString(UsenetConfiguration.serializer(), it) }.getOrNull() }
        ?.sanitized()
        ?: UsenetConfiguration()

    fun update(value: UsenetConfiguration) {
        preferences.setObject(json.encodeToString(UsenetConfiguration.serializer(), value.sanitized()), forKey = KEY)
    }

    fun clear() {
        preferences.removePersistentDomainForName(SUITE)
    }

    private companion object {
        const val SUITE = "usenet_performance"
        const val KEY = "configuration"
    }
}

/** Holds no credentials and is shared by profiles; only an account reset clears it. */
internal class UserDefaultsNewznabStateStorage : NewznabStateStorage {
    private val preferences = NSUserDefaults(suiteName = SUITE)

    override fun load(): String? = preferences.stringForKey(KEY)
    override fun save(value: String) { preferences.setObject(value, forKey = KEY) }
    @Volatile private var generationValue = 0
    override val generation: Int get() = generationValue

    fun clear() {
        preferences.removePersistentDomainForName(SUITE)
        generationValue += 1
    }

    private companion object {
        const val SUITE = "usenet_indexer_state"
        const val KEY = "indexers"
    }
}

internal class UserDefaultsUnplayableReleaseStorage : UnplayableReleaseStorage {
    private val preferences = NSUserDefaults(suiteName = SUITE)

    override fun load(): String? = preferences.stringForKey(KEY)
    override fun save(value: String) { preferences.setObject(value, forKey = KEY) }
    @Volatile private var generationValue = 0
    override val generation: Int get() = generationValue

    // Holds no credentials and is shared by profiles; only an account reset clears it.
    fun clear() {
        preferences.removePersistentDomainForName(SUITE)
        generationValue += 1
    }

    private companion object {
        const val SUITE = "usenet_unplayable_releases"
        const val KEY = "releases"
    }
}

internal class UserDefaultsUsenetStatsStorage : UsenetStatsStorage {
    private val preferences = NSUserDefaults(suiteName = SUITE)

    override fun load(): String? = preferences.stringForKey(KEY)
    override fun save(value: String) { preferences.setObject(value, forKey = KEY) }
    override fun clear() { preferences.removeObjectForKey(KEY) }
    override fun loadPreference(name: String): String? = preferences.stringForKey(name)
    override fun savePreference(name: String, value: String) { preferences.setObject(value, forKey = name) }
    @Volatile private var generationValue = 0
    override val generation: Int get() = generationValue

    /** An account reset: the counts and the chosen filters go. They hold no credential and are shared by profiles. */
    fun clearAll() {
        preferences.removePersistentDomainForName(SUITE)
        generationValue += 1
    }

    private companion object {
        const val SUITE = "usenet_source_stats"
        const val KEY = "stats"
    }
}

/** One private NSUserDefaults suite, mirroring Android's `SharedUsenetPreferences`. */
internal class UserDefaultsUsenetPreferences(suite: String) : UsenetPreferences {
    private val preferences = NSUserDefaults(suiteName = suite)

    override fun getString(key: String): String? = preferences.stringForKey(key)
    override fun putString(key: String, value: String) { preferences.setObject(value, forKey = key) }
    override fun remove(key: String) { preferences.removeObjectForKey(key) }
}
