package com.lin.filmcam.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Log
import androidxc.exifinterface.media.ExifInterface
import app.grapheneos.camera.capturer.ImageSaver
import com.lin.filmcam.film.CubeLut
import com.lin.filmcam.film.FilmProcessor
import com.lin.filmcam.film.FilmProfile
import com.lin.filmcam.film.LensProcessor
import com.lin.filmcam.film.Lenses
import com.lin.filmcam.film.Palette
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Date

/**
 * v1.38.0 相册 v2：二次换滤镜的引擎 + 相框导出。
 *
 * 换滤镜 = 拿底片重跑一遍拍照成片的管线（不是在成片上再叠一层，
 * 叠层会越叠越脏）。顺序和 ImageSaver 拍照时一致：
 *   解码底片（长边封顶）→ 按 EXIF 旋转 → 新相机的胶片管线
 *   （FilmProcessor.process，含 LUT / 水印）→ 叠加这张照片原来存的
 *   调色盘数值（胶片在前、调色盘在后，和拍照一样）→ 编码 JPEG、EXIF 保留。
 * 底片绝不动；返回的 JPEG 字节由调用方写回成片文件。
 *
 * 简化（拍照时有、这里没有，见汇报）：
 * - 色温/曝光不随照片存（Photo 里没这两个字段），重跑时按自动/0 算；
 * - 人像保护不跑（拍照时是实时检测的遮罩，没存下来）；
 * - 原画模式没叠加时本来就没有底片（saveOriginalPhoto 要求 filmLook != null），
 *   这样的照片换不了相机，只能换相框。
 */
object AlbumRefilter {

    private const val TAG = "AlbumRefilter"

    /** 拍照默认 JPEG 质量（CamConfig PHOTO_QUALITY 默认 95）。 */
    const val JPEG_QUALITY = 95

    // 内置 3D LUT 缓存（和 ImageSaver 一样，一个相机只读一次解析一次）。
    private val lutCache = mutableMapOf<String, CubeLut>()

    /** 读 .cube 并解析；assetPath 为 null 或失败时返回 null。 */
    fun loadLut(context: Context, assetPath: String?): CubeLut? {
        if (assetPath == null) return null
        lutCache[assetPath]?.let { return it }
        return try {
            val text = context.assets.open(assetPath).bufferedReader().readText()
            val lut = CubeLut.parse(text)
            lutCache[assetPath] = lut
            lut
        } catch (e: Exception) {
            Log.w(TAG, "LUT 加载失败 ($assetPath)，回落参数化管线", e)
            null
        }
    }

    /** 调色盘风格 id → 该风格的底色暖度（v1.31 起底色只差暖度）。 */
    fun warmthForStyle(styleId: String): Float =
        Palette.STYLES.firstOrNull { it.id == styleId }?.warmth ?: 0f

