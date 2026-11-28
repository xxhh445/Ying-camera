package app.grapheneos.camera.ui

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.grapheneos.camera.CamConfig
import app.grapheneos.camera.R
import app.grapheneos.camera.databinding.SettingsBinding
import app.grapheneos.camera.ui.activities.MainActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.max

/**
 * v1.4 简化设置：只有 4 项中文设置（水印 / 辅助线 / 保存位置信息 / 保留原始照片）。
 * 原相机底包的设置（顶栏图标组、视频、自拍补光、倒计时、对焦、手电、画幅、闪光、
 * “更多设置”入口）全部去掉；对话框本身的定位/尺寸/滑入滑出逻辑保留。
 */
@SuppressLint("ClickableViewAccessibility")
class SettingsDialog(val mActivity: MainActivity, themedContext: Context) :
    Dialog(themedContext) {
    val camConfig = mActivity.camConfig

    private val binding: SettingsBinding by lazy { SettingsBinding.inflate(layoutInflater) }
    private var dialog: View
    /** 保存位置信息开关（CamConfig.requireLocation 读写它）。 */
    lateinit var locToggle: MaterialSwitch
    private lateinit var gridSwitch: MaterialSwitch
    private lateinit var keepOriginalSwitch: MaterialSwitch
    private lateinit var watermarkSwitch: MaterialSwitch
    private lateinit var faceBrightenSwitch: MaterialSwitch

    var mScrollView: ScrollView
    var mScrollViewContent: View

    var settingsFrame: View

    // Region the panel was last sized for, so the sizing runs when it moves and not on every
    // frame the panel is drawn in.
    private val sizedForRegion = Rect()

    private val tabSelectedColor =
        MaterialColors.getColor(binding.root, androidx.appcompat.R.attr.colorPrimary)

    private fun getString(@StringRes id: Int) = mActivity.getString(id)

    // The panel window is not focusable, so it never sees the back event itself and back would
    // otherwise fall through to the activity and close the app.
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            slideDialogUp()
        }
    }

    init {
        setContentView(binding.root)

        mActivity.onBackPressedDispatcher.addCallback(mActivity, backCallback)

        dialog = binding.settingsDialog
        dialog.setOnClickListener {}

        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setDimAmount(0f)

        setOnDismissListener {
            mActivity.settingsIcon.visibility = View.VISIBLE
        }

        val background: View = binding.background
        background.setOnClickListener {
            slideDialogUp()
        }

        val rootView = binding.root
        rootView.setOnInterceptTouchEventListener(
            object : SettingsFrameLayout.OnInterceptTouchEventListener {

                override fun onInterceptTouchEvent(
                    view: SettingsFrameLayout?,
                    ev: MotionEvent?,
                    disallowIntercept: Boolean
                ): Boolean {
                    return mActivity.gestureDetector.onTouchEvent(ev!!)
                }

                override fun onTouchEvent(
                    view: SettingsFrameLayout?,
                    event: MotionEvent?
                ): Boolean {
                    return false
                }
            }
        )

        settingsFrame = binding.settingsFrame

        mScrollView = binding.settingsScrollview
        mScrollViewContent = binding.settingsScrollviewContent

        binding.root.viewTreeObserver.addOnPreDrawListener { updatePanelRegion() }

        // The preview belongs to the activity's window, so resizing it schedules no traversal in
        // this one: without this the panel would keep the bounds of the preview it was opened over.
        mActivity.previewView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePanelRegion()
        }

        // ---- 水印：开关，开 = 成片右下角打当前胶片机名字（代号 · 影调）。
        // 测试期默认开，方便把照片发回来反馈、一眼认出是哪台拍的。 ----
        watermarkSwitch = binding.filmWatermarkSwitch
        watermarkSwitch.isChecked = mActivity.filmController.watermarkEnabled
        watermarkSwitch.setOnCheckedChangeListener { _, isChecked ->
            mActivity.filmController.setWatermark(isChecked)
        }
        binding.filmWatermarkSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            watermarkSwitch.dispatchTouchEvent(event)
            true
        }

        // ---- 人像保护：开关，开 = 拍完检测到人脸时做脸部保护（暗脸提亮、
        // 亮脸压暗、LUT 后高光软截断/去饱和/肤色钳制）。默认开。 ----
        faceBrightenSwitch = binding.filmFaceBrightenSwitch
        faceBrightenSwitch.isChecked = mActivity.filmController.faceBrightenEnabled
        faceBrightenSwitch.setOnCheckedChangeListener { _, isChecked ->
            mActivity.filmController.setFaceBrighten(isChecked)
        }
        binding.filmFaceBrightenSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            faceBrightenSwitch.dispatchTouchEvent(event)
            true
        }

        // ---- 辅助线：开关，开 = 三宫格，关 = 无 ----
        gridSwitch = binding.filmGridSwitch
        gridSwitch.isChecked = camConfig.gridType != CamConfig.GridType.NONE
        gridSwitch.setOnCheckedChangeListener { _, isChecked ->
            camConfig.gridType =
                if (isChecked) CamConfig.GridType.THREE_BY_THREE else CamConfig.GridType.NONE
            updateGridToggleUI()
        }
        binding.filmGridSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            gridSwitch.dispatchTouchEvent(event)
            true
        }

        // ---- 保存位置信息：开关（初始状态由 CamConfig.loadSettings 经 requireLocation 同步） ----
        locToggle = binding.filmLocationSwitch
        locToggle.setOnCheckedChangeListener { _, isChecked ->
            camConfig.requireLocation = isChecked
        }
        binding.filmLocationSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            locToggle.dispatchTouchEvent(event)
            true
        }

        // ---- 保留原始照片：开关，同时存一张没加影调的原片 ----
        keepOriginalSwitch = binding.filmKeepOriginalSwitch
        keepOriginalSwitch.isChecked = mActivity.filmController.keepOriginal
        keepOriginalSwitch.setOnCheckedChangeListener { _, isChecked ->
            mActivity.filmController.setKeepOriginal(isChecked)
        }
        binding.filmKeepOriginalSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            keepOriginalSwitch.dispatchTouchEvent(event)
            true
        }

        window?.attributes?.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )

        var backgroundColor = ContextCompat.getColor(context, android.R.color.black)
        backgroundColor = ColorUtils.setAlphaComponent(backgroundColor, 150)

        val settingsDialogBackgroundDrawable =
            ContextCompat.getDrawable(context, R.drawable.settings_bg)
        settingsDialogBackgroundDrawable?.setTint(backgroundColor)
        binding.settingsDialog.background = settingsDialogBackgroundDrawable
    }

    /**
     * The preview's rectangle, in the dialog window's coordinates. The panel is centred within
     * the preview, and reading the preview is what keeps that true at any window size and aspect
     * ratio — recomputing the geometry here would only be a second copy of it, free to disagree.
     */
    private fun previewRegion(): Rect? {
        val preview = mActivity.previewView
        if (preview.width == 0 || preview.height == 0) {
            return null
        }

        val previewLocation = IntArray(2)
        preview.getLocationOnScreen(previewLocation)

        val rootLocation = IntArray(2)
        binding.root.getLocationOnScreen(rootLocation)

        val left = previewLocation[0] - rootLocation[0]
        val top = previewLocation[1] - rootLocation[1]

        return Rect(left, top, left + preview.width, top + preview.height)
    }

    /**
     * Moves the panel onto the preview whenever the preview is not where it was last sized for.
     * The activity declares orientation as a config change it handles itself rather than being
     * recreated, so nothing else tells the panel it has been rotated — and it can be rotated, or
     * have its aspect ratio toggled, while it is open rather than between [show]s.
     */
    private fun updatePanelRegion(): Boolean {
        val region = previewRegion() ?: return true
        if (region == sizedForRegion) {
            return true
        }

        sizedForRegion.set(region)

        settingsFrame.layoutParams = (settingsFrame.layoutParams as FrameLayout.LayoutParams)
            .also {
                it.gravity = Gravity.TOP or Gravity.START
                it.leftMargin = region.left
                it.topMargin = region.top
                it.width = region.width()
                it.height = region.height()
            }

        // The list is capped against the region, so it has to be measured against the new one too.
        resize()

        // Drop the frame instead of drawing the panel where it does not belong: the new bounds
        // only take effect in the traversal the layout params above schedule.
        return false
    }

    private fun resize() {
        mScrollViewContent.viewTreeObserver.addOnGlobalLayoutListener(object :
            ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {

                mScrollViewContent.viewTreeObserver.removeOnGlobalLayoutListener(this)

                val settingsDialogHorizontalMargin =
                    mActivity.resources.getDimensionPixelSize(R.dimen.settings_dialog_horizontal_margin)
                val availableWidth = dialog.width - (settingsDialogHorizontalMargin * 4)
                val regionHeight = previewRegion()?.height() ?: binding.root.measuredHeight
                val availableHeight = availableWidth.coerceAtMost(regionHeight) -
                        (dialog.height - mScrollView.height)

                val height = if (mScrollViewContent.height < mScrollView.height) {
                    mScrollViewContent.height
                } else {
                    max(
                        mScrollView.height.coerceAtMost(availableHeight),
                        mScrollViewContent.height.coerceAtMost(availableHeight),
                    )
                }
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    height,
                )

                mScrollView.layoutParams = lp
            }
        })
    }

    private val slideDownAnimation: Animation by lazy {
        AnimationUtils.loadAnimation(mActivity, R.anim.slide_down)
    }

    val dismissHandler = Handler(Looper.myLooper()!!)
    val dismissCallback = Runnable {
        dismiss()
    }

    private val slideUpAnimation: Animation by lazy {
        val anim = AnimationUtils.loadAnimation(mActivity, R.anim.slide_up)

        anim.setAnimationListener(
            object : Animation.AnimationListener {

                override fun onAnimationStart(p0: Animation?) {}

                override fun onAnimationEnd(p0: Animation?) {
                    dismissHandler.removeCallbacks(dismissCallback)
                    dismissHandler.post(dismissCallback)
                }

                override fun onAnimationRepeat(p0: Animation?) {}

            }
        )

        anim
    }

    private fun slideDialogDown() {
        settingsFrame.startAnimation(slideDownAnimation)
    }

    fun slideDialogUp() {
        // Restarting the animation would bounce the panel back into view and postpone the dismissal
        // its end schedules, so ignore any further request to close while it plays out.
        if (slideUpAnimation.hasStarted() && !slideUpAnimation.hasEnded()) {
            return
        }
        settingsFrame.startAnimation(slideUpAnimation)
    }

    /** 辅助线开关的状态跟随当前的网格类型（开 = 有网格，关 = 无）。 */
    fun updateGridToggleUI() {
        if (!::gridSwitch.isInitialized) return
        mActivity.previewGrid.postInvalidate()
        gridSwitch.isChecked = camConfig.gridType != CamConfig.GridType.NONE
    }

    override fun show() {
        this.resize()

        updateGridToggleUI()

        mActivity.settingsIcon.visibility = View.INVISIBLE
        super.show()
        backCallback.isEnabled = true

        slideDialogDown()
    }

    override fun dismiss() {
        backCallback.isEnabled = false
        super.dismiss()
    }
}
