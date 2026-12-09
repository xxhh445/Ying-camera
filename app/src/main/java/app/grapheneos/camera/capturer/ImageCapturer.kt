package app.grapheneos.camera.capturer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.View
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.LinearInterpolator
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import app.grapheneos.camera.App
import app.grapheneos.camera.CapturedItem
import app.grapheneos.camera.R
import app.grapheneos.camera.ui.activities.MainActivity
import app.grapheneos.camera.ui.activities.SecureMainActivity
import app.grapheneos.camera.ui.showIgnoringShortEdgeMode
import app.grapheneos.camera.util.printStackTraceToString
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lin.filmcam.film.FilmMode

private const val imageFileFormat = ".jpg"

class ImageCapturer(val mActivity: MainActivity) {
    val camConfig = mActivity.camConfig

    val isTakingPicture: Boolean
        get() = currentImageSaver != null

    private var currentImageSaver : ImageSaver? = null

    private var isCaptureButtonFaded = false

    private fun fadeCaptureButton() {
        // The shutter stops the recording a snapshot is taken from, so it stays live for one
        if (mActivity.videoCapturer.isRecording) return

        isCaptureButtonFaded = true
        mActivity.captureButton.isEnabled = false

        val animation: Animation = AlphaAnimation(mActivity.captureButton.alpha, 0.6f)
        animation.duration = 200
        animation.interpolator = LinearInterpolator()
        animation.fillAfter = true

        mActivity.captureButton.startAnimation(animation)
    }

    private fun unfadeCaptureButton() {
        if (!isCaptureButtonFaded) return

        isCaptureButtonFaded = false
        mActivity.captureButton.isEnabled = true

        val animation: Animation = AlphaAnimation(mActivity.captureButton.alpha, 1f)
        animation.duration = 200
        animation.interpolator = LinearInterpolator()
        animation.fillAfter = true

        mActivity.captureButton.startAnimation(animation)
    }

