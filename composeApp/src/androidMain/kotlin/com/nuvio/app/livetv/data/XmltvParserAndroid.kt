package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.model.EpgProgram
import java.io.InputStream

/**
 * Stream entry point for Android callers; reads the guide as UTF-8 text and hands it to the
 * shared parser in [XmltvParser].
 */
fun XmltvParser.parse(
    input: InputStream,
    windowStartMs: Long,
    windowEndMs: Long,
    keepUnlisted: ((String) -> Boolean)? = null,
    onPrograms: ((String, List<EpgProgram>) -> Unit)? = null,
    selectChannels: (Map<String, XmltvChannel>) -> Set<String>?
): XmltvResult {
    val text = input.reader(Charsets.UTF_8).buffered().use { it.readText() }
    return this.parse(text, windowStartMs, windowEndMs, keepUnlisted, onPrograms, selectChannels)
}
