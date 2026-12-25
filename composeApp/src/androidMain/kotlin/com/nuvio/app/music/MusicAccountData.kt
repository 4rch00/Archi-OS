package com.nuvio.app.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which YouTube account's songs the on-device Music stores are holding: recently played, playlists, saved albums and
 * artists, listening history, "don't recommend" picks, recommendations, recent searches and the queue.
 *
 * The first account keeps everything under the names used before there were several, so nothing had to be moved. Every
 * other account has a slot of its own, and its name is added to each key or file. Signing out changes nothing: what is
 * here stays with the account it belongs to until another one signs in.
 *
 * Downloads, looks and settings belong to the phone and are the same for every account.
 */
internal object MusicAccountData {
    private const val PREFS = "nuvio_music_account_data"
    private const val KEY_PRIMARY = "primary"
    private const val KEY_SLOT = "slot"

    /** The slot of the first account: the plain names. */
    const val PRIMARY_SLOT = ""

    private var prefs: SharedPreferences? = null

    private val _slot = MutableStateFlow(PRIMARY_SLOT)

    /** The slot in use. The stores follow it at once, see [MusicAccountRepository]. */
    val slot: StateFlow<String> = _slot.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        _slot.value = store.getString(KEY_SLOT, null).orEmpty()
    }

    /** The account whose data has the plain names; null until an account has been seen. */
    fun primaryId(): String? = prefs?.getString(KEY_PRIMARY, null)

    /** The slot [active] should use. The first call decides which of [signedIn] is the first account. */
    @Synchronized
    fun slotOf(active: String, signedIn: List<String>): String {
        val primary = primaryId() ?: firstAccount(signedIn + active).also {
            prefs?.edit()?.putString(KEY_PRIMARY, it)?.commit()
        }
        return slotFor(active, primary)
    }

    /** What has the plain names was saved without an account and stays apart from every account that signs in. */
    @Synchronized
    fun keepPlainSignedOut() {
        if (primaryId() == null) prefs?.edit()?.putString(KEY_PRIMARY, MusicSyncDoc.SIGNED_OUT)?.commit()
    }

    @Synchronized
    fun use(slot: String) {
        if (slot == _slot.value) return
        prefs?.edit()?.putString(KEY_SLOT, slot)?.commit()
        _slot.value = slot
    }

    fun slotFor(active: String, primary: String): String = if (active == primary) PRIMARY_SLOT else active

    /** The account seen first: ids are "a1", "a2", ... in the order the accounts were added. */
    fun firstAccount(ids: List<String>): String =
        ids.minBy { it.removePrefix("a").toIntOrNull() ?: Int.MAX_VALUE }

    /** The key or preferences name that holds [base] for [slot]. */
    fun name(base: String, slot: String = _slot.value): String = if (slot.isEmpty()) base else "${base}_$slot"

    /** The file name that holds [base] for [slot], with its extension kept last. */
    fun fileName(base: String, slot: String = _slot.value): String =
        if (slot.isEmpty()) base else "${base.substringBeforeLast('.')}_$slot.${base.substringAfterLast('.')}"
}