    @SuppressLint("RestrictedApi")
    fun takePicture() {
        if (camConfig.camera == null) {
            return
        }

        if (!camConfig.canTakePicture) {
            mActivity.showMessage(R.string.unsupported_taking_picture_while_recording)
            return
        }

        if (isTakingPicture) {
            return
        }

        val imageMetadata = ImageCapture.Metadata()
        imageMetadata.isReversedHorizontal = camConfig.lensFacing == CameraSelector.LENS_FACING_FRONT
                && camConfig.saveImageAsPreviewed

        if (camConfig.requireLocation) {
            val location = (mActivity.applicationContext as App).getLocation()
            if (location == null) {
                mActivity.showMessage(R.string.location_unavailable)
            } else {
                imageMetadata.location = location
            }
        }

        val preview = mActivity.imagePreview

        val imageCapture = camConfig.imageCapture!!

        val imageSaver = ImageSaver(
            this,
            mActivity.applicationContext,
            imageCapture.jpegQuality,
            camConfig.storageLocation,
            imageFileFormat,
            imageMetadata,
            camConfig.removeExifAfterCapture,
            targetThumbnailWidth = preview.width,
            targetThumbnailHeight = preview.height,
            // v1 胶片机：拍照瞬间锁定的档案（拍完再切换不影响这张）
            // v1.19.0 原画模式：filmLook = null，ImageSaver 不跑胶片管线，
            // 成片就是相机原生输出（焦段裁切照常，裁切是取景不是滤镜）。
            // AI 模式和原画一样：filmLook = null，成片就是无滤镜原片，
            // 不套胶片 LUT、不套调色盘；但 AI 修图要底片重渲染，所以
            // saveOriginalCopy = true，让 ImageSaver 再存一份底片
            // （原画模式不存底片，因为成片本身就是原片；AI 模式成片会被
            // AI 修图覆盖，底片必须另存一份）。
            // v1.32.0 叠加模式：原画模式里叠了一台相机 = 传那台相机的档案，
            // ImageSaver 先跑胶片管线再套调色盘（胶片 → 盘，和预览同一个顺序）；
            // 没叠加还是 null。相机模式照常传当前相机，盘不传（两个模式独立）。
            filmLook = when (mActivity.filmController.mode) {
                FilmMode.ORIGINAL -> mActivity.filmController.overlayProfile
                FilmMode.AI -> null
                else -> mActivity.filmController.current
            },
            keepOriginal = mActivity.filmController.keepOriginal,
            // AI 模式：成片就是原片，但仍要另存一份底片给 AI 修图用
            // （见上面 filmLook 的注释；原画模式不存，因为成片本身就是原片）。
            saveOriginalCopy = mActivity.filmController.mode == FilmMode.AI,
            // 焦段裁切：拍照瞬间锁定的裁切系数（拍完再切换档位不影响这张）
            cropFactor = mActivity.filmController.cropFactor,
            // v1.2：拍照瞬间锁定的色温 / 曝光（同上，拍完再改不影响这张）
            filmTempKelvin = mActivity.filmController.tempKelvin,
            filmExposureEv = mActivity.filmController.exposureEv,
            // 1.5.1：拍照瞬间锁定的相机名水印开关
            filmWatermarkEnabled = mActivity.filmController.watermarkEnabled,
            // 1.6.0：拍照瞬间锁定的人像提亮开关
            filmFaceBrightenEnabled = mActivity.filmController.faceBrightenEnabled,
            // v1.20.0：拍照瞬间锁定的调色盘（只在原画模式用；相机模式是胶片影调，
            // 调色盘不上——两个模式彻底独立）。
            // v1.32.0 叠加模式：原画模式里叠了一台相机时，上面 filmLook 传了
            // 那台相机的档案，这里盘的值也照常传，ImageSaver 就先跑胶片管线
            // 再套盘（混合模式）；没叠加还是只有盘。
            // v1.28.0 修正：之前这里无条件传盘的值，ImageSaver 只要盘是 active
            // 就套，相机模式的成片也被叠了一层盘的色彩。现在相机模式传 0，
            // Palette.isActive 为 false，ImageSaver 跳过套盘；盘的设置还存在
            // FilmController 里，切回原画模式还在。
            paletteTone = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.paletteTone else 0f,
            paletteColor = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.paletteColor else 0f,
            paletteIntensity = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.paletteIntensity else 0f,
            // v1.21.0：当前风格的底色暖度
            paletteWarmth = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.paletteWarmth else 0f,
            // v1.36.0 相册：记进数据库要用的拍摄信息（拍照瞬间锁定）。
            // 调色盘只在原画模式用，相机模式记标准/无叠加。
            focalLengthMm = mActivity.filmController.focalLengthMm,
            paletteStyleId = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.paletteStyleId else "standard",
            overlayCameraId = if (mActivity.filmController.mode == FilmMode.ORIGINAL)
                mActivity.filmController.overlayCameraId else null,
        )

        currentImageSaver = imageSaver

        imageCapture.takePicture(ImageSaver.imageCaptureCallbackExecutor, imageSaver)
        fadeCaptureButton()
    }

    fun cancelPendingCaptureRequest() {
        if (isTakingPicture) {
            currentImageSaver?.cancelCaptureRequest()

            unfadeCaptureButton()
            currentImageSaver = null
        }
    }

    fun onCaptureSuccess() {
        unfadeCaptureButton()
        currentImageSaver = null

        camConfig.mPlayer.playShutterSound()
        camConfig.snapPreview()

        mActivity.previewLoader.visibility = View.VISIBLE
        if (camConfig.selfIlluminate) {

            val animation: Animation = AlphaAnimation(0.8f, 0f)
            animation.duration = 200
            animation.interpolator = LinearInterpolator()
            animation.fillAfter = true

            mActivity.mainOverlay.setImageResource(android.R.color.white)

            animation.setAnimationListener(
                object : Animation.AnimationListener {
                    override fun onAnimationStart(p0: Animation?) {
                        mActivity.mainOverlay.visibility = View.VISIBLE
                    }

                    override fun onAnimationEnd(p0: Animation?) {
                        mActivity.mainOverlay.visibility = View.INVISIBLE
                        mActivity.mainOverlay.setImageResource(android.R.color.transparent)
                    }

                    override fun onAnimationRepeat(p0: Animation?) {}

                }
            )

            mActivity.mainOverlay.startAnimation(animation)
        }
    }

