package com.nuvio.app.features.addons

/** Add-ons that do the same job. Only a hint: nothing is switched off or removed by itself. */
internal data class AddonOverlap(val kind: Kind, val names: List<String>, val count: Int = 0) {
    enum class Kind { TWICE, CATALOGS, DETAILS, SUBTITLES }

    /** What is needed to know of an add-on. */
    data class Facts(val id: String, val name: String, val catalogs: Set<String>, val details: Set<String>, val subtitles: Boolean)

    companion object {
        /**
         * Add-ons for streams are never listed: having several of them is the point. Two or three for
         * subtitles can be, too, so those only count from three on.
         */
        fun find(addons: List<Facts>): List<AddonOverlap> {
            val found = mutableListOf<AddonOverlap>()
            addons.groupBy { it.id.lowercase() }.values.filter { it.size > 1 }
                .forEach { same -> found += AddonOverlap(Kind.TWICE, same.map { it.name }.distinct(), same.size) }
            for (i in addons.indices) for (j in i + 1 until addons.size) {
                val a = addons[i]
                val b = addons[j]
                if (a.id.equals(b.id, ignoreCase = true)) continue
                val shared = a.catalogs.intersect(b.catalogs).size
                // One list with the same name can be chance; half of the smaller add-on is not.
                if (shared >= 2 && shared * 2 >= minOf(a.catalogs.size, b.catalogs.size)) found += AddonOverlap(Kind.CATALOGS, listOf(a.name, b.name), shared)
            }
            val details = addons.filter { it.details.isNotEmpty() }.distinctBy { it.id.lowercase() }
            val sameDetails = details.filter { a -> details.any { b -> a !== b && a.details.any(b.details::contains) } }
            if (sameDetails.size > 1) found += AddonOverlap(Kind.DETAILS, sameDetails.map { it.name }.distinct(), sameDetails.size)
            val subtitles = addons.filter { it.subtitles }.distinctBy { it.id.lowercase() }
            if (subtitles.size > 2) found += AddonOverlap(Kind.SUBTITLES, subtitles.map { it.name }.distinct(), subtitles.size)
            return found
        }

        /** The same list under the same name; required fields and order don't matter. */
        fun catalog(type: String, id: String, name: String) = listOf(type, id, name).joinToString("|") { it.trim().lowercase() }

        /** Details for ordinary films and series (IMDb numbers); special ones, for example for anime, are no overlap. */
        fun details(types: List<String>, prefixes: List<String>): Set<String> =
            if (prefixes.isEmpty() || prefixes.any { it.startsWith("tt") }) types.map { it.lowercase() }.filter { it == "movie" || it == "series" }.toSet() else emptySet()
    }
}

internal fun List<ManagedAddon>.overlaps(): List<AddonOverlap> = AddonOverlap.find(
    filter { it.isActive }.mapNotNull { managed ->
        val addon = managed.manifest ?: return@mapNotNull null
        AddonOverlap.Facts(
            id = addon.id,
            name = managed.displayTitle,
            catalogs = addon.catalogs.map { AddonOverlap.catalog(it.type, it.id, it.name) }.toSet(),
            details = addon.resources.filter { it.name == "meta" }
                .flatMap { AddonOverlap.details(it.types.ifEmpty { addon.types }, it.idPrefixes.ifEmpty { addon.idPrefixes }) }.toSet(),
            subtitles = addon.resources.any { it.name == "subtitles" },
        )
    },
)
