package com.nuvio.tv.ui.components.fourcorners

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.nuvio.tv.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds the palette-tinted wordmark/tagline bitmap from the single type.png source. The
 * right-hand "one" capsule is recolored with the badge() gradient math from themes.js while
 * the white nuvio lettering and tagline pixels are preserved.
 */
fun prepareFourCornersWordmark(context: Context, palette: FourCornersPalette): Bitmap? {
    val decoded = runCatching {
        BitmapFactory.decodeResource(context.resources, R.drawable.nuvio_one_splash_type)
    }.getOrNull() ?: return null
    val left = palette.typeTintLeft
    val right = palette.typeTintRight
    if (left == null || right == null) return decoded

    val output = runCatching { decoded.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull()
        ?: return decoded
    val width = min(output.width, 870)
    val height = min(output.height, 157)
    if (width <= 510 || height <= 0) return output
    val pixels = IntArray(width * height)
    output.getPixels(pixels, 0, width, 0, 0, width, height)
    for (y in 0 until height) {
        val row = y * width
        for (x in 510 until width) {
            val index = row + x
            val pixel = pixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha == 0) continue
            val green = (pixel shr 8) and 0xFF
            val f = ((x - 523f) / 335f).coerceIn(0f, 1f)
            val base = 40f * (1f - f)
            val whiteWeight = ((green - base) / (255f - base)).coerceIn(0f, 1f)
            val nr = Math.round(255f * whiteWeight + (1f - whiteWeight) * (left.r * (1f - f) + right.r * f))
                .coerceIn(0, 255)
            val ng = Math.round(255f * whiteWeight + (1f - whiteWeight) * (left.g * (1f - f) + right.g * f))
                .coerceIn(0, 255)
            val nb = Math.round(255f * whiteWeight + (1f - whiteWeight) * (left.b * (1f - f) + right.b * f))
                .coerceIn(0, 255)
            pixels[index] = (alpha shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
    }
    output.setPixels(pixels, 0, width, 0, 0, width, height)
    return output
}

internal data class FourCornersOutlineGeometry(
    val path: Path,
    val length: Float
)

internal object FourCornersGeometry {
    private fun roundRectPath(
        x: Float, y: Float, w: Float, h: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float
    ): Path = Path().apply {
        addRoundRect(
            RectF(x, y, x + w, y + h),
            floatArrayOf(
                topLeft, topLeft,
                topRight, topRight,
                bottomRight, bottomRight,
                bottomLeft, bottomLeft
            ),
            Path.Direction.CW
        )
    }

    private fun playPath(r: Float): Path = Path().apply {
        moveTo(-r * 0.63f, -r * 0.8f)
        quadTo(-r * 0.63f, -r * 1.22f, -r * 0.25f, -r * 1.01f)
        lineTo(r * 0.94f, -r * 0.25f)
        quadTo(r * 1.32f, 0f, r * 0.94f, r * 0.25f)
        lineTo(-r * 0.25f, r * 1.01f)
        quadTo(-r * 0.63f, r * 1.22f, -r * 0.63f, r * 0.8f)
        close()
    }

    val clapperArmBox: Path = roundRectPath(0f, -20f, 106f, 19f, 5f, 5f, 5f, 5f)
    val clapperBase: Path = roundRectPath(-53f, -12f, 106f, 56f, 3f, 3f, 11f, 11f)
    val clapperTeeth: Path = Path().apply {
        moveTo(22f, -1f); lineTo(34f, -20f)
        moveTo(52f, -1f); lineTo(64f, -20f)
        moveTo(82f, -1f); lineTo(94f, -20f)
    }
    val clapperLine: Path = Path().apply {
        moveTo(-27f, 15f); lineTo(8f, 15f)
    }

    val tvBox: Path = roundRectPath(-61f, -46f, 122f, 80f, 12f, 12f, 12f, 12f)
    val tvStand: Path = Path().apply {
        moveTo(-27f, 51f); lineTo(27f, 51f)
    }

    val playTileBox: Path = roundRectPath(-58f, -42f, 116f, 84f, 21f, 21f, 21f, 21f)
    val playTileTriangle: Path = playPath(21f)

    val musicStems: Path = Path().apply {
        moveTo(-23f, 31f); lineTo(-23f, -34f); lineTo(42f, -49f); lineTo(42f, 17f)
        moveTo(-23f, -16f); lineTo(42f, -31f)
    }
    val noteEllipse: Path = Path().apply {
        addOval(RectF(-19f, -14f, 19f, 14f), Path.Direction.CW)
    }

    val markBlade: Path = Path().apply {
        val outer = 158f
        val inner = 96f
        val edge = -0.6f
        arcTo(RectF(-outer, -outer, outer, outer), 180f, Math.toDegrees((PI / 2.0 + 0.005).toDouble()).toFloat(), true)
        cubicTo(52f, -158f, 81f, -101f, (inner * cos(edge)).toFloat(), (inner * sin(edge)).toFloat())
        arcTo(
            RectF(-inner, -inner, inner, inner),
            Math.toDegrees(edge.toDouble()).toFloat(),
            -90f,
            false
        )
        cubicTo(-101f, -81f, -158f, -52f, -158f, 0f)
        close()
    }

    val markPlay: Path = Path().apply {
        moveTo(-33f, -36f)
        quadTo(-33f, -56f, -15f, -46f)
        lineTo(45f, -11f)
        quadTo(62f, 0f, 45f, 11f)
        lineTo(-15f, 46f)
        quadTo(-33f, 56f, -33f, 36f)
        close()
    }

    /** Pre-builds the static vector/path data off the first animated frame. */
    fun warmUp() {
        wordmarkOutlineGroups.size
        wordmarkOutlineGroups.sumOf { it.size }
    }

    val wordmarkOutlineGroups: Array<List<FourCornersOutlineGeometry>> by lazy {
        Array(FOUR_CORNERS_WORDMARK_OUTLINES.size) { groupIndex ->
            FOUR_CORNERS_WORDMARK_OUTLINES[groupIndex].map { points ->
                val count = points.size / 4
                val path = Path()
                if (count > 0) {
                    val last = (count - 1) * 4
                    path.moveTo(points[last + 2], points[last + 3])
                    for (k in 0 until count) {
                        val i = k * 4
                        path.quadTo(points[i], points[i + 1], points[i + 2], points[i + 3])
                    }
                }
                val measure = PathMeasure()
                measure.setPath(path, false)
                FourCornersOutlineGeometry(path, measure.length)
            }
        }
    }
}

private fun radialGlowMask(rgb: FourCornersRgb): Bitmap {
    val size = 128
    val pixels = IntArray(size * size)
    val mid = 0.45f
    val midAlpha = 0.35f
    for (y in 0 until size) {
        val ny = (y + 0.5f) / size * 2f - 1f
        val row = y * size
        for (x in 0 until size) {
            val nx = (x + 0.5f) / size * 2f - 1f
            val dist = sqrt(nx * nx + ny * ny)
            if (dist >= 1f) continue
            val alpha = if (dist <= mid) {
                1f + (midAlpha - 1f) * (dist / mid)
            } else {
                midAlpha * (1f - (dist - mid) / (1f - mid))
            }
            pixels[row + x] = (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255) shl 24 or
                (rgb.r shl 16) or (rgb.g shl 8) or rgb.b
        }
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/**
 * Native Android canvas renderer for the approved Four Corners startup animation. All paths,
 * arc lengths, shaders and glow masks are built once in the constructor; the per-frame draw
 * only applies the timeline transforms and dynamic trail gradients.
 */
class FourCornersSplashRenderer(
    private val palette: FourCornersPalette,
    private val wordmarkBitmap: Bitmap?
) {
    private val flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG

    private val glowBitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { isAntiAlias = true }
    private val glowDstRect = RectF()
    private val wideGlowMask = radialGlowMask(palette.glowWide)
    private val innerGlowMask = radialGlowMask(palette.glowInner)
    private val markGlowMask = radialGlowMask(palette.markGlow)
    private val glyphGlowMasks = palette.glyphColors.map(::radialGlowMask)
    private val glyphWhiteGlowMask = radialGlowMask(FourCornersRgb(231, 248, 255))
    private val markWhiteGlowMask = radialGlowMask(FourCornersRgb(231, 247, 255))

    private val inkPaints = List(4) { n ->
        Paint(flags).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            shader = LinearGradient(
                -36f, -53f, 34f, 60f,
                intArrayOf(palette.inkStarts[n].opaqueArgb(), palette.inkEnds[n].opaqueArgb()),
                null,
                Shader.TileMode.CLAMP
            )
        }
    }

    private val bladePaints = List(4) { n ->
        val stops = palette.markStops[n]
        Paint(flags).apply {
            style = Paint.Style.FILL
            shader = LinearGradient(
                -146f, -62f, 82f, -128f,
                intArrayOf(stops[0].opaqueArgb(), stops[1].opaqueArgb(), stops[2].opaqueArgb()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }
    private val markPlayPaint = Paint(flags).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val trailPaint = Paint(flags).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dynamicPath = Path()
    private val glyphOrder = intArrayOf(0, 1, 3, 2)
    private val trailSampleX = FloatArray(49)
    private val trailSampleY = FloatArray(49)
    private val trailSinProfile = FloatArray(49) { i ->
        sin(PI * (i / 48f)).toFloat()
    }
    private val trailAngleCos = FloatArray(4) { n ->
        cos(n * PI / 2.0 + 0.7).toFloat()
    }
    private val trailAngleSin = FloatArray(4) { n ->
        sin(n * PI / 2.0 + 0.7).toFloat()
    }

    // Trail gradients are pre-built along a unit vector; each frame only updates the shader's
    // 3x3 local matrix to map unit distance to the current trail start/end points.
    private val openingTrailShaders = palette.glyphColors.map { rgb ->
        LinearGradient(
            0f, 0f, 1f, 0f,
            intArrayOf(rgb.argb(0f), rgb.argb(0.28f), rgb.argb(0f)),
            floatArrayOf(0f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val convergingTrailShaders = palette.glyphColors.map { rgb ->
        LinearGradient(
            0f, 0f, 1f, 0f,
            intArrayOf(rgb.argb(0f), rgb.argb(1f)),
            null,
            Shader.TileMode.CLAMP
        )
    }
    private val trailMatrix = Matrix()
    private val trailMatrixValues = FloatArray(9)

    private fun applyTrailShader(
        shader: Shader,
        startX: Float, startY: Float,
        endX: Float, endY: Float
    ) {
        val dx = endX - startX
        val dy = endY - startY
        trailMatrixValues[0] = dx
        trailMatrixValues[1] = -dy
        trailMatrixValues[2] = startX
        trailMatrixValues[3] = dy
        trailMatrixValues[4] = dx
        trailMatrixValues[5] = startY
        trailMatrixValues[6] = 0f
        trailMatrixValues[7] = 0f
        trailMatrixValues[8] = 1f
        trailMatrix.setValues(trailMatrixValues)
        shader.setLocalMatrix(trailMatrix)
        trailPaint.shader = shader
    }

    private val wordmarkBitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val outlineMainPaint = Paint(flags).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        shader = LinearGradient(
            0f, 0f, 870f, 0f,
            IntArray(4) { palette.traceStops[it].opaqueArgb() },
            floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val outlineGlowPaint = Paint(flags).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val outlineMeasures: Array<List<PathMeasure>> =
        Array(FourCornersGeometry.wordmarkOutlineGroups.size) { group ->
            FourCornersGeometry.wordmarkOutlineGroups[group].map { geometry ->
                PathMeasure().apply { setPath(geometry.path, false) }
            }
        }
    private val outlineSegmentPath = Path()
    private val srcRect = Rect()
    private val dstRect = Rect()
    private val tagSrcRect = Rect()
    private val tagDstRect = RectF()

    private val cuts = intArrayOf(0, 129, 236, 348, 387, 510, 870)

    // The window keeps this layer across frames. Only the inner glow travels with the emblem.
    @Synchronized
    internal fun drawWindowBackground(canvas: Canvas, width: Int, height: Int, opaque: Boolean) {
        if (opaque) canvas.drawColor(palette.background.opaqueArgb())
        canvas.save()
        fitDesign(canvas, width, height)
        drawBackgroundGlows(canvas, -1f)
        canvas.restore()
    }

    // Serialize the rare surface teardown / fallback overlap.
    @Synchronized
    fun draw(
        canvas: Canvas,
        widthPx: Int,
        heightPx: Int,
        timeSeconds: Float,
        drawBackdrop: Boolean = true,
        lighterTrails: Boolean = false,
        cacheBackdrop: Boolean = false,
        separateBackground: Boolean = false,
        separateRing: Boolean = false
    ) {
        val t = timeSeconds.coerceAtLeast(0f)
        canvas.save()
        val settle = FourCornersTimeline.settle(t)
        val cx = 960f - 409f * settle
        // During the slide only the inner glow moves. Blit the opaque base and wide
        // glow from the same reusable bitmap instead of resampling both every frame.
        val sliding = settle > 0f && settle < 1f
        val settled = settle >= 1f
        val cached = if (!separateRing && !separateBackground && cacheBackdrop && drawBackdrop && !canvas.isHardwareAccelerated)
            background(widthPx, heightPx, if (sliding) -1f else cx, settled) else null
        if (cached != null) canvas.drawBitmap(cached, 0f, 0f, null)
        else if (drawBackdrop && !separateBackground) canvas.drawColor(palette.background.opaqueArgb())
        fitDesign(canvas, widthPx, heightPx)
        if (separateBackground) drawInnerGlow(canvas, cx)
        else if (cached == null) drawBackgroundGlows(canvas, cx)
        else if (sliding) drawInnerGlow(canvas, cx)

        if (t < 2.1f) {
            val glowAlpha = FourCornersTimeline.glyphGlowAlpha(t)
            val reduce = FourCornersTimeline.glyphReduce(t)
            val scaleGlyph = 1f - reduce
            val smallGlowAlpha = (1f - FourCornersTimeline.smooth(1.52f, 1.91f, t)).coerceAtLeast(0f)
            val whiteGlowAlpha = (1f - FourCornersTimeline.smooth(1.55f, 1.85f, t)).coerceAtLeast(0f)
            for (n in glyphOrder) {
                val position = FourCornersTimeline.point(n, t)
                drawGlow(canvas, position.x, position.y, 224f, 190f, glyphGlowMasks[n], glowAlpha)
                if (t < 0.89f) {
                    drawOpeningTrails(canvas, n, t, position, lighterTrails)
                }
                if (t > 0.94f) {
                    drawConvergingTrails(canvas, n, t, position, lighterTrails)
                }
                if (scaleGlyph > 0f) {
                    canvas.save()
                    canvas.translate(position.x, position.y)
                    canvas.scale(scaleGlyph, scaleGlyph)
                    drawIcon(canvas, n, t)
                    canvas.restore()
                }
                drawGlow(
                    canvas, position.x, position.y, 68f, 68f,
                    glyphGlowMasks[n], reduce * smallGlowAlpha
                )
                drawGlow(
                    canvas, position.x, position.y, 24f, 24f,
                    glyphWhiteGlowMask, reduce * whiteGlowAlpha
                )
            }
        }

        if (cached == null || !settled) drawEmblem(canvas, cx, t, separateRing)

        if (settle > 0f) {
            drawWordmark(canvas, cx, t, cacheBackdrop && lighterTrails)
        }

        canvas.restore()
    }

    private fun drawEmblem(canvas: Canvas, cx: Float, t: Float, separateRing: Boolean = false) {
        val m = FourCornersTimeline.markAlpha(t)
        val hit = FourCornersTimeline.markHit(t)
        drawGlow(canvas, cx, 540f, 505f, 395f, markGlowMask, 0.35f * hit + 0.17f * m)
        if (m > 0f) {
            val markScale = FourCornersTimeline.markScale(t)
            canvas.save()
            canvas.translate(cx, 540f)
            canvas.scale(markScale, markScale)
            drawMark(canvas, t, m, separateRing)
            canvas.restore()
            drawGlow(canvas, cx, 540f, 96f, 96f, markWhiteGlowMask, 0.52f * hit)
        }
    }

    private var backdrop: Bitmap? = null
    private var backdropCenter = Float.NaN

    private fun background(width: Int, height: Int, center: Float, settled: Boolean): Bitmap? {
        if (width !in 1..960 || height !in 1..540) return null
        var image = backdrop
        if (image == null || image.width != width || image.height != height) {
            image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            image.density = Bitmap.DENSITY_NONE
            backdrop = image
            backdropCenter = Float.NaN
        }
        if (backdropCenter != center) {
            val target = Canvas(image)
            target.drawColor(palette.background.opaqueArgb())
            fitDesign(target, width, height)
            drawBackgroundGlows(target, center)
            // The symbol and its halo stop moving when the slide ends. Flatten once
            // into this same buffer while the letters fill and tagline fades in.
            if (settled) drawEmblem(target, center, FourCornersTimeline.FINAL_POSE_SECONDS)
            backdropCenter = center
        }
        return image
    }

    private fun fitDesign(canvas: Canvas, width: Int, height: Int) {
        val scale = min(width / FourCornersTimeline.DESIGN_WIDTH, height / FourCornersTimeline.DESIGN_HEIGHT)
        val safe = if (scale > 0f) scale else 1f
        canvas.translate((width - FourCornersTimeline.DESIGN_WIDTH * safe) / 2f,
            (height - FourCornersTimeline.DESIGN_HEIGHT * safe) / 2f)
        canvas.scale(safe, safe)
    }

    private fun drawBackgroundGlows(canvas: Canvas, cx: Float) {
        drawGlow(canvas, 990f, 1100f, 1440f, 820f, wideGlowMask, 0.38f)
        if (cx >= 0f) drawInnerGlow(canvas, cx)
    }

    private fun drawInnerGlow(canvas: Canvas, cx: Float) {
        drawGlow(canvas, cx, 530f, 820f, 520f, innerGlowMask, 0.22f)
    }

    private fun drawGlow(
        canvas: Canvas,
        x: Float, y: Float, w: Float, h: Float,
        mask: Bitmap,
        alpha: Float
    ) {
        if (alpha <= 0f || w <= 0f || h <= 0f) return
        glowDstRect.set(x - w, y - h, x + w, y + h)
        glowBitmapPaint.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        canvas.drawBitmap(mask, null, glowDstRect, glowBitmapPaint)
    }

    private fun drawOpeningTrails(
        canvas: Canvas,
        n: Int,
        t: Float,
        position: FourCornersPoint,
        lighterTrails: Boolean
    ) {
        val tail = FourCornersTimeline.flight(n, t - 0.16f)
        val dx = position.x - tail.x
        val dy = position.y - tail.y
        val length = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (length < 4f) return
        val fade = FourCornersTimeline.glyphTrailFade(t)
        if (fade <= 0f) return
        val stride = if (lighterTrails) 2 else 1
        for (k in 0..20 step stride) {
            val p = FourCornersTimeline.flight(n, t - 0.16f + 0.008f * k)
            trailSampleX[k] = p.x
            trailSampleY[k] = p.y
        }
        val offsetX = -dy / length * 22f
        val offsetY = dx / length * 22f
        canvas.save()
        applyTrailShader(openingTrailShaders[n], tail.x, tail.y, position.x, position.y)
        trailPaint.alpha = (min(1f, length / 340f) * fade * 255f).roundToInt()
        for (j in -1..1) {
            trailPaint.strokeWidth = if (j == 0) 6f else 2f
            val ox = j * offsetX
            val oy = j * offsetY
            dynamicPath.rewind()
            for (k in 0..20 step stride) {
                val px = trailSampleX[k] + ox
                val py = trailSampleY[k] + oy
                if (k == 0) dynamicPath.moveTo(px, py) else dynamicPath.lineTo(px, py)
            }
            canvas.drawPath(dynamicPath, trailPaint)
        }
        canvas.restore()
    }

    private fun drawConvergingTrails(
        canvas: Canvas,
        n: Int,
        t: Float,
        position: FourCornersPoint,
        lighterTrails: Boolean
    ) {
        val alphaBase = FourCornersTimeline.convergentTrailAlpha(t)
        if (alphaBase <= 0f) return
        val tail = FourCornersTimeline.point(n, t - 0.38f)
        val endX = position.x + 0.001f
        val endY = position.y
        val tailLength = hypot((endX - tail.x).toDouble(), (endY - tail.y).toDouble())
        val startX = tail.x
        val startY = if (tailLength < 0.001f) tail.y + 0.001f else tail.y
        val cosAngle = trailAngleCos[n]
        val sinAngle = trailAngleSin[n]
        val stride = if (lighterTrails) 4 else 1
        for (i in 0..48 step stride) {
            val u = i / 48f
            val p = FourCornersTimeline.point(n, t - (1f - u) * 0.43f)
            trailSampleX[i] = p.x
            trailSampleY[i] = p.y
        }
        canvas.save()
        applyTrailShader(convergingTrailShaders[n], startX, startY, endX, endY)
        for (j in 0..4 step (if (lighterTrails) 2 else 1)) {
            val alpha = alphaBase * if (j == 2) 0.95f else 0.5f
            if (alpha <= 0f) continue
            trailPaint.alpha = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
            trailPaint.strokeWidth = if (j == 2) 10f else 3f
            val offsetBase = (j - 2) * 18f
            val ox = offsetBase * cosAngle
            val oy = offsetBase * sinAngle
            dynamicPath.rewind()
            for (i in 0..48 step stride) {
                val profile = trailSinProfile[i]
                val px = trailSampleX[i] + ox * profile
                val py = trailSampleY[i] + oy * profile
                if (i == 0) dynamicPath.moveTo(px, py) else dynamicPath.lineTo(px, py)
            }
            canvas.drawPath(dynamicPath, trailPaint)
        }
        canvas.restore()
    }

    private fun drawIcon(canvas: Canvas, n: Int, t: Float) {
        val paint = inkPaints[n]
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.save()
        canvas.scale(1.23f, 1.23f)
        when (n) {
            0 -> {
                canvas.translate(0f, 8f)
                canvas.save()
                canvas.translate(-53f, -23f)
                val rotation = -0.20f - 0.17f * (1f - FourCornersTimeline.smooth(0.12f, 0.56f, t))
                canvas.rotate(Math.toDegrees(rotation.toDouble()).toFloat())
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 7f
                canvas.drawPath(FourCornersGeometry.clapperArmBox, paint)
                canvas.drawPath(FourCornersGeometry.clapperTeeth, paint)
                canvas.restore()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 7f
                canvas.drawPath(FourCornersGeometry.clapperBase, paint)
                canvas.drawPath(FourCornersGeometry.clapperLine, paint)
            }
            1 -> {
                canvas.drawPath(FourCornersGeometry.tvBox, paint)
                for (j in -2..2) {
                    val c = cos((t * 6f + j).toDouble()).toFloat()
                    val h = 4f + (2 - abs(j)) * 6f + 6f * c * c
                    val barX = j * 15f
                    canvas.drawLine(barX, -6f - h, barX, -6f + h, paint)
                }
                paint.strokeWidth = 7f
                canvas.drawPath(FourCornersGeometry.tvStand, paint)
            }
            3 -> {
                canvas.drawPath(FourCornersGeometry.playTileBox, paint)
                paint.style = Paint.Style.FILL
                canvas.drawPath(FourCornersGeometry.playTileTriangle, paint)
            }
            2 -> {
                canvas.translate(4f, 0f)
                paint.strokeWidth = 8f
                paint.style = Paint.Style.STROKE
                canvas.drawPath(FourCornersGeometry.musicStems, paint)
                paint.style = Paint.Style.FILL
                for (j in 0..1) {
                    canvas.save()
                    canvas.translate(-38f + 65f * j, 34f - 14f * j)
                    canvas.rotate(Math.toDegrees(-0.35).toFloat())
                    canvas.drawPath(FourCornersGeometry.noteEllipse, paint)
                    canvas.restore()
                }
            }
        }
        canvas.restore()
        paint.style = Paint.Style.STROKE
        paint.alpha = 255
    }

    // Only these four blades move during the loading hold.
    @Synchronized
    fun drawLoadingRing(canvas: Canvas, width: Int, height: Int) {
        val t = FourCornersTimeline.DURATION_SECONDS
        canvas.save()
        fitDesign(canvas, width, height)
        canvas.translate(FourCornersTimeline.markCenterX(t), FourCornersTimeline.markCenterY())
        val scale = FourCornersTimeline.markScale(t)
        canvas.scale(scale, scale)
        drawBlades(canvas, t, 255)
        canvas.restore()
    }

    private fun drawBlades(canvas: Canvas, t: Float, alphaInt: Int) {
        val rotation = FourCornersTimeline.markRotation(t)
        val split = FourCornersTimeline.markSplit(t)
        canvas.save()
        canvas.rotate(Math.toDegrees(rotation.toDouble()).toFloat())
        for (n in 0..3) {
            canvas.save()
            canvas.rotate(n * 90f)
            canvas.translate(-split, -split)
            bladePaints[n].alpha = alphaInt
            canvas.drawPath(FourCornersGeometry.markBlade, bladePaints[n])
            canvas.restore()
        }
        canvas.restore()
    }

    private fun drawMark(canvas: Canvas, t: Float, alpha: Float, separateRing: Boolean) {
        val alphaInt = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        if (!separateRing) drawBlades(canvas, t, alphaInt)
        val play = FourCornersTimeline.markPlay(t)
        if (play > 0f) {
            canvas.save()
            canvas.scale(play, play)
            markPlayPaint.alpha = alphaInt
            canvas.drawPath(FourCornersGeometry.markPlay, markPlayPaint)
            canvas.restore()
        }
    }

    private fun drawWordmark(canvas: Canvas, cx: Float, t: Float, compactHalo: Boolean) {
        val bitmap = wordmarkBitmap ?: return
        canvas.save()
        canvas.translate(cx + 165f, 439f)
        canvas.scale(818f / 870f, 148f / 157f)
        val groups = FourCornersGeometry.wordmarkOutlineGroups
        for (i in 0..5) {
            val a = cuts[i]
            val w = cuts[i + 1] - a
            val progress = FourCornersTimeline.wordmarkTraceProgress(i, t)
            val fill = FourCornersTimeline.wordmarkFill(i, t)
            if (progress > 0f && fill < 1f) {
                val strokeAlpha = (1f - fill) * 0.99f
                val groupIndices = i..(if (i == 5) 6 else i)
                outlineGlowPaint.color = palette.traceShadows[i].opaqueArgb()
                for (groupIndex in groupIndices) {
                    val geometries = groups[groupIndex]
                    val measures = outlineMeasures[groupIndex]
                    for (pathIndex in geometries.indices) {
                        val geometry = geometries[pathIndex]
                        if (geometry.length <= 0f) continue
                        // Once a contour is complete its original path is already available.
                        val stroke = if (progress >= 1f) geometry.path else {
                            val end = progress * geometry.length
                            outlineSegmentPath.rewind()
                            if (!measures[pathIndex].getSegment(0f, end, outlineSegmentPath, true)) continue
                            outlineSegmentPath
                        }
                        if (!compactHalo) {
                            outlineGlowPaint.strokeWidth = 14f
                            outlineGlowPaint.alpha = (strokeAlpha * 0.16f * 255f).roundToInt()
                            canvas.drawPath(stroke, outlineGlowPaint)
                        }
                        outlineGlowPaint.strokeWidth = if (compactHalo) 10f else 8.5f
                        outlineGlowPaint.alpha = (strokeAlpha * (if (compactHalo) 0.42f else 0.32f) * 255f).roundToInt()
                        canvas.drawPath(stroke, outlineGlowPaint)
                        outlineMainPaint.alpha = (strokeAlpha * 255f).roundToInt()
                        canvas.drawPath(stroke, outlineMainPaint)
                    }
                }
            }
            if (fill > 0f) {
                srcRect.set(a, 0, a + w, 157)
                dstRect.set(a, 0, a + w, 157)
                wordmarkBitmapPaint.alpha = (fill.coerceIn(0f, 1f) * 255f).roundToInt()
                canvas.drawBitmap(bitmap, srcRect, dstRect, wordmarkBitmapPaint)
            }
        }
        canvas.restore()

        val tag = FourCornersTimeline.taglineAlpha(t)
        if (tag > 0f) {
            tagSrcRect.set(0, 158, 870, 234)
            val top = 593f + 22f * (1f - tag)
            tagDstRect.set(742f, top, 742f + 766f, top + 67f)
            wordmarkBitmapPaint.alpha = (tag.coerceIn(0f, 1f) * 255f).roundToInt()
            canvas.drawBitmap(bitmap, tagSrcRect, tagDstRect, wordmarkBitmapPaint)
        }
    }
}