    fun onCaptureError(exception: ImageCaptureException) {
        Log.e(TAG, "onCaptureError", exception)

        unfadeCaptureButton()
        currentImageSaver = null
        mActivity.previewLoader.visibility = View.GONE

        if (mActivity.isStarted) {
            val msg = mActivity.getString(R.string.unable_to_capture_image_verbose, exception.imageCaptureError)
            showErrorDialog(msg, exception)
        }
    }

    fun onImageSaverSuccess(item: CapturedItem) {
        camConfig.updateLastCapturedItem(item)
        // v1.69.0 AI 模式：成片已落盘、记录已入库，拍完自动跑 AI 修图
        // （非 AI 模式时 onCaptureSaved 直接返回，什么都不做）。
        mActivity.onCaptureSaved()

        if (mActivity is SecureMainActivity) {
            mActivity.capturedItems.add(item)
        }
    }

    fun onStorageLocationNotFound() {
        camConfig.onStorageLocationNotFound()
    }

    fun onImageSaverError(exception: ImageSaverException, skipErrorDialog: Boolean) {
        Log.e(TAG, "onImageSaverError", exception)
        mActivity.previewLoader.visibility = View.GONE

        if (!mActivity.isStarted) {
            val channelId = "image_saver_error"
            val channel = NotificationChannel(channelId, mActivity.getString(R.string.unable_to_save_image),
                NotificationManager.IMPORTANCE_HIGH)

            val notif = Notification.Builder(mActivity, channelId).apply {
                setSmallIcon(R.drawable.info)
                setContentTitle(mActivity.getString(R.string.unable_to_save_image))
            }.build()

            mActivity.getSystemService(NotificationManager::class.java).let {
                it.createNotificationChannel(channel)
                it.notify(1, notif)
            }
            return
        }

        if (skipErrorDialog) {
            mActivity.showMessage(R.string.unable_to_save_image)
        } else {
            val msg = mActivity.getString(R.string.unable_to_save_image_verbose, exception.place.name)
            showErrorDialog(msg, exception)
        }
    }

    private fun showErrorDialog(message: String, exception: Throwable) {
        val ctx = mActivity

        MaterialAlertDialogBuilder(ctx).apply {
            setMessage(message)
            setPositiveButton(R.string.show_details) { _, _ ->
                val pkgName = ctx.packageName
                val pkgVersion = ctx.packageManager.getPackageInfo(pkgName, 0).longVersionCode
                val text = "osVersion: ${Build.FINGERPRINT}" +
                        "\npackage: $pkgName:$pkgVersion" +
                        "\n\n${exception.printStackTraceToString()}"

                MaterialAlertDialogBuilder(ctx).apply {
                    setItems(text.lines().toTypedArray(), null)
                    setNeutralButton(R.string.copy_to_clipboard) { _, _ ->
                        val clipData = ClipData.newPlainText(exception.javaClass.name, text)
                        val cm = mActivity.getSystemService(ClipboardManager::class.java)
                        cm.setPrimaryClip(clipData)
                        ctx.showMessage(R.string.copied_text_to_clipboard)
                    }
                    showIgnoringShortEdgeMode()
                }
            }
            showIgnoringShortEdgeMode()
        }
    }

    fun onThumbnailGenerated(item: CapturedItem, thumbnail: Bitmap?) {
        mActivity.previewLoader.visibility = View.GONE
        mActivity.showThumbnail(item, thumbnail)
    }

    companion object {
        private const val TAG = "ImageCapturer"
    }
}
