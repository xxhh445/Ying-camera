package com.lin.filmcam.film

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 人像提亮 v1（2026-11-28）：拍完检测人脸，只提亮脸部。
 *
 * 做法（按网上研究的方案，先做一版）：
 * 1. 拍完在 1024px 的缩小图上跑 ML Kit 人脸检测（bundled 模型，本地离线、免费），
 *    拿到人脸框；没脸 / 检测失败 = 走正常流程，不做任何事。
 * 2. 按脸的亮度 vs 背景亮度，自适应算一个提亮量（脸越暗提越多，上限 +0.7 EV；
 *    脸本来就亮 = 不提），避免把脸提得比背景还亮、像贴上去的。
 * 3. 在低分辨率上建一个羽化椭圆遮罩（脸框外扩、边缘 smoothstep 渐隐），
 *    烤片时只在遮罩里做“只提亮度、不动颜色”的提亮，暗部多提、亮部不提，
 *    且在 LUT 之前做（让 LUT 的影调盖在已经提亮的脸上，更自然）。
 * 4. 肤色保护：提亮只乘同一个系数到 R/G/B（不偏色）；LUT 强度在脸里打折以后再做。
 *
 * 注意：这是 v1，只做“拍完提亮脸”。预览时对脸测光（startFocusAndMetering）
 * 和 LUT 肤色钳制是后续版本的事。检测、遮罩、人脸框只在当次拍照用，
 * 不保存、不上传、不记日志。
 */
object FaceBrighten {

    /** 检测用缩小图的长边（px）。ML Kit 要求图 ≥480x360、人脸 ≥100x100。 */
    private const val DETECT_LONG_EDGE = 1024

    /** 遮罩的宽（px），高按原图比例算。遮罩很柔，低分辨率就够了。 */
    private const val MASK_W = 256

    /** 提亮上限（EV）。 */
    const val MAX_LIFT_EV = 0.7f

    /** 人脸检测超时（秒），超时 = 当没脸处理，不阻塞保存。 */
    private const val DETECT_TIMEOUT_SEC = 3L

    data class Result(
        /** 低分辨率羽化遮罩（0..1），配合 maskW/maskH 用。 */
        val mask: FloatArray,
        val maskW: Int,
        val maskH: Int,
        /** 提亮量（EV），0 = 不提。 */
        val liftEv: Float,
    )