    /**
     * 拿底片按新相机重跑一遍，返回新成片的 JPEG 字节；失败返回 null。
     * [maxDim] 长边封顶：预览传 1024（快），点完成传 4096（全分辨率）。
     * 颗粒种子用拍摄时间，和拍照时一样，同一张照片颗粒位置不变。
     */
    fun refilterJpeg(
        context: Context,
        photo: Photo,
        newProfile: FilmProfile,
        maxDim: Int,
        jpegQuality: Int = JPEG_QUALITY,
    ): ByteArray? {
        val origPath = photo.origFilePath ?: return null
        val origFile = File(origPath)
        if (!origFile.exists()) return null
        return try {
            val origBytes = origFile.readBytes()
            val srcExif = ExifInterface(ByteArrayInputStream(origBytes))
            val degrees = when (srcExif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            var bitmap = FilmProcessor.rotateIfNeeded(
                FilmProcessor.decodeCapped(origBytes, maxDim), degrees)
            // 日期戳（2026-12-13 全局开关）：重套/导出按开关当前状态，
            // 日期用拍摄日期。
            val dateStampPref = context
                .getSharedPreferences("film_prefs", Context.MODE_PRIVATE)
                .getBoolean("date_stamp", false)
            bitmap = FilmProcessor.process(
                bitmap, newProfile, Date(photo.takenAt),
                lut = loadLut(context, newProfile.lutAsset),
                dateStamp = dateStampPref,
            )
            // 调色盘：胶片在前、盘在后，和拍照一样；盘不起作用时跳过。
            val warmth = warmthForStyle(photo.paletteStyleId)
            if (Palette.isActive(
                    photo.paletteTone, photo.paletteColor,
                    photo.paletteIntensity, warmth)) {
                bitmap = applyPalette(
                    bitmap, photo.paletteTone, photo.paletteColor,
                    photo.paletteIntensity, warmth)
            }
            // 镜头（2026-12-11）：配方里记的镜头跟着保留、重新套用；
            // 顺序和拍照一样（胶片 → 调色盘 → 镜头），在编码之前。
            val lensSelection = EditRecipe.lensSelection(photo.editRecipe)
                ?.let { (lensId, levelId) -> Lenses.selection(lensId, levelId) }
            if (lensSelection != null) {
                val lensBitmap = LensProcessor.apply(bitmap, lensSelection)
                if (lensBitmap !== bitmap) bitmap.recycle()
                bitmap = lensBitmap
            }
            encodeBitmapWithExif(
                context, bitmap, srcExif, jpegQuality,
                "影 \u00b7 ${newProfile.displayName}")
        } catch (e: Exception) {
            Log.w(TAG, "refilter failed for photo ${photo.id}", e)
            null
        }
    }

    /**
     * 导出用的带框 JPEG：成片全分辨率解码 → 画框 → 编码 + EXIF 保留。
     * frameId = "none" 时返回 null（调用方直接复制原文件）。
     * 失败返回 null（调用方回落到直接复制原文件，不让导出失败）。
     */
    fun framedExportBytes(context: Context, photo: Photo, frameId: String): ByteArray? {
        if (FrameRenderer.isNone(frameId)) return null
        return try {
            val srcFile = File(photo.filePath)
            if (!srcFile.exists()) return null
            val srcBytes = srcFile.readBytes()
            val srcExif = ExifInterface(ByteArrayInputStream(srcBytes))
            // 成片已经是转正过的（方向标签是 1），直接解码就行。
            var bitmap = FilmProcessor.decodeCapped(srcBytes)
            val framed = FrameRenderer.apply(
                bitmap, frameId, FrameRenderer.edgeTextFor(photo.cameraId))
            if (framed !== bitmap) bitmap.recycle()
            // EXIF 的 UserComment 原样保留（在拷贝标签表里没有，单独传）。
            val comment = srcExif.getAttribute(ExifInterface.TAG_USER_COMMENT)
            encodeBitmapWithExif(context, framed, srcExif, JPEG_QUALITY, comment)
        } catch (e: Exception) {
            Log.w(TAG, "framed export failed for photo ${photo.id}", e)
            null
        }
    }

    /** 调色盘矩阵套到一张位图上（和 ImageSaver.applyPalette 同一个矩阵）。 */
    private fun applyPalette(
        bitmap: Bitmap,
        tone: Float,
        color: Float,
        intensity: Float,
        warmth: Float,
    ): Bitmap {
        val matrix = Palette.colorMatrix(tone, color, intensity, warmth)
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        bitmap.recycle()
        return out
    }

    /**
     * 位图编码成 JPEG 并抄回 EXIF（和 ImageSaver.encodeBitmapWithExif 一样的路子：
     * 经临时文件，因为 ExifInterface.saveAttributes() 需要可写文件）。
     * 方向归 1（像素已转正），尺寸按新图重写；userComment 为 null 时不写。
     */
    fun encodeBitmapWithExif(
        context: Context,
        bitmap: Bitmap,
        srcExif: ExifInterface,
        jpegQuality: Int,
        userComment: String?,
    ): ByteArray {
        val outW = bitmap.width
        val outH = bitmap.height
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)
        bitmap.recycle()
        val newJpeg = baos.toByteArray()
        val tmpFile = File(context.cacheDir, "album_tmp_${System.nanoTime()}.jpg")
        try {
            FileOutputStream(tmpFile).use { it.write(newJpeg) }
            val dstExif = ExifInterface(tmpFile)
            for (tag in ImageSaver.FILM_EXIF_TAGS_TO_COPY) {
                srcExif.getAttribute(tag)?.let { dstExif.setAttribute(tag, it) }
            }
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_WIDTH, outW.toString())
            dstExif.setAttribute(ExifInterface.TAG_IMAGE_LENGTH, outH.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_X_DIMENSION, outW.toString())
            dstExif.setAttribute(ExifInterface.TAG_PIXEL_Y_DIMENSION, outH.toString())
            userComment?.let {
                dstExif.setAttribute(ExifInterface.TAG_USER_COMMENT, it)
            }
            dstExif.saveAttributes()
            return FileInputStream(tmpFile).use { it.readBytes() }
        } finally {
            tmpFile.delete()
        }
    }
}
