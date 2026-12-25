package com.nuvio.tv.youtube

/**
 * The next playable item after [currentId] in [items], or null when it is the last one or isn't there.
 * A video listed twice counts once, at its first place, so the row can't go round in circles.
 */
internal fun <T> nextInRow(
    items: List<T>,
    currentId: String,
    id: (T) -> String?,
    playable: (T) -> Boolean
): T? = items.distinctBy(id)
    .dropWhile { id(it) != currentId }
    .drop(1)
    .firstOrNull { id(it) != null && playable(it) }
