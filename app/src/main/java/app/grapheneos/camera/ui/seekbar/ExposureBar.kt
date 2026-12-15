package app.grapheneos.camera.ui.seekbar

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.camera.core.ExposureState
import androidx.transition.Fade
import androidx.transition.Transition
import androidx.transition.TransitionManager
import app.grapheneos.camera.R
import app.grapheneos.camera.ui.activities.MainActivity
import kotlin.math.roundToInt

/**
 * 曝光补偿条（底包原生相机带的）。
 * v1.42.0：改成横向——原来是竖条（靠 onMeasure/onDraw 里宽高对调 +
 * 画布旋转 -90° 硬转出来的），现在直接用 SeekBar 原生的横向行为，
 * 触摸按 X 轴算曝光值；面板也从屏幕左侧搬到取景框内焦段条上方。
 * 点取景器对焦时出现（MainActivity 点对焦里调 showPanel），
 * 2 秒没人动就自己淡出。
 *
 * v1.44.0：和胶片模式曝光入口统一成同一状态——不再读硬件曝光补偿
 * （CameraX 的 setExposureCompensationIndex），改成读/写
 * filmController.exposureEv（后期曝光，-2..+2 EV，1/3 步进，和
 * 参数行曝光滑杆同一套值）。范围固定 0..12（progress 6 = 0 EV）。
 * 面板上还显示当前 EV 值（MainActivity.refreshExposureBar 负责写
 * exposure_value_text），轨道中间画一条 0 EV 参考刻度。
 * 拖动期间不自动消失——DOWN/MOVE 取消隐藏倒计时，松手（UP/CANCEL）
 * 后才开始 2 秒倒计时。
 */
class ExposureBar : AppCompatSeekBar {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?, defStyle: Int) : super(
        context,
        attrs,
        defStyle
    )

    companion object {
        private const val PANEL_VISIBILITY_DURATION = 2000L
        // 固定范围：progress 0..12 ↔ EV -2..+2（1/3 步进），和参数行曝光滑杆一致。
        private const val MIN_PROGRESS = 0
        private const val MAX_PROGRESS = 12
        private const val ZERO_PROGRESS = 6 // progress 6 = 0 EV
    }

    private val closePanelHandler: Handler = Handler(Looper.getMainLooper())

    private val closePanelRunnable = Runnable {
        hidePanel()
    }

    private lateinit var mainActivity: MainActivity

    /** 0 EV 参考刻度：白色竖线，轨道上下各伸 6dp。 */
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        alpha = 180 // 约 0.7
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private var tickStrokePx = 0f
    private var tickHalfHeightPx = 0f

    init {
        // v1.44.0：范围固定，不再跟着硬件曝光状态变。
        min = MIN_PROGRESS
        max = MAX_PROGRESS
    }

    fun setMainActivity(mainActivity: MainActivity) {
        this.mainActivity = mainActivity
    }

    /** 把滑条位置同步到给定的 EV（-2..+2）。 */
    fun setExposureEv(ev: Float) {
        progress = ((ev * 3f) + ZERO_PROGRESS).roundToInt().coerceIn(min, max)
    }

    /**
     * 相机重绑时由 CamConfig 调用。v1.44.0 起不再用硬件曝光状态定范围——
     * 曝光条和参数行共用 filmController.exposureEv，这里只同步一次滑条位置。
     */
    @Suppress("UNUSED_PARAMETER")
    fun setExposureConfig(exposureState: ExposureState) {
        if (::mainActivity.isInitialized) {
            runCatching { setExposureEv(mainActivity.filmController.exposureEv) }
        }
    }

    fun showPanel() {
        togglePanel(View.VISIBLE)
        closePanelHandler.removeCallbacks(closePanelRunnable)
        closePanelHandler.postDelayed(closePanelRunnable, PANEL_VISIBILITY_DURATION)
    }

    fun hidePanel() {
        togglePanel(View.GONE)
    }

    private fun togglePanel(visibility: Int) {
        val transition: Transition = Fade()
        if (visibility == View.GONE) {
            transition.duration = 300
        } else {
            transition.duration = 0
        }
        transition.addTarget(R.id.exposure_bar)

        TransitionManager.beginDelayedTransition(
            mainActivity.window.decorView.rootView as ViewGroup, transition
        )

        mainActivity.exposureBarPanel.visibility = visibility
    }

    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)

    /** 0 EV 刻度画在轨道下面（super.onDraw 画轨道和 thumb）——thumb 压在
     *  0 EV 上时正好盖住它，thumb 移开时刻度露出来。 */
    override fun onDraw(canvas: Canvas) {
        if (tickStrokePx == 0f) {
            val d = resources.displayMetrics.density
            tickStrokePx = 1.5f * d
            tickHalfHeightPx = 6f * d
            tickPaint.strokeWidth = tickStrokePx
        }
        // thumb 中心 x 的算法和 SeekBar 自己的一致（算上左右 padding）：
        // progress 6（= 0 EV）正好落在轨道中点。
        val scale = (ZERO_PROGRESS - min).toFloat() / (max - min)
        val x = paddingLeft + scale * (width - paddingLeft - paddingRight)
        val cy = height / 2f
        canvas.drawLine(x, cy - tickHalfHeightPx, x, cy + tickHalfHeightPx, tickPaint)
        super.onDraw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) {
            return false
        }
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // 拖动期间不消失：取消待隐藏的倒计时（也不调 showPanel，
                // 免得每动一下都触发一次 TransitionManager）。
                closePanelHandler.removeCallbacks(closePanelRunnable)
                applyTouch(event.x)
            }
            MotionEvent.ACTION_UP -> {
                applyTouch(event.x)
                // 松手后开始 2 秒隐藏倒计时。
                closePanelHandler.removeCallbacks(closePanelRunnable)
                closePanelHandler.postDelayed(closePanelRunnable, PANEL_VISIBILITY_DURATION)
            }
            MotionEvent.ACTION_CANCEL -> {
                closePanelHandler.removeCallbacks(closePanelRunnable)
                closePanelHandler.postDelayed(closePanelRunnable, PANEL_VISIBILITY_DURATION)
            }
        }
        return true
    }

    /** 触点 X（按轨道范围换算，左暗右亮）→ progress → EV → 同一状态。 */
    private fun applyTouch(x: Float) {
        val trackWidth = (width - paddingLeft - paddingRight).toFloat()
        if (trackWidth <= 0f) return
        val frac = ((x - paddingLeft) / trackWidth).coerceIn(0f, 1f)
        progress = (min + frac * (max - min)).roundToInt()
        mainActivity.setExposureFromBar((progress - ZERO_PROGRESS) / 3f)
    }
}
