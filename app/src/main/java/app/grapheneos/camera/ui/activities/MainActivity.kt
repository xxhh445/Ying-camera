package app.grapheneos.camera.ui.activities

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.ImageDecoder
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.util.Linkify
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.View.OnTouchListener
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.Animation
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.RotateAnimation
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.view.PreviewView
import androidx.camera.view.PreviewView.StreamState
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.marginTop
import androidx.core.view.updateLayoutParams
import androidx.core.view.updateMargins
import app.grapheneos.camera.App
import app.grapheneos.camera.CamConfig
import app.grapheneos.camera.CameraMode
import app.grapheneos.camera.CapturedItem
import app.grapheneos.camera.CapturedItems
import app.grapheneos.camera.ITEM_TYPE_IMAGE
import app.grapheneos.camera.ITEM_TYPE_VIDEO
import app.grapheneos.camera.R
import app.grapheneos.camera.capturer.ImageCapturer
import app.grapheneos.camera.analyzer.FaceMeteringAnalyzer
import com.lin.filmcam.album.AlbumActivity
import com.lin.filmcam.album.AiRetouchFlow
import com.lin.filmcam.album.AlbumRepository
import com.lin.filmcam.album.Photo
import com.lin.filmcam.album.ThumbnailLoader
import com.lin.filmcam.film.AiAnalyzingView
import com.lin.filmcam.film.AiLutRetouch
import com.lin.filmcam.film.AiModelUpdate
import com.lin.filmcam.film.AiStyle
import com.lin.filmcam.film.AppReport
import com.lin.filmcam.film.AppUpdate
import com.lin.filmcam.film.AutoMode
import com.lin.filmcam.film.ColorTemperature
import com.lin.filmcam.film.FilmController
import com.lin.filmcam.film.FilmMode
import com.lin.filmcam.film.FilmLooks
import com.lin.filmcam.film.LensProbe
import com.lin.filmcam.film.LutPreviewEffect
import com.lin.filmcam.film.Palette
import com.lin.filmcam.film.PalettePreviewEffect
import com.lin.filmcam.film.StylePickerSheet
import com.lin.filmcam.film.FilmProcessor
import com.lin.filmcam.film.FilmProfile
import kotlin.math.roundToInt
import app.grapheneos.camera.capturer.VideoCapturer
import app.grapheneos.camera.capturer.getVideoThumbnail
import app.grapheneos.camera.shareCapturedItem
import app.grapheneos.camera.databinding.ActivityMainBinding
import app.grapheneos.camera.databinding.ScanResultDialogBinding
import app.grapheneos.camera.ktx.SystemSettingsObserver
import app.grapheneos.camera.ktx.applyPreviewRatio
import app.grapheneos.camera.notifier.SensorOrientationChangeNotifier
import app.grapheneos.camera.ui.BottomTabLayout
import app.grapheneos.camera.ui.CountDownTimerUI
import app.grapheneos.camera.ui.CustomGrid
import app.grapheneos.camera.ui.FaceBoxView
import app.grapheneos.camera.ui.IntroFocusScaleView
import app.grapheneos.camera.ui.QROverlay
import app.grapheneos.camera.ui.QRToggle
import app.grapheneos.camera.ui.SettingsDialog
import app.grapheneos.camera.ui.seekbar.ExposureBar
import app.grapheneos.camera.ui.showIgnoringShortEdgeMode
import app.grapheneos.camera.util.CameraControl
import app.grapheneos.camera.util.ImageResizer
import app.grapheneos.camera.util.executeIfAlive
import app.grapheneos.camera.util.resolveActivity
import app.grapheneos.camera.util.setBlurBitmapCompat
import com.google.android.material.color.DynamicColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.zxing.BarcodeFormat
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.core.graphics.createBitmap

