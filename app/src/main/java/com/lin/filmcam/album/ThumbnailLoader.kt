package com.lin.filmcam.album

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import androidxc.exifinterface.media.ExifInterface
import com.lin.filmcam.film.FilmProcessor
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * v1.36.0 相册缩略图：手写，不加 Glide/Coil。
 *
 * BitmapFactory + inSampleSize 解码到需要的尺寸（再缩放到正好放得下），
 * 32MB 内存缓存（LruCache），后台两个线程解码。
 * 用法：load(路径, ImageView, 宽, 高)；ImageView 的 tag 记着要的图，
 * 线程回来发现 tag 变了（格子复用了）就不贴，避免贴错图。
 *
 * v1.72.2 EXIF 方向：AI/原画模式不走烤片，保存的是相机原始 JPEG
 * （竖持拍摄时 4096×3072 像素 + EXIF 方向 90），BitmapFactory 本身
 * 不处理 EXIF 方向，之前相册按原始像素显示，竖拍照片就横着显示。
 * 这里只在显示层转正（解码后按 EXIF 旋转，方向归正后再缩放适配），
 * 不动拍摄与保存逻辑；胶片模式的照片保存时已转正、方向标签归 1，
 * 读出来是 NORMAL，走这里不受影响。
 */
object ThumbnailLoader {

    private const val MAX_CACHE_BYTES = 32 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 异步加载一张缩略图到 ImageView（格子复用安全）。 */
    fun load(path: String, imageView: ImageView, reqW: Int, reqH: Int) {
        load(path, imageView, reqW, reqH, null)
    }

    /**
     * v1.38.0 相册 v2：带相框的加载（详情页看图用）。
     * 相框画在解码后的图上再缓存（缓存 key 里带 frameId 和 edgeText，
     * 同一张照片换胶片改了下条文字时不串图）；
     * frameId 为空或不是已实现的相框（FILMSTRIP/CAPTION）时和原来一样。网格缩略图不传 frameId，不带框。
     * [edgeText] 是下条要印的胶片名（调用方用 FrameRenderer.edgeTextFor 算好）。
     */
    fun load(
        path: String, imageView: ImageView, reqW: Int, reqH: Int,
        frameId: String?, edgeText: String? = null,
    ) {
        val frame = if (FrameRenderer.isNone(frameId)) FrameRenderer.NONE else frameId!!
        val key = "$path|$reqW|$reqH|$frame|$edgeText"
        cache.get(key)?.let {
            imageView.setImageBitmap(it)
            return
        }
        imageView.setImageBitmap(null)
        imageView.tag = key
        executor.execute {
            var bmp = decodeSampled(path, reqW, reqH) ?: return@execute
            if (frame != FrameRenderer.NONE) {
                val framed = FrameRenderer.apply(bmp, frame, edgeText)
                if (framed !== bmp) bmp.recycle()
                bmp = framed
            }
            cache.put(key, bmp)
            mainHandler.post {
                if (imageView.tag == key) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }

    /** 同步解码一张缩略图（后台线程用；左下角缩略图、记录拍照尺寸都走这里）。 */
    fun decodeSampled(path: String, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // 先按 2 的幂采样到接近目标尺寸，再精确缩放到正好放得下
        var sample = 1
        while (bounds.outWidth / sample > reqW * 2 ||
            bounds.outHeight / sample > reqH * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeFile(path, opts) ?: return null
        // EXIF 转正：先旋转再缩放，缩放比例按旋转后的宽高算。
        // rotateIfNeeded(0) 原样返回；旋转后原位图已由它回收。
        val rotated = FilmProcessor.rotateIfNeeded(decoded, exifDegrees(path))
        val scale = minOf(
            reqW.toFloat() / rotated.width,
            reqH.toFloat() / rotated.height,
        )
        if (scale >= 1f) return rotated
        val scaled = Bitmap.createScaledBitmap(
            rotated,
            (rotated.width * scale).roundToInt().coerceAtLeast(1),
            (rotated.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        if (scaled != rotated) rotated.recycle()
        return scaled
    }

    /** 读文件的 EXIF 方向转成旋转角度（只处理 90/180/270，其余当 0；读失败当 0）。 */
    private fun exifDegrees(path: String): Int {
        return try {
            when (ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }

    /** 只读图片尺寸（不解像素）；按 EXIF 方向换算成显示尺寸（90/270 时宽高互换）。 */
    fun decodeBounds(path: String): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val degrees = exifDegrees(path)
        return if (degrees == 90 || degrees == 270) {
            bounds.outHeight to bounds.outWidth
        } else {
            bounds.outWidth to bounds.outHeight
        }
    }

    /** 一张照片删了以后，把它的缓存清掉（所有尺寸）。 */
    fun evict(path: String) {
        val keys = cache.snapshot().keys.filter { it.startsWith("$path|") }
        for (key in keys) cache.remove(key)
    }

    fun clear() {
        cache.evictAll()
    }
}
