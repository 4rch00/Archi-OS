package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which YouTube account's songs the on-device Music stores are holding: liked songs, recently played, playlists,
 * saved albums, pins, listening history, dislikes, recommendations, recent searches and the queue.
 *
 * The first account keeps everything under the plain names, so nothing had to be moved. Every other account has a
 * slot of its own, and its name is added to each key or file. Signing out changes nothing: what is here stays with
 * the account it belongs to until another one signs in.
 *
 * Accounts are known by the hashes of [MusicAccountRepository.shareNames], the best one first. Downloads, looks and
 * settings belong to the TV and are the same for every account.
 */
internal object MusicAccountData {
    private const val PREFS = "nuvio_music_account_data"
    private const val KEY_ACCOUNTS = "accounts"
    private const val KEY_SLOT = "slot"

    /** The slot of the first account: the plain names. */
    const val PRIMARY_SLOT = ""

    data class Account(val slot: String, val names: Set<String>)

    private var prefs: SharedPreferences? = null
    private var accounts: List<Account> = emptyList()
    private var plainOwner: () -> String = { "" }

    private val _slot = MutableStateFlow(PRIMARY_SLOT)

    /** The slot in use. The stores follow it at once, see [MusicAccountRepository.noteAccount]. */
    val slot: StateFlow<String> = _slot.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val app = context.applicationContext
        val store = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = store
        plainOwner = { MusicLibrary.plainOwner(app) }
        accounts = decode(store.getString(KEY_ACCOUNTS, null))
        _slot.value = store.getString(KEY_SLOT, null).orEmpty()
    }

    /** The slot of the account going by [names]; one not seen before gets a slot of its own. */
    @Synchronized
    fun slotOf(names: Collection<String>): String {
        if (names.isEmpty()) return _slot.value
        val (next, slot) = register(accounts, names.toList(), plainOwner)
        if (next != accounts) {
            accounts = next
            prefs?.edit()?.putString(KEY_ACCOUNTS, encode(next))?.commit()
        }
        return slot
    }

    @Synchronized
    fun use(slot: String) {
        if (slot == _slot.value) return
        prefs?.edit()?.putString(KEY_SLOT, slot)?.commit()
        _slot.value = slot
    }

    /** Whether any account has used Music on this TV. */
    @Synchronized
    fun hasAccounts(): Boolean = accounts.isNotEmpty()

    @Synchronized
    fun namesOf(slot: String): Set<String> = accounts.firstOrNull { it.slot == slot }?.names.orEmpty()

    /** What has the plain names was saved without an account and stays apart from every account that signs in. */
    @Synchronized
    fun keepPlainSignedOut() {
        if (accounts.isNotEmpty()) return
        accounts = listOf(Account(PRIMARY_SLOT, setOf(MusicSyncDoc.SIGNED_OUT)))
        prefs?.edit()?.putString(KEY_ACCOUNTS, encode(accounts))?.commit()
    }

    /** [accounts] with the one going by [names] in it, and that one's slot. */
    fun register(accounts: List<Account>, names: List<String>, plainOwner: () -> String): Pair<List<Account>, String> {
        val known = accounts.firstOrNull { names.first() in it.names } ?: accounts.firstOrNull { names.containsAll(it.names) }
        if (known != null) {
            // Its best name stays first; a name it went by before is still its own.
            val merged = known.copy(names = LinkedHashSet(names) + known.names)
            return accounts.map { if (it.slot == known.slot) merged else it } to known.slot
        }
        // What is saved under the plain names came from another account's sync, so that one is the first account.
        val owner = if (accounts.isEmpty()) plainOwner() else ""
        val before = if (owner.isNotBlank() && owner !in names) listOf(Account(PRIMARY_SLOT, setOf(owner))) else accounts
        val slot = if (before.isEmpty()) PRIMARY_SLOT else names.first()
        return before + Account(slot, LinkedHashSet(names)) to slot
    }

    /** The key that holds [base] for [slot]. */
    fun name(base: String, slot: String = _slot.value): String = if (slot.isEmpty()) base else "${base}_$slot"

    /** The file name that holds [base] for [slot], with its extension kept last. */
    fun fileName(base: String, slot: String = _slot.value): String =
        if (slot.isEmpty()) base else "${base.substringBeforeLast('.')}_$slot.${base.substringAfterLast('.')}"

    private fun encode(accounts: List<Account>): String = JSONArray().apply {
        accounts.forEach { put(JSONObject().put("slot", it.slot).put("names", JSONArray(it.names.toList()))) }
    }.toString()

    private fun decode(raw: String?): List<Account> = runCatching {
        val array = JSONArray(raw.orEmpty())
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            val names = item.getJSONArray("names")
            Account(item.getString("slot"), (0 until names.length()).mapTo(LinkedHashSet()) { names.getString(it) })
        }
    }.getOrDefault(emptyList())
}
