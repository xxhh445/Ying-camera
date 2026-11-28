package app.grapheneos.camera.ui.activities

import android.Manifest
import android.animation.Animator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.ImageDecoder
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.provider.Settings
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
import android.view.animation.LinearInterpolator
import android.view.animation.RotateAnimation
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RelativeLayout
import android.widget.SeekBar
import android.widget.TextView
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
import com.lin.filmcam.film.AutoMode
import com.lin.filmcam.film.ColorTemperature
import com.lin.filmcam.film.FilmController
import com.lin.filmcam.film.FilmLooks
import com.lin.filmcam.film.LutPreviewEffect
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
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

    private val cameraPermission = arrayOf(Manifest.permission.CAMERA)

    lateinit var previewView: PreviewView
    lateinit var previewContainer: ConstraintLayout
    lateinit var bottomOverlay: View

    // v1 胶片机
    lateinit var filmController: FilmController
    private var filmGrainAnimator: ValueAnimator? = null
    private var filmGrainSwapRunnable: Runnable? = null
    private lateinit var filmGrainTiles: List<BitmapDrawable>
    private var filmGrainTileIndex = 0
    private var filmGrainBaseAlpha = 0.4f
    // v1.4：每台相机一张卡片，存（代号行，影调行，卡片容器）。
    private val filmSelectorViews = mutableMapOf<String, Triple<TextView, TextView, View>>()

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

    // Used to request permission from the user
    var dirPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult())
    { result ->

        val data: Uri? = result.data?.data

        if (data?.encodedPath != null) {
            val file = File(data.encodedPath!!)
            if (file.exists()) {
                showMessage(getString(R.string.file_already_exists, file.absolutePath))
            } else {
                showMessage(getString(R.string.file_does_not_exist, data.encodedPath))
            }
        }

        Log.i(TAG, "Selected location: ${data?.encodedPath!!}")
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

    /**
     * v1.2：点左下角缩略图，用系统相册打开刚拍的那张照片。
     *
     * 顺序：ACTION_VIEW + 刚拍照片的 MediaStore URI（优先 thumbnailItem，
     * 回退到 camConfig.lastCapturedItem）→ 打不开指定照片时回退到打开
     * 系统相册应用 → 再打不开时给一句提示，绝不静默失败。
     * 没授权读相册时先提示并再申请一次权限（用户点出来的，不算重复弹）。
     */
    private fun openLastPhotoInSystemGallery() {
        if (!hasMediaReadPermission()) {
            showMessage(R.string.film_gallery_permission_needed)
            requestPermissionLauncher.launch(arrayOf(mediaReadPermission))
            return
        }

        val item = thumbnailItem ?: camConfig.lastCapturedItem
        if (item != null) {
            val viewPhoto = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(item.uri, item.mimeType())
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                startActivity(viewPhoto)
                Log.i(TAG, "Opening last photo in system gallery: ${item.uri}")
                return
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "No app can view this photo, falling back to gallery app.", e)
            }
        }

        // 回退：直接打开系统相册应用
        val openApp = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY)
        try {
            startActivity(openApp)
            return
        } catch (e: ActivityNotFoundException) {
            Log.i(TAG, "No gallery app found, falling back to image collection.", e)
        }

        // 最后的回退：用 ACTION_VIEW 打开图片合集
        try {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                )
            )
        } catch (e: ActivityNotFoundException) {
            Log.i(TAG, "Cannot open system gallery.", e)
            showMessage(R.string.film_gallery_unavailable)
        }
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
                openLastPhotoInSystemGallery()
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
        settingsIcon.setOnClickListener {
            if (!camConfig.isQRMode)
                settingsDialog.show()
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

            exposureBarPanel.setPadding(0, 0, 0, insets.bottom)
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

    private fun vibrateDevice() {
        val vibrator = getSystemService(Vibrator::class.java)
        vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
    }

    override fun onDestroy() {
        super.onDestroy()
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

        // 焦段档位：14 / 24 / 35 / 50 / 85 / 120，只提供固定档位切换；点哪个框就缩到哪个
        // （v1.11：框带 250ms 缩放动画；首次启动不做入场动画）
        // v1.12：换镜头（14mm 超广角 0.6x / 120mm 长焦 5x）走实时变焦，不用重绑；
        // 只有拍照分辨率变了（24mm ↔ 裁切档 35/50/85）才重绑相机。
        updateCropFrame(animate = false)
        for ((mm, view) in listOf(
            14 to binding.filmFocal14,
            24 to binding.filmFocal24,
            35 to binding.filmFocal35,
            50 to binding.filmFocal50,
            85 to binding.filmFocal85,
            120 to binding.filmFocal120,
        )) {
            view.setOnClickListener {
                // v1.13.1：切焦段不再重绑相机——拍照分辨率已固定为最高
                //（见 CamConfig），24mm↔35mm 不再换分辨率；换镜头只改
                // 变焦倍率，裁切只改框。所以切换只有框动画 + 变焦，不卡顿。
                filmController.setFocalLength(mm)
                updateCropFrame()
                camConfig.applyFocalZoomRatio()
            }
        }

        binding.filmFlashButton.setOnClickListener {
            if (!camConfig.isFlashAvailable) {
                showMessage(R.string.flash_switch_unsupported)
                return@setOnClickListener
            }
            camConfig.toggleFlashMode()
            updateFilmFlashButton()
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

    /** v1.4：按 FilmLooks.ALL 生成底部「相机」选择器（DAZZ 式，不再叫滤镜）。
     *  每台相机一张卡片：顶部是相机卡通抠图（FilmProfile.cartoonResId），
     *  中间代号（FXN R / CCD R / GRD R），下行影调小字（富士暖调 /
     *  Y2K闪光 / 理光蓝绿），选中描琥珀边框。
     *  以后加新相机 = FilmLooks 里加一个 FilmProfile（配好 cartoonResId），
     *  会自动多一张卡片。 */
    private fun buildFilmSelector() {
        val row = binding.filmSelectorRow
        row.removeAllViews()
        filmSelectorViews.clear()
        for (profile in FilmLooks.ALL) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { selectFilmLook(profile) }
            }
            if (profile.cartoonResId != 0) {
                val cartoon = ImageView(this).apply {
                    setImageResource(profile.cartoonResId)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    layoutParams = LinearLayout.LayoutParams(dp(64), dp(40)).apply {
                        gravity = Gravity.CENTER
                    }
                }
                item.addView(cartoon)
            }
            val code = TextView(this).apply {
                text = profile.cameraCode
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#F5F1E8"))
                textSize = 14f
            }
            val tone = TextView(this).apply {
                text = profile.cameraTone
                setTextColor(Color.parseColor("#F5F1E8"))
                textSize = 12f
            }
            item.addView(code)
            item.addView(tone)
            filmSelectorViews[profile.id] = Triple(code, tone, item)
            row.addView(item)
        }
        refreshFilmSelectorStyles(animate = false)
    }

    /** 刷新选择器样式：选中代号 16sp 加粗 + 琥珀色 + 2dp 琥珀边框，
     *  未选中代号 14sp 米白 45% + 1dp 淡边框，影调小字跟随淡出。 */
    private fun refreshFilmSelectorStyles(animate: Boolean) {
        val currentId = filmController.current.id
        for ((id, triple) in filmSelectorViews) {
            val (code, tone, item) = triple
            val selected = id == currentId
            if (animate) {
                code.animate().alpha(if (selected) 1f else 0.45f).setDuration(150).start()
            } else {
                code.alpha = if (selected) 1f else 0.45f
            }
            tone.alpha = if (selected) 0.9f else 0.45f
            code.textSize = if (selected) 16f else 14f
            code.setTypeface(
                Typeface.MONOSPACE,
                if (selected) Typeface.BOLD else Typeface.NORMAL,
            )
            code.setTextColor(
                Color.parseColor(if (selected) "#FF8A3D" else "#F5F1E8"),
            )
            item.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.TRANSPARENT)
                if (selected) {
                    setStroke(dp(2), Color.parseColor("#FF8A3D"))
                } else {
                    setStroke(dp(1), Color.parseColor("#33F5F1E8"))
                }
            }
        }
    }

    /** v1.3：「胶片」按钮 / 底片入口：把胶片选择行滚动到当前选中的那台相机（居中显示）。 */
    private fun scrollFilmSelectorToCurrent() {
        val triple = filmSelectorViews[filmController.current.id] ?: return
        val item = triple.third
        val scrollView = binding.filmSelector
        val x = item.left - (scrollView.width - item.width) / 2
        scrollView.smoothScrollTo(x.coerceAtLeast(0), 0)
    }

    /**
     * 选一台相机。fromAuto = true 时是全自动换的（不算用户手动接管）；
     * 用户在选择器里点 = 手动接管，自动模式不再换相机（曝光还自动），
     * 直到关掉再打开自动、或场景类别变了才恢复。
     */
    private fun selectFilmLook(profile: FilmProfile, fromAuto: Boolean = false) {
        if (!filmController.select(profile)) return
        if (!fromAuto) autoCameraOverridden = true
        refreshFilmSelectorStyles(animate = true)
        applyFilmPreview()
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

    /** 刷新入口行：当前值 + 选中态（100% + 琥珀橙短线，和胶片机选择器同一套语言）。 */
    private fun refreshFilmParamEntries() {
        val temp = filmController.tempKelvin
        binding.filmTempValue.text =
            temp?.let { "${it}K" } ?: getString(R.string.film_temp_auto)
        binding.filmTempValue.alpha = if (filmParamPanelMode == FILM_PARAM_MODE_TEMP) 1f else 0.6f
        binding.filmTempUnderline.visibility =
            if (filmParamPanelMode == FILM_PARAM_MODE_TEMP) View.VISIBLE else View.INVISIBLE
        binding.filmExpValue.text = formatFilmEv(filmController.exposureEv)
        binding.filmExpValue.alpha = if (filmParamPanelMode == FILM_PARAM_MODE_EXP) 1f else 0.6f
        binding.filmExpUnderline.visibility =
            if (filmParamPanelMode == FILM_PARAM_MODE_EXP) View.VISIBLE else View.INVISIBLE
        // 滑条区的当前值也同步（面板收着时改了也没关系）
        binding.filmTempSliderValue.text =
            temp?.let { "${it}K" } ?: getString(R.string.film_temp_auto)
        binding.filmExpSliderValue.text = formatFilmEv(filmController.exposureEv)
        // v1.14.0 自动入口：开 = “开”+ 琥珀下划线，关 = “关”+ 无下划线。
        val autoOn = filmController.autoModeEnabled
        binding.filmAutoValue.text = if (autoOn) "开" else "关"
        binding.filmAutoValue.alpha = if (autoOn) 1f else 0.6f
        binding.filmAutoUnderline.visibility =
            if (autoOn) View.VISIBLE else View.INVISIBLE
    }

    /**
     * v1.14.0 全自动：分析器每 1.5 秒回调一次场景数据（已在主线程）。
     * 按 AutoMode 的规则决策：自动挑相机（迟滞 2 秒防跳变）、自动调曝光。
     * 自动关着 = 直接忽略。手动接管了相机/曝光 = 对应那项不再自动。
     */
    fun onSceneAnalyzed(luminance: Float, warmth: Float) {
        if (!::filmController.isInitialized) return
        if (!filmController.autoModeEnabled) return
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
                binding.filmTempTint.setBackgroundColor(Color.rgb(0xFF, 0x8A, 0x3D))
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
        val all = FilmLooks.ALL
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

    /** 顶部闪光灯按钮：图标 + OFF/AUTO/ON 小字，点按循环切换。 */
    private fun updateFilmFlashButton() {
        val (icon, label) = when (camConfig.flashMode) {
            ImageCapture.FLASH_MODE_ON -> R.drawable.flash_on to R.string.flash_on
            ImageCapture.FLASH_MODE_AUTO -> R.drawable.flash_auto to R.string.flash_auto
            else -> R.drawable.flash_off to R.string.flash_off
        }
        binding.filmFlashIcon.setImageResource(icon)
        binding.filmFlashLabel.setText(label)
    }

    /** v1.4：翻转按钮图标按当前镜头换：前置 = 小人剪影，后置 = 风景山水剪影。 */
    private fun updateFilmFlipButton() {
        if (!::flipCamIcon.isInitialized) return
        val icon = if (camConfig.lensFacing == CameraSelector.LENS_FACING_FRONT) {
            R.drawable.ic_flip_front
        } else {
            R.drawable.ic_flip_rear
        }
        flipCamIcon.setImageResource(icon)
    }

    /** 焦段裁切框：按当前焦段更新取景器上的框（大小 + 焦段标签）和档位按钮样式。
     *  只动框，背景全景不动；24mm 时框 = 全画面，CropFrameView 不画东西。 */
    /**
     * 刷新裁切框和焦段档位样式。
     * @param animate true = 框的大小平滑缩放到新焦段（250ms）；false = 立即设置
     * （首次启动时用，不做入场动画）。
     */
    private fun updateCropFrame(animate: Boolean = true) {
        val mm = filmController.focalLengthMm
        if (animate) {
            binding.cropFrame.animateCropFactor(filmController.cropFactor)
        } else {
            binding.cropFrame.cropFactor = filmController.cropFactor
        }
        binding.cropFrame.focalLengthMm = mm
        // v1.13：Gloam 风格——选中焦段琥珀橙，未选中暖白；去掉下划线
        //（每档两个子 view：焦段字 / 倍率字）。
        val selectedColor = Color.parseColor("#FF8A3D")
        val normalColor = Color.parseColor("#F5F1E8")
        for ((preset, view) in listOf(
            14 to binding.filmFocal14,
            24 to binding.filmFocal24,
            35 to binding.filmFocal35,
            50 to binding.filmFocal50,
            85 to binding.filmFocal85,
            120 to binding.filmFocal120,
        )) {
            val selected = preset == mm
            val focalTv = view.getChildAt(0) as TextView
            val ratioTv = view.getChildAt(1) as TextView
            focalTv.setTextColor(if (selected) selectedColor else normalColor)
            focalTv.alpha = if (selected) 1f else 0.75f
            ratioTv.setTextColor(if (selected) selectedColor else normalColor)
            ratioTv.alpha = if (selected) 0.9f else 0.5f
        }
        // v1.12：85mm 是数字裁切，取景框右上角显示【数字裁切】提醒；别的焦段隐藏
        binding.filmDigitalCropBadge.visibility =
            if (filmController.isDigitalCrop) View.VISIBLE else View.GONE
    }

    /** 快门按下：0.92 倍压缩回弹 + 取景器白闪 120ms。 */
    private fun playFilmShutterAnimation() {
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
