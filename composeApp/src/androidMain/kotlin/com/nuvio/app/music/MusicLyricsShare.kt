// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
package com.nuvio.app.music

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The four card designs a listener can pick from. */
internal enum class LyricsShareStyle { CoverGradient, BlurredCover, DarkPlain, LightPlain }

/** The lines, wrapping and sizing that the share card needs. Pure, so it can be unit tested. */
internal object LyricsShareText {
    const val MAX_LINES = 6
    const val ROW_SPACING = 1.3f
    const val GROUP_SPACING = 0.6f
    private const val ELLIPSIS = "…"
    private val WHITESPACE = Regex("\\s+")

    /** Trims each line and drops the blank gap lines that lyrics use between verses. */
    fun cleanLines(lines: List<String>): List<String> = lines.map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * Adds or removes [index] from the picked lines. Picks stop at [max], and the last pick
     * can't be removed, so a card always has at least one line.
     */
    fun toggleSelection(selected: Set<Int>, index: Int, max: Int = MAX_LINES): Set<Int> = when {
        index in selected -> if (selected.size > 1) selected - index else selected
        selected.size >= max -> selected
        else -> selected + index
    }

    /**
     * Breaks [text] into at most [maxLines] rows no wider than [maxWidth], as measured by
     * [measure]. Words are kept whole when they fit and split by character when they don't.
     * If the text runs past [maxLines], the last row ends with an ellipsis.
     */
    fun wrap(text: String, maxWidth: Float, maxLines: Int, measure: (String) -> Float): List<String> {
        require(maxLines >= 1) { "maxLines must be at least 1" }
        val words = text.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val pieces = words.flatMap { splitWord(it, maxWidth, measure) }
        val rows = ArrayList<String>()
        var current = ""
        for (piece in pieces) {
            val candidate = if (current.isEmpty()) piece else "$current $piece"
            if (measure(candidate) <= maxWidth) {
                current = candidate
                continue
            }
            if (current.isNotEmpty()) {
                rows += current
                if (rows.size == maxLines) return withEndEllipsis(rows, maxWidth, measure)
            }
            current = piece
        }
        if (current.isNotEmpty()) rows += current
        return rows
    }

    /** Height of a block of wrapped lyric groups at [textSize]: rows, plus a gap between lyric lines. */
    fun blockHeight(groups: List<List<String>>, textSize: Float): Float {
        val rows = groups.sumOf { it.size }
        val gaps = max(0, groups.size - 1)
        return rows * textSize * ROW_SPACING + gaps * textSize * GROUP_SPACING
    }

    /**
     * Picks the largest of [sizes] (in descending order) at which every lyric line fits in
     * [maxHeight]. If none fits, the smallest size is used and the lines are cut, with an
     * ellipsis on the last row that is shown.
     */
    fun layoutLyrics(
        lines: List<String>,
        maxWidth: Float,
        maxHeight: Float,
        sizes: List<Float>,
        maxRowsPerLine: Int,
        measure: (text: String, textSize: Float) -> Float,
    ): LyricsLayout {
        require(sizes.isNotEmpty()) { "At least one text size is needed" }
        for (size in sizes) {
            val groups = lines.map { wrap(it, maxWidth, maxRowsPerLine) { text -> measure(text, size) } }
            if (blockHeight(groups, size) <= maxHeight) return LyricsLayout(size, groups)
        }
        val size = sizes.last()
        val measureAt: (String) -> Float = { text -> measure(text, size) }
        val rowHeight = size * ROW_SPACING
        val kept = ArrayList<List<String>>()
        var used = 0f
        var cut = false
        for (group in lines.map { wrap(it, maxWidth, maxRowsPerLine, measureAt) }) {
            if (group.isEmpty()) continue
            val gap = if (kept.isEmpty()) 0f else size * GROUP_SPACING
            val rowsFit = ((maxHeight - used - gap) / rowHeight).toInt()
            if (rowsFit >= group.size) {
                kept += group
                used += gap + group.size * rowHeight
                continue
            }
            if (rowsFit >= 1) kept += group.take(rowsFit)
            cut = true
            break
        }
        if (cut && kept.isNotEmpty()) {
            val last = kept.last()
            kept[kept.lastIndex] = last.dropLast(1) + withEllipsis(last.last(), maxWidth, measureAt)
        }
        return LyricsLayout(size, kept)
    }

