package app.grapheneos.camera.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import androidx.core.content.ContextCompat
import app.grapheneos.camera.R
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 人脸识别框浮层（v1.62.0 画框；v1.63.0 平滑跟随）。
 *
 * 叠在取景器（PreviewView）上面，给检测到的人脸画圆角框。坐标就是
 * PreviewView 坐标（FaceMeteringAnalyzer 按 FIT_START 换算好传过来），
 * 和 CropFrameView 一样约束在 preview 四边上。
 *
 * 框：品牌橙 2dp 描边，圆角 10dp，不填色、不压暗，只标记位置。
 * 没脸或开关关了 = 空列表，不画东西。
 *
 * v1.63.0 平滑跟随（ML Kit 每帧检测 + 插值平滑，方案 A）：
 * 检测线程只更新“目标框”，显示层每帧（Choreographer，约 16 ms）把
 * “显示框”向目标框做 EMA 插值并重画——检测帧率有多高，框就跟得多紧；
 * 检测不到的间隙里框按指数收敛到上一目标，不会原地跳变。
 * 每张脸按 trackingId 独立平滑（多脸不串框）；ML Kit 忽略 tracking
 * 时 id 为 null，改按中心点最近匹配兜底。
 * 脸丢了先保持 300 ms 再 200 ms 渐隐消失，避免框闪烁。
 */
