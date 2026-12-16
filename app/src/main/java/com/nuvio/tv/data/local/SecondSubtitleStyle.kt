package com.nuvio.tv.data.local

/** Where the second subtitle line sits. */
enum class SecondSubtitlePosition { ABOVE_MAIN, TOP }

/**
 * The look of the second subtitle line (dual subtitles). Values left null follow the main
 * subtitle style, so a change to the main style carries over unless the viewer set this
 * line apart. Stored as one pipe-separated string in player settings.
 */
data class SecondSubtitleStyle(
    val sizePercent: Int = DEFAULT_SIZE_PERCENT,
    val textColor: Int? = SOFT_YELLOW,
    val backgroundColor: Int? = null,
    val outlineEnabled: Boolean? = null,
    val position: SecondSubtitlePosition = SecondSubtitlePosition.ABOVE_MAIN
) {
    /** The full style the second line is drawn with, from the main subtitle's settings. */
    fun resolve(main: SubtitleStyleSettings, isHdrVideo: Boolean): SubtitleStyleSettings {
        var style = main.copy(
            size = (main.size * sizePercent / 100).coerceIn(MIN_SIZE, MAX_SIZE)
        )
        textColor?.let { style = style.copy(textColor = it) }
        backgroundColor?.let { style = style.copy(backgroundColor = it) }
        outlineEnabled?.let { style = style.copy(outlineEnabled = it) }
        // On HDR video the second line keeps its own colour, dimmed like the main one.
        style = style.copy(hdrTextColor = textColor ?: main.hdrTextColor)
        return style.forVideo(isHdrVideo)
    }

    fun encode(): String =
        listOf(
            sizePercent.toString(),
            textColor?.toString().orEmpty(),
            backgroundColor?.toString().orEmpty(),
            outlineEnabled?.toString().orEmpty(),
            position.name
        ).joinToString("|")

    companion object {
        const val DEFAULT_SIZE_PERCENT = 85
        const val MIN_SIZE_PERCENT = 50
        const val MAX_SIZE_PERCENT = 150
        private const val MIN_SIZE = 50
        private const val MAX_SIZE = 200

        /** A soft yellow that reads apart from white without shouting. */
        const val SOFT_YELLOW: Int = 0xFFF2D27A.toInt()

        fun decode(raw: String?): SecondSubtitleStyle {
            if (raw.isNullOrBlank()) return SecondSubtitleStyle()
            val parts = raw.split("|")
            fun intAt(index: Int): Int? = parts.getOrNull(index)?.toIntOrNull()
            return SecondSubtitleStyle(
                sizePercent = (intAt(0) ?: DEFAULT_SIZE_PERCENT)
                    .coerceIn(MIN_SIZE_PERCENT, MAX_SIZE_PERCENT),
                // A present-but-empty field means "same as main"; a missing/garbled one keeps the default.
                textColor = when {
                    parts.size <= 1 -> SOFT_YELLOW
                    parts[1].isEmpty() -> null
                    else -> intAt(1) ?: SOFT_YELLOW
                },
                backgroundColor = intAt(2),
                outlineEnabled = parts.getOrNull(3)?.toBooleanStrictOrNull(),
                position = runCatching {
                    SecondSubtitlePosition.valueOf(parts.getOrNull(4).orEmpty())
                }.getOrDefault(SecondSubtitlePosition.ABOVE_MAIN)
            )
        }
    }
}
