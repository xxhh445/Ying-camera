package app.grapheneos.camera.ui

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.Animation
import android.view.animation.AnimationUtils
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.grapheneos.camera.BuildConfig
import app.grapheneos.camera.CamConfig
import app.grapheneos.camera.R
import app.grapheneos.camera.databinding.SettingsBinding
import app.grapheneos.camera.ui.activities.MainActivity
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.lin.filmcam.film.AppUpdate
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * v1.4 简化设置：中文设置（水印 / 人像保护 / 辅助线 / 构图框 / 保存位置信息 /
 * 保留原始照片）。人像保护是 v1.10.0 加的，构图框是 v1.48.0 加的。
 * 原相机底包的设置（顶栏图标组、视频、自拍补光、倒计时、对焦、手电、画幅、闪光、
 * “更多设置”入口）全部去掉；对话框本身的定位/尺寸/滑入滑出逻辑保留。
 */
@SuppressLint("ClickableViewAccessibility")
class SettingsDialog(val mActivity: MainActivity, themedContext: Context) :
    Dialog(themedContext) {
    val camConfig = mActivity.camConfig

    companion object {
        /** 毛玻璃模糊半径（dp）。只有 API 31+ 生效，见 blurBehindRadius。 */
        private const val PANEL_GLASS_BLUR_DP = 28f

        /** 毛玻璃开时面板底的透明度（0–255，约 70%）：要透出后面的模糊，
         * 不能像原来那样 96% 不透明。 */
        private const val PANEL_GLASS_BG_ALPHA = 180

        /** 无毛玻璃（API 31 以下）时面板底的透明度（约 96%）——1.61.0 定下来
         * 的可读性底线：底太透时取景和九宫格会透出来干扰阅读。 */
        private const val PANEL_SOLID_BG_ALPHA = 245
    }

    /** 毛玻璃是否可用：WindowManager.LayoutParams.blurBehindRadius 是 API 31+ 的。 */
    private val glassBlurEnabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private val binding: SettingsBinding by lazy { SettingsBinding.inflate(layoutInflater) }
    private var dialog: View
    /** 保存位置信息开关（CamConfig.requireLocation 读写它）。 */
    lateinit var locToggle: MaterialSwitch
    private lateinit var gridSwitch: MaterialSwitch
    private lateinit var cropFrameSwitch: MaterialSwitch
    private lateinit var faceBoxSwitch: MaterialSwitch
    private lateinit var keepOriginalSwitch: MaterialSwitch
    private lateinit var watermarkSwitch: MaterialSwitch
    private lateinit var faceBrightenSwitch: MaterialSwitch

    var mScrollView: ScrollView
    var mScrollViewContent: View

    var settingsFrame: View

    // Region the panel was last sized for, so the sizing runs when it moves and not on every
    // frame the panel is drawn in.
    private val sizedForRegion = Rect()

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

        // v1.64.0：毛玻璃——API 31+ 时让系统把对话框窗口后面的实况取景模糊掉
        // （WindowManager.LayoutParams.blurBehindRadius，在合成器里做，
        // 不占应用算力；窗口本身是透明的，面板底色在下面另外处理）。
        // API 31 以下没有这个属性，什么都不做。模糊半径按 dp 换算成像素。
        if (glassBlurEnabled) {
            window?.attributes?.let { lp ->
                lp.blurBehindRadius =
                    (PANEL_GLASS_BLUR_DP * context.resources.displayMetrics.density).roundToInt()
                window?.attributes = lp
            }
        }

        // v1.64.2：点面板外任意位置收起面板（background 是铺满屏的点按层，
        // 在面板之下；面板里的点按由面板自己的子控件消费，到不了这里）。
        val background: View = binding.background
        background.setOnClickListener {
            slideDialogUp()
        }

        // v1.64.2：右上角关闭按钮已去掉（见 settings.xml），收起只剩两条路：
        // 点面板外任意位置（上面的 background 点按）和返回键。

        val rootView = binding.root
        rootView.setOnInterceptTouchEventListener(
            object : SettingsFrameLayout.OnInterceptTouchEventListener {

                // v1.65.0 下滑关闭：面板里从顶部往下滑（列表已到顶时）= 把面板
                // 往下拖走；拖够 120dp 松手就关，不够就弹簧弹回去。列表没到顶
                // 时下滑是正常滚动，不拦截。
                private var dragStartY = 0f
                private var dragActive = false
                private var dragDismissed = false
                private val density = context.resources.displayMetrics.density
                private fun dp(v: Int) = (v * density).toInt()

                override fun onInterceptTouchEvent(
                    view: SettingsFrameLayout?,
                    ev: MotionEvent?,
                    disallowIntercept: Boolean
                ): Boolean {
                    // v1.64.2：面板里的触摸（上滑滚设置列表）不再喂给相机手势识别，
                    // 否则上滑会被识别成上滑手势收起面板；面板外的触摸照旧。
                    if (ev != null && isTouchInsidePanel(ev)) {
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                dragStartY = ev.rawY
                                dragActive = false
                                dragDismissed = false
                            }
                            MotionEvent.ACTION_MOVE -> {
                                if (!dragActive && !dragDismissed) {
                                    val dy = ev.rawY - dragStartY
                                    if (dy > dp(16) && mScrollView.scrollY == 0) {
                                        dragActive = true
                                        return true
                                    }
                                }
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                dragActive = false
                            }
                        }
                        return false
                    }
                    return mActivity.gestureDetector.onTouchEvent(ev!!)
                }

                override fun onTouchEvent(
                    view: SettingsFrameLayout?,
                    event: MotionEvent?
                ): Boolean {
                    if (event == null || !dragActive) return false
                    when (event.actionMasked) {
                        MotionEvent.ACTION_MOVE -> {
                            val dy = (event.rawY - dragStartY).coerceAtLeast(0f)
                            settingsFrame.translationY = dy * 0.6f
                            settingsFrame.alpha =
                                (1f - dy / (settingsFrame.height * 1.5f)).coerceIn(0.4f, 1f)
                            return true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            dragActive = false
                            if (settingsFrame.translationY > dp(120)) {
                                // 拖够了：继续滑出屏幕下方再 dismiss（不用原来的
                                // 上滑动画，方向反了会很怪）。
                                dragDismissed = true
                                settingsFrame.animate()
                                    .translationY(settingsFrame.height.toFloat())
                                    .alpha(0f).setDuration(180)
                                    .setInterpolator(AccelerateInterpolator())
                                    .withEndAction { dismiss() }
                                    .start()
                            } else {
                                // 没拖够：弹簧回弹到原位。
                                settingsFrame.animate()
                                    .translationY(0f).alpha(1f).setDuration(250)
                                    .setInterpolator(OvershootInterpolator(1.2f))
                                    .start()
                            }
                            return true
                        }
                    }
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

        // ---- 构图框（v1.48.0）：开关，开 = 取景器显示焦段裁切框（圆角框 +
        // 焦段标签），关 = 不显示；只影响取景预览，拍照仍按当前焦段裁切。
        // 默认开。 ----
        cropFrameSwitch = binding.filmCropFrameSwitch
        cropFrameSwitch.isChecked = mActivity.filmController.cropFrameEnabled
        cropFrameSwitch.setOnCheckedChangeListener { _, isChecked ->
            mActivity.filmController.setCropFrameEnabled(isChecked)
            mActivity.updateCropFrame(animate = false)
        }
        binding.filmCropFrameSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            cropFrameSwitch.dispatchTouchEvent(event)
            true
        }

        // ---- 人脸识别框（v1.62.0）：开关，开 = 取景器用人脸框标记检测到的人脸，
        // 关 = 不画框；只影响取景预览，不影响拍照和人像保护。默认关。 ----
        faceBoxSwitch = binding.filmFaceBoxSwitch
        faceBoxSwitch.isChecked = mActivity.filmController.faceBoxEnabled
        faceBoxSwitch.setOnCheckedChangeListener { _, isChecked ->
            mActivity.filmController.setFaceBoxEnabled(isChecked)
            mActivity.refreshFaceBox()
        }
        binding.filmFaceBoxSwitchContainer.setOnTouchListener { _, event ->
            event.setLocation(0f, 0f)
            faceBoxSwitch.dispatchTouchEvent(event)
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

        // 版本：内测报 bug 时能说清楚是哪个包（版本名 + versionCode）。
        binding.filmVersionValue.text =
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        // 检查更新（v0.6.0）：点这里手动查服务器有没有新版；先关设置面板
        // 再弹更新框，两个框不叠在一起。
        binding.filmCheckUpdate.setOnClickListener {
            dismiss()
            AppUpdate.checkNow(mActivity)
        }

        window?.attributes?.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )

        // v1.61.0：面板底改成接近不透明的中性深灰（film_control_bg，
        // alpha 245/255 ≈ 96%）——之前是黑色 alpha 150（约 59%），取景
        // 和九宫格透出来干扰阅读。叠层顺序没变：面板在对话框窗口里，
        // 本来就在取景窗口之上，透出来是因为底太透，不是画错了层。
        // v1.64.0：毛玻璃开时底降到约 70%（alpha 180），否则 96% 不透明的底
        // 会把后面的模糊全盖住，等于没开；毛玻璃关时保持 96%。
        var backgroundColor = ContextCompat.getColor(context, R.color.film_control_bg)
        backgroundColor = ColorUtils.setAlphaComponent(
            backgroundColor,
            if (glassBlurEnabled) PANEL_GLASS_BG_ALPHA else PANEL_SOLID_BG_ALPHA,
        )

        // v1.64.1：玻璃质感——光靠模糊不够，玻璃要的是亮边 + 顶部高光 + 阴影。
        // 背景叠三层：底色（上面的 tint）/ 顶部高光（白 10%→透明）/ 亮边
        // （1dp 白 28% 描边，16dp 圆角，和 settings_bg 同弧度）。
        // 亮边和高光是纯 drawable，不依赖模糊，API 31 以下也有；阴影走
        // settings.xml 里 settings_dialog 的 elevation。
        val cornerPx = 16f * context.resources.displayMetrics.density
        val fillDrawable = ContextCompat.getDrawable(context, R.drawable.settings_bg)
            ?.mutate()
        fillDrawable?.setTint(backgroundColor)
        val sheenDrawable = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(Color.WHITE, 26),
                ColorUtils.setAlphaComponent(Color.WHITE, 10),
                Color.TRANSPARENT,
            ),
        ).apply { cornerRadius = cornerPx }
        val rimDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(Color.TRANSPARENT)
            setStroke(
                (1f * context.resources.displayMetrics.density).roundToInt(),
                ColorUtils.setAlphaComponent(Color.WHITE, 70),
            )
            cornerRadius = cornerPx
        }
        val layers = mutableListOf<Drawable>()
        fillDrawable?.let { layers.add(it) }
        layers.add(sheenDrawable)
        layers.add(rimDrawable)
        binding.settingsDialog.background = LayerDrawable(layers.toTypedArray())
    }

    /** 触摸点是否落在设置面板（settings_dialog）里。 */
    private fun isTouchInsidePanel(ev: MotionEvent): Boolean {
        val location = IntArray(2)
        binding.settingsDialog.getLocationOnScreen(location)
        val x = ev.rawX
        val y = ev.rawY
        return x >= location[0] && x < location[0] + binding.settingsDialog.width &&
            y >= location[1] && y < location[1] + binding.settingsDialog.height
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
        // v1.49.0：九宫格搬进 CropFrameView，刷新裁切框（它会按辅助线开关重画格子）
        mActivity.updateCropFrame(animate = false)
        gridSwitch.isChecked = camConfig.gridType != CamConfig.GridType.NONE
    }

    override fun show() {
        this.resize()

        updateGridToggleUI()

        // v1.65.0：下滑关闭改过面板的 translationY/alpha，重新打开前先复位，
        // 不然面板会从上次拖走的位置开始进场。
        settingsFrame.translationY = 0f
        settingsFrame.alpha = 1f

        mActivity.settingsIcon.visibility = View.INVISIBLE
        super.show()
        backCallback.isEnabled = true

        slideDialogDown()
    }

    override fun dismiss() {
        backCallback.isEnabled = false
        // v1.65.0：同上，关掉时也复位，下次打开干净。
        settingsFrame.translationY = 0f
        settingsFrame.alpha = 1f
        super.dismiss()
    }
}
