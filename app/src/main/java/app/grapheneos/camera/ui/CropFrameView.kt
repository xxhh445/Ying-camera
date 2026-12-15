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
 * 原生档是镜头全幅（cropFactor = 1），不画框；裁切档的框 = 全画面的
 * cropFactor（15 Pro 上 35/50/85mm 是主摄裁切，框 = 全画面的 24/35、
 * 24/50、24/85）。
 *
 * 框 = 以取景器中心为中心、宽高各 × cropFactor 的矩形（保持 3:4 比例）。
 * 拍照时 ImageSaver 按同一个 cropFactor 对成片做中心裁切。
 *
 * v1.50.0：减轻视觉重量——框线 2→1.5dp 细线，框圆角 16→8dp（不再像
 * 第二张圆角卡片），九宫格更细更淡（1dp、白 80），框外压暗 40%→30%，
 * 焦段标签 13→11sp；框线向内收半个线宽画（外沿正好贴合真实裁切边界）。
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

    /** 构图框本身（v1.48.0 的设置开关）：开 = 画压暗 + 圆角框线 + 焦段标签。 */
    var showFrame: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 九宫格辅助线（v1.49.0，辅助线开关）：开 = 在成片区域里画三宫格
     * （全幅时满屏，裁切时只在框内）；关 = 不画。 */
    var showGrid: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /**
     * 网格遮罩区（2026-12-12 第二轮点评）：药丸和焦段条在本视图坐标系
     * 里的矩形。网格线本来就画在控件层下面，但控件底衬是半透明的，
     * 线透出来穿过药丸/焦段条看着脏——画网格时把这两块 clip 掉，
     * 线到控件边缘就断。MainActivity 按布局位置算好传进来。
     */
    var gridExclusions: List<RectF> = emptyList()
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

    /** v1.50.0：框本身的圆角——8dp，比取景框 16dp 小一档，不像第二张卡片。 */
    private val frameCornerRadius: Float by lazy {
        8f * resources.displayMetrics.density
    }

    /** v1.50.0：框线宽 1.5dp（细线）。 */
    private val frameStrokePx: Float by lazy {
        1.5f * resources.displayMetrics.density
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

    // 框外压暗：半透明黑（框内画面不受影响；v1.50.0 从 40% 降到 30%，
    // 只适度压暗，不遮环境信息）
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0x4D, 0, 0, 0)
        style = Paint.Style.FILL
    }

    // 框线：暖白，1.5dp 细线（v1.50.0 从 2dp 收细）
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_primary)
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }

    // 框顶焦段标签：暖白等宽字，带黑色描边阴影，压在框线上方；
    // v1.50.0 从 13sp 缩到 11sp，退成辅助信息。
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.film_text_primary)
        textSize = 11f * resources.displayMetrics.density
        typeface = Typeface.MONOSPACE
        setShadowLayer(4f, 0f, 1f, Color.BLACK)
    }

    // 九宫格线：白 1dp，alpha 64（25%）——比外框细、比外框淡，形成层级
    // （v1.50.0 从 110 降到 80；2026-12-12 截图点评再降到 64，
    // 线不再抢画面、也不透过药丸/焦段条的底衬显眼）。
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(64, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }

    private val dimPath = Path()
    private val frameRect = RectF()
    private val frameRoundPath = Path()
    // 框线内收后的矩形（复用）：框线居中描边会向外溢出半个线宽，
    // 把矩形内收半个线宽再画，线外沿正好贴合真实裁切边界。
    private val frameLineRect = RectF()

    /** 在 rect 里画三宫格（两竖两横，三等分），药丸/焦段条区域遮掉不画。 */
    private fun drawGrid(canvas: Canvas, rect: RectF) {
        val x1 = rect.left + rect.width() / 3f
        val x2 = rect.left + rect.width() * 2f / 3f
        val y1 = rect.top + rect.height() / 3f
        val y2 = rect.top + rect.height() * 2f / 3f
        if (gridExclusions.isEmpty()) {
            canvas.drawLine(x1, rect.top, x1, rect.bottom, gridPaint)
            canvas.drawLine(x2, rect.top, x2, rect.bottom, gridPaint)
            canvas.drawLine(rect.left, y1, rect.right, y1, gridPaint)
            canvas.drawLine(rect.left, y2, rect.right, y2, gridPaint)
            return
        }
        canvas.save()
        for (exclusion in gridExclusions) {
            canvas.clipOutRect(exclusion)
        }
        canvas.drawLine(x1, rect.top, x1, rect.bottom, gridPaint)
        canvas.drawLine(x2, rect.top, x2, rect.bottom, gridPaint)
        canvas.drawLine(rect.left, y1, rect.right, y1, gridPaint)
        canvas.drawLine(rect.left, y2, rect.right, y2, gridPaint)
        canvas.restore()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 框和格子都关了就什么都不画
        if (!showFrame && !showGrid) return

        // v1.13：取景框圆角——画布先裁成圆角矩形，框外压暗和框线都不出圆角
        roundRectPath.reset()
        roundRectPath.addRoundRect(
            RectF(0f, 0f, w, h), cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.clipPath(roundRectPath)

        if (cropFactor >= 1f) {
            // 全幅（14/24/120mm）：没有裁切框；九宫格（如果开了）画满整个取景器
            if (showGrid) drawGrid(canvas, RectF(0f, 0f, w, h))
            return
        }

        // 框：中心对齐，宽高各 × cropFactor
        val fw = w * cropFactor
        val fh = h * cropFactor
        frameRect.set((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f)

        if (showFrame) {
            // 框外压暗：整块黑 + 框形镂空（even-odd；镂空和框线一样圆角 8dp）
            dimPath.reset()
            dimPath.addRect(0f, 0f, w, h, Path.Direction.CW)
            dimPath.addRoundRect(frameRect, frameCornerRadius, frameCornerRadius, Path.Direction.CW)
            dimPath.fillType = Path.FillType.EVEN_ODD
            canvas.drawPath(dimPath, dimPaint)

            // 框线（圆角 8dp）：矩形内收半个线宽再画，线外沿正好贴合真实裁切边界
            frameLineRect.set(frameRect)
            frameLineRect.inset(frameStrokePx / 2f, frameStrokePx / 2f)
            canvas.drawRoundRect(frameLineRect, frameCornerRadius, frameCornerRadius, framePaint)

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

        // 九宫格（如果开了）只画在框内，裁到圆角框里；
        // 框关了也画在成片区域里（格子跟的是成片区域，不是框线）。
        if (showGrid) {
            canvas.save()
            frameRoundPath.reset()
            frameRoundPath.addRoundRect(
                frameRect, frameCornerRadius, frameCornerRadius, Path.Direction.CW)
            canvas.clipPath(frameRoundPath)
            drawGrid(canvas, frameRect)
            canvas.restore()
        }
    }
}
