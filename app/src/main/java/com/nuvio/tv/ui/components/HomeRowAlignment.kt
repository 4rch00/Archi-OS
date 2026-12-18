package com.nuvio.tv.ui.components

/** Restored scroll index for a Home row. A row saved at the start always starts at item 0,
 *  even when a refresh moved the old first item; scrolled rows keep their saved position. */
internal fun resolveHomeRowRestoredIndex(
    savedScrollIndex: Int,
    savedAnchorIndex: Int?
): Int {
    if (savedScrollIndex <= 0) return 0
    return (savedAnchorIndex ?: savedScrollIndex).coerceAtLeast(0)
}

/** True when a row whose first card changed should jump back to item 0. The last aligned key is
 *  only replaced once the reset actually happens, so a blocked reset is retried later. */
internal fun shouldResetHomeRowToStart(
    previousAlignedFirstKey: String?,
    currentFirstKey: String?,
    hasFocus: Boolean,
    focusRestorePending: Boolean,
    hasItems: Boolean
): Boolean =
    previousAlignedFirstKey != null &&
        currentFirstKey != null &&
        previousAlignedFirstKey != currentFirstKey &&
        !hasFocus &&
        !focusRestorePending &&
        hasItems
