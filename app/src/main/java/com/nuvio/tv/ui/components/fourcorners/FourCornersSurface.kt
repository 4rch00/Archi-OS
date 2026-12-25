package com.nuvio.tv.ui.components.fourcorners

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import android.view.SurfaceView

/** Keep UI loading out of the animation clock. Only posted frames advance the playhead. */
internal class IntroClock(initialSeconds: Float) {
    private var previous = 0L
    var seconds = initialSeconds
        private set

    fun advance(frame: Long): Float {
        if (previous != 0L) {
            // Absorb short stalls, but never jump through a complete phase on resume.
            seconds = (seconds + (frame - previous).coerceIn(0L, 100_000_000L) / 1e9f)
                .coerceAtMost(FourCornersTimeline.DURATION_SECONDS)
        }
        previous = frame
        return seconds
    }
}

/** Ignore an isolated long frame. Once overloaded, simplify only this intro's trails. */
internal class IntroFrameBudget {
    private var slowFrames = 0
    var lighterTrails = false
        private set

    fun record(gapNanos: Long) {
        if (lighterTrails) return
        slowFrames = if (gapNanos > 40_000_000L) slowFrames + 1 else (slowFrames - 1).coerceAtLeast(0)
        lighterTrails = slowFrames >= 2
    }
}

/** Avoid sharing Home's HWUI RenderThread on constrained TVs. Always post via the holder. */
internal fun softwareIntro(api: Int, constrained: Boolean) = api < 26 || constrained

