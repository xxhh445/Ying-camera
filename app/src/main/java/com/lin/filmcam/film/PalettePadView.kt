package com.lin.filmcam.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 调色盘二维盘（v1.20.0 建，v1.21.0 改小 + 点阵网格，v1.22.0 再改小 + 磁铁动画）：
 * 复刻 iOS 摄影风格第二代的调色盘。
 *
 * - 纵轴 = 色调（Tone）：往上更亮、影调更平；往下更暗、反差更大。
 * - 横轴 = 色彩（Color）：往左去饱和；往右色彩更深。
 * - 圆点 = 当前色调/色彩位置，手指拖动即改。
 * - 盘面是苹果那种小方块 + 点阵网格（v1.22.0：盘 108dp；v1.40.0 放大到 140dp，圆角 16dp
 *   与预览框一致，底色渐变 + 一层淡淡的点阵）。
 * - 磁铁动画（v1.22.0）：拖小白点时，附近的灰白小点像被磁铁吸住
 *   一样往白点靠（越近吸得越狠，还会变大变亮）；松手后吸力回落，
 *   但点仍微微聚在白点周围。拖的时候吸力最强，整个盘就有了动感。
 *   v1.47.0 加强：吸力半径和位移都加大，被吸的点更大更亮，白点
 *   和被吸的点之间再画一根淡淡的连线，越近越亮，像微微连在一起。
 *   v1.48.0：连线删了，改成水滴——被吸的点拉成一颗水滴，圆头朝外、
 *   尖尾指向白点，越近尾巴越长；点阵半径从 2.0px 提到 1.5dp。
 *
 * 底色是一张程序生成的渐变：横向从灰（左）到暖色饱和（右），
 * 纵向从亮（上）到暗（下），让盘面本身就能读出两个轴的意思。
 * 强度不在盘上（v1.32.0：竖向滑杆，盘左侧，胶囊状）。
 */
class PalettePadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** 色调 −100…+100（+100 = 最上）。 */
    var tone: Float = Palette.DEFAULT_TONE
        set(value) {
            field = value.coerceIn(Palette.TONE_MIN, Palette.TONE_MAX)
            invalidate()
        }

    /** 色彩 −100…+100（+100 = 最右）。 */
    var color: Float = Palette.DEFAULT_COLOR
        set(value) {
            field = value.coerceIn(Palette.COLOR_MIN, Palette.COLOR_MAX)
            invalidate()
        }

    /**
     * 当前风格的默认值（色调/色彩）——盘面上的空心圆标记，告诉用户
     * “这个风格默认在这里”，不是几何中心（比如耀目默认在 (20, 60)，
     * 标准才在 (0, 0)）。由 MainActivity.refreshPaletteUI 按当前风格设。
     * 白点压到默认值上时正好盖住它（白点 5.5dp，标记 3.5dp）。
     */
    var defaultTone: Float = Palette.DEFAULT_TONE
        set(value) {
            val v = value.coerceIn(Palette.TONE_MIN, Palette.TONE_MAX)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var defaultColor: Float = Palette.DEFAULT_COLOR
        set(value) {
            val v = value.coerceIn(Palette.COLOR_MIN, Palette.COLOR_MAX)
            if (field != v) {
                field = v
                invalidate()
            }
        }

    /** 拖动时回调（色调，色彩）。 */
    var onPaletteChanged: ((tone: Float, color: Float) -> Unit)? = null

    /**
     * 盘面底色的基色（v1.33.0 引入，v1.34.0 改成每个风格自己的颜色）：
     * 苹果的盘每切一个风格底色就跟着变，每个风格的盘是它自己的色系。
     * 基色由 MainActivity 按当前风格的 padColor（叠加时再往叠加相机的
     * 影调色靠 35%）算出来，设进来；300ms 渐变由 MainActivity 统一驱动
     * （盘、滑杆、叠加按钮一起渐过去）。
     */
    var baseColor: Int = Color.rgb(255, 138, 61)
        set(value) {
            field = value
            if (width > 0 && height > 0) {
                backgroundBitmap = makeBackground(width, height)
            }
            invalidate()
        }

    // 圆角：16dp，和预览框（preview_corner_radius）一致
    private val cornerRadiusPx = 16f * resources.displayMetrics.density
    private val clipPath = Path()
    private val clipRect = RectF()

    private var backgroundBitmap: Bitmap? = null
    // 白点：白圆 + 细深环 + 下方软影（v1.43.0：半径改 5.5dp，环改 1dp 淡黑，
    // 再加一层软影托底，亮盘暗盘上都看得清边缘）
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val dotShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(70, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    // 点阵网格：苹果盘上的小圆点阵，淡淡的白（被磁铁吸时变大变亮）。
    // v1.43.0：弱化——底色 alpha 110→70、半径 2.5→2.0，不再抢白点的风头。
    // 点阵小圆点：v1.50.0 底色再收淡（alpha 70→50），装饰退后，白点最明确。
    // v1.61.0：再弱化一档（底色 alpha 50→35、吸亮上限 180→135），
    // 网点只作淡淡的底纹，不抢白点和方向字的风头。
    private val gridDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(35, 255, 255, 255)
        style = Paint.Style.FILL
    }
    // 点阵小圆点半径：v1.48.0 从 2.0px 提到 1.5dp（约 3.6px），之前太小了；
    // 被吸时再按 grow 放大（最大 2.2 倍）。
    private val gridDotRadiusPx = 1.5f * resources.displayMetrics.density
    // 默认值标记：空心小圆（半径 3dp，1dp 白边），画在当前风格默认值的位置。
    // v1.50.0：再弱化一档（alpha 160→120、半径 3.5→3dp），和实心白点好区分。
    // v1.61.0：再弱化一档（alpha 120→90），参考标记更弱，白点最清楚。
    private val defaultMarkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    // 方向提示：8sp 白字 + 淡黑影（亮盘暗盘都看得清），画在盘边空隙里。
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255)
        textSize = 8f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
        setShadowLayer(
            2f * resources.displayMetrics.density, 0f, 0f,
            Color.argb(120, 0, 0, 0),
        )
    }

    // ---- 磁铁动画 ----
    // 吸力：拖着时 1.0，静置时 0.55；每帧往目标靠一点（lerp），
    // 靠不到位就继续下一帧，形成平滑的吸合/回落。
    // v1.47.0 加强：影响半径 42→56dp，最大位移 7→11dp，被吸的点
    // 更大更亮；还加过白点到各点的连线（星座连线）。
    // v1.48.0：连线删了，改成水滴——被吸的点拉成一颗水滴，
    // 圆头朝外、尖尾指向白点，离白点越近尾巴拉得越长，像水珠
    // 被吸过去；点阵半径也从 2.0px 提到 1.5dp。
    // v1.50.0：形变收弱一档——最大位移 11→8dp、变大上限 2.2→1.8 倍、
    // 亮度上限 230→200、尾巴 0.6→0.5 倍位移；水滴还在，但不抢白点的风头。
    // v1.61.0：再收弱一档——最大位移 8→6dp、变大上限 1.8→1.5 倍、
    // 亮度上限 200→135、尾巴 0.5→0.4 倍位移；装饰形变更克制。
    private var magnetStrength = 0.55f
    private var magnetTarget = 0.55f
    private var isDragging = false
    private val density = resources.displayMetrics.density
    // 影响半径：白点周围 56dp 内的点会被吸；最大位移 6dp（v1.61.0 从 8dp 收弱）
    private val magnetRadiusPx = 56f * density
    private val magnetMaxPullPx = 6f * density
    // 水滴形变复用的 Path / Rect，避免每帧分配
    private val dropPath = Path()
    private val dropOval = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            backgroundBitmap = makeBackground(w, h)
            clipRect.set(0f, 0f, w.toFloat(), h.toFloat())
            clipPath.reset()
            clipPath.addRoundRect(clipRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 白点位置：x 由色彩定，y 由色调定（色调 +100 在最上）
        val dotX = (color - Palette.COLOR_MIN) / (Palette.COLOR_MAX - Palette.COLOR_MIN) * width
        val dotY = (Palette.TONE_MAX - tone) / (Palette.TONE_MAX - Palette.TONE_MIN) * height

        // 吸力往目标靠一点；没靠拢就约下一帧，动画就顺滑了
        val prevStrength = magnetStrength
        magnetStrength += (magnetTarget - magnetStrength) * 0.25f
        if (kotlin.math.abs(magnetTarget - magnetStrength) > 0.005f ||
            kotlin.math.abs(magnetStrength - prevStrength) > 0.001f) {
            postInvalidateOnAnimation()
        }

        // 底色 + 点阵都裁进 16dp 圆角里（不露出方角）
        canvas.save()
        canvas.clipPath(clipPath)
        val bg = backgroundBitmap
        if (bg != null) {
            canvas.drawBitmap(bg, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)
        }
        // 点阵网格：7×7 个小圆点（苹果盘的样子），避开边缘。
        // 磁铁：离白点越近的点，被往白点方向吸得越狠（平方衰减），
        // 同时变大、变亮，像被磁铁吸住一样。
        // v1.48.0 水滴：被吸的点不再是硬圆圈，而是拉成一颗水滴——
        // 圆头朝外、尖尾指向白点，离白点越近尾巴拉得越长，像水珠
        // 被吸过去；连线已删（1.47.0 的星座连线不要了）。
        val cols = 7
        val rows = 7
        val stepX = width.toFloat() / (cols + 1)
        val stepY = height.toFloat() / (rows + 1)
        for (i in 1..cols) {
            for (j in 1..rows) {
                val gx = i * stepX
                val gy = j * stepY
                val dx = dotX - gx
                val dy = dotY - gy
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < magnetRadiusPx && dist > 0.5f) {
                    // 吸力：越近越强（平方衰减），乘当前吸力强度
                    val falloff = 1f - dist / magnetRadiusPx
                    val pull = magnetMaxPullPx * magnetStrength * falloff * falloff
                    val nx = gx + dx / dist * pull
                    val ny = gy + dy / dist * pull
                    // 水滴：半径跟着变大，尾巴指向白点、长度跟位移走
                    val grow = 1f + 0.5f * magnetStrength * falloff
                    val r = gridDotRadiusPx * grow
                    val tail = pull * 0.4f
                    gridDotPaint.alpha = (35 + 100 * magnetStrength * falloff).roundToInt()
                        .coerceIn(0, 255)
                    drawDrop(canvas, nx, ny, r, tail, atan2(dy, dx))
                } else {
                    gridDotPaint.alpha = 35
                    canvas.drawCircle(gx, gy, gridDotRadiusPx, gridDotPaint)
                }
            }
        }
        // v1.44.0 方向提示：上明亮 / 下深沉 / 左淡雅 / 右浓郁——
        // 小字画在点阵和盘边的空隙里（点阵在 1/8…7/8，提示在 1/12 处），
        // 不挡操作区，拖动时也不消失。低干扰，读一眼就知道两个轴的意思。
        // v1.61.0：提示从 1/16 移到 1/12，离盘边更远一点，不贴边、不裁切。
        drawCenteredText(canvas, "明亮", width / 2f, height / 12f)
        drawCenteredText(canvas, "深沉", width / 2f, height * 11f / 12f)
        drawCenteredText(canvas, "淡雅", width / 12f, height / 2f)
        drawCenteredText(canvas, "浓郁", width * 11f / 12f, height / 2f)
        // v1.44.0 默认值标记：当前风格默认值位置的空心小圆。
        // 白点压到默认值上时正好盖住它（白点在 clip 外画，标记在 clip 内画，
        // 同一个位置，白点更大所以盖得住）。
        val defX =
            (defaultColor - Palette.COLOR_MIN) / (Palette.COLOR_MAX - Palette.COLOR_MIN) * width
        val defY =
            (Palette.TONE_MAX - defaultTone) / (Palette.TONE_MAX - Palette.TONE_MIN) * height
        canvas.drawCircle(defX, defY, 3f * density, defaultMarkerPaint)
        canvas.restore()

        // 边框（16dp 圆角，和预览框一致）
        canvas.drawRoundRect(
            RectF(1f, 1f, width - 1f, height - 1f),
            cornerRadiusPx, cornerRadiusPx, framePaint
        )
        // 白点：软影托底 + 白圆 + 细深环（亮盘暗盘都看得清）
        val r = 5.5f * density
        canvas.drawCircle(dotX, dotY + 1.5f * density, r + 1f * density, dotShadowPaint)
        canvas.drawCircle(dotX, dotY, r, dotPaint)
        canvas.drawCircle(dotX, dotY, r, dotRingPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                magnetTarget = 1f
                updateFromTouch(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // 松手：吸力回落到静置值，点微微聚在白点周围
                isDragging = false
                magnetTarget = 0.55f
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(event: MotionEvent) {
        // 触点换算成色调/色彩（夹在盘内）
        val nx = (event.x / width).coerceIn(0f, 1f)
        val ny = (event.y / height).coerceIn(0f, 1f)
        val newColor = Palette.COLOR_MIN + nx * (Palette.COLOR_MAX - Palette.COLOR_MIN)
        val newTone = Palette.TONE_MAX - ny * (Palette.TONE_MAX - Palette.TONE_MIN)
        tone = newTone
        color = newColor
        onPaletteChanged?.invoke(newTone, newColor)
    }

    /** 方向提示字：按中心点 (cx, cy) 居中画（用 fontMetrics 算基线）。 */
    private fun drawCenteredText(canvas: Canvas, text: String, cx: Float, cy: Float) {
        val fm = hintPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(text, cx, baseline, hintPaint)
    }

    /**
     * 水滴（v1.48.0）：圆头 + 尖尾，尖尾指向 angleRad 方向（白点那边）。
     * 局部坐标 +x 指向白点：圆心在原点、半径 r，尖尾在 (r + tail, 0)；
     * 两条二次贝塞尔从尖尾收到圆的上下两端，背面是半个圆。
     * tail = 0 时退化成圆。复用 dropPath / dropOval，不每帧分配。
     */
    private fun drawDrop(
        canvas: Canvas, cx: Float, cy: Float, r: Float, tail: Float, angleRad: Float,
    ) {
        dropPath.reset()
        dropPath.moveTo(r + tail, 0f)
        dropPath.quadTo(r * 0.6f, -r * 1.05f, 0f, -r)
        dropOval.set(-r, -r, r, r)
        dropPath.arcTo(dropOval, -90f, -180f, false)
        dropPath.quadTo(r * 0.6f, r * 1.05f, r + tail, 0f)
        dropPath.close()
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(Math.toDegrees(angleRad.toDouble()).toFloat())
        canvas.drawPath(dropPath, gridDotPaint)
        canvas.restore()
    }

    /**
     * 生成盘面底色：横向灰→基色饱和，纵向亮→暗。
     * v1.34.0：饱和度下限从 0 抬到 0.30——以前左端是纯灰，基色只在
     * 最右边露一点，换风格时整盘看着都没变；现在左端也带 30% 的
     * 基色，整盘都染上风格的色，两个轴的意思还在（左淡右浓）。
     * 用一张小图逐像素算一次，缓存起来，绘制时放大即可。
     */
    private fun makeBackground(w: Int, h: Int): Bitmap {
        // 128x128 足够，放大后渐变更平滑（v1.43.0 从 64 提到 128，减少色带）
        val bw = 128
        val bh = 128
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(bw * bh)
        // 基色：由 baseColor 定（每个风格自己的颜色；换风格/叠加相机时会变）
        val baseR = Color.red(baseColor).toFloat()
        val baseG = Color.green(baseColor).toFloat()
        val baseB = Color.blue(baseColor).toFloat()
        for (yy in 0 until bh) {
            for (xx in 0 until bw) {
                val nx = xx / (bw - 1f) // 0 左 → 1 右：饱和度 0.30 → 1
                val ny = yy / (bh - 1f) // 0 上 → 1 下：亮度 1 → 0.35
                val brightness = 1f - ny * 0.65f
                val sat = 0.30f + 0.70f * nx
                // 先按饱和度把基色往灰里混（灰 = 三通道均值）
                val gray = (baseR + baseG + baseB) / 3f
                val r = (gray + (baseR - gray) * sat) * brightness
                val g = (gray + (baseG - gray) * sat) * brightness
                val b = (gray + (baseB - gray) * sat) * brightness
                pixels[yy * bw + xx] = Color.rgb(
                    r.roundToInt().coerceIn(0, 255),
                    g.roundToInt().coerceIn(0, 255),
                    b.roundToInt().coerceIn(0, 255),
                )
            }
        }
        bmp.setPixels(pixels, 0, bw, 0, 0, bw, bh)
        return bmp
    }
}
