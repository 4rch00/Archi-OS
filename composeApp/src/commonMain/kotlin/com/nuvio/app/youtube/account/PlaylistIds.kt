package com.nuvio.app.youtube.account

/** Strips the "VL" browse-id prefix from a playlist id. */
internal fun normalizePlaylistId(id: String): String =
    if (id.startsWith("VL") && id.length > 2) id.removePrefix("VL") else id