    private fun splitWord(word: String, maxWidth: Float, measure: (String) -> Float): List<String> {
        if (measure(word) <= maxWidth) return listOf(word)
        val pieces = ArrayList<String>()
        var start = 0
        while (start < word.length) {
            var end = start + 1
            while (end < word.length && measure(word.substring(start, end + 1)) <= maxWidth) end++
            pieces += word.substring(start, end)
            start = end
        }
        return pieces
    }

    private fun withEndEllipsis(rows: List<String>, maxWidth: Float, measure: (String) -> Float): List<String> {
        val kept = rows.toMutableList()
        kept[kept.lastIndex] = withEllipsis(kept.last(), maxWidth, measure)
        return kept
    }

    private fun withEllipsis(line: String, maxWidth: Float, measure: (String) -> Float): String {
        val base = line.trimEnd()
        var end = base.length
        while (end > 0 && measure(base.substring(0, end).trimEnd() + ELLIPSIS) > maxWidth) end--
        return base.substring(0, end).trimEnd() + ELLIPSIS
    }
}

/** Lyric groups after fitting: one group per picked line, each already wrapped into rows. */
internal data class LyricsLayout(val textSize: Float, val groups: List<List<String>>)

/** Colour maths on ARGB ints, using the WCAG relative luminance and contrast ratio. */
internal object LyricsShareColor {
    fun luminance(argb: Int): Double {
        fun linear(channel: Int): Double {
            val s = channel / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear((argb shr 16) and 0xFF) +
            0.7152 * linear((argb shr 8) and 0xFF) +
            0.0722 * linear(argb and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** Multiplies the red, green and blue channels by [factor], keeping alpha. */
    fun scale(argb: Int, factor: Double): Int {
        fun channel(shift: Int): Int = (((argb shr shift) and 0xFF) * factor).roundToInt().coerceIn(0, 255)
        return (argb and 0xFF000000.toInt()) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    /** Darkens [background] step by step until [text] reaches [minRatio] on it. */
    fun darkenUntilReadable(background: Int, text: Int, minRatio: Double): Int {
        var result = background
        repeat(40) {
            if (contrast(text, result) >= minRatio) return result
            result = scale(result, 0.9)
        }
        return result
    }
}

/** The colours and treatment for one card style, worked out from the cover's colours. */
internal data class LyricsSharePalette(
    val backgroundTop: Int,
    val backgroundBottom: Int,
    val primary: Int,
    val secondary: Int,
    val rule: Int,
    val placeholder: Int,
    /** Draw the cover blurred behind the text, under [scrim]. */
    val blurCover: Boolean,
    val scrim: Int,
) {
    companion object {
        private val WHITE = 0xFFFFFFFF.toInt()
        private val DARK_BACKGROUND = 0xFF0E0D12.toInt()
        private val DARK_SECONDARY = 0xFFBDB8C8.toInt()
        private val LIGHT_BACKGROUND = 0xFFF5F2EC.toInt()
        private val LIGHT_PRIMARY = 0xFF141318.toInt()
        private val LIGHT_SECONDARY = 0xFF4A4654.toInt()
        /** Lighter than white on purpose, so the secondary line stays legible on a dark cover. */
        private val COVER_SECONDARY = 0xFFE4E0EE.toInt()
        private val SCRIM = 0xB3000000.toInt()
        private const val MIN_CONTRAST = 4.5

        /**
         * [coverColours] is the cover's top-half and bottom-half average, or null when there is
         * no cover. Cover styles fall back to the plain dark card without one.
         */
        fun resolve(style: LyricsShareStyle, coverColours: Pair<Int, Int>?): LyricsSharePalette {
            val effective = if (coverColours == null &&
                (style == LyricsShareStyle.CoverGradient || style == LyricsShareStyle.BlurredCover)
            ) {
                LyricsShareStyle.DarkPlain
            } else {
                style
            }
            return when (effective) {
                LyricsShareStyle.DarkPlain -> plain(DARK_BACKGROUND, WHITE, DARK_SECONDARY)
                LyricsShareStyle.LightPlain -> plain(LIGHT_BACKGROUND, LIGHT_PRIMARY, LIGHT_SECONDARY)
                LyricsShareStyle.CoverGradient -> {
                    val (top, bottom) = requireNotNull(coverColours)
                    // Dark cover tints keep white text readable; the secondary colour is the stricter test.
                    fun tint(colour: Int) = LyricsShareColor.darkenUntilReadable(
                        background = LyricsShareColor.scale(colour, 0.6),
                        text = COVER_SECONDARY,
                        minRatio = MIN_CONTRAST,
                    )
                    LyricsSharePalette(
                        backgroundTop = tint(top),
                        backgroundBottom = tint(bottom),
                        primary = WHITE,
                        secondary = COVER_SECONDARY,
                        rule = withAlpha(COVER_SECONDARY, 0x40),
                        placeholder = withAlpha(WHITE, 0x26),
                        blurCover = false,
                        scrim = 0,
                    )
                }
                LyricsShareStyle.BlurredCover -> LyricsSharePalette(
                    backgroundTop = DARK_BACKGROUND,
                    backgroundBottom = DARK_BACKGROUND,
                    primary = WHITE,
                    secondary = COVER_SECONDARY,
                    rule = withAlpha(COVER_SECONDARY, 0x40),
                    placeholder = withAlpha(WHITE, 0x26),
                    blurCover = true,
                    scrim = SCRIM,
                )
            }
        }

        private fun plain(background: Int, primary: Int, secondary: Int) = LyricsSharePalette(
            backgroundTop = background,
            backgroundBottom = background,
            primary = primary,
            secondary = secondary,
            rule = withAlpha(secondary, 0x40),
            placeholder = withAlpha(primary, 0x26),
            blurCover = false,
            scrim = 0,
        )

        private fun withAlpha(colour: Int, alpha: Int): Int = (colour and 0x00FFFFFF) or (alpha shl 24)
    }
}

internal data class LyricsShareCard(
    val title: String,
    val artist: String,
    /** The picked lines, already cleaned and in song order. */
    val lines: List<String>,
    val style: LyricsShareStyle,
    /** The square cover, or null when none could be loaded. */
    val cover: Bitmap?,
)

/** Draws the lyrics card to a 4:5 bitmap. Canvas only, so it can run off the main thread. */
internal object LyricsShareRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1350
    private const val MARGIN = 88f
    private const val COVER_SIZE = 200f
    private const val COVER_RADIUS = 28f
    private const val TITLE_SIZE = 44f
    private const val TITLE_SPACING = 52f
    private const val ARTIST_SIZE = 34f
    private const val ARTIST_SPACING = 42f
    private const val LYRICS_TOP = 400f
    private const val LYRICS_BOTTOM = 1240f
    private const val LYRICS_MAX_ROWS = 4
    private const val BLUR_DIVISOR = 24
    private val LYRIC_SIZES = (84 downTo 40 step 4).map { it.toFloat() }

    fun render(card: LyricsShareCard): Bitmap {
        val palette = LyricsSharePalette.resolve(card.style, card.cover?.let { coverColours(it) })
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawBackground(canvas, palette, card.cover)
        drawCoverArt(canvas, card.cover, palette)
        val textLeft = MARGIN + COVER_SIZE + 40f
        val textWidth = WIDTH - MARGIN - textLeft
        val titlePaint = textPaint(palette.primary, TITLE_SIZE, bold = true)
        val titleRows = LyricsShareText.wrap(card.title, textWidth, 2, fixedSizeMeasurer(titlePaint, TITLE_SIZE))
        val titleBottom = drawRows(canvas, titleRows, textLeft, MARGIN + 8f, TITLE_SIZE, titlePaint, TITLE_SPACING)
        val artistPaint = textPaint(palette.secondary, ARTIST_SIZE, bold = false)
        val artistRows = LyricsShareText.wrap(card.artist, textWidth, 1, fixedSizeMeasurer(artistPaint, ARTIST_SIZE))
        drawRows(canvas, artistRows, textLeft, titleBottom + 10f, ARTIST_SIZE, artistPaint, ARTIST_SPACING)
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.rule
            strokeWidth = 2f
        }
        val ruleY = MARGIN + COVER_SIZE + 48f
        canvas.drawLine(MARGIN, ruleY, WIDTH - MARGIN, ruleY, rulePaint)
        drawLyrics(canvas, card.lines, palette)
        return bitmap
    }

    /** Average colours of the cover's top and bottom halves, used for the gradient and the blur. */
    internal fun coverColours(cover: Bitmap): Pair<Int, Int> {
        val split = cover.height / 2
        val top = Bitmap.createBitmap(cover, 0, 0, cover.width, max(1, split))
        val bottom = Bitmap.createBitmap(cover, 0, split, cover.width, max(1, cover.height - split))
        return averageColour(cover, top) to averageColour(cover, bottom)
    }

    private fun averageColour(source: Bitmap, region: Bitmap): Int {
        val one = Bitmap.createScaledBitmap(region, 1, 1, true)
        val colour = one.getPixel(0, 0)
        one.recycle()
        if (region !== source) region.recycle()
        return colour
    }

    private fun drawBackground(canvas: Canvas, palette: LyricsSharePalette, cover: Bitmap?) {
        val full = RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (palette.blurCover && cover != null) {
            // A tiny copy scaled back up reads as a soft blur without a blur pass.
            val small = Bitmap.createBitmap(WIDTH / BLUR_DIVISOR, HEIGHT / BLUR_DIVISOR, Bitmap.Config.ARGB_8888)
            drawCoverCrop(Canvas(small), cover, RectF(0f, 0f, small.width.toFloat(), small.height.toFloat()), paint)
            canvas.drawBitmap(small, null, full, paint)
            small.recycle()
            canvas.drawRect(full, Paint().apply { color = palette.scrim })
            return
        }
        val gradient = LinearGradient(
            0f,
            0f,
            0f,
            HEIGHT.toFloat(),
            palette.backgroundTop,
            palette.backgroundBottom,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(full, Paint().apply { shader = gradient })
    }

    private fun drawCoverArt(canvas: Canvas, cover: Bitmap?, palette: LyricsSharePalette) {
        val rect = RectF(MARGIN, MARGIN, MARGIN + COVER_SIZE, MARGIN + COVER_SIZE)
        val path = Path().apply { addRoundRect(rect, COVER_RADIUS, COVER_RADIUS, Path.Direction.CW) }
        if (cover != null) {
            canvas.save()
            canvas.clipPath(path)
            drawCoverCrop(canvas, cover, rect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.placeholder })
        }
    }

    private fun drawLyrics(canvas: Canvas, lines: List<String>, palette: LyricsSharePalette) {
        val paint = textPaint(palette.primary, LYRIC_SIZES.first(), bold = true)
        val available = LYRICS_BOTTOM - LYRICS_TOP
        val layout = LyricsShareText.layoutLyrics(
            lines = lines,
            maxWidth = WIDTH - 2 * MARGIN,
            maxHeight = available,
            sizes = LYRIC_SIZES,
            maxRowsPerLine = LYRICS_MAX_ROWS,
            measure = sizedMeasurer(paint),
        )
        val height = LyricsShareText.blockHeight(layout.groups, layout.textSize)
        var y = LYRICS_TOP + (available - height) / 2f
        val spacing = layout.textSize * LyricsShareText.ROW_SPACING
        layout.groups.forEachIndexed { index, group ->
            if (index > 0) y += layout.textSize * LyricsShareText.GROUP_SPACING
            y = drawRows(canvas, group, MARGIN, y, layout.textSize, paint, spacing)
        }
    }

    /** Draws [cover] centre-cropped into [dst], so a non-square cover is never stretched. */
    private fun drawCoverCrop(canvas: Canvas, cover: Bitmap, dst: RectF, paint: Paint) {
        val dstAspect = dst.width() / dst.height()
        val src = if (cover.width.toFloat() / cover.height > dstAspect) {
            val cropWidth = cover.height * dstAspect
            val left = ((cover.width - cropWidth) / 2f).toInt()
            Rect(left, 0, left + cropWidth.toInt(), cover.height)
        } else {
            val cropHeight = cover.width / dstAspect
            val top = ((cover.height - cropHeight) / 2f).toInt()
            Rect(0, top, cover.width, top + cropHeight.toInt())
        }
        canvas.drawBitmap(cover, src, dst, paint)
    }

    /** Draws each row on its own line box, centred vertically in [spacing]. Returns the y below the rows. */
    private fun drawRows(
        canvas: Canvas,
        rows: List<String>,
        x: Float,
        top: Float,
        size: Float,
        paint: Paint,
        spacing: Float,
    ): Float {
        paint.textSize = size
        val metrics = paint.fontMetrics
        var y = top
        for (row in rows) {
            val baseline = y + (spacing - (metrics.descent - metrics.ascent)) / 2f - metrics.ascent
            canvas.drawText(row, x, baseline, paint)
            y += spacing
        }
        return y
    }

    /** Width measure for text that is always drawn at [size]. */
    private fun fixedSizeMeasurer(paint: Paint, size: Float): (String) -> Float = { text ->
        paint.textSize = size
        paint.measureText(text)
    }

    /** Width measure for text whose size changes while the layout searches for a fit. */
    private fun sizedMeasurer(paint: Paint): (text: String, textSize: Float) -> Float = { text, size ->
        paint.textSize = size
        paint.measureText(text)
    }

    private fun textPaint(colour: Int, size: Float, bold: Boolean): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colour
        textSize = size
        typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
    }
}

/** Writes the rendered card into the app's cache, where the FileProvider can hand it out. */
internal object LyricsShareFiles {
    /** Must match the `cache-path` in file_paths.xml that the FileProvider reads. */
    const val DIRECTORY = "lyrics_share"

    fun write(context: Context, bitmap: Bitmap): File {
        val dir = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "lyrics-${System.currentTimeMillis()}.png")
        val saved = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(saved) { "The lyrics card could not be written" }
        return file
    }
}

/** Opens the system share sheet with the PNG card. */
internal fun shareLyricsCardImage(context: Context, file: File, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(chooserTitle, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, chooserTitle)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(chooser)
}

/** Loads the song's cover at a card-sized resolution, or returns null when there is none. */
internal suspend fun loadLyricsShareCover(context: Context, song: Song): Bitmap? = withContext(Dispatchers.IO) {
    val url = runCatching { MusicArtworkResolver.resolve(context, song) }.getOrNull()
        .artworkAt(CARD_COVER_PX) ?: return@withContext null
    val result = runCatching {
        SingletonImageLoader.get(context).execute(
            ImageRequest.Builder(context).data(url).size(CARD_COVER_PX).build(),
        )
    }.getOrNull() as? SuccessResult ?: return@withContext null
    val image = runCatching { result.image.toBitmap() }.getOrNull() ?: return@withContext null
    if (image.config == Bitmap.Config.HARDWARE) {
        runCatching { image.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
    } else {
        image
    }
}

private const val CARD_COVER_PX = 720
