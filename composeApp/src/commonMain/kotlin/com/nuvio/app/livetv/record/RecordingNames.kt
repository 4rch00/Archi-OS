package com.nuvio.app.livetv.record

/**
 * What a joined recording is called: "Show - S01E02.ts" when the guide gives an episode number,
 * otherwise "Show - 2026-11-21 21.00.ts".
 *
 * The same name is used wherever the recording is seen (the folder, the joined file, the share),
 * so it reads as itself in a file manager instead of an internal id like `rec1796062805069`.
 */
internal object RecordingNames {

    /** S01E02, S1 E2, s01.e02: the shapes a guide's episode text comes in. */
    private val EPISODE_NUMBERS = Regex("""(?i)s\s*0*(\d{1,3})\s*[.\- ]?\s*e\s*0*(\d{1,4})""")

    /** Characters no share, Windows folder or USB drive will take. */
    private val ILLEGAL = Regex("""[\\/:*?"<>|\u0000-\u001f]""")

    /** A name that works on Windows, NAS boxes and USB drives. */
    fun clean(text: String): String {
        val t = text.replace(ILLEGAL, " ").replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ')
        return t.take(100).trimEnd('.', ' ').ifBlank { "Recording" }
    }

    /** The file name without ".ts". */
    fun baseName(rec: LiveTvRecording): String {
        val title = clean(rec.title)
        val episode = rec.episode?.let { EPISODE_NUMBERS.find(it) }
        if (episode != null) {
            val season = episode.groupValues[1].toInt().toString().padStart(2, '0')
            val number = episode.groupValues[2].toInt().toString().padStart(2, '0')
            return "$title - S${season}E$number"
        }
        // When the guide says it aired, else when it was recorded.
        val aired = rec.programStartMs.takeIf { it > 0 } ?: rec.startedAtMs
        return title + " - " + localDateDotTime(aired)
    }

    /** "Name.ts", or "Name - part 2.ts" for the second file of a long recording. */
    fun fileName(base: String, part: Int): String = if (part <= 1) "$base.ts" else "$base - part $part.ts"

    /** The suffix a joined file has while it is still being written. */
    const val IN_PROGRESS = ".part"
}
