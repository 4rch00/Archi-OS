package com.nuvio.app.features.streams

private val Uhd = Regex("""(?i)(?<![a-z0-9])(2160p?|4k|uhd)(?![a-z0-9])""")
private val Lines = Regex("""(?i)(?<![a-z0-9])(1440|1080|720|576|480|360)[pi](?![a-z0-9])""")
private val Size = Regex("""(?i)(?<![a-z0-9.,])\d+(?:[.,]\d+)?\s?(?:GB|MB|GiB|MiB)(?![a-z])""")

/** "4K", "1080p" … as the source writes it, null when it says nothing. */
internal fun pictureQuality(text: String): String? =
    if (Uhd.containsMatchIn(text)) "4K" else Lines.find(text)?.let { it.groupValues[1] + "p" }

internal fun writtenSize(text: String): String? = Size.find(text)?.value

private val StreamItem.allText: String get() = listOfNotNull(name, title, description, behaviorHints.filename).joinToString(" ")

internal val StreamItem.picture: String? get() = pictureQuality(allText)

internal val StreamItem.size: String? get() = writtenSize(allText)

/** Nothing to watch: a source telling how to report a fault or where to give money. */
internal val StreamItem.isNotice: Boolean
    get() = playableDirectUrl == null && externalOpenUrl != null && infoHash == null && clientResolve == null && ytId == null && serverTarget == null
