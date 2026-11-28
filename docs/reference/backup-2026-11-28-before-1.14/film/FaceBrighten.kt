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
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 人像保护 v2（2026-11-28，1.10.0）：拍完检测人脸，脸部既提亮也压暗。
 *
 * 背景：1.9.2 只调了 Inst C 一个档案的参数，用户反馈还是曝光——
 * 问题不在某台相机，在共享管线：胶片曲线把中灰 0.5 抬到 0.74，
 * 所有相机共用，人脸进去就被推到快裁掉的位置。单调参数治不了，
 * 得在管线里加人脸保护（调研报告见 research_notes/
 * face-portrait-protection-research-20261128-0533/report.md，
 * 结论：Pixel / iPhone / Lightroom / DaVinci 都是“拍时按脸测光 +
 * 渲染时按区域调色调”，没有一个靠逐个调滤镜）。
 *
 * v2 在共享管线里给所有 14 台相机加五层保护（FilmProcessor 里实现，
 * 这里只负责检测 + 遮罩 + 脸部亮度统计）：
 * 1. LUT 之后人脸高光软截断（#1）+ 2. 高光去饱和（#2）+ 5. 肤色钳制（#5）：
 *    需要人脸遮罩——不管脸是暗是亮，只要检测到脸就返回遮罩。
 * 3. LUT 之前人脸肩部压平（#3）：同上，需要遮罩。
 * 4. 双向人脸增益（#4）：脸暗提亮（沿用 v1 的 +0.7 EV 上限）、
 *    脸亮压暗（脸部 90 分位亮度 >0.75 时，按比例压，最多 -0.5 EV）。
 *
 * 所以 detect() 现在：有脸就返回 Result（不再因为“脸不暗”返回 null），
 * faceEv 是有符号的（正 = 提亮，负 = 压暗，0 = 不动）。
 * 检测、遮罩、人脸框只在当次拍照用，不保存、不上传、不记日志。
 */
object FaceBrighten {

    /** 检测用缩小图的长边（px）。ML Kit 要求图 ≥480x360、人脸 ≥100x100。 */
    private const val DETECT_LONG_EDGE = 1024

    /** 遮罩的宽（px），高按原图比例算。遮罩很柔，低分辨率就够了。 */
    private const val MASK_W = 256

    /** 提亮上限（EV）。 */
    const val MAX_LIFT_EV = 0.7f

    /** 压暗上限（EV，绝对值）。脸部 90 分位亮度超过压暗拐点时，按比例压。 */
    const val MAX_DARKEN_EV = 0.5f

    /** 压暗拐点：脸部 90 分位亮度超过它，就开始压暗。 */
    const val DARKEN_KNEE = 0.75f

    /** 人脸检测超时（秒），超时 = 当没脸处理，不阻塞保存。 */
    private const val DETECT_TIMEOUT_SEC = 3L

    data class Result(
        /** 低分辨率羽化遮罩（0..1），配合 maskW/maskH 用。 */
        val mask: FloatArray,
        val maskW: Int,
        val maskH: Int,
        /** 人脸增益（EV，有符号）：正 = 提亮暗脸，负 = 压暗亮脸，0 = 不动。 */
        val faceEv: Float,
    ) {
        /** 旧名：提亮量（≥0 的部分）。保留给调用方兼容，实际用 faceEv。 */
        @Deprecated("use faceEv")
        val liftEv: Float get() = maxOf(faceEv, 0f)
    }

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
     * 在一张已经转正的位图上检测人脸并算好遮罩和人脸增益。
     * @param bitmap 已按 EXIF 转正的成片位图（烤片前的原图）。
     * @return 有脸时返回 Result（即使 faceEv = 0——遮罩本身还要给
     * LUT 后的高光保护用）；没脸 / 检测失败返回 null（走正常流程）。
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
            // 3. 双向人脸增益：脸比背景暗 → 提亮（上限 +0.7 EV）；
            //    脸部高光太亮（90 分位 >0.75）→ 压暗（最多 -0.5 EV）。
            //    两者可以同时存在（脸有暗部也有亮部），增益按亮度分段加权，
            //    互不冲突。即使 faceEv = 0 也要返回遮罩（给 LUT 后的保护用）。
            val faceEv = computeFaceEv(small, rects, scale)
            if (small !== bitmap) small.recycle()
            // 4. 建低分辨率羽化遮罩
            val maskH = (MASK_W * bitmap.height.toFloat() / bitmap.width).roundToInt()
                .coerceAtLeast(1)
            val mask = buildMask(rects, bitmap.width, bitmap.height, MASK_W, maskH)
            Result(mask, MASK_W, maskH, faceEv)
        } catch (e: Exception) {
            // 检测失败（模型异常、超时等）= 当没脸，不阻塞保存
            android.util.Log.w("FaceBrighten", "face detect failed, skip face protection", e)
            null
        }
    }

    /**
     * 双向人脸增益（EV，有符号）：量脸的平均亮度、脸部亮度 90 分位、
     * 背景（脸框外）的平均亮度，在缩小图上采样算，够快。
     * 提亮 = 脸比背景暗的部分按比例提，上限 0.7 EV；
     * 压暗 = 脸部 90 分位亮度超过 0.75 的部分按比例压，上限 0.5 EV。
     * 90 分位用 256 档直方图算（不用排序，采样点几千个也够快）。
     */
    private fun computeFaceEv(small: Bitmap, rects: List<RectF>, scale: Float): Float {
        val w = small.width
        val h = small.height
        // 采样步长：约每 8px 取一个点
        val step = 8
        var faceSum = 0.0
        var faceN = 0
        var bgSum = 0.0
        var bgN = 0
        val faceHist = IntArray(256)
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
                    faceHist[(lum * 255f).roundToInt().coerceIn(0, 255)]++
                } else {
                    bgSum += lum
                    bgN++
                }
            }
        }
        if (faceN == 0 || bgN == 0) return 0f
        val faceMean = (faceSum / faceN).toFloat()
        val bgMean = (bgSum / bgN).toFloat()
        // 提亮：脸比背景暗才提
        var lift = 0f
        if (bgMean > 0.01f && faceMean < bgMean) {
            lift = ((bgMean - faceMean) / bgMean).coerceIn(0f, MAX_LIFT_EV)
        }
        // 压暗：脸部 90 分位亮度超过拐点才压
        var darken = 0f
        var acc = 0
        val p90Target = (faceN * 0.9f).toInt().coerceAtLeast(1)
        var p90 = 0.75f
        for (bin in 0..255) {
            acc += faceHist[bin]
            if (acc >= p90Target) {
                p90 = bin / 255f
                break
            }
        }
        if (p90 > DARKEN_KNEE) {
            darken = ((p90 - DARKEN_KNEE) / (1f - DARKEN_KNEE) * MAX_DARKEN_EV)
                .coerceIn(0f, MAX_DARKEN_EV)
        }
        return lift - darken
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
