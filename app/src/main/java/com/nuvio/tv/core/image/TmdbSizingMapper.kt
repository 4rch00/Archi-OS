package com.nuvio.tv.core.image

import coil3.map.Mapper
import coil3.request.Options
import coil3.size.Dimension

/**
 * Some add-ons serve TMDB posters at `original` size — multi-megabyte images that take
 * 600–1200ms to decode on a TV stick for a 300px-wide card. Rewrite those URLs to the
 * smallest TMDB size that covers the requested width. Anything else passes through.
 */
class TmdbSizingMapper : Mapper<String, String> {
    override fun map(data: String, options: Options): String? {
        if (!data.contains("image.tmdb.org/t/p/original/")) return data
        val widthPx = (options.size.width as? Dimension.Pixels)?.px ?: return data
        val segment = when {
            widthPx <= 342 -> "w342"
            widthPx <= 500 -> "w500"
            widthPx <= 780 -> "w780"
            widthPx <= 1280 -> "w1280"
            else -> return data
        }
        return data.replace("/t/p/original/", "/t/p/$segment/")
    }
}
