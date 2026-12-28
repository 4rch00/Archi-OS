package com.nuvio.tv.domain.model

data class SavedLibraryItem(
    val id: String,
    val type: String,
    val name: String,
    val poster: String?,
    val posterShape: PosterShape,
    val background: String?,
    val description: String?,
    val releaseInfo: String?,
    val imdbRating: Float?,
    val genres: List<String>,
    val addonBaseUrl: String?,
    val logo: String? = null,
    val addedAt: Long = 0L
) {
    fun toMetaPreview(): MetaPreview {
        return MetaPreview(
            id = id,
            type = ContentType.fromString(type),
            rawType = type,
            name = name,
            poster = poster,
            posterShape = posterShape,
            background = background,
            logo = logo,
            description = description,
            releaseInfo = releaseInfo,
            imdbRating = imdbRating,
            genres = genres
        )
    }
}

/** A list the profile made itself, next to its library. Kept on this device. */
data class OwnList(val id: String, val name: String, val items: List<SavedLibraryItem> = emptyList()) {
    val key: String get() = PREFIX + id

    fun holds(itemId: String, itemType: String) = items.any { it.id == itemId && it.type.equals(itemType, ignoreCase = true) }

    companion object {
        const val PREFIX = "own:"
    }
}
