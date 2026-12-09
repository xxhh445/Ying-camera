package com.lin.filmcam.film

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * AI 分析过程的波动效果（盖在刚拍的照片上，全屏）：
 * 4 团彩色光晕（粉/紫/青/橙）在照片上缓慢漂移 + 一道亮带从上往下扫。
 * 光晕和亮带都是预渲染的位图，动画只改位置，不每帧新建渐变；
 * 一个 ValueAnimator 驱动 phase，onDraw 里不分配对象，60fps 不卡。
 * 从窗口 detach 时自动停动画。
 */
class AiAnalyzingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 一团光晕：颜色、基准位置（画面比例）、漂移幅度（画面比例）、
     * 速度（每 6 秒周期数）、相位偏移、大小（画面宽的比例）。 */
    private data class Blob(
        val color: Int,
        val baseX: Float,
        val baseY: Float,
        val ampX: Float,
        val ampY: Float,
        val speed: Float,
        val phase: Float,
        val size: Float,
    )

    private val blobs = listOf(
        Blob(0xFFFF5E8A.toInt(), 0.25f, 0.30f, 0.22f, 0.18f, 0.55f, 0.00f, 0.62f),
        Blob(0xFF8A5CFF.toInt(), 0.75f, 0.25f, 0.20f, 0.22f, 0.70f, 0.35f, 0.58f),
        Blob(0xFF38D6FF.toInt(), 0.70f, 0.72f, 0.24f, 0.16f, 0.45f, 0.60f, 0.60f),
        Blob(0xFFFF9A3D.toInt(), 0.28f, 0.70f, 0.18f, 0.20f, 0.62f, 0.85f, 0.52f),
    )

    /** 光晕位图（256px 径向渐变：中心实色 → 边缘透明），init 时一次画好。 */
    private val blobBitmaps: List<Bitmap> = blobs.map { makeGlowBitmap(it.color) }

    /** 亮带位图（宽 = 视图宽，高约 140dp：透明 → 白 0.28 → 透明），
     * onSizeChanged 里按实际宽高画一次。 */
    private var bandBitmap: Bitmap? = null
    private var bandH = 0

    private var phase = 0f
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    /** onDraw 里复用的对象（不每帧分配）。 */
    private val dstRect = RectF()
    private val blobPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 75 }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bandBitmap?.recycle()
        bandBitmap = null
        if (w <= 0 || h <= 0) return
        bandH = (140f * resources.displayMetrics.density).toInt()
        val band = Bitmap.createBitmap(w, bandH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(band)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, bandH.toFloat(),
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(70, 255, 255, 255),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), bandH.toFloat(), paint)
        bandBitmap = band
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        // 4 团光晕：沿各自的椭圆轨迹缓慢漂移，大小轻微呼吸。
        for (i in blobs.indices) {
            val blob = blobs[i]
            val t = 2.0 * PI * (phase * blob.speed + blob.phase)
            val cx = (blob.baseX + blob.ampX * sin(t).toFloat()) * w
            val cy = (blob.baseY + blob.ampY * cos(t * 0.9).toFloat()) * h
            val d = blob.size * w * (1f + 0.12f * sin(t * 1.7).toFloat())
            dstRect.set(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f)
            canvas.drawBitmap(blobBitmaps[i], null, dstRect, blobPaint)
        }
        // 亮带：约 3.5 秒从上往下扫一遍，循环。
        bandBitmap?.let { band ->
            val bp = (phase * 6f / 3.5f) % 1f
            val bandY = -bandH + bp * (height + 2 * bandH)
            canvas.drawBitmap(band, 0f, bandY, null)
        }
    }

    /** 256px 径向渐变光晕：中心实色，边缘同色透明。 */
    private fun makeGlowBitmap(color: Int): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            shader = RadialGradient(
                size / 2f, size / 2f, size / 2f,
                intArrayOf(color, color and 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        return bmp
    }
}
