package com.nuvio.app.features.home

/**
 * The address of the same picture in the size a big area needs. Catalogs often only name the small one
 * that fits a card, which looks blurred there.
 */
internal fun sharpArt(url: String?, size: String): String? {
    if (url == null) return null
    val found = SmallTmdb.find(url)
    return when {
        found != null -> url.replaceFirst("/t/p/${found.groupValues[1]}/", "/t/p/$size/")
        "metahub.space/background/small/" in url -> url.replace("/background/small/", "/background/medium/")
        else -> url
    }
}

private val SmallTmdb = Regex("""image\.tmdb\.org/t/p/(w(?:92|154|185|300|342|500|780|1280))/""")
