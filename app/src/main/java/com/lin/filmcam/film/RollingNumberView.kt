package com.lin.filmcam.film

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import app.grapheneos.camera.R
import kotlin.math.roundToInt

/**
 * 滚动数字（v1.35.0）：调色盘数值行里的三个数字（色调/色彩/强度）。
 *
 * 数值变化时不直接跳变，而是像翻牌一样上下滚动：变大往上滚，变小往下滚，
 * 150ms 滑过去，带一点减速。拖盘/拖滑杆/切风格时数值每帧都在变——
 * 动画还在跑、方向没变时，只换滑进来的那张的数字，动画不停，
 * 数字就连续地滚，不会每帧重开抖起来；方向反了就直接落到新值
 * （反向瞬间几乎看不出来，比半路掉头顺）。
 *
 * 两张 TextView 轮着用（正面那张显示当前值，背面那张滑进来），
 * 每张固定 4 个字符宽（等宽字体），数值从 0 变到 −100 行宽也不会抖。
 */
class RollingNumberView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private var front: TextView = makeDigitView().also { addView(it) }
    private var back: TextView = makeDigitView().also {
        it.visibility = View.INVISIBLE
        addView(it)
    }

    private var currentValue: Int = 0
    private var initialized = false
    private var direction = 0 // 1 = 变大往上滚，−1 = 变小往下滚
    private var rollAnimator: ValueAnimator? = null
    private var rollCancelled = false

    private fun makeDigitView(): TextView =
        TextView(context).apply {
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER,
            )
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(context.getColor(R.color.film_text_primary))
            // v1.61.0：数字是主信息，alpha 0.7→1.0，和标签（次级灰）拉开层级。
            alpha = 1f
            gravity = Gravity.CENTER
            // 单行：数值（-100…100）永远一行，绝不换行（1.48.0 实机 bug：
            // 色彩 -100 时“0”掉到第二行，和下一行错开）。
            // 固定 4 个字符宽：直接量最长文本“-100”的宽度（不要用
            // measureText("0")×4——有字体里“-”比“0”宽一点，4×"0"
            // 会比“-100”窄一点点，正好在三位数时挤出换行）。
            // 也不要用 minEms——minEms 按 em（=字号）算，14sp 下 4em 是 56dp，
            // 比 4 个等宽字符（约 34dp）宽得多；数值行被撑到约 194dp，
            // 超出盘宽、伸进左侧强度列，和“强度 100”重叠（1.44.0 实机 bug）。
            isSingleLine = true
            minWidth = paint.measureText("-100").roundToInt()
            text = "0"
        }

    /**
     * 设数值：变了才滚；没变直接返回。
     * v1.44.0：animate = false 时不滚动，直接贴当前值——拖盘/拖滑杆
     * 每动一下都调这里，150ms 的滚动排队会让数字落后于手指；
     * 切风格时仍用默认的滚动（animate = true），看着顺。
     */
    fun setNumber(value: Int, animate: Boolean = true) {
        if (initialized && value == currentValue) return
        val dir = if (!initialized) 0 else if (value > currentValue) 1 else -1
        currentValue = value
        if (!initialized) {
            initialized = true
            front.text = value.toString()
            return
        }
        // 还没量好尺寸（启动时 refreshPaletteUI 先跑）就直接写，不滚
        if (height == 0) {
            front.text = value.toString()
            return
        }
        if (!animate) {
            // 直接贴数：取消正在跑的滚动，两张都归位，前面的显示新值。
            rollCancelled = true
            rollAnimator?.cancel()
            rollCancelled = false
            front.text = value.toString()
            front.translationY = 0f
            back.visibility = View.INVISIBLE
            back.translationY = 0f
            return
        }
        if (rollAnimator?.isRunning == true) {
            if (dir == direction) {
                // 还在往同一个方向滚：只换滑进来的那张的数字，动画不停
                back.text = value.toString()
                return
            }
            // 方向反了：取消动画，直接落到新值
            rollCancelled = true
            rollAnimator?.cancel()
            front.text = value.toString()
            front.translationY = 0f
            back.visibility = View.INVISIBLE
            back.translationY = 0f
            return
        }
        // 新开一次滚动：背面那张从方向那边滑进来，正面那张往反方向滑出去
        direction = dir
        back.text = value.toString()
        back.visibility = View.VISIBLE
        val h = height.toFloat()
        back.translationY = (if (dir > 0) h else -h)
        front.translationY = 0f
        rollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 150
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                back.translationY = (if (dir > 0) h else -h) * (1f - f)
                front.translationY = (if (dir > 0) -h else h) * f
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (rollCancelled) {
                        rollCancelled = false
                        return
                    }
                    // 滑进来的那张变成正面
                    val tmp = front
                    front = back
                    back = tmp
                    front.translationY = 0f
                    back.visibility = View.INVISIBLE
                    back.translationY = 0f
                }
            })
            start()
        }
    }
}
