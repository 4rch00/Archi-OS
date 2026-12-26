package com.nuvio.app.features.home

private val channelTypes = setOf("tv", "channel", "channels", "live", "iptv")

internal fun isChannelType(type: String): Boolean = type.trim().lowercase() in channelTypes

/** TV channels, also when an add-on calls them something else: square logos without year and rating. */
internal fun HomeCatalogSection.showsChannels(): Boolean {
    if (isChannelType(target.contentType)) return true
    if (items.size < 3) return false
    return items.count { item ->
        isChannelType(item.type) || (
            item.posterShape == PosterShape.Square &&
                item.releaseInfo.isNullOrBlank() &&
                item.imdbRating.isNullOrBlank() &&
                !item.id.startsWith("tt")
            )
    } * 10 >= items.size * 8
}
