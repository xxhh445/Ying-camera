package app.grapheneos.camera.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import app.grapheneos.camera.R
import kotlin.math.abs

/**
 * v1.65.0 开场动画里的调焦滑尺：照着小米开场那个刻度滑尺的样子，
 * 刻度换成咱自己的焦段（24 / 35 / 50 / 85mm）。
 * markerFocal 是当前对准中心标记的焦段，动画把它从 24 推到 85，
 * 刻度跟着横移；离中心最近的那个数字标橙色。
 */
class IntroFocusScaleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 当前对准中心标记的焦段，动画改这个值然后 invalidate()。 */
    var markerFocal: Float = 24f
        set(value) {
            field = value
            invalidate()
        }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_secondary)
        strokeWidth = dp(1f)
        strokeCap = Paint.Cap.ROUND
    }
    private val majorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_primary)
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_primary)
        textSize = dp(14f)
        textAlign = Paint.Align.CENTER
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_accent)
        textSize = dp(14f)
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_primary)
    }

    private val stops = intArrayOf(24, 35, 50, 85)
    private val pxPerMm = dp(8f) // 相邻焦段之间约 90dp

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val markerTop = dp(4f)
        val markerH = dp(14f)
        val tickTop = dp(26f)
        val minorH = dp(10f)
        val majorH = dp(18f)
        val labelY = tickTop + majorH + dp(20f)
        // 小刻度：每 1mm 一根，只画屏幕里的
        for (mm in 24..85) {
            val x = cx + (mm - markerFocal) * pxPerMm
            if (x < -dp(4f) || x > width + dp(4f)) continue
            val isStop = mm in stops
            val h = if (isStop) majorH else minorH
            canvas.drawLine(x, tickTop, x, tickTop + h, if (isStop) majorPaint else tickPaint)
            if (isStop) {
                val lp = if (nearestStop() == mm) activePaint else labelPaint
                canvas.drawText(mm.toString(), x, labelY, lp)
            }
        }
        // 中心标记：顶部小圆角块
        val mw = dp(10f)
        canvas.drawRoundRect(
            cx - mw / 2, markerTop,
            cx + mw / 2, markerTop + markerH,
            dp(3f), dp(3f), markerPaint,
        )
    }

    private fun nearestStop(): Int {
        return stops.minByOrNull { abs(it - markerFocal) } ?: 24
    }
}
