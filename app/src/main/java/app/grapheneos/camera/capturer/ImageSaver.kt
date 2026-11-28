package app.grapheneos.camera.capturer

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.ImageFormat
import android.graphics.Rect
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.system.Os
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.Px
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.internal.compat.workaround.ExifRotationAvailability
import androidx.camera.core.internal.utils.ImageUtil
import androidxc.camera.core.impl.utils.Exif
import app.grapheneos.camera.CamConfig
import app.grapheneos.camera.CapturedItem
import app.grapheneos.camera.IMAGE_NAME_PREFIX
import app.grapheneos.camera.ITEM_TYPE_IMAGE
import app.grapheneos.camera.capturer.ImageSaverException.Place
import app.grapheneos.camera.clearExif
import app.grapheneos.camera.fixExif
import com.lin.filmcam.film.CubeLut
import com.lin.filmcam.film.FilmProcessor
import com.lin.filmcam.film.FilmProfile
import androidxc.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import app.grapheneos.camera.util.ImageResizer
import app.grapheneos.camera.util.executeIfAlive
import app.grapheneos.camera.util.getTreeDocumentUri
import app.grapheneos.camera.util.removePendingFlagFromUri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

// see com.android.externalstorage.ExternalStorageProvider and
// com.android.internal.content.FileSystemProvider
const val SAF_URI_HOST_EXTERNAL_STORAGE = "com.android.externalstorage.documents"

const val DEFAULT_MEDIA_STORE_CAPTURE_PATH = "DCIM/Camera"

/*
Based on androidx.camera.core.ImageSaver

Main differences:
- image saving stages are pipelined: extractJpegBytes(), saveImage() and generateThumbnail() can
execute concurrently, each processing a different image
- image is written to storage only once, after all the processing is completed. androidx ImageSaver
writes and reads it back from storage multiple times
- generateThumbnail() stage which removes the need to do an expensive ContentResolver call to
open a Uri during the thumbnail generation
- ImageProxy isn't held open for the whole duration of storage IO, it's closed as soon as possible
 */