class FaceBoxView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** 检测到的一张脸：trackingId（ML Kit 跟踪开着时同一张脸多帧同 ID；
     * 被忽略时为 null，显示层按中心点最近匹配）+ 框（PreviewView 坐标）。 */
    data class Target(val id: Int?, val rect: RectF)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = ContextCompat.getColor(context, R.color.film_accent)
    }

    private val cornerRadius = 10f * resources.displayMetrics.density

    /** EMA 时间常数（毫秒）：显示框向目标框收敛的速度。60 ms 时，
     * 60 fps 下每帧 α ≈ 0.24，约 4–5 帧收敛到目标——跟得紧又不抖。 */
    private val smoothTauMs = 60f

    /** 脸丢了之后保持显示多久（毫秒），再开始渐隐。 */
    private val holdMs = 300L

    /** 渐隐时长（毫秒）。 */
    private val fadeMs = 200L

    /** 新目标框中心离显示框中心超过 view 宽的这个比例，就直接贴到目标
     * （避免一张脸消失、另一张脸在远处出现时，框横穿整个屏幕滑过去）。 */
    private val snapFraction = 0.30f

    /** 无 id 的脸做最近匹配时，中心距离超过 view 宽的这个比例就不算同一张脸。 */
    private val matchFraction = 0.25f

    /** 有 id 的目标在 id 对不上时，靠中心点“认领”旧框的阈值（view 宽的比例）。
     * 收得比 matchFraction 紧，避免把旁边另一张脸的框认领过来。 */
    private val adoptFraction = 0.15f

    /** 显示中的一张脸。 */
    private class Shown(
        /** 匹配用的键：trackingId（有就用它），没有就用自增序号。 */
        var key: Any,
        /** 最新目标框。 */
        var target: RectF,
        /** 当前显示框（每帧向 target 收敛）。 */
        var shown: RectF,
        /** 开始渐隐的时间（uptime 毫秒），0 = 还在被检测到。 */
        var fadeStartMs: Long = 0L,
        /** 当前不透明度 0..1。 */
        var alpha: Float = 1f,
    )

    private val shownFaces = mutableListOf<Shown>()
    private var nextKey = 0

    private val choreographer = Choreographer.getInstance()
    private var frameCallbackRunning = false
    private var lastFrameMs = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!frameCallbackRunning) return
            // frameTimeNanos 和 SystemClock.uptimeMillis() 同一个时钟（开机起）
            val nowMs = frameTimeNanos / 1_000_000L
            val dtMs = if (lastFrameMs == 0L) 16L else (nowMs - lastFrameMs).coerceIn(8L, 50L)
            lastFrameMs = nowMs
            // EMA：α = 1 − exp(−dt/τ)，按真实帧间隔换算，帧率波动也不怕
            val a = 1f - exp(-dtMs / smoothTauMs)
            val it = shownFaces.iterator()
            while (it.hasNext()) {
                val f = it.next()
                // 显示框向目标框收敛（四条边各做一次 EMA）
                f.shown.left += (f.target.left - f.shown.left) * a
                f.shown.top += (f.target.top - f.shown.top) * a
                f.shown.right += (f.target.right - f.shown.right) * a
                f.shown.bottom += (f.target.bottom - f.shown.bottom) * a
                // 丢了的脸：保持 300 ms 后 200 ms 渐隐，透明了就移除
                if (f.fadeStartMs > 0L) {
                    val elapsed = nowMs - f.fadeStartMs
                    f.alpha = when {
                        elapsed < holdMs -> 1f
                        elapsed < holdMs + fadeMs ->
                            1f - (elapsed - holdMs).toFloat() / fadeMs
                        else -> 0f
                    }
                    if (f.alpha <= 0f) {
                        it.remove()
                        continue
                    }
                }
            }
            if (shownFaces.isEmpty()) {
                stopFrameCallback()
                return
            }
            invalidate()
            choreographer.postFrameCallback(this)
        }
    }

    private fun startFrameCallback() {
        if (frameCallbackRunning) return
        frameCallbackRunning = true
        lastFrameMs = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopFrameCallback() {
        frameCallbackRunning = false
        lastFrameMs = 0L
        choreographer.removeFrameCallback(frameCallback)
    }

    /**
     * 人脸框目标列表（PreviewView 坐标，主线程调用）。
     * 新目标先匹配到已有的显示框上（trackingId 优先，null 时按中心点最近），
     * 匹配不上的新建（显示框直接落在目标上，不从别处滑过来），
     * 这轮没匹配到的显示框开始渐隐倒计时。
     */
    fun setFaces(targets: List<Target>) {
        val now = SystemClock.uptimeMillis()
        val used = HashSet<Shown>()
        val viewW = max(width.toFloat(), 1f)
        for (t in targets) {
            var match: Shown? = null
            if (t.id != null) {
                // trackingId 优先：同一张脸多帧同 ID
                match = shownFaces.firstOrNull { it.key == t.id && it !in used }
            }
            if (match == null) {
                // 没 id 或 id 对不上：按中心点最近匹配（阈值内才算同一张脸）。
                // v1.63.2：已有 id 的显示框也参与最近匹配——ML Kit 偶尔会给
                // 同一张脸换一个新 ID，之前直接新建一个框，旧框还没淡出时
                // 一个头上就挂两个框。有 id 的目标用更紧的阈值认领旧框，
                // 避免把旁边另一张脸的框认领过来。
                val threshold = if (t.id != null) adoptFraction else matchFraction
                var bestDist = Float.MAX_VALUE
                for (s in shownFaces) {
                    if (s in used) continue
                    val dx = t.rect.centerX() - s.shown.centerX()
                    val dy = t.rect.centerY() - s.shown.centerY()
                    val d = dx * dx + dy * dy
                    if (d < bestDist) {
                        bestDist = d
                        match = s
                    }
                }
                if (bestDist > (viewW * threshold) * (viewW * threshold)) {
                    match = null
                }
            }
            if (match != null) {
                used.add(match)
                match.fadeStartMs = 0L
                match.alpha = 1f
                // 认领成功且目标有新 ID：把键换成新 ID，下次直接按 ID 匹配
                if (t.id != null) match.key = t.id
                // 目标跳得太远（脸换位置/换人）就直接贴过去，别横穿屏幕滑过去
                val dx = t.rect.centerX() - match.shown.centerX()
                val dy = t.rect.centerY() - match.shown.centerY()
                if (dx * dx + dy * dy > (viewW * snapFraction) * (viewW * snapFraction)) {
                    match.shown.set(t.rect)
                }
                match.target.set(t.rect)
            } else {
                // 新脸：显示框直接落在目标上
                val key: Any = t.id ?: ("n${nextKey++}")
                shownFaces.add(Shown(key, RectF(t.rect), RectF(t.rect)))
            }
        }
        // 这轮没匹配到的：开始渐隐倒计时（还在 300 ms 保持期内，
        // 下次检测到又会把它捞回来——检测偶尔丢一两帧时框不闪）
        for (s in shownFaces) {
            if (s !in used && s.fadeStartMs == 0L) {
                s.fadeStartMs = now
            }
        }
        if (shownFaces.isNotEmpty()) startFrameCallback() else stopFrameCallback()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (shownFaces.isEmpty()) return
        for (f in shownFaces) {
            paint.alpha = (255f * f.alpha).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(f.shown, cornerRadius, cornerRadius, paint)
        }
        paint.alpha = 255
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopFrameCallback()
    }
}
