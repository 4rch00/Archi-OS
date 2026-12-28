package com.nuvio.tv.core.profile

import android.content.Context
import com.nuvio.tv.LocaleCache
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The app language, kept per profile.
 *
 * The active profile's tag is mirrored under `locale_tag` in the `app_locale` preferences, which is what
 * startup reads synchronously. Every profile's own tag is kept under `locale_tag.<id>`. An empty tag means
 * "follow the system language".
 */
object ProfileLocale {
    private const val PREFS = "app_locale"
    private const val KEY_ACTIVE_TAG = "locale_tag"
    private const val KEY_ACTIVE_PROFILE = "active_profile"
    private const val PRIMARY_PROFILE_ID = 1

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits when switching profiles changes the language, so the activity can be recreated. */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun profileKey(profileId: Int) = "locale_tag.$profileId"

    /** Sets the language for the active profile only. */
    fun setTag(context: Context, tag: String) {
        val p = prefs(context)
        val active = p.getInt(KEY_ACTIVE_PROFILE, PRIMARY_PROFILE_ID)
        p.edit()
            .putString(KEY_ACTIVE_TAG, tag)
            .putString(profileKey(active), tag)
            .apply()
        LocaleCache.localeTag = tag
    }

    /**
     * Makes [profileId]'s language the app language. Call whenever the active profile changes; it does
     * nothing when that profile is already active. Returns true if the language changed.
     */
    fun switchTo(context: Context, profileId: Int): Boolean {
        val p = prefs(context)
        val previous = p.getInt(KEY_ACTIVE_PROFILE, PRIMARY_PROFILE_ID)
        if (previous == profileId && p.contains(KEY_ACTIVE_PROFILE)) return false

        val current = p.getString(KEY_ACTIVE_TAG, null).orEmpty()
        // Save what the previous profile had, then load this profile's own language (system if never set).
        val next = p.getString(profileKey(profileId), null).orEmpty()
        p.edit()
            .putString(profileKey(previous), current)
            .putString(KEY_ACTIVE_TAG, next)
            .putInt(KEY_ACTIVE_PROFILE, profileId)
            .apply()
        LocaleCache.localeTag = next

        // The same language by another name ("de" and a German TV) needs no restart of the whole page.
        val changed = !sameLanguage(next, current)
        if (changed) _changes.tryEmit(Unit)
        return changed
    }

    private fun sameLanguage(a: String, b: String): Boolean {
        fun locale(tag: String) = if (tag.isEmpty()) android.content.res.Resources.getSystem().configuration.locales[0] else java.util.Locale.forLanguageTag(tag)
        val (one, other) = locale(a) to locale(b)
        // A tag with a country of its own ("pt-BR") means exactly that one.
        val exact = listOf(a, b).any { java.util.Locale.forLanguageTag(it).country.isNotEmpty() }
        return if (exact) one.toLanguageTag() == other.toLanguageTag() else one.language == other.language
    }

    /** Forgets a deleted profile's language. */
    fun remove(context: Context, profileId: Int) {
        if (profileId == PRIMARY_PROFILE_ID) return
        prefs(context).edit().remove(profileKey(profileId)).apply()
    }
}