open class MainActivity : AppCompatActivity(),
    OnTouchListener,
    GestureDetector.OnGestureListener,
    GestureDetector.OnDoubleTapListener,
    SensorOrientationChangeNotifier.Listener {

    private val application: App
        get() = applicationContext as App

    private lateinit var binding: ActivityMainBinding

    lateinit var previewView: PreviewView
    lateinit var previewContainer: ConstraintLayout
    lateinit var bottomOverlay: View

    // v1 胶片机
    lateinit var filmController: FilmController

    private var filmGrainAnimator: ValueAnimator? = null
    private var filmGrainSwapRunnable: Runnable? = null
    private lateinit var filmGrainTiles: List<BitmapDrawable>
    // v1.4：每台相机一张卡片，存（代号行，影调行，卡片容器）。
    private val filmSelectorViews = mutableMapOf<String, Triple<TextView, TextView, View>>()

    // v1.19.0：相机选择器是否展开（点「相机模式」展开，再点收起）。
    // 原画模式时选择器一定收起。重启后默认收起。
    private var isCameraSelectorExpanded = false

    /** v1.2 参数滑条当前打开的是哪一个："temp"（色温）/"exp"（曝光）/null（收起）。 */
    private var filmParamPanelMode: String? = null

    // v1.14.0 全自动：用户手动接管的状态。手动选了相机 = 自动不再换相机
    // （曝光还自动）；手动拖了曝光滑条 = 自动不再调曝光。关掉再打开自动、
    // 或场景类别变了（比如从白天进到夜里），接管状态清掉，自动恢复。
    private var autoCameraOverridden = false
    private var autoExposureOverridden = false
    // v1.14.0：上次自动决策的场景类别（night/portrait/golden/warm/cool/daylight）。
    private var lastAutoSceneCategory: String? = null
    // v1.14.0：迟滞——推荐的新相机要连续稳定 2 秒才真换，避免临界场景下来回跳。
    private var pendingAutoCameraId: String? = null
    private var pendingAutoCameraSinceMs: Long = 0L
    // v1.14.0：当前自动决策的原因（显示在取景框顶部的提示里）。
    private var autoReason: String? = null

    // Hold a reference to the manual permission dialog to avoid re-creating it if it
    // is already visible and to dismiss it if the permission gets granted.
    private var cameraPermissionDialog: AlertDialog? = null
    private var audioPermissionDialog: AlertDialog? = null

    @Volatile
    var lastFrame: Bitmap? = null
        private set

    @Volatile
    private var frameCopyPending = false

    // When the copy waiting in [lastFrame] was taken, or 0 when there is none waiting.
    @Volatile
    private var framePrefetchedAt = 0L

    private var frameCopyThread: HandlerThread? = null

    private var loggedMissingSurfaceView = false

    // Whether the transition still is standing in for the preview.
    private var transitionShown = false

    private lateinit var mainFrame: View
    lateinit var rootView: View

    lateinit var qrScanToggles: View
    private lateinit var moreOptionsToggle: View

    lateinit var qrToggle: QRToggle
    lateinit var dmToggle: QRToggle
    lateinit var cBToggle: QRToggle
    lateinit var azToggle: QRToggle

    lateinit var imageCapturer: ImageCapturer
    lateinit var videoCapturer: VideoCapturer

    lateinit var flipCameraCircle: View
    lateinit var cancelButtonView: ImageView
    lateinit var tabLayout: BottomTabLayout
    lateinit var captureButton: ImageButton

    lateinit var timerView: TextView
    lateinit var thirdOption: View
    lateinit var imagePreview: ShapeableImageView
    lateinit var previewLoader: ProgressBar

    // v1.11：手动放大已禁用（双指缩放 + 放大拉条都去掉），只允许固定焦段。
    lateinit var exposureBar: ExposureBar
    lateinit var exposureBarPanel: LinearLayout

    lateinit var qrOverlay: QROverlay

    lateinit var threeButtons: LinearLayout

    lateinit var settingsIcon: ImageView

    private lateinit var exposurePlusIcon: ImageView
    private lateinit var exposureNegIcon: ImageView

    // v1.11：zoomInIcon / zoomOutIcon 已随 zoom 拉条去掉
    lateinit var flipCamIcon: ImageView

    lateinit var mainOverlay: ImageView

    lateinit var settingsDialog: SettingsDialog
    lateinit var previewGrid: CustomGrid

    private var wasSwiping = false

    lateinit var cdTimer: CountDownTimerUI
    var timerDuration = 0

    lateinit var cbText: TextView
    lateinit var cbCross: ImageView

    lateinit var gCircleFrame: FrameLayout

    private lateinit var gAngleTextView: TextView
    private lateinit var gCircle: LinearLayout

    private lateinit var gLineX: View
    private lateinit var gLineZ: View

    private lateinit var gLeftDash: View
    private lateinit var gRightDash: View

    lateinit var muteToggle: ShapeableImageView

    private var bottomNavigationBarPadding: Int = 0

    private var shouldGyroVibrate = true
    private var hasGyroVibrated = false

    private val gyroVibRunnable = Runnable {
        vibrateDevice()
        hasGyroVibrated = true
    }

    val thumbnailLoaderExecutor = Executors.newSingleThreadExecutor()

    private val runnable = Runnable {
        val factory: MeteringPointFactory = SurfaceOrientedMeteringPointFactory(
            previewView.width.toFloat(), previewView.height.toFloat()
        )

        val autoFocusPoint = factory.createPoint(
            previewView.width / 2.0f,
            previewView.height / 2.0f, QROverlay.RATIO
        )

        camConfig.camera?.cameraControl?.startFocusAndMetering(
            FocusMeteringAction.Builder(autoFocusPoint).disableAutoCancel().build()
        )

        startFocusTimer()
    }

    private val handler = Handler(Looper.getMainLooper())

    private lateinit var snackBar: Snackbar

    private lateinit var focusRing: ImageView

    private val focusRingHandler: Handler = Handler(Looper.getMainLooper())
    private val focusRingCallback: Runnable = Runnable {
        focusRing.visibility = View.INVISIBLE
    }

    lateinit var micOffIcon: ImageView

    private var shouldRestartRecording = false

    fun startFocusTimer() {
        handler.postDelayed(runnable, autoCenterFocusDuration)
    }

    fun cancelFocusTimer() {
        handler.removeCallbacks(runnable)
    }

    private val restartRecordingWithAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            shouldRestartRecording = true
            camConfig.startCamera(true)
            return@registerForActivityResult
        }
        showAudioPermissionDeniedDialog {
            videoCapturer.startRecording()
        }
    }

    // Used to request permission from the user
    private val requestPermissionLauncher = registerForActivityResult(
        RequestMultiplePermissions()
    ) { permissions: Map<String, Boolean> ->
        if (permissions.containsKey(Manifest.permission.RECORD_AUDIO)) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                Log.i(TAG, "Permission granted for recording audio.")
            } else {
                Log.i(TAG, "Permission denied for recording audio.")
                showAudioPermissionDeniedDialog()
            }
        }
        if (permissions.containsKey(Manifest.permission.CAMERA)) {
            if (ActivityCompat.checkSelfPermission(
                    this,
                    Manifest.permission.CAMERA
                ) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                Log.i(TAG, "Permission granted for camera.")
            } else {
                Log.i(TAG, "Permission denied for camera.")
            }
        }
        // v1.2：读相册权限（缩略图跳系统相册 / 内置相册读图用）。拒绝不影响拍照，
        // 只在点缩略图时再提示一次；启动时只问一次（见 requestMediaPermissionIfNeeded）。
        if (permissions.containsKey(mediaReadPermission)) {
            if (hasMediaReadPermission()) {
                Log.i(TAG, "Permission granted for reading media.")
            } else {
                Log.i(TAG, "Permission denied for reading media.")
            }
        }
    }

    // ==================== v1.65.0 开场动画 ====================

    /** 开场动画总开关：lin 2026-12-04 说先留着，以后再说，暂时关掉。 */
    private val INTRO_ENABLED = false

    /** 开场遮罩和正在跑的动画组（点一下跳过时要能立刻停掉）。 */
    private var introView: View? = null
    private var introAnimatorSet: AnimatorSet? = null
    private var introFinished = false

    /**
     * 首次启动的品牌开场（约 2.2 秒），只播一次：
     * 光圈 logo 张开 + slogan 淡入 → 调焦滑尺从 24 推到 85 → 红快门弹出来，
     * 遮罩淡出，露出拍摄界面。点一下直接跳过。
     */
    private fun showIntroIfNeeded() {
        if (filmController.introShown) {
            launchStartupChecks()
            return
        }
        // 开始播就记下来（播一半被杀掉也不重播）。
        filmController.markIntroShown()
        val intro = layoutInflater.inflate(R.layout.view_intro, binding.root, false)
        binding.root.addView(intro)
        introView = intro
        intro.setOnClickListener { finishIntro() }
        intro.post { startIntroAnimation(intro) }
    }

    private fun startIntroAnimation(intro: View) {
        if (introFinished) return
        val logoBlock = intro.findViewById<View>(R.id.intro_logo_block)
        val logo = intro.findViewById<View>(R.id.intro_logo)
        val slogan = intro.findViewById<View>(R.id.intro_slogan)
        val scale = intro.findViewById<IntroFocusScaleView>(R.id.intro_scale)
        val shutter = intro.findViewById<View>(R.id.intro_shutter)
        // 初始态：logo 缩小 + 转了 -40°（光圈合着），slogan 透明，
        // 滑尺藏着没露，快门缩在中心等着弹。
        logo.scaleX = 0.7f
        logo.scaleY = 0.7f
        logo.rotation = -40f
        slogan.alpha = 0f

        // 第一段：光圈张开（放大 + 转正，700ms）+ slogan 淡入（500ms，晚 250ms）。
        val logoIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logo, View.SCALE_X, 0.7f, 1f),
                ObjectAnimator.ofFloat(logo, View.SCALE_Y, 0.7f, 1f),
                ObjectAnimator.ofFloat(logo, View.ROTATION, -40f, 0f),
            )
            duration = 700
            interpolator = DecelerateInterpolator()
        }
        val sloganIn = ObjectAnimator.ofFloat(slogan, View.ALPHA, 0f, 1f).apply {
            duration = 500
            startDelay = 250
        }
        // 第二段：logo 组淡出，调焦滑尺 800ms 从 24 推到 85（照着小米
        // 那个刻度滑尺的样子，刻度换成咱的焦段）。
        val blockOut = ObjectAnimator.ofFloat(logoBlock, View.ALPHA, 1f, 0f).apply {
            duration = 200
        }
        val scaleSlide = ValueAnimator.ofFloat(24f, 85f).apply {
            duration = 800
            interpolator = LinearInterpolator()
            addUpdateListener { scale.markerFocal = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator) {
                    scale.visibility = View.VISIBLE
                }
            })
        }
        // 第三段：红快门在中心弹出来（250ms 回弹），弹那一下轻震一下；
        // 滑尺同时淡出，别抢快门的戏。
        val scaleOut = ObjectAnimator.ofFloat(scale, View.ALPHA, 1f, 0f).apply {
            duration = 200
        }
        val shutterPop = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(shutter, View.SCALE_X, 0.5f, 1f),
                ObjectAnimator.ofFloat(shutter, View.SCALE_Y, 0.5f, 1f),
            )
            duration = 250
            interpolator = OvershootInterpolator(1.5f)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator) {
                    shutter.visibility = View.VISIBLE
                    vibrateDevice()
                }
            })
        }
        // 收尾：遮罩 300ms 淡出，露出拍摄界面。
        val fadeOut = ObjectAnimator.ofFloat(intro, View.ALPHA, 1f, 0f).apply {
            duration = 300
        }
        val seq = AnimatorSet().apply {
            playSequentially(
                AnimatorSet().apply { playTogether(logoIn, sloganIn) },
                AnimatorSet().apply { playTogether(blockOut, scaleSlide) },
                AnimatorSet().apply { playTogether(shutterPop, scaleOut) },
                fadeOut,
            )
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finishIntro()
                }
            })
        }
        introAnimatorSet = seq
        seq.start()
    }

    /** 开场结束（播完或点一下跳过）：撤掉遮罩，只走一次，然后走启动检查。 */
    private fun finishIntro() {
        if (introFinished) return
        introFinished = true
        introAnimatorSet?.cancel()
        introAnimatorSet = null
        introView?.let { binding.root.removeView(it) }
        introView = null
        launchStartupChecks()
    }

    /**
     * 启动检查（v0.7.0）：四件事，各跑各的、互不挡路——
     * 上报安装信息（静默，失败也不打扰）、查新版、拉新通知、
     * 查 AI 修图模型有没有新版（静默下载，下次启动生效）。
     */
    private fun launchStartupChecks() {
        AppReport.reportLaunch(filmController)
        AppUpdate.checkOnLaunch(this)
        AppReport.checkNotices(this, filmController)
        AiModelUpdate.checkOnLaunch(this)
    }

    private fun showAudioPermissionDeniedDialog(onDisableAudio: () -> Unit = {}) {
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.audio_permission_dialog_title)
            .setMessage(R.string.audio_permission_dialog_message)

        // Open the settings menu for the current app
        builder.setPositiveButton(R.string.settings) { _: DialogInterface?, _: Int ->
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            val uri = Uri.fromParts(
                "package",
                packageName, null
            )
            intent.data = uri
            startActivity(intent)
        }
        builder.setNegativeButton(R.string.cancel, null)

        builder.setNeutralButton(R.string.disable_audio) { _: DialogInterface?, _: Int ->
            camConfig.includeAudio = false
            onDisableAudio()
        }

        audioPermissionDialog = builder.showIgnoringShortEdgeMode()
    }

    // The blurred still that stands in for the preview whenever the camera is not streaming.
    private fun showPreviewTransition() {
        transitionShown = true
        previewGrid.visibility = View.INVISIBLE

        val lastFrame = lastFrame
        if (lastFrame == null || this is CaptureActivity) return

        // The still is of the camera being left behind, and the box under it takes the new camera's
        // aspect ratio partway through the switch. Cropping keeps it covering that box; the layout's
        // fitStart, which is there for the captured photo CaptureActivity shows in this same view,
        // would leave a bar down the side of the preview until the new camera streams.
        mainOverlay.scaleType = ImageView.ScaleType.CENTER_CROP
        setBlurBitmapCompat(mainOverlay, lastFrame)
        settingsIcon.visibility = View.INVISIBLE
        settingsIcon.isEnabled = false
        mainOverlay.visibility = View.VISIBLE
    }

    private fun hidePreviewTransition() {
        transitionShown = false
        mainOverlay.visibility = View.INVISIBLE

        if (camConfig.isQRMode) {
            return
        }

        previewGrid.visibility = View.VISIBLE
        if (!settingsDialog.isShowing) {
            settingsIcon.visibility = View.VISIBLE
        }

        settingsIcon.isEnabled = true
    }

    fun updateLastFrame() {
        if (hasFreshPrefetch()) {
            framePrefetchedAt = 0
            return
        }
        lastFrame = previewView.bitmap
    }

    // Starts a copy of the preview for [updateLastFrame] to pick up. previewView.bitmap blocks the
    // caller on a GPU readback for about a tenth of a second, and startCamera() reads it at the
    // point where it can least afford to block; the same pixels copied asynchronously cost the main
    // thread nothing, as long as the copy is started early enough.
    fun prefetchLastFrame() {
        if (frameCopyPending || hasFreshPrefetch()) return
        if (previewView.width == 0 || previewView.height == 0) return

        val surfaceView = previewView.getChildAt(0) as? SurfaceView ?: run {
            // PreviewView falls back to a TextureView on hardware that cannot take a SurfaceView,
            // and then there is no surface here to copy the preview out of.
            if (!loggedMissingSurfaceView) {
                loggedMissingSurfaceView = true
                Log.i(TAG, "Preview is not backed by a SurfaceView; no frame to prefetch")
            }
            return
        }
        if (!surfaceView.holder.surface.isValid) return

        frameCopyPending = true
        // Copying the surface rather than the window is what leaves the grid, the level and the
        // focus ring out of it, the way previewView.bitmap does -- and the window holds nothing but
        // a hole where the preview is, since the camera draws into a layer of its own.
        copyPreviewInto(
            createBitmap(previewView.width, previewView.height),
            surfaceView,
            Handler(frameCopyLooper()),
            FRAME_COPY_RETRIES,
        )
    }

    // [handler] is deliberately not the main thread's: the copy itself takes about 40ms, but the
    // switch it is meant for blocks the main thread, so a callback queued there would only arrive
    // once the switch it was supposed to spare had already paid for a frame of its own.
    private fun copyPreviewInto(
        copy: Bitmap,
        surfaceView: SurfaceView,
        handler: Handler,
        retries: Int,
    ) {
        try {
            PixelCopy.request(surfaceView, copy, { result ->
                when {
                    result == PixelCopy.SUCCESS -> {
                        lastFrame = copy
                        framePrefetchedAt = SystemClock.uptimeMillis()
                        frameCopyPending = false
                    }
                    // The surface only holds its last buffer until the camera takes the slot back,
                    // so a copy started in the gap between two preview frames comes back empty.
                    retries > 0 -> {
                        handler.postDelayed(
                            { copyPreviewInto(copy, surfaceView, handler, retries - 1) },
                            FRAME_COPY_RETRY_DELAY_MS,
                        )
                    }
                    else -> {
                        frameCopyPending = false
                    }
                }
            }, handler)
        } catch (_: IllegalArgumentException) {
            // A surface that has gone throws here rather than reporting a failure, and the switch
            // this copy is for is what takes it away -- from the main thread, with nothing to keep
            // that from landing between a validity check and this call.
            frameCopyPending = false
        }
    }

    private fun frameCopyLooper(): Looper {
        frameCopyThread?.let { return it.looper }
        return HandlerThread("frame-copy").apply { start(); frameCopyThread = this }.looper
    }

    // Not from the strip's own touch listener: a tab view takes the DOWN, so the strip is only
    // handed a gesture once the scroll view has taken it back off the tab -- by which point a
    // switch started by a plain tap has already happened. The freshness window keeps a touch that
    // switches nothing from costing more than one copy every couple of seconds.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            prefetchLastFrame()
        }
        return super.dispatchTouchEvent(ev)
    }

    // A copy taken for a switch that never happened shows a scene the camera has since moved on
    // from, which is worse behind the transition than paying for a fresh one.
    private fun hasFreshPrefetch(): Boolean = framePrefetchedAt != 0L &&
            SystemClock.uptimeMillis() - framePrefetchedAt < PREFETCH_FRESHNESS_MS

    private fun animateFocusRing(x: Float, y: Float) {

        // Move the focus ring so that its center is at the tap location (x, y)
        val width = focusRing.width.toFloat()
        focusRing.updateLayoutParams<ConstraintLayout.LayoutParams> {
            updateMargins(
                left = (x - width / 2).roundToInt(),
                top = (y - width / 2).roundToInt()
            )
        }

        // Show focus ring
        focusRing.visibility = View.VISIBLE
        focusRing.alpha = 1f

        if (areSystemAnimationsEnabled()) {
            // Animate the focus ring to disappear
            focusRing.animate()
                .setStartDelay(500)
                .setDuration(300)
                .alpha(0f)
                .setListener(object : Animator.AnimatorListener {

                    var isCancelled = false

                    override fun onAnimationStart(animation: Animator) {}

                    override fun onAnimationEnd(animator: Animator) {

                        if (!isCancelled) {
                            focusRing.visibility = View.INVISIBLE
                        }

                        isCancelled = false
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        isCancelled = true
                    }

                    override fun onAnimationRepeat(animation: Animator) {}
                }).start()
        } else {
            focusRingHandler.removeCallbacks(focusRingCallback)
            focusRingHandler.postDelayed(focusRingCallback, 800)
        }
    }

    private fun areSystemAnimationsEnabled(): Boolean {

        val duration: Float = Settings.Global.getFloat(
            contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        )

        val transition: Float = Settings.Global.getFloat(
            contentResolver,
            Settings.Global.TRANSITION_ANIMATION_SCALE, 1f
        )

        return duration != 0f && transition != 0f
    }

    private fun openGallery() {
        check(this !is CaptureActivity)

        Intent(this, InAppGallery::class.java).let {
            if (this is SecureMainActivity) {
                it.putExtra(InAppGallery.INTENT_KEY_SECURE_MODE, true)

                val list = capturedItems
                if (list.isEmpty()) {
                    showMessage(R.string.no_image)
                    return
                }
                it.putParcelableArrayListExtra(InAppGallery.INTENT_KEY_LIST_OF_SECURE_MODE_CAPTURED_ITEMS, list)
            } else {
                it.putExtra(InAppGallery.INTENT_KEY_VIDEO_ONLY_MODE, requiresVideoModeOnly)
            }

            if (isThumbnailLoaded) { // indicates that last captured item is accessible
                it.putExtra(InAppGallery.INTENT_KEY_LAST_CAPTURED_ITEM, camConfig.lastCapturedItem)
            }

            startActivity(it)
        }

    }

    /** v1.36.0 相册：点左下角缩略图，打开「影」相册。 */
    private fun openAlbum() {
        startActivity(Intent(this, AlbumActivity::class.java))
        // v1.65.0：进相册淡入 + 轻微放大（退场在 AlbumActivity.finish 里配对）。
        overridePendingTransition(R.anim.album_enter, R.anim.album_exit)
    }

    private fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    // v1.2：读相册权限——Android 13+ 用 READ_MEDIA_IMAGES，以下用 READ_EXTERNAL_STORAGE。
    private val mediaReadPermission: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private fun hasMediaReadPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, mediaReadPermission
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * 启动时问一次读相册权限：只在还没授权、且之前没问过时弹系统框。
     * 用户拒绝后不再每次打开都弹；点缩略图时再给一次提示（见
     * openLastPhotoInSystemGallery）。checkPermissions() 在 onResume 里
     * 每次都会跑，所以必须用 mediaPermissionAsked 做门。
     */
    private fun requestMediaPermissionIfNeeded() {
        if (!::filmController.isInitialized) return
        if (hasMediaReadPermission() || filmController.mediaPermissionAsked) return
        filmController.markMediaPermissionAsked()
        requestPermissionLauncher.launch(arrayOf(mediaReadPermission))
    }

    private fun checkPermissions() {
        Log.i(TAG, "Checking camera status...")

        // Check if the app has access to the user's camera
        when {
            hasCameraPermission() -> {

                // If the user has manually granted the permission, dismiss the dialog.
                if (cameraPermissionDialog != null && cameraPermissionDialog!!.isShowing) cameraPermissionDialog!!.cancel()
                Log.i(TAG, "Permission granted.")

                // Setup the camera since the permission is available
                camConfig.initializeCamera()

                // v1.2：相机已授权时，顺带问一次读相册权限（只问一次）
                requestMediaPermissionIfNeeded()
            }
            shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) -> {

                Log.i(TAG, "The user has default denied camera permission.")

                // Don't build and show a new dialog if it's already visible
                if (cameraPermissionDialog != null && cameraPermissionDialog!!.isShowing) return
                val builder = MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.camera_permission_dialog_title)
                    .setMessage(R.string.camera_permission_dialog_message)
                val positiveClicked = AtomicBoolean(false)

                // Open the settings menu for the current app
                builder.setPositiveButton(R.string.settings) { _: DialogInterface?, _: Int ->
                    positiveClicked.set(true)
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    val uri = Uri.fromParts(
                        "package",
                        packageName, null
                    )
                    intent.data = uri
                    startActivity(intent)
                }
                builder.setNegativeButton(R.string.cancel, null)
                builder.setOnDismissListener {

                    // The dialog could have either been dismissed by clicking on the
                    // background or by clicking the cancel button. So in those cases,
                    // the app should exit as the app depends on the camera permission.
                    if (!positiveClicked.get()) {
                        finish()
                    }
                }
                cameraPermissionDialog = builder.showIgnoringShortEdgeMode()
            }

            // Request for the permission (Android will actually popup the permission
            // dialog in this case)
            else -> {
                Log.i(TAG, "Requesting permission from user...")

                // v1.2：相机 + 读相册一起问（读相册只问一次，见 requestMediaPermissionIfNeeded）
                val wanted = mutableListOf(Manifest.permission.CAMERA)
                if (::filmController.isInitialized &&
                    !hasMediaReadPermission() && !filmController.mediaPermissionAsked
                ) {
                    filmController.markMediaPermissionAsked()
                    wanted.add(mediaReadPermission)
                }
                requestPermissionLauncher.launch(wanted.toTypedArray())
            }
        }

        audioPermissionDialog?.let { dialog ->
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.RECORD_AUDIO
                ) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                if (dialog.isShowing) {
                    dialog.dismiss()
                }
            }
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        // there are no camera controls in qr mode
        if (camConfig.isQRMode) {
            return super.onKeyUp(keyCode, event)
        }

        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_CAMERA -> {
                // performClick() ignores both, so check them: a key may only do what a tap could
                if (captureButton.isShown && captureButton.isEnabled) {
                    captureButton.performClick()
                }
            }
            KeyEvent.KEYCODE_FOCUS -> {
                // cancel any manual focus
                // CameraX will start the continuous autofocus (if supported) automatically
                previewView.controller?.cameraControl?.cancelFocusAndMetering()
            }
            KeyEvent.KEYCODE_ZOOM_IN -> {
                cameraControl.zoomIn()
            }
            KeyEvent.KEYCODE_ZOOM_OUT -> {
                cameraControl.zoomOut()
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            // Pretend as if the event was handled by the app (avoid volume bar from appearing)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        resumeOrientationSensor()
        // Check camera permission again if the user switches back to the app (maybe
        // after enabling/disabling the camera permission in Settings)
        // Will also be called by Android Lifecycle when the app starts up
        checkPermissions()

        if (camConfig.isQRMode) {
            startFocusTimer()
        }

        if (this !is SecureActivity) {
            camConfig.fetchLastCapturedItemFromSharedPrefs()
        }

        updateThumbnail()

        if (camConfig.requireLocation) {
            requestLocation()
        }

        // v1 胶片机：取景器颗粒浮层开始动（v1.4 起颗粒浮层已去掉，调用是空操作）
        startFilmGrainAnimation()

        // If the preview of video capture activity isn't showing
        if (!(this is VideoCaptureActivity && thirdOption.isVisible)) {
            if (!isQRDialogShowing) {
                if (hasCameraPermission()) {
                    camConfig.initializeCamera(true)
                } else {
                    Log.i(TAG, "Leaving the camera uninitialized until the permission is granted.")
                }
            }
        }
    }

    val requiresVideoModeOnly: Boolean
        get() {
            return this is VideoOnlyActivity || this is VideoCaptureActivity
        }

    override fun onPause() {
        super.onPause()

        // v1 胶片机：退到后台时停掉颗粒动画，省电
        stopFilmGrainAnimation()

        // Leaving a mode switch waiting on an animation that will never finish would strand the
        // strip on a mode the camera never entered.
        tabLayout.settleNow()
        pauseOrientationSensor()

        // The countdown would otherwise keep ticking while the app is in the background and fire a
        // capture into a camera that has already been unbound.
        cdTimer.cancelTimer()
        if (camConfig.isQRMode) {
            cancelFocusTimer()
        } else {
            imageCapturer.cancelPendingCaptureRequest()
        }
        if (camConfig.requireLocation) {
            application.dropLocationUpdates()
        }
        lastFrame = null
        framePrefetchedAt = 0
    }

    lateinit var gestureDetector: GestureDetector

    @SuppressLint("ClickableViewAccessibility")
    /** 在线更新（v0.6.0）：新版下载完成时校验 SHA-256，通过就弹安装。 */
    private val updateDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val id = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            AppUpdate.onDownloadComplete(this@MainActivity, id)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        snackBar = Snackbar.make(binding.root, "", Snackbar.LENGTH_LONG)

        gestureDetector = GestureDetector(this, this)

        camConfig = CamConfig(this)
        cameraControl = CameraControl(camConfig)
        mainOverlay = binding.mainOverlay
        // v1 胶片机：必须在 ImageCapturer 之前初始化（拍照时要读当前档案）
        filmController = FilmController(this)
        // v1.54.0 首次进入检测镜头（多机型适配第一步）：后台线程读
        // CameraCharacteristics 元数据（不需要相机权限、不打开相机），
        // 结果存 film_prefs、打 LensProbe 日志；本轮只探测记录，
        // 不改焦段行为（档位、裁切、变焦仍是写死的 15 Pro 配置）。
        // 首次进入才跑一次，跑完弹一行 Toast 告诉用户检测到了几颗镜头。
        LensProbe.probeOnFirstLaunch(this) { result ->
            val text = if (result.succeeded && result.back.isNotEmpty()) {
                val equiv = result.backEquivMm
                if (equiv.isNotEmpty()) {
                    "已检测到后摄镜头：" + equiv.joinToString(" / ") { "${it}mm" } + "（等效）"
                } else {
                    "已检测到 ${result.back.size} 颗后摄镜头"
                }
            } else if (result.succeeded) {
                "未检测到后摄镜头"
            } else {
                "镜头检测失败，将使用默认焦段配置"
            }
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
        imageCapturer = ImageCapturer(this)
        videoCapturer = VideoCapturer(this)
        thirdOption = binding.thirdOption
        previewLoader = binding.previewLoading
        imagePreview = binding.imagePreview
        previewView = binding.preview
        previewView.scaleType = PreviewView.ScaleType.FIT_START
        // v1.15.0 GPU LUT 预览：Android 13+ 才切 COMPATIBLE 模式（TextureView），
        // 这样 RenderEffect（AGSL shader）才能作用到取景画面上；
        // SurfaceView 有独立 surface，效果挂不上。低版本保持默认 PERFORMANCE。
        if (LutPreviewEffect.isSupported()) {
            previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        previewContainer = binding.previewContainer
        bottomOverlay = binding.bottomOverlay

        tabLayout = binding.cameraModeTabs

        tabLayout.setOnTouchListener { _, motionEvent ->
            if (motionEvent.action == MotionEvent.ACTION_UP) {
                val tab = tabLayout.getTabAtX(tabLayout.scrollX)
                finalizeMode(tab)
                return@setOnTouchListener true
            }

            return@setOnTouchListener false
        }

        timerView = binding.timer
        previewView.previewStreamState.observe(this) { state: StreamState ->
            if (state == StreamState.STREAMING) {
                hidePreviewTransition()
                camConfig.reloadSettings()

                restartRecordingIfPermissionsWasUnavailable()
            } else {
                showPreviewTransition()
            }
        }
        flipCameraCircle = binding.flipCameraCircle

        flipCamIcon = binding.flipCameraIconContent

        var tapDownTimestamp: Long = 0
        flipCameraCircle.setOnTouchListener { _, event ->
            when (event?.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (tapDownTimestamp == 0L) {
                        tapDownTimestamp = System.currentTimeMillis()
                        flipCameraCircle.animate().scaleXBy(0.05f).setDuration(300).start()
                        flipCameraCircle.animate().scaleYBy(0.05f).setDuration(300).start()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dif = System.currentTimeMillis() - tapDownTimestamp
                    if (dif < 300) {
                        flipCameraCircle.performClick()
                    }

                    tapDownTimestamp = 0
                    flipCameraCircle.animate().cancel()
                    flipCameraCircle.animate().scaleX(1f).setDuration(300).start()
                    flipCameraCircle.animate().scaleY(1f).setDuration(300).start()
                }
                else -> {
                }
            }
            true
        }
        flipCameraCircle.setOnClickListener {
            resetAutoSleep()
            if (camConfig.isQRMode) {
                camConfig.scanAllCodes = !camConfig.scanAllCodes
                return@setOnClickListener
            }

            if (videoCapturer.isRecording) {
                videoCapturer.isPaused = !videoCapturer.isPaused
                return@setOnClickListener
            }

            val flipCameraIcon: ImageView = binding.flipCameraIcon
            val rotation: Float = if (flipCameraIcon.rotation < 180) {
                180f
            } else {
                360f
            }

            val rotate = RotateAnimation(
                0F,
                rotation,
                Animation.RELATIVE_TO_SELF,
                0.5f,
                Animation.RELATIVE_TO_SELF,
                0.5f
            )
            rotate.duration = 400
            rotate.interpolator = LinearInterpolator()

            it.startAnimation(rotate)
            camConfig.toggleCameraSelector()
            updateFilmFlipButton()
        }
        // v1.2：左下角缩略图的点击/长按挂在 thirdOption（FrameLayout）上。
        // 圆形环视图已删（见 activity_main.xml），照片本身就是按钮。
        thirdOption.setOnClickListener {
            resetAutoSleep()
            if (videoCapturer.isRecording) {
                imageCapturer.takePicture()
            } else if (this is SecureMainActivity) {
                // 锁屏相机走原来的内置相册，不把安全模式的照片递给系统相册
                openGallery()
                Log.i(TAG, "Attempting to open gallery...")
            } else {
                // v1.36.0 相册：左下角缩略图打开「影」相册，不再跳系统相册
                openAlbum()
            }
        }

        thirdOption.setOnLongClickListener {
            if (videoCapturer.isRecording) {
                imageCapturer.takePicture()
            } else {
                shareLatestMedia()

            }

            return@setOnLongClickListener true
        }

        captureButton = binding.captureButton
        captureButton.setOnClickListener {
            resetAutoSleep()

            // A mode the strip is still settling into has not reached the camera yet, and this
            // would otherwise capture in the mode being left behind.
            tabLayout.settleNow()

            if (camConfig.isVideoMode) {
                if (videoCapturer.isRecording) {
                    videoCapturer.stopRecording()
                } else {
                    videoCapturer.startRecording()
                }
            } else if (camConfig.isQRMode) {
                camConfig.toggleTorchState()
                if (camConfig.isTorchOn) {
                    setCaptureButtonIcon(R.drawable.torch_on_button, R.string.turn_torch_off)
                } else {
                    setCaptureButtonIcon(R.drawable.torch_off_button, R.string.turn_torch_on)
                }
            } else {
                if (timerDuration == 0) {
                    // v1 胶片机：快门按压动画 + 取景器白闪
                    playFilmShutterAnimation()
                    imageCapturer.takePicture()
                } else {
                    if (cdTimer.isRunning) {
                        cdTimer.cancelTimer()
                    } else {
                        cdTimer.startTimer()
                    }
                }
            }
        }

        cancelButtonView = binding.cancelButton

        exposureBar = binding.exposureBar
        exposureBar.setMainActivity(this)

        exposureBarPanel = binding.exposureBarPanel

        qrOverlay = binding.qrOverlay

        threeButtons = binding.threeButtons
        settingsIcon = binding.settingsOption
        // v1 胶片机 UI（选择器、顶部闪光灯、日期戳、颗粒浮层）
        initFilmUi()
        // AI 分析期间按返回 = 取消这次分析（平时不启用，不影响正常返回）。
        onBackPressedDispatcher.addCallback(this, aiAnalyzingBackCallback)
        settingsIcon.setOnClickListener {
            if (!camConfig.isQRMode) {
                // v1.44.0：展开状态用箭头朝向表示——打开设置时箭头转 180°，
                // 设置关掉时转回来（弹窗盖在上面，快门位置不动）。
                settingsIcon.animate().rotation(180f).setDuration(200).start()
                settingsDialog.show()
            }
        }

        settingsIcon.viewTreeObserver.addOnGlobalLayoutListener(
            object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    rootView.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    val displayCutout = window.decorView.rootWindowInsets.displayCutout
                    val layoutParams = (settingsIcon.layoutParams as RelativeLayout.LayoutParams)

                    val rect = if (displayCutout?.boundingRects?.isNotEmpty() == true)
                        displayCutout.boundingRects.first() else null

                    val windowsSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        windowManager.currentWindowMetrics.bounds
                    } else {
                        val size = Point()
                        // defaultDisplay isn't deprecated below API 30 as highlighted by the IDE
                        // and this code would only execute if it is (Hint: enclosing if-block)
                        @Suppress("DEPRECATION")
                        windowManager.defaultDisplay.getRealSize(size)
                        Rect(0, 0, size.x, size.y)
                    }

                    if (rect == null || rect.left <= 0 || rect.right == windowsSize.right) {
                        layoutParams.addRule(RelativeLayout.CENTER_HORIZONTAL)
                    } else {
                        layoutParams.addRule(RelativeLayout.ALIGN_PARENT_LEFT)
                    }
                }
            })

        exposurePlusIcon = binding.exposurePlusIcon
        exposureNegIcon = binding.exposureNegIcon

        // v1.11：zoomInIcon / zoomOutIcon 已随 zoom 拉条去掉

        previewGrid = binding.previewGrid
        previewGrid.setMainActivity(this)

        rootView = binding.root

        mainFrame = binding.mainFrame

        qrScanToggles = binding.qrScanToggles

        var isInsetSet = false

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, windowInsets ->
            val insets = windowInsets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars())

            view.layoutParams = (view.layoutParams as ViewGroup.MarginLayoutParams).let {
                it.setMargins(
                    insets.left,
                    0,
                    insets.right,
                    0,
                )

                it
            }

            bottomNavigationBarPadding = insets.bottom

            // v1.1: 快门行（threeButtons）直接贴底，底部留出手势条高度 + 12dp。
            // 之前它用 layout_above 锚在模式条上，模式条在 v1 里被隐藏（gone）
            // 后锚点失效，RelativeLayout 会把失去垂直锚点的 View 顶到父布局顶部，
            // 快门/缩略图/翻转整行就跑到屏幕上方去了。
            threeButtons.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = insets.bottom +
                    (12 * resources.displayMetrics.density).toInt()
            }

            if (insets.top != 0 && !isInsetSet) {
                mainFrame.layoutParams =
                    (mainFrame.layoutParams as ViewGroup.MarginLayoutParams).let {
                        it.setMargins(
                            it.leftMargin,
                            (8 * resources.displayMetrics.density.toInt()) + insets.top,
                            it.rightMargin,
                            it.bottomMargin,
                        )

                        it
                    }

                qrScanToggles.layoutParams =
                    (qrScanToggles.layoutParams as ViewGroup.MarginLayoutParams).let {
                        it.setMargins(
                            it.leftMargin,
                            (16 * resources.displayMetrics.density.toInt()) +
                                    insets.top,
                            it.rightMargin,
                            it.bottomMargin,
                        )

                        it
                    }

                isInsetSet = true
            }

            WindowInsetsCompat.CONSUMED
        }

        setContentView(binding.getRoot())

        WindowInsetsControllerCompat(window, rootView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        enableEdgeToEdge()

        cdTimer = binding.cTimer
        cdTimer.setMainActivity(this)

        cbText = binding.captureButtonText
        cbCross = binding.captureButtonCross

        val themedContext = DynamicColors.wrapContextIfAvailable(this, R.style.Theme_SettingsDialog)
        settingsDialog = SettingsDialog(this, themedContext)
        // v1.44.0：设置弹窗关掉时，左上角箭头转回 0°（和打开时的 180° 对应）。
        // v1.62.0：同时恢复设置图标可见。注意 Dialog 只有一个 dismiss 监听位：
        // 之前 SettingsDialog.init 里也 set 过一个只恢复可见性的监听，被这里
        // 的覆盖掉了，收起后图标一直保持 show() 时设的 INVISIBLE——这就是
        // 1.61.0 上“展开再收起后设置按钮消失”的原因。两个行为合在这一个监听里。
        settingsDialog.setOnDismissListener {
            settingsIcon.animate().rotation(0f).setDuration(200).start()
            settingsIcon.visibility = View.VISIBLE
        }

        SystemSettingsObserver(lifecycle,Settings.System.ACCELEROMETER_ROTATION,this) {
            forceUpdateOrientationSensor()
        }

        focusRing = binding.focusRing

        micOffIcon = binding.micOff

        previewView.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    previewView.viewTreeObserver.removeOnPreDrawListener(this)
                    repositionTabLayout()
                    return true
                }
            }
        )

        moreOptionsToggle = binding.moreOptions
        moreOptionsToggle.setOnClickListener {
            camConfig.showMoreOptionsForQR()
        }

        qrToggle = binding.qrScanToggle
        qrToggle.mActivity = this
        qrToggle.key = BarcodeFormat.QR_CODE.name

        dmToggle = binding.dataMatrixToggle
        dmToggle.mActivity = this
        dmToggle.key = BarcodeFormat.DATA_MATRIX.name

        cBToggle = binding.pdf417Toggle
        cBToggle.mActivity = this
        cBToggle.key = BarcodeFormat.PDF_417.name

        azToggle = binding.aztecToggle
        azToggle.mActivity = this
        azToggle.key = BarcodeFormat.AZTEC.name

        camConfig.loadSettings()

        gCircle = binding.gCircle
        gAngleTextView = binding.gCircleText

        gLineX = binding.gCircleLineX
        gLineZ = binding.gCircleLineZ

        gLeftDash = binding.gCircleLeftDash
        gRightDash = binding.gCircleRightDash

        gCircleFrame = binding.gCircleFrame

        muteToggle = binding.muteToggle
        muteToggle.setOnClickListener {
            if (videoCapturer.isMuted) {
                videoCapturer.unmuteRecording()
                setMuteToggleState(muted = false)
                showMessage(R.string.video_audio_recording_unmuted)
            } else {
                videoCapturer.muteRecording()
                setMuteToggleState(muted = true)
                showMessage(R.string.video_audio_recording_muted)
            }
        }

        // v1.65.0 开场动画：lin 2026-12-04 说先留着，以后再说。
        // 代码留着（showIntroIfNeeded），这里先关掉，直接查一次新版；
        // 想启用时把 INTRO_ENABLED 改回 true。
        if (INTRO_ENABLED) showIntroIfNeeded() else launchStartupChecks()

        // v1.65.0 入场：冷启动时整个界面淡入 350ms（只在首次创建时跑一次，
        // 旋转重建不重复；首次弹窗在上面时淡入照常在后面跑，不冲突）。
        if (savedInstanceState == null) {
            binding.root.alpha = 0f
            binding.root.animate().alpha(1f).setDuration(350).start()
        }

        // v0.6.0 在线更新：注册下载完成广播（只接我们自己下的那个包）。
        ContextCompat.registerReceiver(
            this, updateDownloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun repositionTabLayout() {

        threeButtons.visibility = View.VISIBLE

        tabLayout.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {

                    tabLayout.viewTreeObserver
                        .removeOnPreDrawListener(
                            this
                        )

                    val previewHeight169 = previewContainer.width * 16 / 9

                    val extraHeight169 = previewContainer.height -
                            previewHeight169 -
                            tabLayout.height -
                            10 * resources.displayMetrics.density.toInt()

                    // When there's no extra space in 16:9 for even the bottom nav bar to be present without
                    // obscuring the preview or if there's sufficient space for the entire bottom UI to exist
                    val shouldSnapAboveBottomNav = extraHeight169 < bottomNavigationBarPadding
                            || extraHeight169 >= (threeButtons.height + tabLayout.height + tabLayout.marginTop)

                    tabLayout.layoutParams =
                        (tabLayout.layoutParams as ViewGroup.MarginLayoutParams).let {

                            it.setMargins(
                                it.leftMargin,
                                it.topMargin,
                                it.rightMargin,
                                if (shouldSnapAboveBottomNav) {
                                    bottomNavigationBarPadding
                                } else {
                                    extraHeight169
                                }
                            )

                            it
                        }

                    return true
                }

            })
    }

    fun finalizeMode(tab: TabLayout.Tab? = null) {

        // The strip is untouchable during a recording but not while its start sound still plays, and
        // rebinding the camera there starts the queued recording on a dead recorder. The touch may
        // already have dragged the strip, so put it back on the mode the camera is really in.
        if (videoCapturer.isRecording) {
            tabLayout.getTabForMode(camConfig.currentMode)?.let {
                tabLayout.goToTab(it)
            }
            return
        }

        val selectedTab = tab ?: tabLayout.selectedTab
        if (selectedTab != null) {
            val mode = selectedTab.tag as CameraMode

            // Blurred while the strip is still gliding, not once the camera has gone: the rebind
            // holds the main thread for half a second, so a transition left to the stream state
            // would only reach the screen after the wait it is there to explain. Guarded on the
            // mode really changing, since nothing would rebind to take it back down again.
            if (mode != camConfig.currentMode) {
                showPreviewTransition()
            }

            // switchMode() puts the strip on the mode the camera actually ended up in, which is a
            // different one when an extension fails to bind.
            tabLayout.goToTab(selectedTab) {
                if (mode != camConfig.currentMode) {
                    camConfig.switchMode(mode)
                } else if (
                    transitionShown &&
                    previewView.previewStreamState.value == StreamState.STREAMING
                ) {
                    // A transition raised for a switch this tap has just cancelled, over a camera
                    // that never stopped streaming: nothing is left to rebind and take it down.
                    hidePreviewTransition()
                }
            }

            resetAutoSleep()
        }
    }

    /** Shows the pending self-timer duration on the capture button, where it applies at all. */
    fun updateSelfTimerBadge() {
        cbText.text = if (timerDuration == 0) "" else "${timerDuration}s"
        // isVideoMode covers the video-only activities too, whatever mode they are nominally in.
        val applies = timerDuration != 0 && !camConfig.isQRMode && !camConfig.isVideoMode
        cbText.visibility = if (applies) View.VISIBLE else View.INVISIBLE
    }

    fun restartRecordingWithMicPermission() {
        restartRecordingWithAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun shareLatestMedia() {
        if (this is SecureActivity) {
            showMessage(R.string.sharing_not_allowed)
            return
        }

        val item = camConfig.lastCapturedItem
        if (item == null) {
            showMessage(R.string.please_wait_for_image_to_get_captured_before_sharing)
            return
        }

        shareCapturedItem(this, item)?.let { showMessage(it) }
    }

    open fun bytesToHex(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "" // outLen will be wrong for empty inputs

        // Represent bytes as a grid of hex digits:
        // Add a space between every byte
        // Double space every 4 bytes (unless end or newline)
        // Add a newline every 8 bytes (unless end)

        var outLen = bytes.size * 3 - 1 // 2 hex digits + 1 space/newline per byte (except last)
        outLen += bytes.size / 8 // One double space per row except the last incomplete row
        if (bytes.size % 8 > 4) {
            outLen += 1 // One double space for the last incomplete row, if it has >4 columns
        }

        val hexChars = CharArray(outLen)
        var j = 0 // Output index

        for (i in bytes.indices) {
            val byte = bytes[i].toInt() and 0xFF
            hexChars[j++] = hexArray[byte ushr 4]
            hexChars[j++] = hexArray[byte and 0x0F]

            if (i == bytes.lastIndex) break // No trailing whitespace
            if (i % 8 == 7) {
                hexChars[j++] = '\n'
            } else {
                hexChars[j++] = ' '
                if (i % 4 == 3) hexChars[j++] = ' '
            }
        }

        return String(hexChars)
    }

    private var isQRDialogShowing = false

    fun onScanResultSuccess(rawText: String, rawBytes: () -> ByteArray) {

        if (isQRDialogShowing) return

        isQRDialogShowing = true

        val hString = bytesToHex(rawBytes())

        runOnUiThread {
            val builder = MaterialAlertDialogBuilder(this)
            val dialogBinding = ScanResultDialogBinding.inflate(layoutInflater)
            builder.setView(dialogBinding.root)

            val tabLayout: TabLayout = dialogBinding.encodingTabs
            val textView = dialogBinding.scanResultText

            val intentView = Intent(Intent.ACTION_VIEW, rawText.toUri())

            if (packageManager.resolveActivity(intentView, 0L) != null) {
                dialogBinding.openWith.setOnClickListener {
                    val chooser = Intent.createChooser(intentView, getString(R.string.open_with))
                    startActivity(chooser)
                }
            } else {
                dialogBinding.openWith.visibility = View.GONE
            }

            tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {

                override fun onTabSelected(tab: TabLayout.Tab?) {
                    when (tab?.text.toString()) {
                        "Binary" -> {
                            textView.autoLinkMask = 0
                            textView.text = hString
                        }

                        "UTF-8" -> {
                            textView.autoLinkMask =
                                Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES
                            textView.text = rawText
                        }
                    }
                }

                override fun onTabReselected(tab: TabLayout.Tab?) {}

                override fun onTabUnselected(tab: TabLayout.Tab?) {}
            })

            tabLayout.addTab(tabLayout.newTab().apply {
                text = "UTF-8"
            })

            tabLayout.addTab(tabLayout.newTab().apply {
                text = "Binary"
            })

            val ctc: ImageButton = dialogBinding.copyQrText
            ctc.setOnClickListener {
                val clipboardManager = getSystemService(
                    Context.CLIPBOARD_SERVICE
                ) as ClipboardManager
                val clipData = ClipData.newPlainText(
                    "text",
                    textView.text
                )
                clipboardManager.setPrimaryClip(clipData)

                showMessage(getString(R.string.copied_text_to_clipboard))
            }

            val sButton: ImageButton = dialogBinding.shareQrText
            sButton.setOnClickListener {
                val sIntent = Intent(Intent.ACTION_SEND)
                sIntent.type = "text/plain"
                sIntent.putExtra(Intent.EXTRA_TEXT, textView.text.toString())
                startActivity(
                    Intent.createChooser(
                        sIntent,
                        getString(R.string.share_text_via)
                    )
                )
            }

            builder.setOnDismissListener {
                isQRDialogShowing = false
                camConfig.startCamera(true)
            }

            camConfig.cameraProvider?.unbindAll()

            builder.showIgnoringShortEdgeMode()
        }
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)

        if (event.action == MotionEvent.ACTION_DOWN) return true else if (event.action == MotionEvent.ACTION_UP) {

            if (wasSwiping) {
                wasSwiping = false
                return wasSwiping
            }

            // v1.2：点取景器空白处收起参数滑条（对焦照常进行）
            collapseFilmParamPanel()

            if (camConfig.isQRMode)
                return false

            val x = event.x
            val y = event.y

            val autoFocusPoint = previewView.meteringPointFactory.createPoint(x, y)
            animateFocusRing(x, y)

            val focusBuilder = FocusMeteringAction.Builder(autoFocusPoint)

            if (!camConfig.isVideoMode) {
                camConfig.mPlayer.playFocusStartSound()
            }

            if (camConfig.focusTimeout == 0L) {
                focusBuilder.disableAutoCancel()
            } else {
                focusBuilder.setAutoCancelDuration(camConfig.focusTimeout, TimeUnit.SECONDS)
            }

            camConfig.camera!!.cameraControl.startFocusAndMetering(focusBuilder.build())

            exposureBar.showPanel()
            return v.performClick()
        }
        return true
    }

    // v1.11：手动放大已禁用——onScale / onScaleBegin / onScaleEnd 整个删掉，
    // 双指缩放不再触发任何变焦；焦段只走固定档位（24/35/50/85）。

    private fun rotateView(view: View?, angle: Float) {
        if (view != null) {
            view.animate().cancel()

            // Ensuring that the rotation seems continuous
            if (view.rotation == 0f && angle == 270f)
                view.rotation = 360f

            if (view.rotation == 270f && angle == 0f)
                view.rotation = -90f

            view.animate()
                .rotation(angle)
                .setDuration(400)
                .setInterpolator(LinearInterpolator())
                .start()
        }
    }

    @SuppressLint("RestrictedApi")
    override fun onOrientationChange(orientation: Int) {

        val tr = when (orientation) {
            in 45..134 -> Surface.ROTATION_270
            in 135..224 -> Surface.ROTATION_180
            in 225..314 -> Surface.ROTATION_90
            else -> Surface.ROTATION_0
        }

        camConfig.imageCapture?.targetRotation = tr
        camConfig.videoCapture?.targetRotation = tr
        camConfig.iAnalyzer?.targetRotation = tr

        if (videoCapturer.isRecording) return

        var iconRotation = (360f - ((orientation - getRotation() + 360) % 360)) % 360

        // Rotate views that should rotate irrespective of the auto-rotate setting
        rotateView(gCircleFrame, iconRotation)

        // Set iconRotation to 0
        if (Settings.System.getInt(
                contentResolver,
                Settings.System.ACCELEROMETER_ROTATION, 0
            ) != 1
        ) {
            iconRotation = 0f
        }

        // Rotate views that shouldn't be affected by the auto rotate setting
        // (Rotates back to 0 when the auto rotate gets toggled to off when the app
        // is running)
        rotateView(flipCameraCircle, iconRotation)
        rotateView(cancelButtonView, iconRotation)
        rotateView(thirdOption, iconRotation)

        rotateView(exposurePlusIcon, iconRotation)
        rotateView(exposureNegIcon, iconRotation)
        // v1.11：zoomInIcon / zoomOutIcon 已随 zoom 拉条去掉
        rotateView(settingsDialog.settingsFrame, iconRotation)

        rotateView(micOffIcon, iconRotation)
        rotateView(muteToggle, iconRotation)
    }

    lateinit var camConfig: CamConfig
    private lateinit var cameraControl: CameraControl

    companion object {
        private const val TAG = "GOCam"
        private const val autoCenterFocusDuration = 2000L
        private val hexArray = "0123456789ABCDEF".toCharArray()

        private const val SWIPE_THRESHOLD = 100
        private const val SWIPE_VELOCITY_THRESHOLD = 100

        private const val GYRO_VIBE_WAIT_TIME = 250L

        private const val PREFETCH_FRESHNESS_MS = 2_000L

        // v1.2 参数条：滑条面板当前打开的入口。
        private const val FILM_PARAM_MODE_TEMP = "temp"
        private const val FILM_PARAM_MODE_EXP = "exp"

        // v1.14.0 全自动：推荐的新相机要连续稳定这么久才真换，避免临界场景下来回跳。
        private const val AUTO_CAMERA_STABLE_MS = 2000L

        // One preview frame at 30fps, the wait for the camera to fill the surface again.
        private const val FRAME_COPY_RETRY_DELAY_MS = 33L
        private const val FRAME_COPY_RETRIES = 3
    }

    override fun onDown(e: MotionEvent): Boolean {
        return false
    }

    override fun onShowPress(e: MotionEvent) {}

    override fun onSingleTapUp(e: MotionEvent): Boolean {
        return false
    }

    override fun onScroll(
        e1: MotionEvent?,
        e2: MotionEvent,
        distanceX: Float,
        distanceY: Float
    ): Boolean {
        return false
    }

    override fun onLongPress(e: MotionEvent) {}

    override fun onFling(
        e1: MotionEvent?,
        e2: MotionEvent,
        velocityX: Float,
        velocityY: Float
    ): Boolean {

        var result = false
        try {
            e1 ?: return false

            val diffY = e2.y - e1.y
            val diffX = e2.x - e1.x

            if (abs(diffX) > abs(diffY)) {
                if (abs(diffX) > SWIPE_THRESHOLD && abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                    if (diffX > 0) {
                        onSwipeRight()
                    } else {
                        onSwipeLeft()
                    }
                    result = true
                }
            } else if (abs(diffY) > SWIPE_THRESHOLD && abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                if (diffY > 0) {
                    onSwipeBottom()
                } else {
                    onSwipeTop()
                }
                result = true
            }
        } catch (exception: Exception) {
            exception.printStackTrace()
        }
        return result
    }

    private fun onSwipeBottom() {
        if (cdTimer.isRunning) return
        wasSwiping = true
        if (settingsDialog.isShowing) return

        if (camConfig.isQRMode) {
            if (!camConfig.scanAllCodes) {
                camConfig.showMoreOptionsForQR()
            }
        } else {
            if (settingsIcon.isEnabled) {
                settingsIcon.performClick()
            }
        }
    }

    private fun onSwipeRight() {

        if (cdTimer.isRunning || videoCapturer.isRecording)
            return

        if (this is VideoOnlyActivity) return

        wasSwiping = true
        if (settingsDialog.isShowing) return


        val i = tabLayout.selectedTabPosition - 1

        Log.i(TAG, "onSwipeRight $i")
        tabLayout.getTabAt(i)?.let {
            finalizeMode(it)
        }

        // v1 胶片机：没有模式条时，左右滑动切换胶片机
        if (tabLayout.tabCount == 0) {
            cycleFilmLook(-1)
        }
    }

    private fun onSwipeTop() {
        if (cdTimer.isRunning || videoCapturer.isRecording) return
        wasSwiping = true
        // v1.64.2：面板开着时上滑是滚列表，不收起面板（收起只剩点面板外和返回键）。
        if (settingsDialog.isShowing) return
        settingsDialog.slideDialogUp()
    }

    private fun onSwipeLeft() {
        if (cdTimer.isRunning || videoCapturer.isRecording) return

        if (this is VideoOnlyActivity) return

        wasSwiping = true
        if (settingsDialog.isShowing) return

        val i = tabLayout.selectedTabPosition + 1
        tabLayout.getTabAt(i)?.let {
            finalizeMode(it)
        }

        // v1 胶片机：没有模式条时，左右滑动切换胶片机
        if (tabLayout.tabCount == 0) {
            cycleFilmLook(1)
        }
    }

    override fun onSingleTapConfirmed(p0: MotionEvent): Boolean {
        return false
    }

    override fun onDoubleTap(p0: MotionEvent): Boolean {
        return false
    }

    override fun onDoubleTapEvent(p0: MotionEvent): Boolean {
        return false
    }

    fun showMessage(@StringRes msg: Int, action: String? = null, callback: View.OnClickListener? = null) {
        showMessage(getString(msg), action, callback)
    }

    /**
     * The icon in the left circle stands for whatever [flipCameraCircle] does right now — flip
     * the camera, pause/resume the recording, or toggle scanning of every barcode format. Swap
     * its description together with its drawable so that it is never announced as the wrong
     * button.
     */
    fun setFlipCameraIcon(@DrawableRes icon: Int, @StringRes description: Int) {
        flipCamIcon.setImageResource(icon)
        flipCamIcon.contentDescription = getString(description)
    }

    /**
     * The big middle button is a shutter, a record/stop button and a torch switch depending on
     * the mode, so its description has to travel with its drawable exactly like the one in
     * [setFlipCameraIcon] does.
     */
    fun setCaptureButtonIcon(@DrawableRes icon: Int, @StringRes description: Int) {
        captureButton.setImageResource(icon)
        captureButton.contentDescription = getString(description)
    }

    /**
     * v1.2：左下角按钮的无障碍描述。原来这里还会换 thirdCircle 的图标
     * （录像时变成快门）；圆形环视图已删，图标换不成了，只换描述——
     * 录像时按钮仍显示缩略图照片，但读屏会报「拍照」，和实际行为一致。
     */
    fun setThirdCircleIcon(@DrawableRes icon: Int, @StringRes description: Int) {
        thirdOption.contentDescription = getString(description)
    }

    /**
     * The mute toggle signals its state through an icon, a background colour and a tooltip, and a
     * tooltip is supplementary text rather than a view's label, so the state was never described
     * to accessibility services at all. Set all four together here so they cannot drift apart.
     */
    fun setMuteToggleState(muted: Boolean) {
        muteToggle.setImageResource(if (muted) R.drawable.mic_off else R.drawable.mic_on)
        muteToggle.setBackgroundColor(
            if (muted) getColor(android.R.color.darker_gray) else getColor(R.color.red)
        )
        muteToggle.tooltipText = getString(
            if (muted) R.string.tap_to_unmute_audio else R.string.tap_to_mute_audio
        )
        muteToggle.contentDescription = getString(
            if (muted) R.string.unmute_audio else R.string.mute_audio
        )
    }

    fun showMessage(msg: String, action: String? = null, callback: View.OnClickListener? = null) {
        snackBar.apply {
            setText(msg)
            setAction(action, callback)
            show()
        }
    }


    fun indicateLocationProvidedIsDisabled() {
        showMessage(getString(R.string.location_is_disabled),
            if (this !is SecureMainActivity) getString(R.string.enable) else null
        ) {
            enableLocationLauncher.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // The activity declares configChanges for orientation, so nothing else refreshes
        // rotation-dependent state.
        // The preview follows the window; the capture use cases follow the sensor and are updated
        // by onOrientationChange.
        camConfig.preview?.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
        camConfig.camera?.cameraInfo?.let {
            previewView.applyPreviewRatio(camConfig.aspectRatio, it)
        }

        rootView.post { sensorNotifier?.notifyListeners() }
    }

    private fun pauseOrientationSensor() {
        SensorOrientationChangeNotifier
            .getInstance(this)?.remove(this)
    }

    private fun resumeOrientationSensor() {
        sensorNotifier?.addListener(this)
    }

    fun forceUpdateOrientationSensor() {
        sensorNotifier?.notifyListeners(true)
    }

    val sensorNotifier: SensorOrientationChangeNotifier?
        get() {
            return SensorOrientationChangeNotifier.getInstance(this)
        }

    fun getRotation(): Int {
        val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }

        return when (rotation) {
            Surface.ROTATION_90 -> 270
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 90
            else -> 0
        }
    }

    fun onDeviceAngleChange(xDegrees: Float, zDegrees: Float) {

        val reverseDirection = sensorNotifier?.mOrientation == 270 || sensorNotifier?.mOrientation == 180

        val xAngle = if (reverseDirection) {
            -xDegrees
        } else {
            xDegrees
        }

        val zAngle = zDegrees

        // If we are in photo mode and the countdown timer isn't running
        if (!(camConfig.isQRMode || camConfig.isVideoMode || cdTimer.isRunning)) {

            if (gCircle.rotation != xAngle) {
                gCircle.rotation = xAngle
                gLineZ.rotation = xAngle

                val absXAngle = abs(xAngle).toInt()

                gAngleTextView.text = getString(R.string.degree_format, absXAngle)
                if (xAngle == 0f) {
                    setThicknessOfGLines(4)
                    if (shouldGyroVibrate) {
                        shouldGyroVibrate = false
                        hasGyroVibrated = false
                        handler.postDelayed(gyroVibRunnable, GYRO_VIBE_WAIT_TIME)
                    }
                } else {
                    handler.removeCallbacks(gyroVibRunnable)
                    if (!hasGyroVibrated || absXAngle > 5) {
                        shouldGyroVibrate = true
                    }
                    setThicknessOfGLines(2)
                }
            }

            Log.i(TAG, "zAngle: $zAngle")

            val lzAngle = when {
                zAngle < -45 -> {
                    -45
                }
                zAngle > 45 -> {
                    45
                }
                else -> {
                    zAngle
                }
            }.toFloat()

            if (zAngle.toInt() == 0) {
                gLineX.setBackgroundResource(R.drawable.yellow_shadow_rect)
                gLineZ.visibility = View.GONE

                gLeftDash.setBackgroundResource(R.drawable.yellow_shadow_rect)
                gRightDash.setBackgroundResource(R.drawable.yellow_shadow_rect)

                gAngleTextView.setTextColor(ContextCompat.getColor(this, R.color.z_yellow))

            } else {
                gLineX.setBackgroundResource(R.drawable.white_shadow_rect)
                gLineZ.visibility = View.VISIBLE

                gLeftDash.setBackgroundResource(R.drawable.white_shadow_rect)
                gRightDash.setBackgroundResource(R.drawable.white_shadow_rect)

                gAngleTextView.setTextColor(ContextCompat.getColor(this, android.R.color.white))
            }

            val zOffset = (lzAngle / 60) * dp32

            gLineZ.layoutParams = (gLineZ.layoutParams as ViewGroup.MarginLayoutParams).let {
                it.setMargins(
                    it.leftMargin,
                    it.topMargin,
                    it.rightMargin,
                    zOffset.toInt(),
                )
                it
            }
        }
    }

    private val dp32 by lazy {
        32 * resources.displayMetrics.density
    }

    private fun setThicknessOfGLines(dp: Int) {
        val t = dp * resources.displayMetrics.density

        gLeftDash.layoutParams = gLeftDash.layoutParams.let {
            it.height = t.toInt()
            it
        }

        gRightDash.layoutParams = gRightDash.layoutParams.let {
            it.height = t.toInt()
            it
        }

        gLineX.layoutParams = gLineX.layoutParams.let {
            it.height = t.toInt()
            it
        }
    }

    private fun vibrateDevice(effect: Int = VibrationEffect.EFFECT_TICK) {
        val vibrator = getSystemService(Vibrator::class.java)
        vibrator?.vibrate(VibrationEffect.createPredefined(effect))
    }

    override fun onDestroy() {
        super.onDestroy()
        dismissAiAnalyzingOverlay()
        unregisterReceiver(updateDownloadReceiver)
        camConfig.stopAwaitingCameraReturn()
        SensorOrientationChangeNotifier.clearInstance()
        thumbnailLoaderExecutor.shutdownNow()
        frameCopyThread?.quitSafely()
    }

    fun locationCamConfigChanged(required: Boolean) {
        if (required) {
            requestLocation()
        } else {
            application.disableLocationFetching()
        }
    }

    private val enableLocationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // The snackbar that leads here outlives a mode switch, so geo-tagging can be off for the
        // mode this returns to
        if (camConfig.requireLocation) {
            requestLocation(application.isAnyLocationProvideActive())
        }
    }

    // Used to request permission from the user
    private val locationPermissionLauncher = registerForActivityResult(
        RequestMultiplePermissions()
    ) {
        if (!application.shouldAskForLocationPermission()) {
            requestLocation()
        } else {
            camConfig.requireLocation = false
        }
    }

    private fun requestLocation(reAttach: Boolean = false) {

        when {
            ActivityCompat.shouldShowRequestPermissionRationale(
                this, Manifest.permission.ACCESS_FINE_LOCATION
            ) && ActivityCompat.shouldShowRequestPermissionRationale(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) -> {
                MaterialAlertDialogBuilder(this).let {
                    it.setTitle(R.string.location_permission_dialog_title)
                    it.setMessage(R.string.location_permission_dialog_message)

                    if (this !is SecureActivity) {
                        it.setPositiveButton(R.string.settings) { _, _ ->
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            intent.data = Uri.fromParts("package", packageName, null)
                            this.startActivity(intent)
                        }
                    }

                    it.setOnDismissListener {
                        if (ContextCompat.checkSelfPermission(
                                this, Manifest.permission.ACCESS_COARSE_LOCATION
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            camConfig.requireLocation = false
                        }
                    }
                }.showIgnoringShortEdgeMode()
            }

            (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED
                    || ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
                    == PackageManager.PERMISSION_GRANTED) -> {
                application.requestLocationUpdates(reAttach)
            }
            else -> {
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    )
                )
            }
        }
    }

    private fun resetAutoSleep() {
        application.resetPreventScreenFromSleeping()
    }

    @Volatile var isStarted = false

    override fun onStart() {
        super.onStart()
        isStarted = true
    }

    override fun onStop() {
        isStarted = false
        // Stop explicitly rather than letting the unbind tear the recording down for us.
        if (this::videoCapturer.isInitialized && videoCapturer.isRecording) {
            updateLastFrame()
            videoCapturer.stopRecording()
        }
        super.onStop()
    }

    var isThumbnailLoaded = false

    // The capture that the thumbnail shows
    private var thumbnailItem: CapturedItem? = null

    fun showThumbnail(item: CapturedItem?, bitmap: Bitmap?) {
        // v1 胶片机：只有「新拍的」缩略图才飞入；回 App 时恢复旧缩略图不做动画
        val isNew = bitmap != null && item != null &&
            (thumbnailItem == null ||
                CapturedItems.fileKey(item.uri) != CapturedItems.fileKey(thumbnailItem!!.uri))
        imagePreview.setImageBitmap(bitmap)
        thumbnailItem = if (bitmap != null) item else null
        if (isNew) {
            imagePreview.scaleX = 0.6f
            imagePreview.scaleY = 0.6f
            imagePreview.alpha = 0f
            imagePreview.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).start()
        }
    }

    // ==================== v1 胶片机 ====================

    /** 初始化胶片机 UI：选择器、顶部闪光灯、日期戳、颗粒浮层、首次提示。 */
    private fun initFilmUi() {
        // 颗粒贴片：取景器已不再显示颗粒（2026-11-27 晚 lin），贴片留着备用，
        // 成片颗粒走烤片管线，不走这里
        filmGrainTiles = listOf(0L, 1L).map { seed ->
            BitmapDrawable(resources, FilmProcessor.grainTile(seed = seed)).apply {
                setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }
        buildFilmSelector()
        setupFilmSelectorSnap()
        initFilmModePicker()
        initAiStylePicker()
        initFilmPalette()
        refreshFilmModeUI()
        applyFilmPreview()
        initFilmParams()
        refreshAutoHint()
        updateFilmFlashButton()

        // v1.13：取景框圆角——PreviewView 裁成圆角矩形（半径和 CropFrameView
        // 的画布裁剪同值，见 dimens preview_corner_radius）。
        val previewCornerRadius = resources.getDimension(R.dimen.preview_corner_radius)
        binding.preview.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, previewCornerRadius)
            }
        }
        binding.preview.clipToOutline = true

        // 焦段档位（v1.56.0）：不再写死六档，按 FocalTable 动态生成 pill，
        // 有几颗镜头显示几档；点哪个框就缩到哪个
        // （v1.11：框带 250ms 缩放动画；首次启动不做入场动画）
        // v1.12：换镜头（原生档变焦倍率）走实时变焦，不用重绑；
        // 只有拍照分辨率变了（主摄 ↔ 裁切档）才重绑相机。
        buildFocalRow()
        updateCropFrame(animate = false)

        binding.filmFlashButton.setOnClickListener {
            if (!camConfig.isFlashAvailable) {
                showMessage(R.string.flash_switch_unsupported)
                return@setOnClickListener
            }
            camConfig.toggleFlashMode()
            updateFilmFlashButton()
            // v1.44.0：常驻小字去掉了，切换时用 Snackbar 短暂报一下当前状态
            // （闪光开 / 闪光自动 / 闪光关），不然只看图标分不清。
            showMessage(
                when (camConfig.flashMode) {
                    ImageCapture.FLASH_MODE_ON -> R.string.flash_on
                    ImageCapture.FLASH_MODE_AUTO -> R.string.flash_auto
                    else -> R.string.flash_off
                },
            )
        }

        // v1.4：翻转按钮移到右下角（图标按镜头换）
        // v1.5：功能行里的“设置”按钮已删，只留左上角齿轮（settings_option）开设置弹窗
        updateFilmFlipButton()

        // 首次启动提示：只显示一次，2 秒后淡出
        if (!filmController.hintShown) {
            binding.filmHint.visibility = View.VISIBLE
            binding.filmHint.postDelayed({
                binding.filmHint.animate().alpha(0f).setDuration(400).withEndAction {
                    binding.filmHint.visibility = View.GONE
                }.start()
            }, 2000)
            filmController.markHintShown()
        }
    }

    /** v1.4：按 FilmLooks.VISIBLE 生成底部「相机」选择器（DAZZ 式，不再叫滤镜）。
     *  每台相机一张卡片：顶部是相机卡通抠图（FilmProfile.cartoonResId），
     *  中间代号（FXN R / CCD R / GRD R），下行影调小字（富士暖调 /
     *  Y2K闪光 / 理光蓝绿），选中描琥珀边框。
     *  v1.57.0：只显示可见的 5 台（FilmLooks.VISIBLE），隐藏的 12 台
     *  不再出现；叠加挑相机复用同一个选择器，也自动只剩 5 台。
     *  2026-12-05：lin 让全部 20 台都进选择器，hidden 全去掉，
     *  VISIBLE = ALL，选择器和左右滑动都走全部 20 台。
     *  2026-12-05 10:46 lin 澄清那是误解：他要的是加 spektrafilm 的
     *  全部胶片，不是放出旧的 14 台——hidden 已恢复，新加的 16 卷
     *  spektrafilm 胶片默认可见。
     *  2026-12-05 10:54 最终口径：选择器 = 调过的三款 + spektrafilm
     *  全部 20 卷（含 FQS R、NT16）+ Tri-X，共 24 台；其余 12 台 hidden。
     *  以后加新相机 = FilmLooks 里加一个 FilmProfile（配好 cartoonResId），
     *  会自动多一张卡片。 */
    private fun buildFilmSelector() {
        val row = binding.filmSelectorRow
        row.removeAllViews()
        filmSelectorViews.clear()
        for (profile in FilmLooks.VISIBLE) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                // v1.44.0：卡片统一 100dp 宽（最长代号 HASSELBLAD 14sp 等宽
                // 约 84dp，内容区 92dp 刚好放下），不再 WRAP_CONTENT——
                // 之前每张卡片宽度随代号长度变，整行对不齐、滚动时还会跳。
                // 内边距 4dp（横）/ 6dp（纵），卡片之间仍留 4dp 间距。
                setPadding(dp(4), dp(6), dp(4), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    dp(100),
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(dp(4), 0, dp(4), 0) }
                setOnClickListener { selectFilmLook(profile) }
            }
            // 没有内置卡通图的相机（cartoonResId = 0）用默认占位图，
            // 卡片布局不变、不会崩。
            val cartoon = ImageView(this).apply {
                setImageResource(
                    if (profile.cartoonResId != 0) profile.cartoonResId
                    else R.drawable.film_camera_placeholder,
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                // v1.43.0：卡通 64×40→72×45dp，缩略图是卡片的视觉主体，放大一点
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(45)).apply {
                    gravity = Gravity.CENTER
                }
            }
            item.addView(cartoon)
            val code = TextView(this).apply {
                text = profile.cameraCode
                typeface = Typeface.MONOSPACE
                setTextColor(getColor(R.color.film_text_primary))
                textSize = 14f
                // v1.44.0：卡片定宽后文字也定宽（MATCH_PARENT + 居中），
                // 万一以后代号更长，用 … 截断，不撑宽卡片、不破坏对齐。
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                gravity = Gravity.CENTER
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
            }
            val tone = TextView(this).apply {
                text = profile.cameraTone
                // v1.61.0：影调小字用次级灰（#929292），和代号（近白/橙）拉开层级；
                // 之前是近白 + alpha 0.7，算下来也是灰，但直接用次级灰更干净。
                setTextColor(getColor(R.color.film_text_secondary))
                // v1.43.0：影调小字 12→11sp，中文名做辅助说明，英文代号才是主标题
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                gravity = Gravity.CENTER
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
            }
            item.addView(code)
            item.addView(tone)
            filmSelectorViews[profile.id] = Triple(code, tone, item)
            row.addView(item)
        }
        refreshFilmSelectorStyles(animate = false)
    }

    /** 刷新选择器样式（v1.44.0）：选中代号琥珀色 + 1dp 细琥珀边框
     *  + 轻微提亮底（#1AFFFFFF = R.color.film_selected_bg）；
     *  未选中不再整卡大面积淡出（v1.43.0 的 0.45/0.45/0.6 看着像被禁用）——
     *  代号 0.85、影调 0.85、卡通 0.9，清楚可读，只是比选中那张安静一点。
     *  v1.39.0：字号不再 14→16sp 变（选中会把卡片撑宽，整行左右窜）；
     *  字号统一 14sp，选中只靠颜色区分（等宽字体加粗不改变宽度，不会窜）。
     *  v1.61.0：选中态减重——加粗去掉（橙字 + 提亮底 + 细边已经是三种强调，
     *  再加粗就是四种，全叠在一起太重），边框改半透明橙（#80F28B45），
     *  低存在感；未选中再提亮一档（代号 0.75→0.85、影调 0.7→0.85、
     *  卡通 0.85→0.9），不像禁用状态。 */
    private fun refreshFilmSelectorStyles(animate: Boolean) {
        val currentId = filmController.current.id
        for ((id, triple) in filmSelectorViews) {
            val (code, tone, item) = triple
            val selected = id == currentId
            if (animate) {
                code.animate().alpha(if (selected) 1f else 0.85f).setDuration(150).start()
            } else {
                code.alpha = if (selected) 1f else 0.85f
            }
            tone.alpha = if (selected) 1f else 0.85f
            // 未选中卡片的卡通也跟着淡一点（child 0 永远是卡通 ImageView，
            // 没有内置卡通时是默认占位图，不会误伤）。
            ((item as? LinearLayout)?.getChildAt(0) as? ImageView)?.alpha =
                if (selected) 1f else 0.9f
            code.textSize = 14f
            code.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            code.setTextColor(
                if (selected) getColor(R.color.film_accent) else getColor(R.color.film_text_primary),
            )
            // v1.65.0：选中高亮不再每张卡自己换底（会跳变），只由指示器画；
            // 卡片底永远透明，指示器滑过去。
            item.background = null
        }
        moveSelectorIndicator(animate)
    }

    /**
     * v1.65.0 选择器选中框：指示器滑到当前选中的卡片上（200ms 减速）。
     * 指示器在行内容里，和卡片一起滚动，不用跟滚动条同步；还没量好宽时
     * （选择器刚展开）下一帧再试，选择器藏着时不重试（宽永远是 0）。
     */
    private fun moveSelectorIndicator(animate: Boolean) {
        val triple = filmSelectorViews[filmController.current.id] ?: return
        val item = triple.third
        val indicator = binding.filmSelectorIndicator
        if (item.width == 0 || item.height == 0) {
            if (binding.filmSelector.visibility == View.VISIBLE) {
                binding.filmSelectorRow.post { moveSelectorIndicator(animate) }
            }
            return
        }
        indicator.visibility = View.VISIBLE
        val lp = indicator.layoutParams as? FrameLayout.LayoutParams
        if (lp == null || lp.width != item.width || lp.height != item.height) {
            indicator.layoutParams = FrameLayout.LayoutParams(item.width, item.height)
        }
        val targetX = item.left.toFloat()
        val targetY = item.top.toFloat()
        indicator.animate().cancel()
        if (animate) {
            indicator.animate()
                .translationX(targetX).translationY(targetY)
                .setDuration(200).setInterpolator(DecelerateInterpolator()).start()
        } else {
            indicator.translationX = targetX
            indicator.translationY = targetY
        }
    }

    /** v1.3：「当前」按钮：把胶片选择行滚动到当前选中的那台相机（居中显示）。 */
    private fun scrollFilmSelectorToCurrent() {
        val triple = filmSelectorViews[filmController.current.id] ?: return
        val item = triple.third
        val scrollView = binding.filmSelector
        val x = item.left - (scrollView.width - item.width) / 2
        scrollView.smoothScrollTo(x.coerceAtLeast(0), 0)
    }

    /**
     * v1.71.0 选择器吸附：手指停下后自动对齐到最近的卡片，不再半露。
     * 滚动停止的判断：每次滚动都把吸附任务往后推 120ms，连续滚动时
     * 不会中途抢方向；只在选择器可见时吸附。吸附本身用 smoothScrollTo，
     * 会再触发滚动事件、任务重排一次，到位后 x 不变就不再动。
     * 「当前」按钮的居中滚动（scrollFilmSelectorToCurrent）和吸附不冲突：
     * 吸附找的是离视口中心最近的卡片，居中后的当前卡片正是那张。
     */
    private val filmSelectorSnapRunnable = Runnable { snapFilmSelectorToNearestCard() }

    private fun setupFilmSelectorSnap() {
        binding.filmSelector.setOnScrollChangeListener { _, _, _, _, _ ->
            binding.filmSelector.removeCallbacks(filmSelectorSnapRunnable)
            binding.filmSelector.postDelayed(filmSelectorSnapRunnable, 120L)
        }
    }

    private fun snapFilmSelectorToNearestCard() {
        val scrollView = binding.filmSelector
        if (scrollView.visibility != View.VISIBLE) return
        val row = binding.filmSelectorRow
        if (row.childCount == 0 || scrollView.width == 0) return
        val center = scrollView.scrollX + scrollView.width / 2
        var best: View? = null
        var bestDist = Int.MAX_VALUE
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            val dist = abs(child.left + child.width / 2 - center)
            if (dist < bestDist) {
                bestDist = dist
                best = child
            }
        }
        val target = best ?: return
        val x = (target.left + target.width / 2 - scrollView.width / 2).coerceAtLeast(0)
        if (x != scrollView.scrollX) scrollView.smoothScrollTo(x, 0)
    }

    /**
     * 选一台相机。fromAuto = true 时是全自动换的（不算用户手动接管）；
     * 用户在选择器里点 = 手动接管，自动模式不再换相机（曝光还自动），
     * 直到关掉再打开自动、或场景类别变了才恢复。
     * v1.16.0：换相机时做交叉淡入淡出（B 方案），不再直接跳变。
     */
    private fun selectFilmLook(profile: FilmProfile, fromAuto: Boolean = false) {
        if (isOverlayPicking) {
            // v1.32.0 叠加挑相机：不切主相机，只记叠加，收起选择器回盘。
            // 画面实时变成「这台相机的影调 + 调色盘」，成片也一样。
            filmController.setOverlayCamera(profile.id)
            refreshOverlayButton()
            refreshPaletteUI()
            applyFilmPreview()
            hideOverlayPicker()
            showPaletteToast("已叠加 ${profile.cameraCode}")
            return
        }
        if (filmController.current == profile) return
        // v1.65.0：手动换相机给一下轻震动（自动换的不震，手没在上面）。
        if (!fromAuto) vibrateDevice()
        crossfadeToFilm(profile, fromAuto)
    }

    // ==================== v1.16.0 相机切换交叉淡入淡出 ====================

    /** 正在淡出的动画 / 快照。连点时取消上一次，只留最新的一次。 */
    private var crossfadeAnimator: ValueAnimator? = null
    private var crossfadeBitmap: Bitmap? = null
    private var crossfadeGeneration = 0

    /** 调色盘切风格动画（v1.26.0 方案一）：点滑过去 + 画面渐变。快速连切时取消上一个。 */
    private var paletteStyleAnimator: ValueAnimator? = null

    /**
     * 叠加挑相机（v1.32.0）：调色盘里点了「叠加」后，选择器正为挑叠加相机
     * 而开着。此时点选择器里的相机 = 设叠加，不切主相机；选完自动收起
     * 选择器、回调色盘。切模式时清掉（见 setFilmMode）。
     */
    private var isOverlayPicking = false

    /** 模式切换动画时长（调色盘/选择器弹出收起，v1.27.0）。 */
    private val modeTransitionDuration = 220L

    // 视图中心 → 按钮文字中心的位移（屏幕坐标实测）。
    private fun deltaToButton(view: View, buttonText: View): Pair<Float, Float> {
        val viewLoc = IntArray(2)
        val btnLoc = IntArray(2)
        view.getLocationOnScreen(viewLoc)
        buttonText.getLocationOnScreen(btnLoc)
        val viewCx = viewLoc[0] + view.width / 2f
        val viewCy = viewLoc[1] + view.height / 2f
        val btnCx = btnLoc[0] + buttonText.width / 2f
        val btnCy = btnLoc[1] + buttonText.height / 2f
        return (btnCx - viewCx) to (btnCy - viewCy)
    }

    // 收回：从原位出发，边缩边往按钮文字中心移（buttonText 为 null = 原地缩），
    // 缩完 GONE，再跑 onEnd。
    private fun collapseModeView(view: View, buttonText: View?, onEnd: () -> Unit = {}) {
        val (dx, dy) = buttonText?.let { deltaToButton(view, it) } ?: (0f to 0f)
        view.pivotX = view.width / 2f
        view.pivotY = view.height / 2f
        view.animate()
            .scaleX(0.1f).scaleY(0.1f)
            .translationX(dx).translationY(dy)
            .alpha(0f)
            .setDuration(modeTransitionDuration)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                view.visibility = View.GONE
                onEnd()
            }
            .start()
    }

    // 弹出：先 VISIBLE、缩成小点（中心落在按钮文字上，或原地），再长回原位。
    // 已经被打断、还处在半路的视图，就从当前位置直接长回原位，不硬拉回按钮。
    private fun expandModeView(view: View, buttonText: View?, onEnd: () -> Unit = {}) {
        val wasGone = view.visibility != View.VISIBLE
        if (wasGone) {
            view.visibility = View.VISIBLE
            view.scaleX = 0.1f
            view.scaleY = 0.1f
            view.alpha = 0f
        }
        view.post {
            val (dx, dy) = buttonText?.let { deltaToButton(view, it) } ?: (0f to 0f)
            view.pivotX = view.width / 2f
            view.pivotY = view.height / 2f
            if (wasGone && buttonText != null) {
                view.translationX = dx
                view.translationY = dy
            }
            view.animate()
                .scaleX(1f).scaleY(1f)
                .translationX(0f).translationY(0f)
                .alpha(1f)
                .setDuration(modeTransitionDuration)
                .setInterpolator(OvershootInterpolator(1.2f))
                .withEndAction { onEnd() }
                .start()
        }
    }

    /**
     * 交叉淡入淡出（B 方案）：先用 PixelCopy 抓一帧旧画面（含 LUT/色罩/暗角，
     * 是屏幕上实际看到的样子），盖在取景器上；再切新相机（取景器在下面换成
     * 新影调）；最后把旧画面 250ms 淡出，露出新画面。
     * PixelCopy 失败、取景器还没量好时直接切（无动画），不丢操作。
     * 只在换相机时走这里；色温/曝光滑条和自动调曝光仍直接调 applyFilmPreview，
     * 不做淡出（连续拖动时淡出会闪）。
     */
    private fun crossfadeToFilm(profile: FilmProfile, fromAuto: Boolean) {
        crossfadeAnimator?.cancel()
        crossfadeBitmap?.recycle()
        crossfadeBitmap = null
        binding.filmCrossfade.visibility = View.GONE
        val generation = ++crossfadeGeneration

        val pv = previewView
        if (pv.width <= 0 || pv.height <= 0) {
            applyFilmLook(profile, fromAuto)
            return
        }
        val loc = IntArray(2)
        pv.getLocationInWindow(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + pv.width, loc[1] + pv.height)
        val bmp = Bitmap.createBitmap(
            rect.width(), rect.height(), Bitmap.Config.ARGB_8888,
        )
        PixelCopy.request(window, rect, bmp, { result ->
            if (generation != crossfadeGeneration) {
                bmp.recycle()
                return@request
            }
            if (result == PixelCopy.SUCCESS) {
                crossfadeBitmap = bmp
                binding.filmCrossfade.setImageBitmap(bmp)
                binding.filmCrossfade.alpha = 1f
                binding.filmCrossfade.visibility = View.VISIBLE
                applyFilmLook(profile, fromAuto)
                crossfadeAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 250
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        binding.filmCrossfade.alpha = anim.animatedValue as Float
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            binding.filmCrossfade.visibility = View.GONE
                            binding.filmCrossfade.setImageDrawable(null)
                            crossfadeBitmap?.recycle()
                            crossfadeBitmap = null
                        }
                    })
                    start()
                }
            } else {
                bmp.recycle()
                applyFilmLook(profile, fromAuto)
            }
        }, Handler(Looper.getMainLooper()))
    }

    /** 切到指定相机：改档案、接管标记、刷新选择器样式、重算取景器影调。 */
    private fun applyFilmLook(profile: FilmProfile, fromAuto: Boolean) {
        if (!filmController.select(profile)) return
        if (!fromAuto) autoCameraOverridden = true
        refreshFilmSelectorStyles(animate = true)
        applyFilmPreview()
    }

    // ==================== v1.19.0 原画模式 / 相机模式 ====================

    /** 模式行点按（三段）：原画 = 进原画（收起选择器、隐藏参数行）；
     * 相机 / AI = 切到该模式并展开选择器；已经在该模式里再点 = 展开/收起切换。
     * AI 模式在这些地方的行为和相机模式一致。 */
    private fun initFilmModePicker() {
        binding.filmModeOriginal.setOnClickListener { setFilmMode(FilmMode.ORIGINAL) }
        binding.filmModeCamera.setOnClickListener {
            if (filmController.mode != FilmMode.CAMERA) {
                // 原画 / AI → 相机模式：切回来并展开选择器
                setFilmMode(FilmMode.CAMERA)
            } else {
                // 相机模式里再点 = 展开/收起切换
                isCameraSelectorExpanded = !isCameraSelectorExpanded
                refreshFilmModeUI()
            }
        }
        binding.filmModeAi.setOnClickListener {
            if (filmController.mode != FilmMode.AI) {
                // 原画 / 相机 → AI 模式：切过去（选择器在 AI 模式下不显示）。
                setFilmMode(FilmMode.AI)
            }
            // AI 模式里再点 AI 药丸 = 什么都不做（没有选择器可展开/收起）。
        }
    }

    /** 切拍摄模式。进原画/AI 时自动模式已关（FilmController 里处理）；
     * 切回相机模式时不自动开。切模式时叠加挑相机状态清掉（选择器回到正常模式，
     * 点相机 = 切主相机）。进 AI 模式时若没开「保留底片」，自动帮用户打开
     * 并持久化（AI 修图要拿底片重渲染，没底片跑不了；设置行下次打开时
     * 会跟着显示已开启）。正在跑 AI 分析时切模式 = 取消这次分析。 */
    private fun setFilmMode(mode: FilmMode) {
        if (filmController.mode == mode) return
        // 正在分析时切模式 = 取消这次分析（收覆盖层、解锁快门、丢掉迟到的结果）。
        if (aiAnalyzing) cancelAiAnalyzing()
        isOverlayPicking = false
        filmController.setFilmMode(mode)
        if (mode == FilmMode.ORIGINAL || mode == FilmMode.AI) {
            // 原画 / AI 都不上胶片：选择器收起，自动选机/自动曝光的临时状态清掉
            // （AI 模式也没有胶片可自动选）。
            isCameraSelectorExpanded = false
            autoCameraOverridden = false
            autoExposureOverridden = false
            pendingAutoCameraId = null
            autoReason = null
        } else {
            isCameraSelectorExpanded = true
        }
        if (mode == FilmMode.AI && !filmController.keepOriginal) {
            filmController.setKeepOriginal(true)
            showMessage(R.string.ai_keep_original_auto)
        }
        refreshFilmModeUI(animateTransition = true)
        refreshFilmParamEntries()
        refreshAutoHint()
        applyFilmPreview()
    }

    // ==================== v1.72.0 AI 风格选择 ====================

    /** AI 模式取景框下方的风格选择：暖调 / 冷调 / 鲜艳三个 pill 按钮。
     * 风格 = 换模型（单个模型口味训死在权重里，指挥不了），强度滑杆与风格正交。
     * 自然是默认（内置模型，不下载）；再点已选中的按钮回到自然。 */
    private fun initAiStylePicker() {
        binding.aiStyleWarm.setOnClickListener { selectAiStyle(AiStyle.WARM) }
        binding.aiStyleCool.setOnClickListener { selectAiStyle(AiStyle.COOL) }
        binding.aiStyleVivid.setOnClickListener { selectAiStyle(AiStyle.VIVID) }
        refreshAiStyleUI()
    }

    /** 点一个风格：分析进行中（快门锁定）不响应；正在下载别的风格也不响应。 */
    private fun selectAiStyle(style: AiStyle) {
        if (aiAnalyzing) return
        if (downloadingStyle != null) return
        val current = filmController.aiStyle
        if (style == current) {
            // 再点已选中的按钮 = 回到自然（默认）。
            setAiStyle(AiStyle.NATURAL)
            return
        }
        if (style != AiStyle.NATURAL &&
            AiModelUpdate.styleModelFile(this, style.id) == null
        ) {
            // 首次选用：后台下载风格模型（2MB，SHA-256 校验），下好再切过去；
            // 下载中按钮显示“下载中…”并禁用，失败弹一次 toast、留在原风格。
            downloadingStyle = style
            refreshAiStyleUI()
            AiModelUpdate.downloadStyle(this, style.id) { ok ->
                downloadingStyle = null
                if (ok) {
                    setAiStyle(style)
                } else {
                    Toast.makeText(
                        this, R.string.ai_style_download_failed, Toast.LENGTH_SHORT
                    ).show()
                    refreshAiStyleUI()
                }
            }
            return
        }
        setAiStyle(style)
    }

    /** 切风格并持久化：丢掉旧 session，下次修图按新风格重建
     * （ORT 建 session 约 0.2 秒，不在主线程现建，等下次修图时懒加载）。 */
    private fun setAiStyle(style: AiStyle) {
        filmController.aiStyle = style
        AiLutRetouch.invalidateSession()
        refreshAiStyleUI()
    }

    /** 刷三个按钮的选中态 + 当前风格行 + 下载中状态。
     * 选中 = 强调橙填充 + 白字；未选中 = 控件底 + 主文字色。
     * 容器 GONE 时刷了也没事（不可见）。 */
    private fun refreshAiStyleUI() {
        val current = filmController.aiStyle
        val downloading = downloadingStyle
        refreshAiStyleButton(
            binding.aiStyleWarm, binding.aiStyleWarmText,
            AiStyle.WARM, current, downloading,
        )
        refreshAiStyleButton(
            binding.aiStyleCool, binding.aiStyleCoolText,
            AiStyle.COOL, current, downloading,
        )
        refreshAiStyleButton(
            binding.aiStyleVivid, binding.aiStyleVividText,
            AiStyle.VIVID, current, downloading,
        )
        binding.aiStyleCurrent.text = getString(R.string.ai_style_current, current.label)
    }

    private fun refreshAiStyleButton(
        button: View,
        text: TextView,
        style: AiStyle,
        current: AiStyle,
        downloading: AiStyle?,
    ) {
        val selected = style == current
        button.setBackgroundResource(
            if (selected) R.drawable.ai_style_button_selected_bg
            else R.drawable.ai_style_button_bg,
        )
        if (downloading == style) {
            text.text = getString(R.string.ai_style_downloading)
            text.setTextColor(getColor(R.color.film_text_primary))
            button.isClickable = false
        } else {
            text.text = getString(
                when (style) {
                    AiStyle.WARM -> R.string.ai_style_warm
                    AiStyle.COOL -> R.string.ai_style_cool
                    AiStyle.VIVID -> R.string.ai_style_vivid
                    AiStyle.NATURAL -> R.string.ai_style_label
                },
            )
            text.setTextColor(
                if (selected) getColor(android.R.color.white)
                else getColor(R.color.film_text_primary),
            )
            button.isClickable = true
        }
    }

    /** AI 分析动画的状态：分析期间快门锁定（按钮禁用；音量键快门走
     * captureButton.performClick，处理里本来就要求 captureButton.isEnabled，
     * 所以也被拦住），模式切换或按返回可取消（cancelAiAnalyzing）。 */
    private var aiAnalyzing = false
    private var aiAnalyzingPhotoId: Long = -1L
    /** 正在后台下载的风格模型（v1.72.0）：下载中对应的按钮显示“下载中…”并禁用，
     * 别的风格按钮也不响应，等下载完（成功或失败）再恢复。 */
    private var downloadingStyle: AiStyle? = null
    /** 分析期间点覆盖层给轻提示的上次时间（节流，别连点连弹 toast）。 */
    private var lastAiBusyToastAt = 0L
    private var aiAnalyzingOverlay: ViewGroup? = null
    private var aiAnalyzingBitmap: Bitmap? = null
    private var aiAnalyzingText: TextView? = null
    private var aiAnalyzingDots: Runnable? = null

    /** 分析期间按返回 = 取消这次分析，不退出拍摄页。 */
    private val aiAnalyzingBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            cancelAiAnalyzing()
        }
    }

    /** AiRetouchFlow 的分析回调：收起全屏分析覆盖层、解锁快门。 */
    private val aiAnalyzingListener = object : AiRetouchFlow.AnalyzingListener {
        override fun onCompareReady() {
            // 对比框马上弹：先收覆盖层（和弹框在同一帧里，不闪）。
            dismissAiAnalyzingOverlay()
        }

        override fun onFailed() {
            dismissAiAnalyzingOverlay()
        }
    }

    /** AI 模式拍完：成片已落盘、记录已入库，自动跑 AI 修图。
     * 非 AI 模式直接返回。ImageCapturer.onImageSaverSuccess 里调。
     * 有底片时先全屏显示分析动画并锁快门（照片从取景框放大到全屏），
     * 再进 AiRetouchFlow.start；对比框出现/失败时流程回调收起
     * 覆盖层、解锁快门。没底片时不显示动画，直接跑流程（流程会 toast 失败）。 */
    fun onCaptureSaved() {
        if (filmController.mode != FilmMode.AI) return
        thumbnailLoaderExecutor.executeIfAlive {
            val photo = AlbumRepository.latestPhoto(applicationContext) ?: return@executeIfAlive
            mainExecutor.execute {
                if (!isStarted) return@execute
                val hasNegative = photo.origFilePath?.let { File(it).exists() } == true
                if (hasNegative) {
                    showAiAnalyzingOverlay(photo)
                }
                AiRetouchFlow.start(
                    this, photo,
                    onApplied = { updateThumbnailFromAlbum() },
                    listener = if (hasNegative) aiAnalyzingListener else null,
                )
            }
        }
    }

    /**
     * 全屏 AI 分析动画：照片从取景预览框的位置放大铺满全屏（约 350ms），
     * 上面飘彩色波动光晕 + 一道亮带，底部写“AI 正在修图中…”（省略号循环）。
     * 覆盖层用 ≤1024px 的下采样图，别再开 50MB 大图。
     * 同时锁快门：captureButton 禁用（音量键快门走 performClick，也被拦住）。
     */
    private fun showAiAnalyzingOverlay(photo: Photo) {
        dismissAiAnalyzingOverlay()
        val bmp = ThumbnailLoader.decodeSampled(photo.filePath, 1024, 1024) ?: return
        val decor = window.decorView as? ViewGroup ?: run {
            bmp.recycle()
            return
        }
        val overlayW = decor.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val overlayH = decor.height.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val previewRect = Rect()
        val gotRect = previewView.getGlobalVisibleRect(previewRect)
        aiAnalyzingPhotoId = photo.id
        aiAnalyzing = true
        aiAnalyzingBackCallback.isEnabled = true
        captureButton.isEnabled = false
        captureButton.alpha = 0.4f

        val overlay = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(Color.BLACK)
            // 挡住底下的拍摄界面，别让触摸漏下去点到快门/模式药丸。
            isClickable = true
            // 分析期间快门禁用 + 覆盖层挡着，点屏幕本来是完全没反应
            // （像按钮坏了）：点一下给个轻提示，1.5 秒内只弹一次。
            setOnClickListener {
                val now = SystemClock.uptimeMillis()
                if (now - lastAiBusyToastAt > 1500L) {
                    lastAiBusyToastAt = now
                    Toast.makeText(this@MainActivity, R.string.ai_busy, Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }
        val photoView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            // FIT_CENTER：整张照片完整显示。之前 CENTER_CROP 是错的——
            // 照片 3:4、屏幕约 20:9，铺满屏幕要把照片左右各裁掉约 40%。
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(bmp)
        }
        val waves = AiAnalyzingView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            alpha = 0f
        }
        val density = resources.displayMetrics.density
        val textView = TextView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply {
                bottomMargin = (64 * density).toInt()
            }
            text = getString(R.string.ai_analyzing)
            textSize = 16f
            setTextColor(Color.WHITE)
            val pad = (12 * density).toInt()
            setPadding(pad, (8 * density).toInt(), pad, (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20 * density
                setColor(Color.argb(0x99, 0, 0, 0))
            }
            alpha = 0f
        }
        // v1.71.0：文案定宽——省略号 0→3 循环时 pill 宽度跟着伸缩，看着像
        // 轻微抖动；按最长文案（“AI 正在修图中”+ 3 个省略号）量好最小宽，
        // 文字居中，宽度不再变。
        textView.minWidth =
            (textView.paint.measureText(getString(R.string.ai_analyzing) + "………") +
                24 * density).toInt()
        textView.gravity = Gravity.CENTER
        overlay.addView(photoView)
        overlay.addView(waves)
        overlay.addView(textView)
        decor.addView(overlay)
        aiAnalyzingOverlay = overlay
        aiAnalyzingBitmap = bmp
        aiAnalyzingText = textView

        // 过渡动画：照片从取景框的位置放大到全屏（约 350ms），波动和文案随后淡入。
        // 关键是按 FIT_CENTER 下照片最终显示的区域算：取景框和照片是同一拍摄
        // 比例（3:4），所以宽高用同一个缩放，动画全程不变形，起帧和取景框
        // 里的画面完全重合。之前是按整个 view 的宽高分别算 scaleX/scaleY
        // （约 0.94 和 0.56），起帧照片被竖向压扁，和取景画面对不上。
        if (gotRect && !previewRect.isEmpty) {
            val bmpAspect = bmp.height.toFloat() / bmp.width.toFloat() // 高/宽
            val endW: Float
            val endH: Float
            if (overlayW * bmpAspect <= overlayH) {
                endW = overlayW.toFloat()
                endH = overlayW * bmpAspect
            } else {
                endH = overlayH.toFloat()
                endW = overlayH / bmpAspect
            }
            val centerX = previewRect.exactCenterX()
            val centerY = previewRect.exactCenterY()
            val scale0 = minOf(
                previewRect.width().toFloat() / endW,
                previewRect.height().toFloat() / endH,
            )
            // 支点放在 view 中心（= 照片显示区域的中心），再整体平移到取景框中心。
            photoView.pivotX = overlayW / 2f
            photoView.pivotY = overlayH / 2f
            photoView.scaleX = scale0
            photoView.scaleY = scale0
            photoView.translationX = centerX - overlayW / 2f
            photoView.translationY = centerY - overlayH / 2f
            photoView.animate()
                .scaleX(1f).scaleY(1f)
                .translationX(0f).translationY(0f)
                .setDuration(350L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        waves.animate().alpha(1f).setStartDelay(120L).setDuration(300L).start()
        textView.animate().alpha(1f).setStartDelay(120L).setDuration(300L).start()

        // 文案省略号循环：AI 正在修图中 / … / …… / ………
        val baseText = getString(R.string.ai_analyzing)
        val dots = object : Runnable {
            var count = 0
            override fun run() {
                val view = aiAnalyzingText ?: return
                count = (count + 1) % 4
                view.text = baseText + "…".repeat(count)
                view.postDelayed(this, 450L)
            }
        }
        aiAnalyzingDots = dots
        textView.postDelayed(dots, 450L)
    }

    /** 收起全屏分析动画、解锁快门（对比框出现/失败/取消/切模式/按返回/销毁时调）。 */
    private fun dismissAiAnalyzingOverlay() {
        aiAnalyzingDots?.let { aiAnalyzingText?.removeCallbacks(it) }
        aiAnalyzingDots = null
        aiAnalyzingText = null
        val overlay = aiAnalyzingOverlay
        aiAnalyzingOverlay = null
        overlay?.let { (window.decorView as? ViewGroup)?.removeView(it) }
        aiAnalyzingBitmap?.recycle()
        aiAnalyzingBitmap = null
        aiAnalyzing = false
        aiAnalyzingPhotoId = -1L
        aiAnalyzingBackCallback.isEnabled = false
        if (::captureButton.isInitialized) {
            captureButton.isEnabled = true
            captureButton.alpha = 1f
        }
    }

    /** 取消正在跑的 AI 分析：置标志位丢弃迟到的结果、收覆盖层、解锁快门。 */
    private fun cancelAiAnalyzing() {
        if (!aiAnalyzing) return
        val photoId = aiAnalyzingPhotoId
        if (photoId >= 0) AiRetouchFlow.cancel(photoId)
        dismissAiAnalyzingOverlay()
    }

    /** 按当前模式刷新底部：模式行高亮、选择器显隐、参数行显隐、调色盘显隐。
     * animateTransition=true 时调色盘/选择器走切换动画（v1.27.0），否则直接显隐。 */
    private fun refreshFilmModeUI(animateTransition: Boolean = false) {
        val mode = filmController.mode
        val original = mode == FilmMode.ORIGINAL
        // 模式药丸（v1.43.0）：iOS 分段控件式选中态——选中那段是 #292A2D 胶囊底 +
        // 琥珀橙字，未选中是灰字；下划线已去掉。背景用 film_capsule_active/inactive_bg。
        // v1.69.0：三段（原画 / 相机 / AI），选中态同一套。
        setFilmModePillSegment(
            binding.filmModeOriginal, binding.filmModeOriginalText,
            selected = mode == FilmMode.ORIGINAL,
        )
        setFilmModePillSegment(
            binding.filmModeCamera, binding.filmModeCameraText,
            selected = mode == FilmMode.CAMERA,
        )
        setFilmModePillSegment(
            binding.filmModeAi, binding.filmModeAiText,
            selected = mode == FilmMode.AI,
        )
        // 参数行：只有相机模式显示——色温/曝光/自动都是胶片管线的，
        // 原画和 AI 都不上管线（AI 模式成片就是无滤镜原片，取景也不加色罩，
        // 所见即所得；滑条留着会让取景和成片对不上）。
        binding.filmParamBar.visibility =
            if (mode == FilmMode.CAMERA) View.VISIBLE else View.GONE
        if (animateTransition) {
            animateModeTransition(mode)
            return
        }
        // 选择器：只有相机模式且展开时才显示（AI 模式不上胶片，不显示）
        binding.filmSelector.visibility =
            if (mode == FilmMode.CAMERA && isCameraSelectorExpanded) View.VISIBLE else View.GONE
        // 调色盘：只在原画模式显示
        binding.filmPalette.visibility = if (original) View.VISIBLE else View.GONE
        if (original) refreshPaletteUI()
        // AI 风格选择：只在 AI 模式显示（选择器和参数行都藏了，空地方就放它）。
        binding.aiStyleContainer.visibility =
            if (mode == FilmMode.AI) View.VISIBLE else View.GONE
        if (mode == FilmMode.AI) refreshAiStyleUI()
        // 刚展开时选择器还没量好宽，滚动推到下一帧布局后
        if (mode == FilmMode.CAMERA && isCameraSelectorExpanded) {
            binding.filmSelector.post {
                scrollFilmSelectorToCurrent()
                // v1.65.0：指示器也等量好宽再落到当前卡片上（不然还停在旧位置）。
                moveSelectorIndicator(animate = false)
            }
        }
    }

    /** 模式药丸一段的选中态：选中 = 胶囊亮底 + 琥珀橙字，未选中 = 灰字。 */
    private fun setFilmModePillSegment(segment: View, text: TextView, selected: Boolean) {
        segment.setBackgroundResource(
            if (selected) R.drawable.film_capsule_active_bg
            else R.drawable.film_capsule_inactive_bg,
        )
        text.setTextColor(if (selected) getColor(R.color.film_accent) else getColor(R.color.film_text_secondary))
    }

    /**
     * v1.27.0 模式切换动画：调色盘缩进原画按钮 / 选择器从相机按钮弹出（反向亦然）。
     * v1.28.0 重写：不用 pivot，改用平移 + 缩放，支点固定在视图中心。
     * v1.29.0：调色盘改原地弹出/收起（不带平移）。
     * v1.30.0：相机 → 原画改成顺序来——先让选择器缩回相机按钮并 GONE，
     * 再让调色盘原地弹出来。根因（1.29.0 视频确认）：调色盘锚在
     * film_mode_container 上方，选择器还占着地方时容器高 104dp（96dp +
     * 8dp 间距），盘就被顶到预览框那边；选择器 GONE、容器缩回去以后盘才
     * 掉回原位。同时展开就先高后低，看着像跳了一下。顺序来以后盘出现时
     * 容器已经缩好了，直接落在原位。原画 → 相机不用顺序（选择器在容器里
     * 位置固定，不受盘影响），同时进行。
     * scale + translation 都不影响布局，所以模式行和快门行不会跳；收起的视图
     * 缩完才 GONE，展开的视图先 VISIBLE（缩成 0.1、alpha 0）再弹出来，不会闪。
     * 快速连点时取消上一次动画。
     */
    private fun animateModeTransition(toMode: FilmMode) {
        val palette = binding.filmPalette
        val selector = binding.filmSelector
        val styleBox = binding.aiStyleContainer
        palette.animate().cancel()
        selector.animate().cancel()
        styleBox.animate().cancel()

        if (toMode == FilmMode.ORIGINAL) {
            // 相机 / AI → 原画：先让容器里的视图（选择器或风格选择）缩回
            // 对应的模式按钮，等它 GONE、容器缩回去以后，调色盘再原地弹出来
            // （直接落在原位，不先跑预览框那边再掉回来）。
            // 容器里同时只会有一个视图可见（相机模式只有选择器，
            // AI 模式只有风格选择），所以不用数着等两个。
            refreshPaletteUI()
            if (selector.visibility == View.VISIBLE) {
                collapseModeView(selector, binding.filmModeCameraText) {
                    expandModeView(palette, null) {}
                }
            } else if (styleBox.visibility == View.VISIBLE) {
                collapseModeView(styleBox, binding.filmModeAiText) {
                    expandModeView(palette, null) {}
                }
            } else {
                expandModeView(palette, null) {}
            }
        } else if (toMode == FilmMode.CAMERA) {
            // 原画 / AI → 相机：调色盘原地缩回去；从 AI 过来时先让风格选择
            // 缩回 AI 按钮，等它 GONE、容器缩回去以后，选择器再从相机按钮里
            // 弹出来（同时展开会先高后低、跳一下，见 v1.30.0）。
            if (palette.visibility == View.VISIBLE) collapseModeView(palette, null)
            if (styleBox.visibility == View.VISIBLE) {
                collapseModeView(styleBox, binding.filmModeAiText) {
                    if (selector.visibility != View.VISIBLE) {
                        expandModeView(selector, binding.filmModeCameraText) {
                            scrollFilmSelectorToCurrent()
                        }
                    }
                }
            } else if (selector.visibility != View.VISIBLE) {
                expandModeView(selector, binding.filmModeCameraText) {
                    scrollFilmSelectorToCurrent()
                }
            }
        } else {
            // → AI：调色盘（如果在）原地缩回去，选择器（如果在）缩回 AI 按钮；
            // 等选择器 GONE、容器缩回去以后，风格选择再从 AI 按钮里弹出来
            // （同时展开会先高后低、跳一下，见 v1.30.0）。
            if (palette.visibility == View.VISIBLE) collapseModeView(palette, null)
            if (selector.visibility == View.VISIBLE) {
                collapseModeView(selector, binding.filmModeAiText) {
                    refreshAiStyleUI()
                    expandModeView(styleBox, binding.filmModeAiText) {}
                }
            } else {
                refreshAiStyleUI()
                expandModeView(styleBox, binding.filmModeAiText) {}
            }
        }
    }

    // ==================== v1.20.0 调色盘 ====================

    /** 初始化调色盘：二维盘拖动、风格切换、复位，并把上次的值恢复到控件上。
     * v1.22.0：强度滑杆删了，强度恒为 100。
     * v1.32.0：强度滑杆回来了（竖向，盘左侧，胶囊状）；右侧加「叠加」按钮。 */
    private fun initFilmPalette() {
        val pad = binding.filmPalettePad
        pad.tone = filmController.paletteTone
        pad.color = filmController.paletteColor
        pad.onPaletteChanged = { tone, color ->
            // 手指拖盘：取消正在跑的切风格动画，拖动优先
            paletteStyleAnimator?.cancel()
            filmController.setPaletteTone(tone)
            filmController.setPaletteColor(color)
            // v1.44.0：拖动时数字直接贴当前值，不排队滚动（不然拖快了数字落后）。
            refreshPaletteUI(animateNumbers = false)
            applyFilmPreview()
        }
        // v1.32.0 竖向强度滑杆：拖动即改强度（0 = 盘不起作用），实时见效
        val slider = binding.filmPaletteIntensitySlider
        slider.intensity = filmController.paletteIntensity
        slider.onIntensityChanged = { intensity ->
            filmController.setPaletteIntensity(intensity)
            refreshPaletteUI(animateNumbers = false)
            applyFilmPreview()
        }
        // v1.32.0 叠加按钮：点一下弹出相机选择器挑一台来叠
        binding.filmPaletteOverlay.setOnClickListener { onOverlayButtonClicked() }
        // v1.44.0：常驻风格名按钮——点开风格选择面板（基础/底色/心情分组）。
        binding.filmPaletteStyleButton.setOnClickListener {
            StylePickerSheet(this, filmController.paletteStyle) { style ->
                selectPaletteStyle(style)
            }.show()
        }
        // v1.44.0：可见复位按钮——和长按数值行同一个逻辑，只恢复当前风格默认值。
        binding.filmPaletteResetButton.setOnClickListener { resetPaletteToStyleDefaults() }
        // v1.33.0 盘面底色：启动时按当前风格/叠加直接设好（不做动画），
        // 之后 refreshPaletteUI 里目标变了才 300ms 渐过去。
        // v1.34.0：叠加按钮的背景也由代码按盘底色生成，启动时先设一次。
        palettePadColorTarget = palettePadTargetColor()
        binding.filmPalettePad.baseColor = palettePadColorTarget
        binding.filmPaletteIntensitySlider.accentColor = palettePadColorTarget
        updateOverlayButtonBackground()
        // v1.21.0 风格切换：左右滑数值行，换到上/下一个风格
        // （‹ › 按钮 v1.35.0 去掉了；长按数值行回到当前风格的默认值，
        // 替代原来「复位」按钮）。
        val styleRowDetector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(
                    e1: MotionEvent?, e2: MotionEvent,
                    velocityX: Float, velocityY: Float,
                ): Boolean {
                    if (e1 == null) return false
                    val diffX = e2.x - e1.x
                    // 横向快滑才换风格（纵向不管）
                    if (abs(diffX) > SWIPE_THRESHOLD && abs(velocityX) > SWIPE_VELOCITY_THRESHOLD
                        && abs(diffX) > abs(e2.y - e1.y)) {
                        cyclePaletteStyle(if (diffX > 0) -1 else 1)
                        return true
                    }
                    return false
                }

                override fun onLongPress(e: MotionEvent) {
                    resetPaletteToStyleDefaults()
                }
            })
        binding.filmPaletteValuesRow.setOnTouchListener { _, event ->
            styleRowDetector.onTouchEvent(event)
        }
        refreshPaletteUI()
    }

    /**
     * 回到当前风格的默认值（v1.35.0：数值行上的「复位」按钮去掉了，
     * 长按数值行触发；切风格本身也会把数值拨回新风格的默认值）。
     */
    private fun resetPaletteToStyleDefaults() {
        paletteStyleAnimator?.cancel()
        filmController.resetPalette()
        binding.filmPalettePad.tone = filmController.paletteTone
        binding.filmPalettePad.color = filmController.paletteColor
        binding.filmPaletteIntensitySlider.intensity = filmController.paletteIntensity
        refreshPaletteUI()
        applyFilmPreview()
        // v1.44.0：复位按钮点完给个轻提示（不弹确认框，不打断拍摄）。
        showPaletteToast(getString(R.string.film_palette_reset_done))
    }

    private fun cyclePaletteStyle(direction: Int) {
        paletteStyleAnimator?.cancel()
        val startTone = filmController.paletteTone
        val startColor = filmController.paletteColor
        val startIntensity = filmController.paletteIntensity
        filmController.cyclePaletteStyle(direction)
        showPaletteStyleToast()
        animatePaletteToStyle(
            startTone, startColor, startIntensity,
            filmController.paletteTone, filmController.paletteColor,
            filmController.paletteIntensity,
        )
    }

    /** v1.44.0：点风格面板选风格——和手势切风格同一状态源（filmController），
     *  同一个 250ms 插值动画；已经是当前风格就不动。 */
    private fun selectPaletteStyle(style: Palette.Style) {
        if (filmController.paletteStyle == style) return
        paletteStyleAnimator?.cancel()
        val startTone = filmController.paletteTone
        val startColor = filmController.paletteColor
        val startIntensity = filmController.paletteIntensity
        filmController.setPaletteStyle(style)
        showPaletteStyleToast()
        animatePaletteToStyle(
            startTone, startColor, startIntensity,
            filmController.paletteTone, filmController.paletteColor,
            filmController.paletteIntensity,
        )
    }

    /**
     * v1.44.0：切风格的 250ms 插值动画（手势切风格和点面板选风格共用）。
     * 先把值拨回起点（set/cyclePaletteStyle 已经把值设成目标了，不拨回去
     * 第一帧会闪一下目标值），再从起点插值到目标；动画中途每帧只改内存
     * 不写磁盘，结束时写一次（setPaletteToneColor persist=false/true）。
     * v1.26.0 方案一：色调/色彩不直接跳变，250ms 从当前值插值到新风格的
     * 默认值（DecelerateInterpolator，先快后慢）——小白点滑过去，预览的
     * 颜色也跟着平滑过渡（预览和数值都由同一组色调/色彩值驱动）。
     * 快速连切时取消上一次动画，从当前位置开始新的；手指拖盘时也取消
     * 动画（onPaletteChanged 里），拖动优先。
     */
    private fun animatePaletteToStyle(
        startTone: Float, startColor: Float, startIntensity: Float,
        targetTone: Float, targetColor: Float, targetIntensity: Float,
    ) {
        filmController.setPaletteToneColor(startTone, startColor, persist = false)
        filmController.setPaletteIntensity(startIntensity, persist = false)
        if (startTone == targetTone && startColor == targetColor &&
            startIntensity == targetIntensity) {
            binding.filmPalettePad.tone = targetTone
            binding.filmPalettePad.color = targetColor
            refreshPaletteUI()
            applyFilmPreview()
            return
        }
        var cancelled = false
        paletteStyleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 250
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val tone = startTone + (targetTone - startTone) * f
                val color = startColor + (targetColor - startColor) * f
                val intensity = startIntensity + (targetIntensity - startIntensity) * f
                filmController.setPaletteToneColor(tone, color, persist = false)
                filmController.setPaletteIntensity(intensity, persist = false)
                binding.filmPalettePad.tone = tone
                binding.filmPalettePad.color = color
                refreshPaletteUI()
                applyFilmPreview()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    filmController.setPaletteToneColor(targetTone, targetColor, persist = true)
                    filmController.setPaletteIntensity(targetIntensity, persist = true)
                    binding.filmPalettePad.tone = targetTone
                    binding.filmPalettePad.color = targetColor
                    refreshPaletteUI()
                    applyFilmPreview()
                }
            })
            start()
        }
    }

    /**
     * v1.23.0 调色盘风格名：在取景框顶部居中显示 2 秒后淡出。
     * 快速连换时取消上一次的淡出重计时，不会闪。
     */
    private fun showPaletteStyleToast() {
        val style = filmController.paletteStyle
        val group = when (style.group) {
            Palette.Group.UNDERTONE -> "底色"
            Palette.Group.STANDARD -> ""
            Palette.Group.MOOD -> "心情"
        }
        showPaletteToast(if (group.isEmpty()) style.nameCn else "$group · ${style.nameCn}")
    }

    /** 调色盘提示（风格名 / 已叠加 …）：取景框顶部居中显示 2 秒后淡出。 */
    private fun showPaletteToast(text: String) {
        val toast = binding.filmPaletteStyleToast
        toast.text = text
        toast.removeCallbacks(paletteStyleToastHide)
        toast.animate().cancel()
        toast.alpha = 1f
        toast.visibility = View.VISIBLE
        toast.postDelayed(paletteStyleToastHide, 2000)
    }

    /** 2 秒后把风格名淡出（配合 showPaletteStyleToast 的 postDelayed）。 */
    private val paletteStyleToastHide = Runnable {
        val toast = binding.filmPaletteStyleToast
        toast.animate().alpha(0f).setDuration(300).withEndAction {
            toast.visibility = View.GONE
            toast.alpha = 1f
        }.start()
    }

    /** 上一次在取景里见到人脸的时间（毫秒）：人脸检测提示只在“刚出现”时弹，
     * 脸一直在画面里不反复弹——5 秒内见过脸 = 同一场景。 */
    private var lastPreviewFaceSeenMs = 0L

    /**
     * 取景人脸检测结果（v1.62.0，FaceMeteringAnalyzer 每 1.5 秒报一次，
     * 没脸时报空列表；已在主线程调用）。
     * v1.63.0：分析器改为每帧报（带 trackingId），显示层在 FaceBoxView 里
     * 做 EMA 插值平滑；人脸框和人脸提示是两个独立开关：框看「人脸识别框」，
     * 提示看「人像保护」。
     */
    fun onFacesDetectedInPreview(targets: List<FaceBoxView.Target>) {
        // 人脸框：开关开着才画，关了就清掉（分析器 1.5 秒内会重新报上来）。
        if (filmController.faceBoxEnabled) {
            binding.faceBox.setFaces(targets)
        } else {
            binding.faceBox.setFaces(emptyList())
        }
        // 人脸检测提示：人像保护开着、相机模式、且是刚出现的人脸才弹。
        // 原画模式不走人像保护，不弹（免得文案和实际行为对不上）。
        if (targets.isNotEmpty() && filmController.faceBrightenEnabled &&
            filmController.mode != FilmMode.ORIGINAL
        ) {
            val now = System.currentTimeMillis()
            if (now - lastPreviewFaceSeenMs > 5000L) {
                showFaceDetectedToast()
            }
            lastPreviewFaceSeenMs = now
        }
    }

    /** 关掉「人脸识别框」开关时立刻清掉取景器上的框（开着时分析器会重新画上）。 */
    fun refreshFaceBox() {
        if (!filmController.faceBoxEnabled) {
            binding.faceBox.setFaces(emptyList())
        }
    }

    /** 人脸检测提示：取景框左上角显示 2.5 秒后淡出（和风格名提示同一套做法）。 */
    private fun showFaceDetectedToast() {
        val toast = binding.filmFaceDetectedToast
        toast.removeCallbacks(faceDetectedToastHide)
        toast.animate().cancel()
        toast.alpha = 1f
        toast.visibility = View.VISIBLE
        toast.postDelayed(faceDetectedToastHide, 2500)
    }

    /** 2.5 秒后把人脸检测提示淡出（配合 showFaceDetectedToast 的 postDelayed）。 */
    private val faceDetectedToastHide = Runnable {
        val toast = binding.filmFaceDetectedToast
        toast.animate().alpha(0f).setDuration(300).withEndAction {
            toast.visibility = View.GONE
            toast.alpha = 1f
        }.start()
    }

    /** 刷新调色盘数值行（色调/色彩/强度）和强度滑杆位置、叠加按钮状态、盘面底色。
     * 风格名不在这里，由 toast 显示。数值是滚动显示（v1.35.0 RollingNumberView）。
     * v1.44.0：animateNumbers = false 时数字直接贴当前值，不排队滚动——
     * 拖盘/拖滑杆每动一下都调这里，排队滚会让数字落后于手指；切风格时仍滚动。
     * 顶行风格名按钮和盘面默认值标记也在这里同步（同一状态源）。 */
    private fun refreshPaletteUI(animateNumbers: Boolean = true) {
        val tone = filmController.paletteTone.roundToInt()
        val color = filmController.paletteColor.roundToInt()
        val intensity = filmController.paletteIntensity.roundToInt()
        binding.filmPaletteToneValue.setNumber(tone, animateNumbers)
        binding.filmPaletteColorValue.setNumber(color, animateNumbers)
        binding.filmPaletteIntensityValue.setNumber(intensity, animateNumbers)
        binding.filmPaletteIntensitySlider.intensity = filmController.paletteIntensity
        refreshStyleButton()
        refreshOverlayButton()
        refreshResetButton()
        updatePalettePadColor(animate = true)
        // v1.44.0：盘面默认值标记 = 当前风格的真实默认值（不是几何中心，
        // 比如耀目默认在 (20, 60)，标准才在 (0, 0)）。
        binding.filmPalettePad.defaultTone = filmController.paletteStyle.tone
        binding.filmPalettePad.defaultColor = filmController.paletteStyle.color
    }

    /** v1.44.0：顶行常驻风格名按钮——显示当前风格名 + ▾，点开风格选择面板。 */
    private fun refreshStyleButton() {
        binding.filmPaletteStyleButton.text = "${filmController.paletteStyle.nameCn} ▾"
    }

    /**
     * 复位按钮状态（v1.50.0）：当前值偏离当前风格默认值 = 有东西可复位，
     * 按钮用琥珀橙，清清楚楚；已经是默认值 = 没东西可复位，按钮弱化成深灰。
     * 和长按数值行是同一个复位逻辑（resetPaletteToStyleDefaults），
     * 这里只管按钮显不显眼，不管复位范围。
     */
    private fun refreshResetButton() {
        val style = filmController.paletteStyle
        val changed = filmController.paletteTone.roundToInt() != style.tone.roundToInt() ||
            filmController.paletteColor.roundToInt() != style.color.roundToInt() ||
            filmController.paletteIntensity.roundToInt() != style.intensity.roundToInt()
        binding.filmPaletteResetButton.setTextColor(
            if (changed) getColor(R.color.film_accent) else getColor(R.color.film_text_aux),
        )
    }

    /**
     * v1.33.0 盘面底色：跟着风格和滤镜微妙地变（苹果的盘也是这样）。
     * v1.34.0 重写根因：1.33.0 只按暖度在琥珀↔粉紫/深橙之间插值——
     * 心情里 5 个风格暖度都是 0（耀目/自然/反差色/柔和黑白/黑白对比），
     * 切它们底色纹丝不动；暖度非 0 的几个插值也只有 15%–60%，再被盘面
     * 左端纯灰的渐变一盖，肉眼基本看不出。现在每个风格自带 padColor，
     * 切风格 = 换整盘的色系；叠加相机时再往那台相机的影调色
     * （previewTint）靠 35%，盘也带上滤镜的味。
     * 目标没变时不重复开动画（refreshPaletteUI 每帧都调这里，换风格动画
     * 时每帧都来，目标不变就直接返回，不然 300ms 的颜色动画会被每帧重开）。
     */
    private var palettePadColorTarget: Int = Color.rgb(255, 138, 61)

    private fun palettePadTargetColor(): Int {
        val styleColor = filmController.paletteStyle.padColor
        val overlay = filmController.overlayProfile
        return if (overlay != null) {
            lerpColor(styleColor, overlay.previewTint, 0.35f)
        } else {
            styleColor
        }
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) + (Color.red(b) - Color.red(a)) * f).roundToInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * f).roundToInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).roundToInt(),
        )
    }

    /** 盘面底色 300ms 渐变动画（换风格 / 叠加相机时）：一个动画同时驱动
     * 三处——二维盘、强度滑杆填充、叠加按钮底色，一起渐过去，不跳变。 */
    private var paletteColorAnimator: ValueAnimator? = null

    private fun updatePalettePadColor(animate: Boolean) {
        val target = palettePadTargetColor()
        if (target == palettePadColorTarget) return
        paletteColorAnimator?.cancel()
        val startColor = binding.filmPalettePad.baseColor
        palettePadColorTarget = target
        if (!animate) {
            applyPalettePadColor(target)
            return
        }
        paletteColorAnimator = ValueAnimator.ofArgb(startColor, target).apply {
            duration = 300
            addUpdateListener { anim ->
                applyPalettePadColor(anim.animatedValue as Int)
            }
            start()
        }
    }

    /** 把一个盘底色同时落到两处：二维盘、强度滑杆填充。
     * v1.50.0：叠加按钮底色不再跟盘底色走（未启用是中性深灰，和盘无关），
     * 这里只刷新盘和滑杆；叠加按钮状态由 refreshOverlayButton 管。 */
    private fun applyPalettePadColor(color: Int) {
        binding.filmPalettePad.baseColor = color
        binding.filmPaletteIntensitySlider.accentColor = color
        refreshOverlayButton()
    }

    /**
     * 叠加按钮底色（v1.34.0 建，v1.43.0 改，v1.50.0 再改）：
     * 未启用 = 中性深灰 #191A1D + 一圈半透明白细边（不再用盘底色加深，
     * 盘是暖棕色时会让按钮看着偏棕、状态含糊），字/图标浅白；
     * 叠加上了 = 同样深底 #191A1D + 1dp 半透明琥珀橙细边，字/图标琥珀橙，
     * on 状态一眼能认出来。
     * v1.61.0：启用态的橙边改半透明（#F28B45→#80F28B45），圆角 12→8dp——
     * 橙字 + 橙图标 + 实橙边同时强烈强调太重了，轻量轮廓就够了。
     * 背景和盘底色无关，padColor 参数删了。
     */
    private fun updateOverlayButtonBackground() {
        val density = resources.displayMetrics.density
        val radius = 8f * density
        val edge = Color.parseColor("#55FFFFFF")
        val inactive = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.parseColor("#191A1D"))
            setStroke((1f * density).roundToInt(), edge)
        }
        val active = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.parseColor("#191A1D"))
            setStroke((1f * density).roundToInt(), Color.parseColor("#80F28B45"))
        }
        // v1.71.0：外面包一层 RippleDrawable，点按有涟漪反馈（之前是纯色
        // StateListDrawable，点下去没反应）；涟漪色 #22FFFFFF，和胶囊背景
        // 同一套。mask 传 null，涟漪按内容 drawable 的 8dp 圆角轮廓裁切。
        binding.filmPaletteOverlay.background = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#22FFFFFF")),
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), active)
                addState(intArrayOf(), inactive)
            },
            null,
        )
    }

    /** 叠加按钮状态（v1.43.0，v1.50.0 改未启用色）：
     * 叠加上了 = 琥珀橙字 + 琥珀橙图标，没叠加 = 浅白字 + 浅白图标。
     * 图标（ic_layers）和文字用同一个颜色，compoundDrawableTintList 跟着走。 */
    private fun refreshOverlayButton() {
        val active = filmController.overlayProfile != null
        val button = binding.filmPaletteOverlay
        button.isSelected = active
        val color = if (active) getColor(R.color.film_accent) else getColor(R.color.film_text_primary)
        button.setTextColor(color)
        button.compoundDrawableTintList = ColorStateList.valueOf(color)
    }

    /**
     * v1.32.0 叠加按钮点按（三态）：
     * - 选择器正为挑叠加而开着：再点 = 取消挑相机（叠加不变），收起选择器回盘。
     * - 已叠加：再点 = 取消叠加（画面回到纯原画 + 盘）。
     * - 没叠加：点 = 打开相机选择器挑一台来叠。
     */
    private fun onOverlayButtonClicked() {
        if (isOverlayPicking) {
            hideOverlayPicker()
            return
        }
        if (filmController.overlayProfile != null) {
            filmController.setOverlayCamera(null)
            refreshOverlayButton()
            refreshPaletteUI()
            applyFilmPreview()
            return
        }
        showOverlayPicker()
    }

    /**
     * 打开叠加挑相机：先把调色盘原地收起来（选择器还占着地方时盘会被顶
     * 到预览框那边，和 1.30.0 同一个坑），再把选择器从「叠加」按钮里弹出。
     * 挑完（或取消）后 hideOverlayPicker 按相反顺序回去。
     */
    private fun showOverlayPicker() {
        if (isOverlayPicking) return
        isOverlayPicking = true
        val palette = binding.filmPalette
        val selector = binding.filmSelector
        palette.animate().cancel()
        selector.animate().cancel()
        collapseModeView(palette, null) {
            expandModeView(selector, binding.filmPaletteOverlay) {
                scrollFilmSelectorToCurrent()
            }
        }
    }

    /** 收起叠加挑相机：先让选择器缩回「叠加」按钮并 GONE，等容器缩回去以后，调色盘再原地弹出来。 */
    private fun hideOverlayPicker() {
        if (!isOverlayPicking) return
        isOverlayPicking = false
        val palette = binding.filmPalette
        val selector = binding.filmSelector
        palette.animate().cancel()
        selector.animate().cancel()
        collapseModeView(selector, binding.filmPaletteOverlay) {
            expandModeView(palette, null) {}
        }
    }

    // ==================== v1.2 参数条：色温 / 曝光 ====================

    /** 初始化参数条：入口点击、滑条、预设，并把上次的值恢复到滑条位置。 */
    private fun initFilmParams() {
        // 恢复上次的值（FilmController 从 SharedPreferences 读出来了）
        binding.filmTempSlider.progress =
            filmController.tempKelvin ?: ColorTemperature.REFERENCE_KELVIN
        binding.filmExpSlider.progress =
            (filmController.exposureEv * 3f + 6f).roundToInt().coerceIn(0, 12)
        refreshFilmParamEntries()
        refreshFilmParamPanel()

        // v1.3：底片入口 = 把选择行滚动到当前相机
        binding.filmFilmEntry.setOnClickListener { scrollFilmSelectorToCurrent() }
        binding.filmTempEntry.setOnClickListener { toggleFilmParamPanel(FILM_PARAM_MODE_TEMP) }
        binding.filmExpEntry.setOnClickListener { toggleFilmParamPanel(FILM_PARAM_MODE_EXP) }
        // v1.14.0：自动入口 = 开关全自动。打开时清掉手动接管，重新开始自动决策。
        binding.filmAutoEntry.setOnClickListener {
            val enabled = !filmController.autoModeEnabled
            filmController.setAutoModeEnabled(enabled)
            if (enabled) {
                autoCameraOverridden = false
                autoExposureOverridden = false
                pendingAutoCameraId = null
                lastAutoSceneCategory = null
            } else {
                autoReason = null
            }
            refreshFilmParamEntries()
            refreshAutoHint()
        }

        binding.filmTempSlider.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    // 50K 一档吸附；拖动即切手动（自动档随之取消）
                    val kelvin = (progress / 50 * 50).coerceIn(
                        ColorTemperature.MIN_KELVIN, ColorTemperature.MAX_KELVIN)
                    if (seekBar.progress != kelvin) seekBar.progress = kelvin
                    filmController.setTempKelvin(kelvin)
                    refreshFilmParamEntries()
                    refreshFilmTempPresets()
                    refreshFilmParamPanel()
                    applyFilmPreview()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}
                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })

        binding.filmExpSlider.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    // v1.14.0：手动拖曝光 = 接管曝光，自动不再调曝光（相机还自动）。
                    autoExposureOverridden = true
                    filmController.setExposureEv((progress - 6) / 3f)
                    refreshFilmParamEntries()
                    applyFilmPreview()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {}
                override fun onStopTrackingTouch(seekBar: SeekBar) {}
            })

        binding.filmPresetAuto.setOnClickListener { setFilmTempPreset(null) }
        binding.filmPresetDaylight.setOnClickListener {
            setFilmTempPreset(ColorTemperature.DAYLIGHT_KELVIN)
        }
        binding.filmPresetCool.setOnClickListener {
            setFilmTempPreset(ColorTemperature.COOL_KELVIN)
        }
    }

    /** 点预设：自动（null）/ 日光 5500K / 冷光 7500K，滑条位置跟着走。 */
    private fun setFilmTempPreset(kelvin: Int?) {
        filmController.setTempKelvin(kelvin)
        binding.filmTempSlider.progress =
            kelvin ?: ColorTemperature.REFERENCE_KELVIN
        refreshFilmParamEntries()
        refreshFilmTempPresets()
        refreshFilmParamPanel()
        applyFilmPreview()
    }

    /** 点入口：已打开就收起，否则打开对应滑条（150ms 淡入）。 */
    private fun toggleFilmParamPanel(mode: String) {
        if (filmParamPanelMode == mode) {
            collapseFilmParamPanel()
            return
        }
        filmParamPanelMode = mode
        refreshFilmParamEntries()
        refreshFilmParamPanel()
        val panel = binding.filmSliderPanel
        if (panel.visibility != View.VISIBLE) {
            panel.alpha = 0f
            panel.visibility = View.VISIBLE
            panel.animate().alpha(1f).setDuration(150).start()
        }
    }

    /** 收起滑条（150ms 淡出）。点取景器空白处也会调这个。 */
    private fun collapseFilmParamPanel() {
        if (filmParamPanelMode == null) return
        filmParamPanelMode = null
        refreshFilmParamEntries()
        val panel = binding.filmSliderPanel
        panel.animate().alpha(0f).setDuration(150).withEndAction {
            panel.visibility = View.GONE
            panel.alpha = 1f
        }.start()
    }

    /** 刷新入口行：当前值 + 选中态（v1.43.0：选中那项数值变琥珀橙 + 胶囊底，
     *  未选中数值暖白；下划线已去掉，和模式药丸同一套语言）。 */
    private fun refreshFilmParamEntries() {
        val temp = filmController.tempKelvin
        binding.filmTempValue.text =
            temp?.let { "${it}K" } ?: getString(R.string.film_temp_auto)
        val tempActive = filmParamPanelMode == FILM_PARAM_MODE_TEMP
        binding.filmTempValue.setTextColor(
            if (tempActive) getColor(R.color.film_accent) else getColor(R.color.film_text_primary),
        )
        binding.filmTempEntry.setBackgroundResource(
            if (tempActive) R.drawable.film_capsule_active_bg
            else R.drawable.film_capsule_inactive_bg,
        )
        binding.filmExpValue.text = formatFilmEv(filmController.exposureEv)
        val expActive = filmParamPanelMode == FILM_PARAM_MODE_EXP
        binding.filmExpValue.setTextColor(
            if (expActive) getColor(R.color.film_accent) else getColor(R.color.film_text_primary),
        )
        binding.filmExpEntry.setBackgroundResource(
            if (expActive) R.drawable.film_capsule_active_bg
            else R.drawable.film_capsule_inactive_bg,
        )
        // 滑条区的当前值也同步（面板收着时改了也没关系）
        binding.filmTempSliderValue.text =
            temp?.let { "${it}K" } ?: getString(R.string.film_temp_auto)
        binding.filmExpSliderValue.text = formatFilmEv(filmController.exposureEv)
        // v1.14.0 自动入口：开 = “开”变琥珀橙 + 胶囊底，关 = “关”暖白。
        val autoOn = filmController.autoModeEnabled
        binding.filmAutoValue.text = if (autoOn) "开" else "关"
        binding.filmAutoValue.setTextColor(
            if (autoOn) getColor(R.color.film_accent) else getColor(R.color.film_text_primary),
        )
        binding.filmAutoEntry.setBackgroundResource(
            if (autoOn) R.drawable.film_capsule_active_bg
            else R.drawable.film_capsule_inactive_bg,
        )
        // v1.44.0：取景曝光条和参数行曝光入口同源，这里顺手把浮层也同步了
        // （EV 文字 + 滑条位置都跟 filmController.exposureEv 走）。
        refreshExposureBar()
    }

    /**
     * v1.44.0：取景曝光条拖动时调用（ExposureBar.applyTouch）。
     * 和相机模式曝光滑杆共用 filmController.exposureEv——同一状态，
     * 不引入第二套曝光值；手动拖 = 接管曝光，自动不再调曝光（和滑杆一样）。
     */
    fun setExposureFromBar(ev: Float) {
        autoExposureOverridden = true
        filmController.setExposureEv(ev)
        // 参数行曝光滑杆的 thumb 也跟过去（面板开着时不会停在旧位置）。
        binding.filmExpSlider.progress =
            (filmController.exposureEv * 3f + 6f).roundToInt().coerceIn(0, 12)
        refreshFilmParamEntries()
        applyFilmPreview()
    }

    /** v1.44.0：曝光浮层同步——EV 文字（“−0.3 EV”）+ 滑条位置。 */
    private fun refreshExposureBar() {
        if (!::exposureBar.isInitialized) return
        val ev = filmController.exposureEv
        binding.exposureValueText.text = "${formatFilmEv(ev)} EV"
        exposureBar.setExposureEv(ev)
    }

    /**
     * v1.14.0 全自动：分析器每 1.5 秒回调一次场景数据（已在主线程）。
     * 按 AutoMode 的规则决策：自动挑相机（迟滞 2 秒防跳变）、自动调曝光。
     * 自动关着 = 直接忽略。手动接管了相机/曝光 = 对应那项不再自动。
     */
    fun onSceneAnalyzed(luminance: Float, warmth: Float) {
        if (!::filmController.isInitialized) return
        if (!filmController.autoModeEnabled) return
        // v1.19.0：原画模式自动一定是关的（进原画时已关），这里再守一道。
        // AI 模式和相机模式一样，自动照常跑。
        if (filmController.mode == FilmMode.ORIGINAL) return
        val hasFace =
            System.currentTimeMillis() - FaceMeteringAnalyzer.lastFaceSeenMs < 3000L
        val hour = java.util.Calendar.getInstance()
            .get(java.util.Calendar.HOUR_OF_DAY)
        val stats = AutoMode.SceneStats(luminance, warmth, hasFace, hour)
        val decision = AutoMode.decide(stats)

        // 场景类别变了 = 换了个场景（比如从白天进到夜里），清掉手动接管，自动恢复选片。
        if (lastAutoSceneCategory != null &&
            lastAutoSceneCategory != decision.sceneCategory
        ) {
            autoCameraOverridden = false
        }
        lastAutoSceneCategory = decision.sceneCategory
        autoReason = decision.reason

        // --- 自动挑相机（迟滞 2 秒）---
        val currentId = filmController.current.id
        if (!autoCameraOverridden && decision.cameraId != currentId) {
            val now = System.currentTimeMillis()
            if (pendingAutoCameraId != decision.cameraId) {
                // 新推荐：开始计时
                pendingAutoCameraId = decision.cameraId
                pendingAutoCameraSinceMs = now
            } else if (now - pendingAutoCameraSinceMs >= AUTO_CAMERA_STABLE_MS) {
                // 同一个推荐稳定了 2 秒：真换
                selectFilmLook(FilmLooks.byId(decision.cameraId), fromAuto = true)
                pendingAutoCameraId = null
            }
        } else {
            pendingAutoCameraId = null
        }

        // --- 自动调曝光（按最终会用的那台相机算，手动选了 NT16 白天也压）---
        if (!autoExposureOverridden) {
            val ev = AutoMode.decideExposure(luminance, filmController.current.id)
            if (ev != filmController.exposureEv) {
                filmController.setExposureEv(ev)
                binding.filmExpSlider.progress =
                    (ev * 3f + 6f).roundToInt().coerceIn(0, 12)
                refreshFilmParamEntries()
                applyFilmPreview()
            }
        }

        refreshAutoHint()
    }

    /** v1.14.0：取景框顶部的自动提示。自动开着才显示：“自动 · 相机 · 原因”。 */
    private fun refreshAutoHint() {
        val hint = binding.filmAutoHint
        if (!filmController.autoModeEnabled) {
            hint.visibility = View.GONE
            return
        }
        val code = filmController.current.cameraCode
        val reason = autoReason
        hint.text = if (reason != null) {
            if (autoCameraOverridden) "自动 · $code · 手动选择"
            else "自动 · $code · $reason"
        } else {
            "自动 · $code"
        }
        hint.visibility = View.VISIBLE
    }

    /** 按当前打开的入口，显示对应的滑条行；色温行还要显示预设。 */
    private fun refreshFilmParamPanel() {
        when (filmParamPanelMode) {
            FILM_PARAM_MODE_TEMP -> {
                binding.filmTempSliderRow.visibility = View.VISIBLE
                binding.filmTempPresets.visibility = View.VISIBLE
                binding.filmExpSliderRow.visibility = View.GONE
                // 自动档时滑条置灰（表示未生效），拖动即切手动
                binding.filmTempSliderRow.alpha =
                    if (filmController.tempKelvin == null) 0.45f else 1f
                refreshFilmTempPresets()
            }
            FILM_PARAM_MODE_EXP -> {
                binding.filmTempSliderRow.visibility = View.GONE
                binding.filmTempPresets.visibility = View.GONE
                binding.filmExpSliderRow.visibility = View.VISIBLE
            }
            else -> { /* 面板收着，不用管行 */ }
        }
    }

    /** 预设高亮：自动 / 日光（5500K）/ 冷光（7500K），手动拖到整值时也会亮。 */
    private fun refreshFilmTempPresets() {
        val kelvin = filmController.tempKelvin
        setFilmPresetStyle(binding.filmPresetAuto, kelvin == null)
        setFilmPresetStyle(binding.filmPresetDaylight, kelvin == ColorTemperature.DAYLIGHT_KELVIN)
        setFilmPresetStyle(binding.filmPresetCool, kelvin == ColorTemperature.COOL_KELVIN)
    }

    private fun setFilmPresetStyle(view: TextView, selected: Boolean) {
        view.alpha = if (selected) 1f else 0.6f
        view.setTypeface(
            Typeface.MONOSPACE,
            if (selected) Typeface.BOLD else Typeface.NORMAL,
        )
    }

    /** EV 显示：0 → "0"，+1 → "+1"，-1/3 → "-0.3"（1/3 步进）。 */
    private fun formatFilmEv(ev: Float): String {
        if (ev == 0f) return "0"
        return String.format(Locale.US, "%+.1f", ev).removeSuffix(".0")
    }

    /**
     * 取景器上的色温/曝光轻量近似（和烤片同一组参数，所见即所得）：
     * 色温罩暖橙/冷蓝，强度随偏离 5500K 增大（最大 0.10）；
     * 曝光罩 +EV 白罩提亮 / -EV 黑罩压暗（最大 0.18）。
     */
    private fun applyFilmParamPreview() {
        val kelvin = filmController.tempKelvin
        if (kelvin == null) {
            binding.filmTempTint.alpha = 0f
        } else {
            val t = ((kelvin - ColorTemperature.REFERENCE_KELVIN) / 3500f).coerceIn(-1f, 1f)
            if (t >= 0f) {
                binding.filmTempTint.setBackgroundColor(getColor(R.color.film_accent))
                binding.filmTempTint.alpha = t * 0.10f
            } else {
                binding.filmTempTint.setBackgroundColor(Color.rgb(0x3D, 0x7A, 0xFF))
                binding.filmTempTint.alpha = -t * 0.10f
            }
        }
        val ev = filmController.exposureEv
        if (ev == 0f) {
            binding.filmExpTint.alpha = 0f
        } else if (ev > 0f) {
            binding.filmExpTint.setBackgroundColor(Color.WHITE)
            binding.filmExpTint.alpha = (ev / ColorTemperature.MAX_EV) * 0.18f
        } else {
            binding.filmExpTint.setBackgroundColor(Color.BLACK)
            binding.filmExpTint.alpha = (-ev / -ColorTemperature.MIN_EV) * 0.18f
        }
    }

    /** 左右滑动切换胶片机（循环）。 */
    private fun cycleFilmLook(direction: Int) {
        // v1.21.0：原画模式下左右滑 = 换调色盘风格（照苹果：左右滑取景框换风格）。
        // 不再切回相机模式——原画有自己的风格体系，点「相机模式」才回去。
        if (filmController.mode == FilmMode.ORIGINAL) {
            cyclePaletteStyle(direction)
            return
        }
        // v1.57.0：只在可见的 5 台里循环（FilmLooks.VISIBLE），
        // 隐藏的相机滑不到。2026-12-05：可见共 24 台（调过的三款 +
        // spektrafilm 全部 20 卷 + Tri-X），左右滑动走全部可见的。
        val all = FilmLooks.VISIBLE
        val idx = all.indexOf(filmController.current)
        selectFilmLook(all[(idx + direction + all.size) % all.size])
    }

    /**
     * 按当前胶片机更新取景器浮层。
     * v1.15.0 GPU LUT 预览（治本）：有 LUT 的档案且系统是 Android 13+ 时，
     * 取景器直接套真正的 LUT（AGSL shader，色温/曝光 → LUT，和烤片同一顺序），
     * 所见即所得；挂上后就不再叠那层淡淡的色罩和色温/曝光色罩，避免重复着色。
     * 参数化档案（无 LUT）或低版本系统，仍走原来的色罩近似。
     * 颗粒不在取景器显示，只烤进成片。
     * 黑白 400 没有色罩（纯色罩无法模拟去色），取景器里只有暗角 + 日期戳提示；
     * 最终效果以拍出的 JPEG 为准。
     */
    private fun applyFilmPreview() {
        // AI 模式：不上任何胶片影调、也不套调色盘——预览就是相机原生画面，
        // 所见即所得（成片也是无滤镜原片；色温/曝光滑条在 AI 模式下隐藏，
        // 不会让取景和成片对不上）。
        if (filmController.mode == FilmMode.AI) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                LutPreviewEffect.clear(previewView)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PalettePreviewEffect.clear(previewView)
            }
            binding.filmTint.alpha = 0f
            binding.filmTempTint.alpha = 0f
            binding.filmExpTint.alpha = 0f
            binding.filmVignette.alpha = 0f
            binding.filmGrain.setImageDrawable(null)
            binding.filmGrain.alpha = 0f
            return
        }
        // v1.19.0 原画模式：不上任何胶片影调——清掉 LUT shader、所有色罩、暗角，
        // 预览就是相机原生画面，所见即所得。
        // v1.20.0：原画模式再套调色盘（和成片同一个 ColorMatrix），拖盘实时见效；
        // 盘不起作用时清掉效果，预览就是纯原生画面。
        // v1.21.0：调色盘再带上当前风格的底色暖度。
        // v1.32.0：叠加模式（原画 + 叠一台相机）走 applyOverlayPreview。
        if (filmController.mode == FilmMode.ORIGINAL) {
            val overlay = filmController.overlayProfile
            if (overlay != null) {
                applyOverlayPreview(overlay)
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                LutPreviewEffect.clear(previewView)
            }
            binding.filmTint.alpha = 0f
            binding.filmTempTint.alpha = 0f
            binding.filmExpTint.alpha = 0f
            binding.filmVignette.alpha = 0f
            binding.filmGrain.setImageDrawable(null)
            binding.filmGrain.alpha = 0f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PalettePreviewEffect.applyTo(
                    previewView,
                    filmController.paletteTone,
                    filmController.paletteColor,
                    filmController.paletteIntensity,
                    filmController.paletteWarmth,
                )
            }
            return
        }
        val profile = filmController.current
        // v1.15.0：先试 GPU LUT 预览（Android 13+ 且有 LUT 的档案才挂得上）
        val lutActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LutPreviewEffect.applyTo(
                this, previewView, profile.lutAsset,
                filmController.tempKelvin, filmController.exposureEv,
            )
        } else {
            false
        }
        if (lutActive) {
            // LUT 已在 shader 里生效（含色温/曝光），色罩全部归零防重叠
            binding.filmTint.alpha = 0f
            binding.filmTempTint.alpha = 0f
            binding.filmExpTint.alpha = 0f
        } else {
            LutPreviewEffect.clear(previewView)
            binding.filmTint.setBackgroundColor(profile.previewTint)
            binding.filmTint.alpha = profile.previewTintAlpha
            // v1.2：色温/曝光的取景器近似（和烤片同一组参数）
            applyFilmParamPreview()
        }
        binding.filmVignette.alpha = profile.previewVignetteAlpha
        // 2026-11-27 晚 lin：取景器不要颗粒马赛克，显示干净的实际画面；
        // 成片颗粒仍在烤片时加，不受影响。
        binding.filmGrain.setImageDrawable(null)
        binding.filmGrain.alpha = 0f
    }

    /**
     * v1.32.0 叠加模式预览：先上叠加相机的影调，再套调色盘（和成片同一个顺序：
     * 胶片管线 → 调色盘，见 ImageSaver）。
     * - 有 LUT 的相机：LUT shader 和盘的 ColorMatrix 用 createChainEffect
     *   链起来（内层先 = LUT，外层后 = 盘），一个 RenderEffect 全搞定。
     * - 参数化相机（无 LUT）：色罩照常（盘挂在取景器上，色罩在它上面；
     *   和成片的顺序差一点——成片是参数曲线烤进像素再套盘，预览是盘先
     *   套在原画面上、色罩后盖上去，色罩很淡，差别很小）。
     * - 盘不起作用时只上影调（buildEffect 返回 null，不链）。
     */
    private fun applyOverlayPreview(profile: FilmProfile) {
        // 先上叠加相机的影调：有 LUT 就造 LUT 效果，没有就用色罩近似
        val lutEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            LutPreviewEffect.buildEffect(
                this, profile.lutAsset,
                filmController.tempKelvin, filmController.exposureEv,
            )
        } else {
            null
        }
        if (lutEffect != null) {
            // LUT 已在 shader 里生效（含色温/曝光），色罩全部归零防重叠
            binding.filmTint.alpha = 0f
            binding.filmTempTint.alpha = 0f
            binding.filmExpTint.alpha = 0f
        } else {
            binding.filmTint.setBackgroundColor(profile.previewTint)
            binding.filmTint.alpha = profile.previewTintAlpha
            // v1.2：色温/曝光的取景器近似（和烤片同一组参数）
            applyFilmParamPreview()
        }
        binding.filmVignette.alpha = profile.previewVignetteAlpha
        // 2026-11-27 晚 lin：取景器不要颗粒马赛克，显示干净的实际画面；
        // 成片颗粒仍在烤片时加，不受影响。
        binding.filmGrain.setImageDrawable(null)
        binding.filmGrain.alpha = 0f
        // 再套调色盘：和 LUT 效果链起来（LUT 先，盘后）；没有 LUT 时直接挂盘
        val paletteEffect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PalettePreviewEffect.buildEffect(
                filmController.paletteTone,
                filmController.paletteColor,
                filmController.paletteIntensity,
                filmController.paletteWarmth,
            )
        } else {
            null
        }
        val effect = when {
            lutEffect != null && paletteEffect != null ->
                RenderEffect.createChainEffect(paletteEffect, lutEffect)
            lutEffect != null -> lutEffect
            paletteEffect != null -> paletteEffect
            else -> null
        }
        previewView.setRenderEffect(effect)
    }

    /** 顶部闪光灯按钮：图标 + OFF/AUTO/ON 小字，点按循环切换。 */
    private fun updateFilmFlashButton() {
        val (icon, label) = when (camConfig.flashMode) {
            ImageCapture.FLASH_MODE_ON -> R.drawable.flash_on to R.string.flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.drawable.flash_auto to R.string.flash_auto
            else -> R.drawable.flash_off to R.string.flash_off
        }
        binding.filmFlashIcon.setImageResource(icon)
        // v1.44.0：常驻小字去掉了（按钮 48dp 只留图标），三种状态靠图标区分
        // （关 = 带斜线、开 = 闪光、自动 = 带 A）；无障碍名称 = 当前状态文字。
        binding.filmFlashButton.contentDescription = getString(label)
    }

    /** v1.44.0：翻转图标不再按前后镜头换山水/小人剪影——统一用「相机 + 循环箭头」
     *  （ic_flip_camera），语义明确，不会被认成相册或图片导入。 */
    private fun updateFilmFlipButton() {
        if (!::flipCamIcon.isInitialized) return
        flipCamIcon.setImageResource(R.drawable.ic_flip_camera)
    }

    /** 焦段裁切框：按当前焦段更新取景器上的框（大小 + 焦段标签）和档位按钮样式。
     *  只动框，背景全景不动；24mm 时框 = 全画面，CropFrameView 不画东西。 */
    /**
     * 刷新裁切框和焦段档位样式。
     * @param animate true = 框的大小平滑缩放到新焦段（250ms）；false = 立即设置
     * （首次启动时用，不做入场动画）。
     * v1.48.0：构图框开关（设置里）关了就不显示框；只影响取景预览，
     * 拍照仍按当前焦段裁切。公开给 SettingsDialog，开关拨动时立即刷新。
     */
    fun updateCropFrame(animate: Boolean = true) {
        // v1.49.0：九宫格搬进 CropFrameView——构图框开关管框本身（压暗 + 框线 +
        // 标签），辅助线开关管九宫格；格子永远画在成片区域里（全幅满屏、
        // 裁切只在框内）。两个都关才把整个 view 藏掉。
        val showFrame = filmController.cropFrameEnabled
        val showGrid = camConfig.gridType != CamConfig.GridType.NONE
        binding.cropFrame.showFrame = showFrame
        binding.cropFrame.showGrid = showGrid
        binding.cropFrame.visibility =
            if (showFrame || showGrid) View.VISIBLE else View.GONE
        val mm = filmController.focalLengthMm
        if (animate) {
            binding.cropFrame.animateCropFactor(filmController.cropFactor)
        } else {
            binding.cropFrame.cropFactor = filmController.cropFactor
        }
        binding.cropFrame.focalLengthMm = mm
        // v1.13：Gloam 风格——选中焦段琥珀橙，未选中暖白；去掉下划线
        //（每档两个子 view：上 = 倍率字（主信息），下 = 焦段字（辅助）。
        // v1.43.0：倍率/焦段上下对调后，选中仍是两个字都变琥珀橙；
        // 未选中倍率暖白、焦段灰，不再靠透明度区分（颜色本身就够清楚）。
        // 强调色改成统一的 #F28B45。
        // v1.44.0：每档 = 外层 48dp 触控区 + 内层小胶囊；只有选中那档的
        // 胶囊有实心底（#292A2D），未选中只有文字，没有厚底板。
        // v1.61.0：毫米数 #929292→#C8C8C8——亮背景上 10sp 的中灰太淡，
        // 读不清；选中底板改 film_focal_capsule_active_bg（90% 不透明、
        // 8dp 圆角），比实心 #292A2D 轻一点，不像板子压在画面上。)
        val selectedColor = getColor(R.color.film_accent)
        val ratioColor = getColor(R.color.film_text_primary)
        val focalColor = getColor(R.color.film_text_faint)
        for ((preset, view) in focalPillViews) {
            val selected = preset == mm
            // 外层 view 的 child 0 = 内层胶囊，胶囊的 child 0/1 = 倍率 / 焦段字。
            val capsule = (view as LinearLayout).getChildAt(0) as LinearLayout
            val ratioTv = capsule.getChildAt(0) as TextView
            val focalTv = capsule.getChildAt(1) as TextView
            capsule.setBackgroundResource(
                if (selected) R.drawable.film_focal_capsule_active_bg
                else R.drawable.film_capsule_inactive_bg,
            )
            ratioTv.setTextColor(if (selected) selectedColor else ratioColor)
            focalTv.setTextColor(if (selected) selectedColor else focalColor)
        }
        // v1.12：重度数字裁切档（保留不足 1/3 画面，15 Pro 上是 85mm），
        // 取景框右上角显示【数字裁切】提醒；别的焦段隐藏
        binding.filmDigitalCropBadge.visibility =
            if (filmController.isDigitalCrop) View.VISIBLE else View.GONE
    }

    /** 焦段 pill 行（v1.56.0）：按 FocalTable 给每个档位 inflate 一个 pill。 */
    private var focalPillViews: Map<Int, View> = emptyMap()

    private fun buildFocalRow() {
        binding.filmFocalRow.removeAllViews()
        val map = LinkedHashMap<Int, View>()
        for (entry in filmController.focalTable.entries) {
            val pill = layoutInflater.inflate(R.layout.item_focal_pill, binding.filmFocalRow, false)
            pill.findViewById<TextView>(R.id.focal_pill_ratio).text = entry.zoomLabel
            pill.findViewById<TextView>(R.id.focal_pill_mm).text = "${entry.equivMm}mm"
            pill.setOnClickListener {
                // v1.13.1：切焦段不再重绑相机——拍照分辨率已固定为最高
                //（见 CamConfig），主摄↔裁切档不再换分辨率；换镜头只改
                // 变焦倍率，裁切只改框。所以切换只有框动画 + 变焦，不卡顿。
                // v1.65.0：变焦倍率 220ms 平滑滑过去（不是跳切），和框动画并行。
                filmController.setFocalLength(entry.equivMm)
                updateCropFrame()
                camConfig.applyFocalZoomRatioAnimated()
            }
            binding.filmFocalRow.addView(pill)
            map[entry.equivMm] = pill
        }
        focalPillViews = map
    }

    /** 快门按下：0.92 倍压缩回弹 + 取景器白闪 120ms + 一下按压震动。 */
    private fun playFilmShutterAnimation() {
        vibrateDevice(VibrationEffect.EFFECT_CLICK)
        captureButton.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80)
            .withEndAction {
                captureButton.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
        binding.filmCaptureFlash.alpha = 0.7f
        binding.filmCaptureFlash.animate().alpha(0f).setDuration(120).start()
    }

    /** 取景器颗粒已去掉（lin 2026-11-27 晚）：取景器显示干净的实际画面，
     *  不再贴颗粒马赛克；成片颗粒本来就是一次烤进去的，不受影响。 */
    private fun startFilmGrainAnimation() {
        stopFilmGrainAnimation()
        binding.filmGrain.setImageDrawable(null)
        binding.filmGrain.alpha = 0f
    }

    private fun stopFilmGrainAnimation() {
        filmGrainAnimator?.cancel()
        filmGrainAnimator = null
        filmGrainSwapRunnable?.let { binding.filmGrain.removeCallbacks(it) }
        filmGrainSwapRunnable = null
        binding.filmGrain.alpha = 0f
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    fun updateThumbnail() {
        // v1.36.0 相册：默认存储 + 非安全模式 + 非视频模式时，缩略图显示相册里
        // 最新一张。安全模式（锁屏相机）走原来的逻辑，不让锁屏看到整本相册；
        // 视频模式走原来的逻辑（缩略图是最后一段视频）；自选了 SAF 存储位置的
        // 照片不在相册里，也走原来的逻辑。
        if (this !is SecureMainActivity && !camConfig.isVideoMode &&
            camConfig.storageLocation == CamConfig.SettingValues.Default.STORAGE_LOCATION) {
            updateThumbnailFromAlbum()
            return
        }
        val item = camConfig.lastCapturedItem
        val preview = imagePreview
        isThumbnailLoaded = false

        // The same capture keeps its thumbnail while it reloads, or it would flash empty on every
        // return to this screen. Told apart by file, since items equal by name
        val shownItem = thumbnailItem
        if (item == null || shownItem == null ||
            CapturedItems.fileKey(item.uri) != CapturedItems.fileKey(shownItem.uri)) {
            showThumbnail(null, null)
        }

        if (item == null) {
            return
        }

        val ctx = applicationContext
        val side = preview.layoutParams.width
        // What the gallery opened from here shows; a secure session shows only its own captures,
        // told apart by file since items equal by name
        val videosOnly = requiresVideoModeOnly
        val sessionFiles = when (this) {
            is SecureMainActivity -> capturedItems.mapTo(HashSet()) { CapturedItems.fileKey(it.uri) }
            is SecureActivity -> emptySet()
            else -> null
        }

        thumbnailLoaderExecutor.executeIfAlive {
            var shown: CapturedItem? = item
            var replaced = false
            var bitmap = loadThumbnail(ctx, item, side)
            var listedEverywhere = true

            // A file still there that fails to decode would otherwise be listed for on every resume
            if (bitmap == null && !CapturedItems.isPresent(ctx, item)) {
                val listing = try {
                    CapturedItems.list(ctx)
                } catch (_: InterruptedException) {
                    return@executeIfAlive
                }
                // Deleted or moved away since, in the gallery or by another app
                if (listing.lacks(item)) {
                    shown = listing.files.filter {
                        (sessionFiles == null || CapturedItems.fileKey(it.uri) in sessionFiles) &&
                                (!videosOnly || it.type == ITEM_TYPE_VIDEO)
                    }.maxByOrNull { it.dateString }
                    // Possibly by a file of the same name, which equals it
                    replaced = true
                    bitmap = shown?.let { loadThumbnail(ctx, it, side) }
                    // A location that could not be listed may hold a newer one
                    listedEverywhere = listing.isComplete
                }
            }

            mainExecutor.execute {
                if (isStarted && camConfig.lastCapturedItem == item) {
                    if (replaced) {
                        val seesEveryItem = sessionFiles == null && !videosOnly && listedEverywhere
                        camConfig.replaceLastCapturedItem(shown, save = seesEveryItem)
                    }
                    showThumbnail(shown, bitmap)
                    isThumbnailLoaded = bitmap != null
                }
            }
        }
    }

    /** v1.36.0 相册：从相册数据库里取最新一张，解码成缩略图贴到左下角。
     * 刚拍完的照片走 onThumbnailGenerated（内存里直接有图，带飞入动画），
     * 这里只负责回 App 时恢复缩略图。 */
    private fun updateThumbnailFromAlbum() {
        val preview = imagePreview
        isThumbnailLoaded = false
        val side = preview.layoutParams.width
        thumbnailLoaderExecutor.executeIfAlive {
            val photo = AlbumRepository.latestPhoto(applicationContext)
            val bitmap = photo?.let { ThumbnailLoader.decodeSampled(it.filePath, side, side) }
            mainExecutor.execute {
                if (isStarted) {
                    showThumbnail(null, bitmap)
                    isThumbnailLoaded = bitmap != null
                }
            }
        }
    }

    private fun loadThumbnail(ctx: Context, item: CapturedItem, side: Int): Bitmap? {
        try {
            if (item.type == ITEM_TYPE_VIDEO) {
                val origBitmap = getVideoThumbnail(ctx, item.uri) ?: return null
                val w = origBitmap.width.toDouble()
                val h = origBitmap.height.toDouble()
                val ratio = max(w / side, h / side)

                val bitmap = origBitmap.scale((w / ratio).toInt(), (h / ratio).toInt())
                origBitmap.recycle()
                return bitmap
            } else if (item.type == ITEM_TYPE_IMAGE) {
                val source = ImageDecoder.createSource(ctx.contentResolver, item.uri)
                return ImageDecoder.decodeBitmap(source, ImageResizer(side, side))
            }
        } catch (e: Exception) {
            Log.d(TAG, "unable to update preview", e)
        }
        return null
    }

    // v1 胶片机：v1 只有拍照模式，不显示模式切换条
    open fun shouldShowCameraModeTabs() = false

    private fun restartRecordingIfPermissionsWasUnavailable() {
        if (shouldRestartRecording) {
            shouldRestartRecording = false
            videoCapturer.startRecording()
        }
    }
}