class ImageSaver(
    val imageCapturer: ImageCapturer,
    val appContext: Context,
    val jpegQuality: Int,
    val storageLocation: String,
    val imageFileFormat: String,
    val imageCaptureMetadata: ImageCapture.Metadata,
    val removeExifAfterCapture: Boolean,
    @Px val targetThumbnailWidth: Int,
    @Px val targetThumbnailHeight: Int,
    // ---- v1 胶片机：拍照时选中的档案（null = 不烤胶片，原样保存） ----
    val filmLook: FilmProfile? = null,
    // ---- v1.4 保留原始照片：开 = 除了胶片成片，再存一张没加影调的原片 ----
    val keepOriginal: Boolean = false,
    // ---- 焦段裁切：框的宽高各占成片的比例（24mm = 1.0 不裁；35mm ≈ 0.686；
    // 50mm = 0.48；85mm ≈ 0.282）。拍照时按此对成片做中心裁切，框外丢弃。
    val cropFactor: Float = 1f,
    // ---- v1.2 全局参数：拍照瞬间锁定的色温（null = 自动）/ 曝光（EV） ----
    val filmTempKelvin: Int? = null,
    val filmExposureEv: Float = 0f,
    // ---- 1.5.1 相机名水印：开 = 成片右下角打当前胶片机名字。拍照瞬间锁定。 ----
    val filmWatermarkEnabled: Boolean = true,
    // ---- 1.6.0 人像提亮：开 = 拍完检测到人脸时只提亮脸部。拍照瞬间锁定。 ----
    val filmFaceBrightenEnabled: Boolean = true,
) : ImageCapture.OnImageCapturedCallback()
{
    val captureTime = Date()
    val contentResolver = appContext.contentResolver
    val mainThreadExecutor = appContext.mainExecutor

    private var isCancelled = false

    fun cancelCaptureRequest() {
        isCancelled = true
    }

    override fun onCaptureSuccess(image: ImageProxy) {
        mainThreadExecutor.execute(imageCapturer::onCaptureSuccess)

        try {
            extractJpegBytes(image)
        } catch (e: Exception) {
            handleError(ImageSaverException(Place.IMAGE_EXTRACTION, e))
            return
        }

        imageWriterExecutor.execute(this::saveImage)
    }

    // based on androidx.camera.core.ImageSaver#imageToJpegByteArray(),
    // optimized to avoid extracting uncropped image twice and to close ImageProxy sooner
    @SuppressLint("RestrictedApi")
    @Throws(ImageUtil.CodecFailedException::class)
    private fun extractJpegBytes(image: ImageProxy) {
        try {
            cropRect = if (ImageUtil.shouldCropImage(image)) image.cropRect else null
            val imageFormat = image.format

            origJpegBytes = if (imageFormat == ImageFormat.JPEG) {
                withoutTrailingPadding(ImageUtil.jpegImageToJpegByteArray(image))
            } else if (imageFormat == ImageFormat.YUV_420_888) {
                ImageUtil.yuvImageToJpegByteArray(image, cropRect, jpegQuality, 0)
            } else {
                throw IllegalStateException("unknown imageFormat $imageFormat")
            }

            shouldUseExifOrientation = ExifRotationAvailability().shouldUseExifOrientation(image)
            orientation = image.imageInfo.rotationDegrees
        } finally {
            /*
             from javadoc of the Image class:
             Since Images are often directly produced or consumed by hardware components, they are
             a limited resource shared across the system, and should be closed as soon as
             they are no longer needed.
             */
            image.close()
        }
    }

    private fun withoutTrailingPadding(jpeg: ByteArray): ByteArray {
        val length = jpeg.indexOfLast { it != 0.toByte() } + 1
        if (length == jpeg.size) {
            return jpeg
        }

        // Only zeros straight after the EOI marker are padding. Without the marker right before
        // them they may be image data, e.g. of a JPEG that ends early
        if (!endsWithEoiMarker(jpeg, length)) {
            return jpeg
        }

        return jpeg.copyOf(length)
    }

    private fun endsWithEoiMarker(jpeg: ByteArray, length: Int): Boolean {
        return length >= 2 && jpeg[length - 2] == 0xff.toByte() && jpeg[length - 1] == 0xd9.toByte()
    }

    private fun saveImage() {
        val item = try {
            saveImageInner()
        } catch (e: ImageSaverException) {
            handleError(e)
            return
        }

        imageCapturer.mActivity.thumbnailLoaderExecutor.executeIfAlive { generateThumbnail(item) }
    }

    private var cropRect: Rect? = null
    private var origJpegBytes: ByteArray? = null
    private lateinit var processedJpegBytes: ByteArray
    private var shouldUseExifOrientation = false
    private var orientation = 0

    @Throws(ImageSaverException::class)
    private fun saveImageInner(): CapturedItem {
        val uncroppedJpegBytes = origJpegBytes!!
        if (cropRect != null) {
            try {
                // cropJpegByteArray call is slow, overhead from reflection doesn't matter in this case
                // copying out cropJpegByteArray method isn't worth the maintenance burden
                val cropJpegByteArray = ImageUtil::class.java.getDeclaredMethod(
                    "cropJpegByteArray",
                    ByteArray::class.java, Rect::class.java, Int::class.javaPrimitiveType)
                cropJpegByteArray.isAccessible = true
                origJpegBytes = cropJpegByteArray.invoke(null, uncroppedJpegBytes, cropRect, jpegQuality) as ByteArray
            } catch (e: Exception) {
                throw ImageSaverException(Place.IMAGE_CROPPING, e)
            }
        }

        processedJpegBytes = processExif(uncroppedJpegBytes)

        // 1.8.1：记一笔实际拍照分辨率（确认 50MP 有没有真的用上；
        // 相册里看成片像素尺寸也能确认：85mm 应为约 2304×1728 而不是 1156×867）
        run {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(processedJpegBytes, 0, processedJpegBytes.size, bounds)
            Log.d(TAG, "capture ${bounds.outWidth}x${bounds.outHeight}, cropFactor=$cropFactor")
        }

        // 焦段裁切（1.8.1）：区域解码，全分辨率——只解框内区域，不解整张图。
        // 50MP 原图整张解码要 200MB+ 内存；同时省掉原来“解码→裁切→再编码
        // JPEG→烤片时又解码”的一次多余编解码。裁切后的位图直接进烤片管线，
        // 这样暗角/颗粒都是按裁切后的成片算的，中心对得上。
        // 失败时不裁切、不丢照片。
        val srcExif = ExifInterface(ByteArrayInputStream(processedJpegBytes))
        var croppedBitmap: Bitmap? = null
        if (cropFactor < 1f) {
            try {
                val orientation = srcExif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                val degrees = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
                val decoded = cropCenterRegion(processedJpegBytes, cropFactor)
                croppedBitmap = FilmProcessor.rotateIfNeeded(decoded, degrees)
            } catch (e: Exception) {
                Log.w(TAG, "focal crop failed, keeping full photo", e)
                croppedBitmap = null
            }
        }

        // v1.4 保留原始照片：先留一份烤片前的原图（裁切之后、applyFilm 之前），
        // 所以“原片”也是框内的画面，不是全视野。
        // 1.8.1：裁切时原片是裁切位图重编码的 JPEG；不裁时仍是相机原 JPEG。
        val originalJpegBytes: ByteArray = if (croppedBitmap != null) {
            encodeBitmapWithExif(croppedBitmap, srcExif)
        } else {
            processedJpegBytes
        }
        // 成片当前值先设为原片：烤片失败时回退到它；没选胶片机时它就是成片。
        if (croppedBitmap != null) {
            processedJpegBytes = originalJpegBytes
        }

        // ---- v1 胶片机：在保存前把照片按当前档案烤成胶片照 ----
        // 失败时不丢照片：回退到未烤片的原图（只记一条警告日志）。
        if (filmLook != null) {
            try {
                val startOfFilm = timestamp()
                processedJpegBytes = if (croppedBitmap != null) {
                    // 裁切时锐化按比例加强（1.8.1）：框内像素少，观感上更需要锐化补偿
                    // 1.15.0：加成系数 0.5→0.25（锐化过强反馈，见 MEMORY）
                    val sharpenBoost = (1f + (1f - cropFactor) * 0.25f).coerceAtMost(2f)
                    applyFilm(processedJpegBytes, filmLook, croppedBitmap, srcExif, sharpenBoost)
                } else {
                    applyFilm(processedJpegBytes, filmLook)
                }
                logDuration(startOfFilm) { "film processing (${filmLook.id})" }
            } catch (e: Exception) {
                Log.w(TAG, "film processing failed, keeping original photo", e)
                processedJpegBytes = originalJpegBytes
            }
        }
        if (croppedBitmap != null && filmLook == null) {
            // 没进烤片管线（process 会回收输入），这里手动回收
            croppedBitmap.recycle()
        }

        val startOfWriting = timestamp()

        val uri = try {
            obtainOutputUri()!!
        } catch (e: Exception) {
            throw ImageSaverException(Place.FILE_CREATION, e)
        }

        val shouldFsync = when (uri.host) {
            MediaStore.AUTHORITY,
            SAF_URI_HOST_EXTERNAL_STORAGE ->
                true
            else ->
                false
        }

        try {
            contentResolver.openAssetFileDescriptor(uri, "w")!!.use {
                val fd = it.fileDescriptor
                val bytes = processedJpegBytes
                var off = 0
                val len = bytes.size
                do {
                    // "-1" is never returned to indicate an error, ErrnoException is thrown instead
                    off += Os.write(fd, bytes, off, len - off)
                } while (off != len)

                if (shouldFsync) {
                    Os.fsync(fd)
                }
            }
        } catch (e: Exception) {
            deleteIncompleteImage(uri)
            throw ImageSaverException(Place.FILE_WRITE, e)
        }

        if (saveToMediaStore()) {
            try {
                removePendingFlagFromUri(contentResolver, uri)
            } catch (e: Exception) {
                // don't delete the image in this case, since it's already fully written out
                throw ImageSaverException(Place.FILE_WRITE_COMPLETION, e)
            }
        }
        logDuration(startOfWriting) {"image writing (saveToMediaStore: ${saveToMediaStore()})"}

        // v1.4 保留原始照片：再存一张没加影调的原片（失败不影响成片，只记日志）
        if (keepOriginal && filmLook != null) {
            saveOriginalPhoto(originalJpegBytes)
        }

        val capturedItem = CapturedItem(ITEM_TYPE_IMAGE, dateString(), uri)
        mainThreadExecutor.execute { imageCapturer.onImageSaverSuccess(capturedItem) }
        return capturedItem
    }

    // based on EXIF update sequence in androidx.camera.core.ImageSaver#saveImageToTempFile(),
    // optimized to skip writing of the unfinished image to storage
    @Throws(ImageSaverException::class)
    private fun processExif(uncroppedJpegBytes: ByteArray): ByteArray {
        val startOfExifProcessing = timestamp()

        val exif: Exif
        try {
            exif = Exif.createFromInputStream(ByteArrayInputStream(origJpegBytes))
            if (cropRect != null) {
                val orig = Exif.createFromInputStream(ByteArrayInputStream(uncroppedJpegBytes))
                orig.copyToCroppedImage(exif)
            }
        } catch (e: Exception) {
            throw ImageSaverException(Place.EXIF_PARSING, e)
        }

        // Overwrite the original orientation if the quirk exists.
        if (!shouldUseExifOrientation) {
            exif.rotate(orientation)
        }
        val metadata = imageCaptureMetadata
        if (metadata.isReversedHorizontal) {
            exif.flipHorizontally()
        }
        if (metadata.isReversedVertical) {
            exif.flipVertically()
        }

        val exifInterface = exif.exifInterface

        if (removeExifAfterCapture) {
            // TODO improve clearExif() by moving it into ExifInterface
            exifInterface.clearExif()
        } else {
            exifInterface.fixExif(captureTime)
        }

        // location metadata setting intentionally ignores the "clear EXIF after capture" setting
        val location = metadata.location
        if (location != null) {
            exif.attachLocation(location)
        }

        val baos = ByteArrayOutputStream(origJpegBytes!!.size +
                // make sure buffer doesn't need to be resized due to additional EXIF attributes
                (100 * 1024))

        try {
            exifInterface.saveAttributes(ByteArrayInputStream(origJpegBytes), baos)
        } catch (e: Exception) {
            throw ImageSaverException(Place.EXIF_PARSING, e)
        }

        // let GC collect this large buffer
        origJpegBytes = null

        val res = baos.toByteArray()

        logDuration(startOfExifProcessing) {"exif processing"}

        return res
    }

    /**
     * 1.8.1 焦段裁切：只解码 JPEG 的中心区域（全分辨率），不解整张图。
     * 50MP 原图整张解码要 200MB+ 内存；区域解码只占框内那份。
     * 输出长边不超过 [FilmProcessor.MAX_DIMENSION]（4096）：35mm 的框本身
     * 就超过 4096，采样到 4096 以内再进管线，否则烤片时间和内存都会翻倍。
     * （50mm/85mm 的框在 4096 以内，全分辨率保留；35mm 的框本来就有 5.9MP，
     * 采样后和原来一样。）
     * 中心裁切与方向无关（对称），所以直接按存储尺寸算中心矩形；
     * 方向交给调用方用 rotateIfNeeded 转正。返回的位图是可变的
     * （烤片管线就地改像素）。
     */
    private fun cropCenterRegion(jpegBytes: ByteArray, factor: Float): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        val storedW = bounds.outWidth
        val storedH = bounds.outHeight
        require(storedW > 0 && storedH > 0) { "cannot read jpeg bounds for focal crop" }
        val cw = (storedW * factor).roundToInt().coerceAtLeast(2)
        val ch = (storedH * factor).roundToInt().coerceAtLeast(2)
        val x = ((storedW - cw) / 2).coerceAtLeast(0)
        val y = ((storedH - ch) / 2).coerceAtLeast(0)
        // 输出长边封顶 4096：采样倍数取 2 的幂
        val longEdge = maxOf(cw, ch)
        var sample = 1
        while (longEdge / sample > FilmProcessor.MAX_DIMENSION) sample *= 2
        val rect = Rect(x, y, x + cw, y + ch)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        val decoder = BitmapRegionDecoder.newInstance(ByteArrayInputStream(jpegBytes), false)
            ?: throw IllegalStateException("cannot create region decoder for focal crop")
        try {
            return decoder.decodeRegion(rect, opts)
                ?: throw IllegalStateException("region decode failed for focal crop")
        } finally {
            decoder.recycle()
        }
    }

    /**
     * 1.8.1：把位图编码成 JPEG 并抄回 EXIF（从 srcExif 抄标签；方向归 1，
     * 因为像素已经转正；尺寸按位图重写）。供裁切后的原片和烤片后的成片共用。
     * userComment != null 时写 TAG_USER_COMMENT（胶片机标记）。
     */
    private fun encodeBitmapWithExif(
        bitmap: Bitmap,
        srcExif: ExifInterface,
        userComment: String? = null,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        val newJpeg = baos.toByteArray()
        val tmpFile = File(appContext.cacheDir, "film_tmp_${System.nanoTime()}.jpg")
        try {
            FileOutputStream(tmpFile).use { it.write(newJpeg) }
            val dstExif = ExifInterface(tmpFile)
            for (tag in FILM_EXIF_TAGS_TO_COPY) {
                srcExif.getAttribute(tag)?.let { dstExif.setAttribute(tag, it) }
            }
            // 方向已烤进像素，方向标签归 1；尺寸按新图重写
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, bitmap.width.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, bitmap.height.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, bitmap.width.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, bitmap.height.toString())
            userComment?.let {
                dstExif.setAttribute(ExifInterface.TAG_USER_COMMENT, it)
            }
            dstExif.saveAttributes()
            return FileInputStream(tmpFile).use { it.readBytes() }
        } finally {
            tmpFile.delete()
        }
    }

    /** 读 assets 里的 .cube 并解析；assetPath 为 null 或失败时返回 null。 */
    private fun loadFilmLut(assetPath: String?): CubeLut? {
        if (assetPath == null) return null
        lutCache[assetPath]?.let { return it }
        return try {
            val text = appContext.assets.open(assetPath).bufferedReader().readText()
            val lut = CubeLut.parse(text)
            lutCache[assetPath] = lut
            lut
        } catch (e: Exception) {
            Log.w("ImageSaver", "LUT 加载失败 ($assetPath)，回落参数化管线", e)
            null
        }
    }

    /**
     * v1 胶片机：把 JPEG 按档案烤成胶片照（解码 → 转正 → 烤片 → 编码 → 抄 EXIF）。
     * 1.8.1：裁切过的照片传 predecodedBitmap（区域解码 + 已转正）+ predecodedExif，
     * 直接进管线，不再经过 JPEG 解码；sharpenBoost 按裁切比例加强锐化。
     * 注意：长边超过 4096px 的照片会先下采样（见 FilmProcessor.MAX_DIMENSION）。
     */
    private fun applyFilm(
        jpegBytes: ByteArray,
        profile: FilmProfile,
        predecodedBitmap: Bitmap? = null,
        predecodedExif: ExifInterface? = null,
        sharpenBoost: Float = 1f,
    ): ByteArray {
        // 1. EXIF 方向 → 旋转角度
        val srcExif = predecodedExif ?: ExifInterface(ByteArrayInputStream(jpegBytes))
        val orientation = srcExif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }

        // 2. 解码（带长边上限）→ 转正 → 烤片
        var bitmap = predecodedBitmap ?: run {
            val decoded = FilmProcessor.decodeCapped(jpegBytes)
            FilmProcessor.rotateIfNeeded(decoded, degrees)
        }
        // 人像保护（v1.10.0）：开 = 在转正后的图上检测人脸，算好遮罩和
        // 双向人脸增益（脸暗提亮、脸亮压暗）；有脸就返回遮罩，给 LUT 后的
        // 高光保护用。没脸 / 检测失败 / 开关关了 = 不处理，走正常流程。
        val faceResult = if (filmFaceBrightenEnabled) {
            com.lin.filmcam.film.FaceBrighten.detect(bitmap)
        } else null
        // 相机名水印：开 = 右下角打“代号 · 影调”（如 FXN R · 富士暖调），
        // 影调为空时只打代号；关 = 不打。
        val watermarkText = if (filmWatermarkEnabled) {
            val tone = profile.cameraTone
            if (tone.isBlank()) profile.cameraCode else "${profile.cameraCode} · $tone"
        } else null
        bitmap = FilmProcessor.process(
            bitmap, profile, captureTime,
            tempKelvin = filmTempKelvin, exposureEv = filmExposureEv,
            lut = loadFilmLut(profile.lutAsset),
            watermarkText = watermarkText,
            faceMask = faceResult?.mask,
            faceMaskW = faceResult?.maskW ?: 0,
            faceMaskH = faceResult?.maskH ?: 0,
            faceEv = faceResult?.faceEv ?: 0f,
            sharpenBoost = sharpenBoost,
        )
        val outW = bitmap.width
        val outH = bitmap.height

        // 3. 重新编码 JPEG
        val baos = ByteArrayOutputStream(jpegBytes.size)
        bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        bitmap.recycle()
        val newJpeg = baos.toByteArray()

        // 4. EXIF 抄回（经临时文件，因为 ExifInterface.saveAttributes() 需要可写文件）
        val tmpFile = File(appContext.cacheDir, "film_tmp_${System.nanoTime()}.jpg")
        try {
            FileOutputStream(tmpFile).use { it.write(newJpeg) }
            val dstExif = ExifInterface(tmpFile)
            for (tag in FILM_EXIF_TAGS_TO_COPY) {
                srcExif.getAttribute(tag)?.let { dstExif.setAttribute(tag, it) }
            }
            // 方向已烤进像素，方向标签归 1；尺寸按新图重写
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, outW.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, outH.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, outW.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, outH.toString())
            // 标记这张是胶片机烤过的（方便以后识别 / 排查）
            dstExif.setAttribute(
                ExifInterface.TAG_USER_COMMENT, "影 \u00b7 ${profile.displayName}")
            dstExif.saveAttributes()
            return FileInputStream(tmpFile).use { it.readBytes() }
        } finally {
            tmpFile.delete()
        }
    }

    private fun generateThumbnail(item: CapturedItem) {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(processedJpegBytes))
        val bitmap = try {
            ImageDecoder.decodeBitmap(source, ImageResizer(targetThumbnailWidth, targetThumbnailHeight))
        } catch (e: IOException) {
            // Some HALs produce JPEGs that end early. The image is already saved by now, so it is
            // kept and goes without a thumbnail, like any other item that can't be decoded
            Log.w(TAG, "unable to generate a thumbnail", e)
            null
        }
        mainThreadExecutor.execute { imageCapturer.onThumbnailGenerated(item, bitmap) }
    }

    fun saveToMediaStore() = storageLocation == CamConfig.SettingValues.Default.STORAGE_LOCATION

    private fun dateString() =
        // it's important to include milliseconds (SSS), otherwise new image may overwrite the previous one
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(captureTime)

    private fun fileName(): String {
        // 胶片机：文件名带档案后缀，方便在相册里一眼认出是哪卷胶片拍的
        val filmSuffix = if (filmLook != null) "_${filmLook.id}" else ""
        return IMAGE_NAME_PREFIX + dateString() + filmSuffix + imageFileFormat
    }

    private fun fileNameOriginal(): String {
        // v1.4 保留原始照片：同名 + _original 后缀，不带档案后缀
        return IMAGE_NAME_PREFIX + dateString() + "_original" + imageFileFormat
    }

    private fun mimeType() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(imageFileFormat) ?: "image/*"

    @Throws(Exception::class)
    fun obtainOutputUri(name: String = fileName()): Uri? {
        if (saveToMediaStore()) {
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType())
                put(MediaStore.MediaColumns.RELATIVE_PATH, DEFAULT_MEDIA_STORE_CAPTURE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            return contentResolver.insert(CamConfig.imageCollectionUri, cv)
        } else {
            try {
                val treeUri = Uri.parse(storageLocation)
                val treeDocumentUri = getTreeDocumentUri(treeUri)
                return DocumentsContract.createDocument(contentResolver, treeDocumentUri, mimeType(), name)!!
            } catch (e: Exception) {
                appContext.mainExecutor.execute(imageCapturer::onStorageLocationNotFound)
                skipErrorDialog = true
                throw e
            }
        }
    }

    /** v1.4：把原图另存一份（_original 后缀）。失败只记日志，不影响成片。 */
    private fun saveOriginalPhoto(bytes: ByteArray) {
        try {
            val uri = obtainOutputUri(fileNameOriginal()) ?: return
            val shouldFsync = when (uri.host) {
                MediaStore.AUTHORITY,
                SAF_URI_HOST_EXTERNAL_STORAGE -> true
                else -> false
            }
            try {
                contentResolver.openAssetFileDescriptor(uri, "w")!!.use {
                    val fd = it.fileDescriptor
                    var off = 0
                    val len = bytes.size
                    do {
                        off += Os.write(fd, bytes, off, len - off)
                    } while (off != len)
                    if (shouldFsync) {
                        Os.fsync(fd)
                    }
                }
            } catch (e: Exception) {
                deleteIncompleteImage(uri)
                throw e
            }
            if (saveToMediaStore()) {
                removePendingFlagFromUri(contentResolver, uri)
            }
        } catch (e: Exception) {
            Log.w(TAG, "failed to save original photo", e)
        }
    }

    private fun deleteIncompleteImage(uri: Uri) {
        try {
            val num = contentResolver.delete(uri, null, null)
            check(num == 1) { "unexpected number of deleted rows: $num" }
        } catch (deleteException: Exception) {
            Log.w(TAG, "unable to delete an incomplete image $uri", deleteException)
        }
    }

    // implementation of ImageCapture.OnImageCapturedCallback.onError
    override fun onError(exception: ImageCaptureException) {
        mainThreadExecutor.execute {
            if (isCancelled) return@execute
            imageCapturer.onCaptureError(exception)
        }
    }

    private var skipErrorDialog = false

    private fun handleError(e: ImageSaverException) {
        mainThreadExecutor.execute { imageCapturer.onImageSaverError(e, skipErrorDialog) }
    }

    companion object {
        val imageCaptureCallbackExecutor = Executors.newSingleThreadExecutor()
        private val imageWriterExecutor = Executors.newSingleThreadExecutor()

        // 内置 3D LUT 缓存（assets/luts/*.cube，t3mujinpack 烤出来的）：
        // 一个相机只读一次解析一次，之后直接复用。
        private val lutCache = mutableMapOf<String, CubeLut>()

        private const val TAG = "ImageSaver"
        private const val LOG_DURATION = false

        /** 烤片后要从原图抄回新图的 EXIF 标签（方向、尺寸除外，单独处理）。 */
        private val FILM_EXIF_TAGS_TO_COPY = arrayOf(
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_ISO_SPEED,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_SHUTTER_SPEED_VALUE,
            ExifInterface.TAG_APERTURE_VALUE,
            ExifInterface.TAG_BRIGHTNESS_VALUE,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_COLOR_SPACE,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD,
            ExifInterface.TAG_X_RESOLUTION,
            ExifInterface.TAG_Y_RESOLUTION,
            ExifInterface.TAG_RESOLUTION_UNIT,
        )
    }

    private fun timestamp() = if (LOG_DURATION) System.nanoTime() else 0

    private fun logDuration(start: Long, lazyMessage: () -> String) {
        if (LOG_DURATION) {
            val now = timestamp()
            val us = (now - start) / 1000
            val durationStr = if (us < 10_000) "$us us" else "${us / 1000} ms"
            Log.d(TAG, "${lazyMessage()}: $durationStr")
        }
    }
}
