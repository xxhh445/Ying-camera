package com.lin.filmcam.film

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import app.grapheneos.camera.R
import kotlin.math.roundToInt

/**
 * 竖向强度滑杆（v1.32.0 建，v1.33.0 做精致，v1.43.0 再收细）：
 * 放在调色盘左侧，和盘一样高（v1.43.0 起 150dp）。
 *
 * v1.43.0：轨道收细——28dp 粗胶囊改成 8dp 细槽（深色 #292A2D + #343538
 * 细边，不再抢盘的视觉中心）；白点 13dp→10dp，阴影和圆环跟着收；
 * 填充仍是橙色渐变，跟着盘底色走（accentColor）。
 * 往上拖 = 强度变大（100 满），往下拖 = 变小（0 = 盘不起作用）。
 *
 * 视图 72dp 宽（v1.43.0 从 60dp 加宽，和加了图标的叠加按钮差不多宽，
 * 调色盘左右两边间隙才对称），轨道 8dp 居中（两边留足给白点的阴影，
 * 不然阴影会被视图边缘裁掉）。触摸只用 Y 轴算强度，视图加宽不影响。
 */
class VerticalIntensitySliderView @JvmOverloads constructor(
    context: android.content.Context,
    attrs: android.util.AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** 强度 0…100（0 = 盘不起作用）。 */
    var intensity: Float = Palette.DEFAULT_INTENSITY
        set(value) {
            field = value.coerceIn(Palette.INTENSITY_MIN, Palette.INTENSITY_MAX)
            invalidate()
        }

    /** 拖动时回调（强度）。 */
    var onIntensityChanged: ((intensity: Float) -> Unit)? = null

    /**
     * 填充的强调色（v1.34.0）：跟着调色盘底色走（默认琥珀 #FF8A3D，
     * 和盘的默认底色一样）。改了就重建填充渐变。
     */
    var accentColor: Int = context.getColor(R.color.film_accent)
        set(value) {
            field = value
            rebuildFillGradient()
            invalidate()
        }

    private val density = resources.displayMetrics.density
    // 轨道 6dp 宽（v1.61.0 从 8dp 再收细），居中；视图 72dp 宽
    private val trackWidthPx = 6f * density
    private val clipPath = Path()
    private val clipRect = RectF()
    // 填充渐变：下亮（#FFB020）上深（#FF7A00），按整根轨道的高度定，
    // 这样填充到哪一格，那一格的颜色都是对的，不会随填充高度变色
    private var fillGradient: LinearGradient? = null

    // 轨道：深色细槽 + 细边（v1.43.0：浅色粗胶囊改成深色细槽，不抢盘的风头）
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#292A2D")
        style = Paint.Style.FILL
    }
    private val trackEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#343538")
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    // 填充：橙色渐变（shader 在 onSizeChanged 里按高度生成）
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    // 白点软阴影：两层淡影，越外越淡，往下偏一点（参考图里白点下方的软影）
    private val shadowPaint1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(25, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val shadowPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(45, 0, 0, 0)
        style = Paint.Style.FILL
    }
    // 白点：白圆 + 细灰环 + 浅灰小圆（参考图里带圈的白点）
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D0D0D0")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val thumbInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EFEFEF")
        style = Paint.Style.FILL
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            // 轨道居中：左右各留 (72-6)/2 = 33dp
            val left = (w - trackWidthPx) / 2f
            val right = left + trackWidthPx
            clipRect.set(left, 0f, right, h.toFloat())
            clipPath.reset()
            clipPath.addRoundRect(clipRect, trackWidthPx / 2f, trackWidthPx / 2f, Path.Direction.CW)
            rebuildFillGradient()
        }
    }

    /** 重建填充渐变：亮端 = 强调色往白靠 30%，深端 = 强调色往黑靠 15%
     *（下亮上深，按整根轨道的高度定，填充到哪一格，那一格的颜色都对）。 */
    private fun rebuildFillGradient() {
        val h = height.toFloat()
        if (h <= 0f) return
        val light = lerpColor(accentColor, Color.WHITE, 0.30f)
        val deep = lerpColor(accentColor, Color.BLACK, 0.15f)
        fillGradient = LinearGradient(
            0f, h, 0f, 0f, light, deep, Shader.TileMode.CLAMP,
        )
        fillPaint.shader = fillGradient
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).roundToInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).roundToInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).roundToInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val trackLeft = (w - trackWidthPx) / 2f
        val trackRight = trackLeft + trackWidthPx
        val radius = trackWidthPx / 2f
        // 轨道：浅色凹槽胶囊 + 细边
        canvas.drawRoundRect(RectF(trackLeft, 0f, trackRight, h), radius, radius, trackPaint)
        canvas.drawRoundRect(RectF(trackLeft, 0f, trackRight, h), radius, radius, trackEdgePaint)
        // 填充：从下往上灌到强度位置，裁进胶囊里（上下两头不露方角）
        val frac = (intensity / Palette.INTENSITY_MAX).coerceIn(0f, 1f)
        if (frac > 0f) {
            val fillTop = h * (1f - frac)
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawRect(trackLeft, fillTop, trackRight, h, fillPaint)
            canvas.restore()
        }
        // 白点：强度位置（顶 = 100，底 = 0），v1.61.0 从 8dp 收到 7dp，
        // 和盘上 5.5dp 白点协调，不抢盘的风头；触控仍用整根滑杆的 Y 轴。
        val thumbR = 7f * density
        val thumbY = (h * (1f - frac)).coerceIn(thumbR, h - thumbR)
        val cx = w / 2f
        // 软阴影：两层淡影往下偏（越外越淡）
        canvas.drawCircle(cx, thumbY + 2f * density, thumbR + 4f * density, shadowPaint1)
        canvas.drawCircle(cx, thumbY + 1f * density, thumbR + 2f * density, shadowPaint2)
        // 白圆 + 细灰环 + 浅灰小圆
        canvas.drawCircle(cx, thumbY, thumbR, thumbPaint)
        canvas.drawCircle(cx, thumbY, thumbR - 0.75f * density, thumbRingPaint)
        canvas.drawCircle(cx, thumbY, thumbR * 0.45f, thumbInnerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(event: MotionEvent) {
        // 触点换算成强度：顶 = 100，底 = 0
        val ny = (event.y / height).coerceIn(0f, 1f)
        val newIntensity = (1f - ny) * Palette.INTENSITY_MAX
        intensity = newIntensity
        onIntensityChanged?.invoke(newIntensity)
    }
}