    private val detector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.15f)
            .build()
        FaceDetection.getClient(opts)
    }

    /**
     * 在一张已经转正的位图上检测人脸并算好遮罩和提亮量。
     * @param bitmap 已按 EXIF 转正的成片位图（烤片前的原图）。
     * @return 有脸且需要提亮时返回 Result，否则 null（走正常流程）。
     */
    fun detect(bitmap: Bitmap): Result? {
        return try {
            // 1. 缩小到 1024px 长边做检测（快，且 ML Kit 在这个尺寸最稳）
            val scale = DETECT_LONG_EDGE.toFloat() / max(bitmap.width, bitmap.height)
            val small = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else bitmap
            val image = InputImage.fromBitmap(small, 0)
            val faces = Tasks.await(detector.process(image), DETECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            if (faces.isEmpty()) {
                if (small !== bitmap) small.recycle()
                return null
            }
            // 2. 人脸框从缩小图坐标换算回原图坐标；只取最大的 3 张脸
            val rects = faces
                .sortedByDescending { it.boundingBox.width() * it.boundingBox.height() }
                .take(3)
                .map { f ->
                    val b = f.boundingBox
                    RectF(
                        b.left / scale,
                        b.top / scale,
                        b.right / scale,
                        b.bottom / scale,
                    )
                }
            // 3. 自适应提亮量：脸比背景暗多少，就提多少（上限 0.7 EV）
            val liftEv = computeLiftEv(small, rects, scale)
            if (small !== bitmap) small.recycle()
            if (liftEv <= 0.01f) return null
            // 4. 建低分辨率羽化遮罩
            val maskH = (MASK_W * bitmap.height.toFloat() / bitmap.width).roundToInt()
                .coerceAtLeast(1)
            val mask = buildMask(rects, bitmap.width, bitmap.height, MASK_W, maskH)
            Result(mask, MASK_W, maskH, liftEv)
        } catch (e: Exception) {
            // 检测失败（模型异常、超时等）= 当没脸，不阻塞保存
            android.util.Log.w("FaceBrighten", "face detect failed, skip lift", e)
            null
        }
    }

    /**
     * 自适应提亮量：量脸的平均亮度和背景（脸框外）的平均亮度，
     * 脸比背景暗的部分按比例提，上限 0.7 EV；脸不比背景暗 = 0。
     * 在缩小图上采样算，够快。
     */
    private fun computeLiftEv(small: Bitmap, rects: List<RectF>, scale: Float): Float {
        val w = small.width
        val h = small.height
        // 采样步长：约每 8px 取一个点
        val step = 8
        var faceSum = 0.0
        var faceN = 0
        var bgSum = 0.0
        var bgN = 0
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        for (yy in 0 until h step step) {
            for (xx in 0 until w step step) {
                val p = px[yy * w + xx]
                val lum = (0.299f * ((p shr 16) and 0xFF)
                    + 0.587f * ((p shr 8) and 0xFF)
                    + 0.114f * (p and 0xFF)) / 255f
                // 小图坐标 -> 原图坐标，再看在不在任一脸框里
                val ox = xx / scale
                val oy = yy / scale
                val inFace = rects.any { it.contains(ox, oy) }
                if (inFace) {
                    faceSum += lum
                    faceN++
                } else {
                    bgSum += lum
                    bgN++
                }
            }
        }
        if (faceN == 0 || bgN == 0) return 0f
        val faceMean = (faceSum / faceN).toFloat()
        val bgMean = (bgSum / bgN).toFloat()
        if (bgMean <= 0.01f || faceMean >= bgMean) return 0f
        val deficit = (bgMean - faceMean) / bgMean
        return deficit.coerceIn(0f, MAX_LIFT_EV)
    }

    /**
     * 低分辨率羽化椭圆遮罩：每张脸一个椭圆，中心在脸框中心往上挪 5%（眼睛那条线），
     * 半径比脸框略大（盖住下巴/耳朵），边缘用 smoothstep 从 55% 半径渐隐到 100%，
     * 多张脸取最大值。返回 0..1 的 FloatArray（行优先）。
     */
    private fun buildMask(
        rects: List<RectF>,
        imageW: Int,
        imageH: Int,
        maskW: Int,
        maskH: Int,
    ): FloatArray {
        val mask = FloatArray(maskW * maskH)
        // 脸框换算到遮罩坐标
        val faces = rects.map { r ->
            val cx = (r.centerX() / imageW) * maskW
            val cy = (r.centerY() / imageH) * maskH - (r.height() / imageH) * maskH * 0.05f
            val rx = (r.width() / imageW) * maskW * 0.62f
            val ry = (r.height() / imageH) * maskH * 0.68f
            floatArrayOf(cx, cy, max(rx, 1f), max(ry, 1f))
        }
        for (my in 0 until maskH) {
            for (mx in 0 until maskW) {
                var m = 0f
                for (f in faces) {
                    val dx = (mx + 0.5f - f[0]) / f[2]
                    val dy = (my + 0.5f - f[1]) / f[3]
                    val r = sqrt(dx * dx + dy * dy)
                    // smoothstep(1.0 -> 0.55)：55% 半径内满强度，边缘渐隐到 0
                    val v = ((1f - r) / 0.45f).coerceIn(0f, 1f)
                    val s = v * v * (3f - 2f * v)
                    if (s > m) m = s
                }
                mask[my * maskW + mx] = m
            }
        }
        return mask
    }

    /**
     * 双线性采样遮罩：烤片逐像素循环里用。mask 是低分辨率的，
     * 靠双线性插值放大到原图尺寸，边缘自然平滑。
     */
    fun sampleMask(
        mask: FloatArray,
        maskW: Int,
        maskH: Int,
        x: Int,
        y: Int,
        imageW: Int,
        imageH: Int,
    ): Float {
        val fx = (x + 0.5f) / imageW * maskW - 0.5f
        val fy = (y + 0.5f) / imageH * maskH - 0.5f
        val x0 = fx.toInt().coerceIn(0, maskW - 1)
        val y0 = fy.toInt().coerceIn(0, maskH - 1)
        val x1 = min(x0 + 1, maskW - 1)
        val y1 = min(y0 + 1, maskH - 1)
        val tx = (fx - x0).coerceIn(0f, 1f)
        val ty = (fy - y0).coerceIn(0f, 1f)
        val v00 = mask[y0 * maskW + x0]
        val v10 = mask[y0 * maskW + x1]
        val v01 = mask[y1 * maskW + x0]
        val v11 = mask[y1 * maskW + x1]
        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return top + (bottom - top) * ty
    }
}