internal fun introBuffer(width: Int, height: Int): Pair<Int, Int> {
    // Software motion only. The full-resolution Compose handoff still draws the final logo.
    val scale = minOf(1f, 768f / width.coerceAtLeast(1), 432f / height.coerceAtLeast(1))
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

internal class FourCornersSurface(
    context: Context,
    private val renderer: FourCornersSplashRenderer,
    initialSeconds: Float,
    private val first: (Long) -> Unit,
    private val finish: (Float) -> Unit,
) : SurfaceView(context), SurfaceHolder.Callback {
    private val main = Handler(Looper.getMainLooper())
    private var worker: Worker? = null
    private var available = false
    private var paused = false

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        if (paused) stop() else if (available) startWorker()
    }
    private val software = softwareIntro(android.os.Build.VERSION.SDK_INT,
        com.nuvio.tv.ui.screens.settings.MemoryBudget.isLowRamTier)
    @Volatile private var posted = initialSeconds

    fun stopAtCurrentFrame(): Float {
        available = false
        holder.removeCallback(this)
        stop()
        return posted
    }
    @Volatile var lastPostNanos = 0L
        private set

    init {
        isFocusable = false
        isClickable = false
        setZOrderMediaOverlay(true)
        if (software) {
            val metrics = resources.displayMetrics
            val (w, h) = introBuffer(metrics.widthPixels, metrics.heightPixels)
            holder.setFixedSize(w, h)
        }
        holder.addCallback(this)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceCreated(holder: SurfaceHolder) {
        available = true
        if (!paused) startWorker()
    }

    private fun startWorker() {
        stop()
        try {
            worker = Worker().also { it.start() }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Intro thread unavailable", e)
            finish(posted)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        available = false
        stop()
    }

    private fun stop() {
        val current = worker ?: return
        worker = null
        current.close()
    }

    private inner class Worker : Choreographer.FrameCallback {
        private val thread = HandlerThread("FourCorners", android.os.Process.THREAD_PRIORITY_DISPLAY)
            .apply { start() }
        private val handler = Handler(thread.looper)
        private lateinit var vsync: Choreographer
        private val clock = IntroClock(posted)
        private val budget = IntroFrameBudget()
        private val lightMotion get() = software || budget.lighterTrails
        @Volatile private var stopped = false
        private var count = 0
        private var startTime = 0L
        private var worst = 0L
        private var worstRender = 0L
        private var worstAtMs = 0L
        private var motionEnd = 0L
        private var maxLock = 0L
        private var maxDraw = 0L
        private var bufferWidth = 0
        private var bufferHeight = 0
        private var maxPost = 0L

        fun start() {
            handler.post {
                if (!stopped) {
                    vsync = Choreographer.getInstance()
                    vsync.postFrameCallback(this)
                }
            }
        }

        fun close() {
            stopped = true
            if (!thread.isAlive) return
            handler.post {
                if (::vsync.isInitialized) vsync.removeFrameCallback(this)
                thread.quitSafely()
            }
        }

        private fun drawFrame(canvas: android.graphics.Canvas, frameTimeNanos: Long) {
            bufferWidth = canvas.width
            bufferHeight = canvas.height
            renderer.draw(canvas, bufferWidth, bufferHeight, clock.advance(frameTimeNanos),
                lighterTrails = lightMotion, cacheBackdrop = software)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (stopped) return
            try {
                // The posted image is already final. Let the display hold it while
                // the four-second clock finishes without repainting identical pixels.
                if (motionEnd != 0L) {
                    if (clock.advance(frameTimeNanos) < FourCornersTimeline.DURATION_SECONDS) {
                        vsync.postFrameCallback(this)
                        return
                    }
                    posted = FourCornersTimeline.DURATION_SECONDS
                    logAndFinish(System.nanoTime())
                    return
                }
                val renderStart = System.nanoTime()
                val canvas = if (!software && android.os.Build.VERSION.SDK_INT >= 26) {
                    holder.lockHardwareCanvas()
                } else {
                    holder.lockCanvas()
                } ?: error("No intro canvas")
                val acquired = System.nanoTime()
                try {
                    if (stopped) return
                    drawFrame(canvas, frameTimeNanos)
                } finally {
                    val drawn = System.nanoTime()
                    holder.unlockCanvasAndPost(canvas)
                    maxLock = maxOf(maxLock, acquired - renderStart)
                    maxDraw = maxOf(maxDraw, drawn - acquired)
                    maxPost = maxOf(maxPost, System.nanoTime() - drawn)
                }
                if (stopped) return
                val now = System.nanoTime()
                worstRender = maxOf(worstRender, now - renderStart)
                posted = clock.seconds
                if (count++ == 0) {
                    startTime = now
                    val origin = now - (posted * 1e9f).toLong()
                    main.post { if (worker === this) first(origin) }
                } else {
                    budget.record(now - lastPostNanos)
                    if (now - lastPostNanos > worst) {
                        worst = now - lastPostNanos
                        worstAtMs = (lastPostNanos - startTime) / 1_000_000
                    }
                }
                lastPostNanos = now
                if (posted >= FourCornersTimeline.FINAL_POSE_SECONDS) motionEnd = now
                if (posted < FourCornersTimeline.DURATION_SECONDS) {
                    vsync.postFrameCallback(this)
                    return
                }
                logAndFinish(now)
            } catch (e: Exception) {
                if (stopped) return
                Log.w(TAG, "Continuing intro in Compose", e)
                notifyFinished()
            }
        }

        private fun logAndFinish(now: Long) {
            Log.i(TAG, "frames=$count durationMs=" + (now - startTime) / 1_000_000 +
                " motionMs=" + (motionEnd - startTime) / 1_000_000 + " worstGapMs=" + worst / 1_000_000 + " lighterTrails=" + lightMotion +
                " worstAtMs=" + worstAtMs + " maxDrawPostMs=" + worstRender / 1_000_000 +
                " lockMs=" + maxLock / 1_000_000 + " drawMs=" + maxDraw / 1_000_000 +
                " postMs=" + maxPost / 1_000_000 + " buffer=" + bufferWidth + "x" + bufferHeight + " path=" + if (software) "cpu" else "holder")
            notifyFinished()
        }

        private fun notifyFinished() {
            val position = posted
            main.post { if (worker === this) finish(position) }
            // The owner closes the worker when the final pose replaces the surface.
        }
    }

    companion object { private const val TAG = "FourCornersSurface" }
}
