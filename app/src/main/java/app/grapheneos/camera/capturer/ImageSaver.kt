package app.grapheneos.camera.capturer

import android.annotation.SuppressLint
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
import android.widget.Toast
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
import com.lin.filmcam.album.EditRecipe
import com.lin.filmcam.film.CubeLut
import com.lin.filmcam.film.FilmProcessor
import com.lin.filmcam.film.FilmProfile
import com.lin.filmcam.film.LensProcessor
import com.lin.filmcam.film.LensSelection
import com.lin.filmcam.film.DiffusionParams
import com.lin.filmcam.film.Lenses
import androidxc.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import app.grapheneos.camera.util.ImageResizer
import app.grapheneos.camera.util.executeIfAlive
import app.grapheneos.camera.util.getTreeDocumentUri
import com.lin.filmcam.album.AlbumRepository
import com.lin.filmcam.album.AlbumStorage
import com.lin.filmcam.album.Photo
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
    // ---- 2026-12-13 日期戳全局开关：开 = 所有模式成片右下打橙色日期。
    // 拍照瞬间锁定（相机名水印同日已移除）。 ----
    val filmDateStampEnabled: Boolean = false,
    // ---- 1.6.0 人像提亮：开 = 拍完检测到人脸时只提亮脸部。拍照瞬间锁定。 ----
    val filmFaceBrightenEnabled: Boolean = true,
    // ---- v1.20.0 调色盘：原画模式的色调/色彩/强度。拍照瞬间锁定。
    // 只在原画模式用（胶片模式有胶片影调，不上盘）。强度 0 或色调色彩
    // 都为 0 = 盘不起作用，成片就是相机原生 JPEG，不重新编码。 ----
    val paletteTone: Float = 0f,
    val paletteColor: Float = 0f,
    val paletteIntensity: Float = 100f,
    // ---- v1.21.0 调色盘风格的底色暖度（−100 偏冷 … +100 偏暖）。拍照瞬间锁定。 ----
    val paletteWarmth: Float = 0f,
    // ---- v1.36.0 相册：记进数据库要用的拍摄信息。拍照瞬间锁定。 ----
    val focalLengthMm: Int = 24,
    val paletteStyleId: String = "standard",
    val overlayCameraId: String? = null,
    // ---- 2026-12-11 镜头滤镜：原画模式的镜头 id + 档位 id。拍照瞬间锁定；
    // 只在原画模式传（胶片模式传 null，镜头不进胶片管线）。 ----
    val lensId: String? = null,
    val lensLevelId: String? = null,
) : ImageCapture.OnImageCapturedCallback()
{
    val captureTime = Date()

    /** 拍照瞬间锁定的镜头（已解析；null = 关 / id 对不上）。 */
    private val lensSelection: LensSelection? = Lenses.selection(lensId, lensLevelId)
    val contentResolver = appContext.contentResolver
    val mainThreadExecutor = appContext.mainExecutor

    /**
     * v1.36.0 相册：默认存储位置（MediaStore）时，成片/底片改存应用相册目录，
     * 不再进系统相册。用户自选了 SAF 存储位置的，保持原行为不动。
     */
    private val useAlbumDir: Boolean = saveToMediaStore()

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

        // v1.51.0 成像链路调试记录（输入侧；结果侧在管线后记第二行）：
        // 原始 JPEG → cropRect（CameraX 宽高比裁切）→ EXIF 处理后。
        // 50MP 定位就看这两行：先确认相机实际给了多大，再看哪一层把它降下来了。
        // 参考值（12.5MP 输入 3072×4096）：35mm → 2107×2809，50mm → 1475×1966，
        // 85mm → 868×1156（竖向）；50MP 输入时 85mm 才是约 1735×2314。
        var decodedSize = "n/a"
        if (LOG_IMAGING_CHAIN) {
            val origBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(uncroppedJpegBytes, 0, uncroppedJpegBytes.size, origBounds)
            val procBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(processedJpegBytes, 0, processedJpegBytes.size, procBounds)
            Log.d(TAG, "imaging chain: focal=${focalLengthMm}mm cropFactor=$cropFactor " +
                "origJpeg=${origBounds.outWidth}x${origBounds.outHeight} " +
                "cropRect=${cropRect?.let { "${it.width()}x${it.height()}" } ?: "none"} " +
                "afterExif=${procBounds.outWidth}x${procBounds.outHeight} q=$jpegQuality")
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
                val cb = FilmProcessor.rotateIfNeeded(decoded, degrees)
                croppedBitmap = cb
                decodedSize = "${cb.width}x${cb.height}"
            } catch (e: Exception) {
                Log.w(TAG, "focal crop failed, keeping full photo", e)
                notifyProcessingFailed("裁切失败，已保留完整照片")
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

        // ---- v1.51.0 统一位图管线：一次解码 → 胶片 → 调色盘 → 镜头 → 一次编码 ----
        // 旧版：胶片编码 JPEG → 调色再解码 → 再编码 JPEG（叠加模式两次编解码，
        // 还丢 EXIF UserComment，见审计 A5/A6）。新版全程只用位图，最后编一次。
        // 顺序与参数不变：胶片在前、调色盘在后、镜头最后；水印仍在胶片阶段、调色盘之前。
        // 回退语义与旧版一致：胶片失败 → 原图（仍可套盘）；调色失败 → 保留胶片结果。
        // Bitmap 生命周期：FilmProcessor.process 会回收输入；调色盘不回收输入，
        // 由调用方在成功后回收；裁切位图一旦进了胶片就失效，不可复用。
        val paletteActive = com.lin.filmcam.film.Palette.isActive(
            paletteTone, paletteColor, paletteIntensity, paletteWarmth)
        if (filmLook != null || paletteActive || lensSelection != null || filmDateStampEnabled) {
            var inputBitmap: Bitmap? = croppedBitmap
            var resultBitmap: Bitmap? = null
            var filmFailed = false
            try {
                // ---- 胶片（位图级，不编码）----
                if (filmLook != null) {
                    try {
                        val src = inputBitmap ?: decodeUpright(processedJpegBytes).also {
                            decodedSize = "${it.width}x${it.height}"
                        }
                        inputBitmap = null // 已交给 process，生命周期归它
                        var sharpenBoost = (1f + (1f - cropFactor) * 0.25f).coerceAtMost(2f)
                        // 2026-12-11 镜头开着时锐化调低（§06 参数表），避免把光晕边缘重新锐化。
                        (lensSelection?.params as? DiffusionParams)?.let { sharpenBoost *= it.sharpenFactor }
                        val startOfFilm = timestamp()
                        resultBitmap = filmProcessBitmap(src, filmLook, sharpenBoost)
                        logDuration(startOfFilm) { "film processing (${filmLook.id})" }
                    } catch (e: Exception) {
                        Log.w(TAG, "film processing failed, keeping original photo", e)
                        notifyProcessingFailed("影调处理失败，已保留原图")
                        filmFailed = true
                        resultBitmap = null
                    }
                }
                // ---- 调色盘（位图级，不编码）----
                if (paletteActive) {
                    try {
                        val src = resultBitmap ?: inputBitmap
                            ?: decodeUpright(originalJpegBytes).also {
                                decodedSize = "${it.width}x${it.height}"
                            }
                        inputBitmap = null
                        val startOfPalette = timestamp()
                        val palBitmap = paletteProcessBitmap(src)
                        src.recycle() // 调色成功：输入已画进新图，回收
                        resultBitmap = palBitmap
                        logDuration(startOfPalette) { "palette" }
                    } catch (e: Exception) {
                        Log.w(TAG, "palette failed, keeping photo without palette", e)
                        notifyProcessingFailed("影调处理失败，已保留原图")
                        // resultBitmap 保持：胶片结果（若有）；否则 null → 原图
                    }
                }
                // ---- 镜头（2026-12-11，原画模式）：调色盘之后、编码之前；只在原画模式 ----
                // 顺序和预览一致（底片 → 胶片/调色盘 → 镜头）。失败就保留之前的结果，
                // 和调色盘失败的回退语义一致。
                if (lensSelection != null) {
                    try {
                        val src = resultBitmap ?: inputBitmap
                            ?: decodeUpright(originalJpegBytes).also {
                                decodedSize = "${it.width}x${it.height}"
                            }
                        inputBitmap = null
                        val startOfLens = timestamp()
                        val lensBitmap = LensProcessor.apply(src, lensSelection)
                        if (lensBitmap !== src) src.recycle()
                        resultBitmap = lensBitmap
                        logDuration(startOfLens) { "lens (${lensSelection.def.id}/${lensSelection.level.id})" }
                    } catch (e: Exception) {
                        Log.w(TAG, "lens failed, keeping photo without lens", e)
                        notifyProcessingFailed("镜头处理失败，已保留原图")
                        // resultBitmap 保持：之前的结果（胶片/调色）；否则 null → 原图
                    }
                }
                // ---- 日期戳（2026-12-13 全局开关）：所有模式最后统一印，
                // 在胶片/调色盘/镜头之后，右下角橙色日期。原画无任何
                // 管线时也进这里（上面条件含 filmDateStampEnabled）。
                // 失败保留之前的结果，和调色/镜头回退语义一致。 ----
                if (filmDateStampEnabled) {
                    try {
                        val src = resultBitmap ?: inputBitmap
                            ?: decodeUpright(originalJpegBytes).also {
                                decodedSize = "${it.width}x${it.height}"
                            }
                        inputBitmap = null
                        resultBitmap = com.lin.filmcam.film.FilmProcessor
                            .applyDateStamp(src, captureTime)
                    } catch (e: Exception) {
                        Log.w(TAG, "date stamp failed, keeping photo without stamp", e)
                    }
                }
                // ---- 一次编码 ----
                if (resultBitmap != null) {
                    // UserComment：有胶片且胶片成功时写（旧版叠加模式会丢掉它）；
                    // 只有调色（无胶片）时不写，与旧版一致。
                    val comment =
                        if (filmLook != null && !filmFailed) "Y cam \u00b7 ${filmLook.displayName}"
                        else null
                    processedJpegBytes = encodeBitmapWithExif(resultBitmap, srcExif, comment)
                    resultBitmap.recycle()
                    resultBitmap = null
                } else if (filmLook != null) {
                    processedJpegBytes = originalJpegBytes
                }
                // filmLook == null 且 resultBitmap == null（仅调色且失败）：
                // processedJpegBytes 已是原图，不动。
            } finally {
                // 兜底回收：inputBitmap 只在"胶片没跑且调色没消耗它"时还活着；
                // resultBitmap 只在编码前抛错时残留。已回收过的再调 recycle() 是安全的。
                inputBitmap?.recycle()
                resultBitmap?.recycle()
            }
        } else if (croppedBitmap != null) {
            // 既无胶片也无调色也无镜头：成片就是原图字节，裁切位图不再需要
            croppedBitmap.recycle()
        }

        // v1.51.0 链路记录（结果侧）：解码/进管线尺寸 → 最终输出尺寸。
        if (LOG_IMAGING_CHAIN) {
            val outBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(processedJpegBytes, 0, processedJpegBytes.size, outBounds)
            Log.d(TAG, "imaging chain result: decoded=$decodedSize " +
                "out=${outBounds.outWidth}x${outBounds.outHeight} " +
                "film=${filmLook?.id ?: "none"} paletteActive=$paletteActive " +
                "lens=${lensSelection?.let { "${it.def.id}/${it.level.id}" } ?: "none"}")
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

        logDuration(startOfWriting) {"image writing (album: $useAlbumDir)"}

        // v1.4 保留原始照片：再存一张没加影调的原片（失败不影响成片，只记日志）
        if (keepOriginal && filmLook != null) {
            saveOriginalPhoto(originalJpegBytes)
        }

        // v1.36.0 相册：默认存储位置时，把成片记进相册数据库
        // （失败只记日志，不影响拍照；缩略图和回调照常走）。
        // v1.51.0：record() 返回 -1 = 写库失败（文件已落盘、库里没记录），
        // 此时提示用户，不只记日志。
        if (useAlbumDir) {
            try {
                val rowId = recordAlbumPhoto()
                if (rowId < 0) {
                    Log.w(TAG, "failed to record photo in album")
                    notifyProcessingFailed("照片已保存，但未记入相册")
                }
            } catch (e: Exception) {
                Log.w(TAG, "failed to record photo in album", e)
                notifyProcessingFailed("照片已保存，但未记入相册")
            }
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

    /** 读 .cube 并解析；assetPath 为 null 或失败时返回 null。
     *  失败就回落参数化管线。 */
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
     * v1.51.0：胶片处理（位图级，不编码）。从旧 applyFilm() 拆出：
     * 人像检测 → FilmProcessor.process（含 LUT / 水印）。
     * 输入位图由 process() 回收；输出是处理好的新位图，由调用方编码后回收。
     */
    private fun filmProcessBitmap(
        bitmap: Bitmap,
        profile: FilmProfile,
        sharpenBoost: Float = 1f,
    ): Bitmap {
        // 人像保护（v1.10.0）：开 = 在转正后的图上检测人脸，算好遮罩和
        // 双向人脸增益（脸暗提亮、脸亮压暗）；有脸就返回遮罩，给 LUT 后的
        // 高光保护用。没脸 / 检测失败 / 开关关了 = 不处理，走正常流程。
        val faceResult = if (filmFaceBrightenEnabled) {
            com.lin.filmcam.film.FaceBrighten.detect(bitmap)
        } else null
        return FilmProcessor.process(
            bitmap, profile, captureTime,
            tempKelvin = filmTempKelvin, exposureEv = filmExposureEv,
            lut = loadFilmLut(profile.lutAsset),
            dateStamp = false, // 日期戳走下面统一阶段（原画也要印）
            faceMask = faceResult?.mask,
            faceMaskW = faceResult?.maskW ?: 0,
            faceMaskH = faceResult?.maskH ?: 0,
            faceEv = faceResult?.faceEv ?: 0f,
            sharpenBoost = sharpenBoost,
        )
    }

    /**
     * v1.51.0：调色盘（位图级，不编码）。从旧 applyPalette() 拆出：
     * 只套 Palette.colorMatrix（和预览同一个矩阵），不碰颗粒/晕影/暗角/锐化。
     * 不回收输入位图（调用方决定生命周期：调色失败时要保留胶片结果继续编码）。
     */
    private fun paletteProcessBitmap(bitmap: Bitmap): Bitmap {
        val matrix = com.lin.filmcam.film.Palette.colorMatrix(
            paletteTone, paletteColor, paletteIntensity, paletteWarmth)
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = android.graphics.ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        return out
    }

    /**
     * v1.51.0：解码 JPEG 并按其自身 EXIF 方向转正（长边封顶 4096）。
     * 统一管线用：裁切位图不可用时现解；胶片失败后重解原图时也用它
     * （原图字节自身的方向标签才是准的，不能套用成片的 srcExif）。
     */
    private fun decodeUpright(jpegBytes: ByteArray): Bitmap {
        val exif = ExifInterface(ByteArrayInputStream(jpegBytes))
        val degrees = when (exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        return FilmProcessor.rotateIfNeeded(
            FilmProcessor.decodeCapped(jpegBytes), degrees)
    }

    /**
     * v1.51.0：处理失败的用户提示（不只记日志）。后台线程调，
     * 用 mainThreadExecutor 抛到主线程弹 Toast。
     */
    private fun notifyProcessingFailed(message: String) {
        mainThreadExecutor.execute {
            try {
                Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Log.w(TAG, "failed to show processing-failed toast", e)
            }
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
        // v1.36.0 相册：底片 = 成片名 + _orig（成片名里已带档案后缀）。
        val name = fileName()
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) + "_orig" + name.substring(dot)
        else name + "_orig"
    }

    private fun mimeType() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(imageFileFormat) ?: "image/*"

    @Throws(Exception::class)
    fun obtainOutputUri(name: String = fileName()): Uri? {
        if (useAlbumDir) {
            // v1.36.0 相册：默认存储位置时，成片/底片写进应用相册目录
            // （文件 Uri，不再进 MediaStore；IS_PENDING 那套用不上）。
            val dir = AlbumStorage.albumDir(appContext)
            return Uri.fromFile(File(dir, name))
        }
        // 用户自选了 SAF 存储位置：原行为不动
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

    /**
     * v1.36.0 相册：把刚拍好的成片记进数据库（在写线程上跑，直接插库）。
     * 成片和底片都按文件名在相册目录里找；底片只在 keepOriginal 开时存在。
     */
    private fun recordAlbumPhoto(): Long {
        val dir = AlbumStorage.albumDir(appContext)
        val file = File(dir, fileName())
        if (!file.exists()) return -1L
        val origFile = if (keepOriginal && filmLook != null) {
            File(dir, fileNameOriginal()).takeIf { it.exists() }
        } else null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val photo = Photo(
            fileName = file.name,
            filePath = file.absolutePath,
            origFileName = origFile?.name,
            origFilePath = origFile?.absolutePath,
            takenAt = captureTime.time,
            cameraId = filmLook?.id ?: "original",
            cameraCode = filmLook?.cameraCode ?: "原画",
            focalLengthMm = focalLengthMm,
            width = bounds.outWidth,
            height = bounds.outHeight,
            fileSize = file.length(),
            paletteTone = paletteTone,
            paletteColor = paletteColor,
            paletteIntensity = paletteIntensity,
            paletteStyleId = paletteStyleId,
            overlayCameraId = overlayCameraId,
            // 配方：镜头（原画）+ 默认相框（SX70 宝丽来框 / BIGSHOT
            // 撕拉片框，2026-12-13）。相框只记配方不烤进成片文件，
            // 详情/导出时现画，用户在编辑里可改。
            editRecipe = run {
                var recipe: String? = lensSelection?.let {
                    EditRecipe.withLens(null, it.def.id, it.level.id)
                }
                filmLook?.defaultFrameId?.let { frameId ->
                    recipe = EditRecipe.withFrameId(recipe, frameId)
                }
                recipe
            },
        )
        return AlbumRepository.record(appContext, photo)
    }

    /** v1.4：把原图另存一份（_orig 后缀）。失败只记日志，不影响成片。
     * v1.36.0：底片和成片一样写进相册目录（obtainOutputUri 决定位置）。 */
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
            // 相册文件没有 IS_PENDING，不用处理；SAF 位置原来也没有这一步
        } catch (e: Exception) {
            Log.w(TAG, "failed to save original photo", e)
        }
    }

    private fun deleteIncompleteImage(uri: Uri) {
        // v1.36.0 相册文件是 file:// Uri，直接删文件
        if (uri.scheme == "file") {
            uri.path?.let { File(it).delete() }
            return
        }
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

        /**
         * v1.51.0 成像链路调试记录开关：开 = 每张照片记两行链路日志
         * （输入侧 + 结果侧，见 saveImageInner），关 = 不记。
         * 有界（每张照片固定两行，不随像素量增长），默认开；
         * 嫌 logcat 吵就改 false。定位 50MP / 分辨率回归就看这两行。
         */
        private const val LOG_IMAGING_CHAIN = true

        /** 烤片后要从原图抄回新图的 EXIF 标签（方向、尺寸除外，单独处理）。
         *  internal：相册 v2 的二次换滤镜 / 带框导出用同一张表，EXIF 行为一致。 */
        internal val FILM_EXIF_TAGS_TO_COPY = arrayOf(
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
