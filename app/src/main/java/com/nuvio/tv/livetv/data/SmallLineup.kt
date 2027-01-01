package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.ChannelPlacement
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveUserState
import java.util.Locale

/**
 * Some add-ons bring over a hundred thousand channels. On a television with little memory such a list alone fills
 * the app until it freezes. There a giant list is cut down: everything the person uses stays, then what is in their
 * language, then the first ones. Lists of ordinary size and bigger devices keep every channel.
 */
internal object SmallLineup {
    const val GIANT = 15_000
    const val ROOM = 10_000

    fun of(channels: List<LiveChannel>, user: LiveUserState, inUse: Set<String> = emptySet(), locale: Locale = Locale.getDefault()): List<LiveChannel> {
        val giants = channels.groupingBy { it.sourceId }.eachCount().filterValues { it > GIANT }.keys
        if (giants.isEmpty()) return channels
        val used = used(user, inUse)
        val own = words(locale)
        val stays = BooleanArray(channels.size)
        val room = giants.associateWithTo(HashMap()) { ROOM }
        channels.forEachIndexed { index, channel ->
            stays[index] = channel.sourceId !in giants || channel.key in used || channel.groupId in user.favoriteGroups
        }
        val mine = HashMap<String, Boolean>()
        for (ownOnly in listOf(true, false)) channels.forEachIndexed { index, channel ->
            if (stays[index]) return@forEachIndexed
            val left = room.getValue(channel.sourceId)
            if (left <= 0) return@forEachIndexed
            if (ownOnly && !mine.getOrPut(channel.group) { speaks(channel.group, own) } && !speaks(channel.name.take(12), own)) return@forEachIndexed
            stays[index] = true
            room[channel.sourceId] = left - 1
        }
        return channels.filterIndexedTo(ArrayList()) { index, _ -> stays[index] }
    }

    private fun used(user: LiveUserState, inUse: Set<String>): Set<String> {
        val used = HashSet<String>()
        fun use(key: String) { used += ChannelPlacement.baseKeyOf(key) }
        // Everything with a setting of its own stays, too.
        inUse.forEach(::use)
        user.favorites.forEach(::use)
        user.recent.forEach(::use)
        user.customGroups.forEach { it.channelKeys.forEach(::use) }
        user.channelCopies.values.forEach { it.forEach(::use) }
        listOfNotNull(user.lastChannelKey, user.previousChannelKey).forEach(::use)
        return used
    }

    /**
     * The same rule while the lists are still being read. Many lists of ordinary size together are a giant, too, and
     * waiting for the end of them was what filled a small TV. Your own lists have more room than those of add-ons.
     */
    class Gate(private val user: LiveUserState, inUse: Set<String>, locale: Locale = Locale.getDefault()) {
        private val used = used(user, inUse)
        private val own = words(locale)
        private val mine = HashMap<String, Boolean>()
        private var fromAddons = 0
        var leftOut = 0
            private set

        fun lets(key: String, name: String, group: String, groupId: String, addon: Boolean, soFar: Int): Boolean {
            val needed = key in used || groupId in user.favoriteGroups
            val room = if (addon) ADDONS - fromAddons else OWN - (soFar - fromAddons)
            val stays = needed || room > 0 || room > -LANGUAGE && (mine.getOrPut(group) { speaks(group, own) } || speaks(name.take(12), own))
            if (!stays) leftOut++ else if (addon) fromAddons++
            return stays
        }
    }

    /** Channels of all add-on lists together, of your own lists together, and how many more in your language. */
    const val ADDONS = 6_000
    const val OWN = 20_000
    const val LANGUAGE = 6_000

    private fun speaks(text: String, own: Set<String>): Boolean =
        text.uppercase(Locale.ROOT).split(' ', '|', ':', '-', '[', ']', '(', ')', '/', '_', '.', '\u2503', '\u2502').any { it in own }

    /** How lists mark channels of the person's language: "DE", "GERMANY", "DEUTSCH", "AT" ... */
    private fun words(locale: Locale): Set<String> = buildSet {
        add(locale.language)
        runCatching { add(locale.isO3Language) }
        add(locale.getDisplayLanguage(locale))
        add(locale.getDisplayLanguage(Locale.ENGLISH))
        if (locale.country.isNotBlank()) {
            add(locale.country)
            add(locale.getDisplayCountry(locale))
            add(locale.getDisplayCountry(Locale.ENGLISH))
        }
        if (locale.language == "de") addAll(listOf("GER", "GERMANY", "DEUTSCHLAND", "AT", "AUT", "AUSTRIA", "OESTERREICH", "\u00d6STERREICH", "CH", "SWITZERLAND", "SCHWEIZ", "DACH"))
    }.mapTo(HashSet()) { it.uppercase(Locale.ROOT) }
}
