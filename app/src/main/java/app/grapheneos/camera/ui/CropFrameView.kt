package app.grapheneos.camera.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import app.grapheneos.camera.R

/**
 * 焦段裁切框浮层：叠在取景器（PreviewView）上面，标出当前焦段的裁切成像区域。
 *
 * 预览始终显示当前镜头的完整视野（不整体放大）；框外半透明压暗，框内就是最终
 * 成像区域。切换焦段档位时只有框的大小变，背景全景不动。
 * 14/24/120mm 是原生镜头全幅（cropFactor = 1），不画框；35/50/85mm 是
 * 主摄裁切，框 = 全画面的 24/35、24/50、24/85。
 *
 * 框 = 以取景器中心为中心、宽高各 × cropFactor 的矩形（保持 3:4 比例）。
 * 拍照时 ImageSaver 按同一个 cropFactor 对成片做中心裁切。
 */
class CropFrameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** 裁切系数：框的宽高各占取景器的比例。1.0 = 全幅（不裁，不画框）。 */
    var cropFactor: Float = 1f
        set(value) {
            val v = value.coerceIn(0f, 1f)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** 当前焦段（mm），画在框顶的小标签里；0 = 不画标签。 */
    var focalLengthMm: Int = 0
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var cropAnimator: ValueAnimator? = null

    /** v1.13：取景框圆角半径（和 PreviewView 的裁剪同值，见 dimens）。 */
    private val cornerRadius: Float by lazy {
        resources.getDimension(R.dimen.preview_corner_radius)
    }

    /** v1.13：圆角裁剪用的路径（复用，避免每次 onDraw 分配）。 */
    private val roundRectPath = Path()

    /**
     * 焦段切换动画（v1.11）：裁切框从当前大小平滑缩放到目标大小（250ms，
     * 减速插值），而不是一下子跳变。快速连点会取消上一次动画、从当前
     * 位置重新开始，不会排队。焦段标签（focalLengthMm）由调用方立即
     * 设置，不参与动画。
     */
    fun animateCropFactor(target: Float) {
        val t = target.coerceIn(0f, 1f)
        cropAnimator?.cancel()
        if (cropFactor == t) {
            invalidate()
            return
        }
        cropAnimator = ValueAnimator.ofFloat(cropFactor, t).apply {
            duration = 250L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                cropFactor = anim.animatedValue as Float
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        cropAnimator?.cancel()
        cropAnimator = null
        super.onDetachedFromWindow()
    }

    // 框外压暗：半透明黑（框内画面不受影响）
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0x66, 0, 0, 0)
        style = Paint.Style.FILL
    }

    // 框线：暖白，2dp
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F5F1E8")
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }

    // 框顶焦段标签：暖白等宽字，带黑色描边阴影，压在框线上方
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F5F1E8")
        textSize = 13f * resources.displayMetrics.density
        typeface = Typeface.MONOSPACE
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    private val dimPath = Path()
    private val frameRect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cropFactor >= 1f) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // v1.13：取景框圆角——画布先裁成圆角矩形，框外压暗和框线都不出圆角
        roundRectPath.reset()
        roundRectPath.addRoundRect(
            RectF(0f, 0f, w, h), cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.clipPath(roundRectPath)

        // 框：中心对齐，宽高各 × cropFactor
        val fw = w * cropFactor
        val fh = h * cropFactor
        frameRect.set((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f)

        // 框外压暗：整块黑 + 框形镂空（even-odd）
        dimPath.reset()
        dimPath.addRect(0f, 0f, w, h, Path.Direction.CW)
        dimPath.addRect(frameRect, Path.Direction.CW)
        dimPath.fillType = Path.FillType.EVEN_ODD
        canvas.drawPath(dimPath, dimPaint)

        // 框线
        canvas.drawRect(frameRect, framePaint)

        // 焦段标签：框顶内侧上方居中
        if (focalLengthMm > 0) {
            val label = "${focalLengthMm}mm"
            val tw = labelPaint.measureText(label)
            canvas.drawText(
                label,
                (w - tw) / 2f,
                frameRect.top + labelPaint.textSize + 6f * resources.displayMetrics.density,
                labelPaint,
            )
        }
    }
}
