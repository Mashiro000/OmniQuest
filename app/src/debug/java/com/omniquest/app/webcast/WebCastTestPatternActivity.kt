package com.omniquest.app.webcast

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicLong

/**
 * 投屏验收用的确定性测试画面。
 *
 * 画面内容：
 * - 满屏彩色渐变背景 + 100px 网格（提供高频细节，验证编码分辨率与放大）；
 * - 一条按帧号水平移动的竖条，周期性贯穿整屏（提供规律运动，验证相邻帧确实变化）；
 * - 一块每帧翻转的黑白方块（每帧必变，用于逐帧差分断言）；
 * - 左上角大字帧计数与毫秒时间戳（用于端到端延迟比对同一可见事件）。
 *
 * 只用于本地测量，不保存任何用户画面。
 */
class WebCastTestPatternActivity : Activity() {

    private val frameCounter = AtomicLong(0)
    private var startMs = 0L
    private lateinit var pattern: PatternView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startMs = SystemClock.uptimeMillis()
        pattern = PatternView()
        setContentView(pattern)
    }

    override fun onResume() {
        super.onResume()
        pattern.start()
    }

    override fun onPause() {
        pattern.stop()
        super.onPause()
    }

    private inner class PatternView : View(this@WebCastTestPatternActivity), Choreographer.FrameCallback {
        private val background = Paint()
        private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(90, 255, 255, 255)
        }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 64, 96) }
        private val flip = Paint(Paint.ANTI_ALIAS_FLAG)
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 64f
            isFakeBoldText = true
        }
        private val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
        }
        private var running = false
        private var lastFrame = -1L

        fun start() {
            if (running) return
            running = true
            lastFrame = -1L
            Choreographer.getInstance().postFrameCallback(this)
        }

        fun stop() {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            // 只在合成器真正给出新 vsync 时计数，避免把重复回调算成新帧。
            if (frameTimeNanos != lastFrame) {
                lastFrame = frameTimeNanos
                frameCounter.incrementAndGet()
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val frame = frameCounter.get()

            // 背景：横向渐变，细节遍布整幅画面。
            background.shader = android.graphics.LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.rgb(16, 40, 96), Color.rgb(20, 120, 110), Color.rgb(120, 70, 30)),
                null, android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, background)

            // 网格：每 100px 一条线，验证编码尺寸是否保留细节。
            var x = 0f
            while (x <= w) { canvas.drawLine(x, 0f, x, h, grid); x += 100f }
            var y = 0f
            while (y <= h) { canvas.drawLine(0f, y, w, y, grid); y += 100f }

            // 运动竖条：每帧右移 12px，到头回绕，周期性贯穿整屏。
            val barWidth = (w * 0.04f).coerceAtLeast(24f)
            val span = (w - barWidth).coerceAtLeast(1f)
            val barX = ((frame * 12L) % span.toLong()).toFloat()
            canvas.drawRect(barX, 0f, barX + barWidth, h, bar)

            // 逐帧翻转方块：每帧必然与上一帧不同。
            val cell = (h * 0.12f).coerceAtLeast(40f)
            flip.color = if (frame % 2L == 0L) Color.WHITE else Color.BLACK
            canvas.drawRect(w - cell * 2f, h - cell * 2f, w - cell, h - cell, flip)
            flip.color = if (frame % 2L == 0L) Color.BLACK else Color.WHITE
            canvas.drawRect(w - cell, h - cell, w, h, flip)

            // 帧计数与时间戳：端到端延迟比对用的可见事件。
            val elapsed = SystemClock.uptimeMillis() - startMs
            canvas.drawText("F$frame", 40f, 96f, label)
            canvas.drawText("T$elapsed", 40f, 150f, sub)
        }
    }
}
