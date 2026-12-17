package com.nuvio.app.livetv.data

import java.io.BufferedReader

/** Reader-based entry point for Android callers; the parsing itself is shared in [M3uParser]. */
fun M3uParser.parse(reader: BufferedReader, keepUrl: (String) -> Boolean = { true }): M3uPlaylist =
    parse(reader.lineSequence(), keepUrl)
