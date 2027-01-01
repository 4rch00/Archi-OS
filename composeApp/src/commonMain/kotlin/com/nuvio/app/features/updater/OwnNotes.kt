package com.nuvio.app.features.updater

/**
 * What is new, in the language of the device. A release carries the English text at the top, where everybody
 * on the web sees it, and below it the other languages, where only the apps look.
 */
internal fun ownNotes(body: String, language: String = androidx.compose.ui.text.intl.Locale.current.language): String {
    val text = body.replace("\r", "")
    val own = text.substringAfter("<!-- $language\n", "").substringBefore("\n-->", "").trim()
    return own.ifEmpty { text.substringBefore("<!-- page -->").trim() }
}
