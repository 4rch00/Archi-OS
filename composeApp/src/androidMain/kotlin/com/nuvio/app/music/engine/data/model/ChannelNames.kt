package com.nuvio.app.music.engine.data.model

/**
 * The artist behind the name of an official channel. A video upload is credited to its channel, and many artists' own
 * channels are called "KateBushMusic", "OfficialJaggedEdge" or "AaliyahVEVO" instead of the artist's name. Only a whole
 * name is meant to be passed in, never a list of names. A name that shows none of these marks comes back as it is.
 */
fun String.artistFromChannelName(): String {
    val name = trim()
    val spaced = SpacedMarks.replace(name, "").trim()
    if (spaced.isEmpty()) return this
    if (' ' in spaced) return spaced
    val bare = GluedPrefix.replace(GluedSuffix.replace(spaced, ""), "")
    if (bare.length < 2) return spaced
    if (bare == spaced || bare.lowercase() in OneWordNames) return bare
    // a channel name leaves the spaces out: JaggedEdge is Jagged Edge
    return WordStart.replace(bare, " ")
}

private val SpacedMarks = Regex(
    """(?:\s+-)?(?:['’]s)?\s+(?:Official(?:\s+(?:Channel|YouTube(?:\s+(?:Page|Channel))?|Artist Channel))?|VEVO)\s*$""",
    RegexOption.IGNORE_CASE,
)
private val GluedSuffix = Regex("""(?:(?<=[a-z0-9])(?:Music|Official|Channel|TV)|(?<=[A-Z]{2})music|(?<=.)(?:VEVO|Vevo))$""")
private val GluedPrefix = Regex("""^Official(?=[A-Z0-9])""")
private val WordStart = Regex("""(?<=[a-z])(?<!Mc)(?=[A-Z])""")

/** Artists who do write their name as one word with a capital inside it. */
private val OneWordNames = setOf(
    "alunageorge", "dababy", "goldlink", "jojo", "nocap", "outkast", "sisqo", "tobymac",
)
