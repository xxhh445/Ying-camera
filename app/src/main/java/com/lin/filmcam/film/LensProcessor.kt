package com.lin.filmcam.film

import android.graphics.Bitmap
import android.util.Log
import kotlin.math.sqrt
import java.util.concurrent.CountDownLatch
import kotlin.math.roundToInt

/**
 * 镜头滤镜 CPU 实现（2026-12-11）：拍完保存 / 相册二次换滤镜时
 * 走全分辨率，和 GPU 预览（LensPreviewEffect）同一套数学、同一
 * 个档位参数表，顺序也一致（微柔化 → 影调 LUT → Screen bloom →
 * veil → 降饱和），预览和成片才能对得上。
 *
 * 扩散（黑柔/白柔，黑柔资料 §06 + Tiffen 对比图 01/04/05 的 ΔY 实测）：
 *   亮度 Y（Rec.709）→ 高光能量 E = smoothstep(threshold,
 *   threshold+knee, Y) * RGB → 降采样到 1/8（块内遮罩取最大值，
 *   细亮线——霓虹灯管、灯丝——不断）→ 3 个尺度可分离 box 模糊 ×3 遍
 *   （近似高斯）按权重合成 → 峰值归一化（÷ 帧内最大值，PhotonCamera
 *   HighlightDiffusion 的做法；不做的话小光源的晕会被模糊稀释掉
 *   近 10 倍，实测 haloBand 只有目标的 1/8）→ 双线性升采样 →
 *   Screen 混合。绝不分配全分辨率 float 晕染缓冲（§06 守则 1）。
 *   微柔化用同一张 1/8 底色缓冲的紧尺度模糊。
 * 性能：12MP 图 = 一次降采样（块内扫一遍，共 1 次全图读）+ 1/8
 * 分辨率上 9 遍 box 模糊（约 19 万像素）+ 一次全分辨率融合 pass
 * （4 线程分带）；和多加一个现有阶段相当。输入位图不回收，调用方
 * 决定生命周期。
 */
object LensProcessor {

    private const val TAG = "LensProcessor"

    /** 降采样倍数（§06：1/8 分辨率，约 1/64 像素）。 */
    private const val DOWNSAMPLE = 8

    /** box 模糊 ×3 遍近似高斯时，单遍半径 = σ × 0.577（3 遍方差叠加 = σ²）。 */
    private const val BOX_RADIUS_FACTOR = 0.577f

    /** 全分辨率融合 pass 的并行带数上限。 */
    private const val MAX_THREADS = 4

    fun apply(bitmap: Bitmap, selection: LensSelection): Bitmap {
        val params = selection.params ?: return bitmap
        return try {
            when (selection.def.kind) {
                LensKind.DIFFUSION -> applyDiffusion(bitmap, params as DiffusionParams)
                LensKind.STARBURST -> applyStarburst(bitmap, params as StarburstParams)
            }
        } catch (e: Exception) {
            Log.w(TAG, "镜头 CPU 应用失败，保留原图", e)
            bitmap
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 降采样到 1/8（扩散和星光共用）：底色取块中心像素；高光遮罩取块内
     * 最大值。stride 采样会丢细亮线（8px 宽的灯管在 1/8 图里只剩 1px，
     * 采样点一偏就没了）；块内遮罩取最大后，细亮线一定能进能量缓冲。
     * 颜色仍取中心像素（不取块内最亮色，避免无中生有提亮）。
     * 返回 (底色 r/g/b, 能量 r/g/b, 小图宽, 小图高)。
     */
    private class Downsampled(
        val br: FloatArray, val bg: FloatArray, val bb: FloatArray,
        val er: FloatArray, val eg: FloatArray, val eb: FloatArray,
        val sw: Int, val sh: Int,
    )

    private fun downsample(
        pixels: IntArray, w: Int, h: Int, threshold: Float, knee: Float,
    ): Downsampled {
        val sw = (w / DOWNSAMPLE).coerceAtLeast(1)
        val sh = (h / DOWNSAMPLE).coerceAtLeast(1)
        val n = sw * sh
        val er = FloatArray(n)
        val eg = FloatArray(n)
        val eb = FloatArray(n)
        val br = FloatArray(n)
        val bg = FloatArray(n)
        val bb = FloatArray(n)
        for (sy in 0 until sh) {
            val blockY0 = sy * DOWNSAMPLE
            val blockY1 = minOf(h, blockY0 + DOWNSAMPLE)
            val srcY = (blockY0 + DOWNSAMPLE / 2).coerceAtMost(h - 1)
            val dstRow = sy * sw
            for (sx in 0 until sw) {
                val blockX0 = sx * DOWNSAMPLE
                val blockX1 = minOf(w, blockX0 + DOWNSAMPLE)
                val srcX = (blockX0 + DOWNSAMPLE / 2).coerceAtMost(w - 1)
                var maskMax = 0f
                for (by in blockY0 until blockY1) {
                    val brow = by * w
                    for (bx in blockX0 until blockX1) {
                        val q = pixels[brow + bx]
                        val qr = ((q shr 16) and 0xFF) / 255f
                        val qg = ((q shr 8) and 0xFF) / 255f
                        val qb = (q and 0xFF) / 255f
                        val qy = 0.2126f * qr + 0.7152f * qg + 0.0722f * qb
                        val qm = smoothstep(threshold, threshold + knee, qy)
                        if (qm > maskMax) maskMax = qm
                    }
                }
                val px = pixels[srcY * w + srcX]
                val r = ((px shr 16) and 0xFF) / 255f
                val g = ((px shr 8) and 0xFF) / 255f
                val b = (px and 0xFF) / 255f
                val i = dstRow + sx
                br[i] = r
                bg[i] = g
                bb[i] = b
                er[i] = r * maskMax
                eg[i] = g * maskMax
                eb[i] = b * maskMax
            }
        }
        return Downsampled(br, bg, bb, er, eg, eb, sw, sh)
    }

    private fun applyDiffusion(bitmap: Bitmap, p: DiffusionParams): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val d = downsample(pixels, w, h, p.threshold, p.knee)
        val sw = d.sw
        val sh = d.sh
        val n = sw * sh
        val er = d.er
        val eg = d.eg
        val eb = d.eb
        val br = d.br
        val bg = d.bg
        val bb = d.bb

        // ---- 三尺度模糊：每个尺度 = box 模糊 ×3 遍（H+V 交替）----
        // §06 的 σ 是按约 4000px 宽的图给的全分辨率等效值；先按实际图宽
        // 缩放（和 GPU 预览一致），否则小图（相册 1024 重滤）会晕得过大。
        val sigmaScale = w / 4000f
        val r1 = boxRadius(p.sigma1 * sigmaScale / DOWNSAMPLE)
        val r2 = boxRadius(p.sigma2 * sigmaScale / DOWNSAMPLE)
        val r3 = boxRadius(p.sigma3 * sigmaScale / DOWNSAMPLE)
        val bloomR = FloatArray(n)
        val bloomG = FloatArray(n)
        val bloomB = FloatArray(n)
        accumulateScale(er, eg, eb, sw, sh, r1, p.weight1, bloomR, bloomG, bloomB)
        accumulateScale(er, eg, eb, sw, sh, r2, p.weight2, bloomR, bloomG, bloomB)
        accumulateScale(er, eg, eb, sw, sh, r3, p.weight3, bloomR, bloomG, bloomB)

        // ---- 部分峰值归一化（PhotonCamera HighlightDiffusion 的做法，改弱）----
        // 模糊会稀释小光源的能量（灯泡在 1/8 图里只有几个像素，blur 后
        // 峰值剩 1/10）；除以帧内最大值后光晕亮度只跟档位 strength 走。
        // 但全归一化会把小光源和大光源拉平（实测：霓虹灯晕太宽、额头
        // 高光变亮斑、白字都起晕），所以只做一半：除以 sqrt(峰值)。
        // 强光源（峰值 ~0.8）几乎不放大，弱光源（峰值 ~0.1）放大 ~3 倍。
        // 分母下限 0.05：整张都没亮光时不放大噪声。
        val peakR = bloomR.maxOrNull() ?: 0f
        val peakG = bloomG.maxOrNull() ?: 0f
        val peakB = bloomB.maxOrNull() ?: 0f
        val normR = 1f / sqrt(maxOf(peakR, 0.05f))
        val normG = 1f / sqrt(maxOf(peakG, 0.05f))
        val normB = 1f / sqrt(maxOf(peakB, 0.05f))
        for (i in bloomR.indices) {
            bloomR[i] *= normR
            bloomG[i] *= normG
            bloomB[i] *= normB
        }

        // ---- 微柔化：底色缓冲的紧尺度模糊 ----
        val softR = br.copyOf()
        val softG = bg.copyOf()
        val softB = bb.copyOf()
        boxBlur3x(softR, sw, sh, r1)
        boxBlur3x(softG, sw, sh, r1)
        boxBlur3x(softB, sw, sh, r1)

        // ---- 全分辨率融合 pass（分带并行）----
        val out = IntArray(w * h)
        val threads = MAX_THREADS.coerceAtMost(Runtime.getRuntime().availableProcessors())
        val latch = CountDownLatch(threads)
        val bandH = (h + threads - 1) / threads
        for (t in 0 until threads) {
            val y0 = t * bandH
            val y1 = minOf(h, y0 + bandH)
            if (y0 >= y1) {
                latch.countDown()
                continue
            }
            Thread {
                try {
                    fuseBand(
                        pixels, out, w, h, y0, y1,
                        bloomR, bloomG, bloomB, softR, softG, softB, sw, sh, p,
                    )
                } finally {
                    latch.countDown()
                }
            }.start()
        }
        latch.await()

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    /**
     * 星光（2026-12-11，Kenko R-CROSS 参考图 13）：高光遮罩 → 高通
     * （只留孤立亮点：能量减去紧尺度模糊，大面积亮部如天空/皮肤
     * 几乎为零，不出星芒）→ 沿横/竖两个方向做指数衰减 max 扩散
     * （条纹模糊，O(n) 前向/后向两遍）→ 双线性升采样 → Screen 叠回。
     * 只做 4 角星（横 + 竖）；8 角（再加两条对角线）以后再加。
     * 指数衰减 max 扩散是严格的：carry = max(E[i], carry * decay)，
     * 前向一遍 + 后向一遍 = 沿该方向的 max(E[j] * decay^|i-j|)。
     */
    private fun applyStarburst(bitmap: Bitmap, p: StarburstParams): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val d = downsample(pixels, w, h, p.threshold, p.knee)
        val sw = d.sw
        val sh = d.sh
        val n = sw * sh

        // ---- 高通：能量减去紧尺度模糊（r=2，约 16 全分辨率 px）----
        // 孤立亮点（灯泡、灯丝）几乎全保留；大面积亮部（天空、皮肤、
        // 太阳盘面内部）减完接近 0，只剩边缘出一点星芒。
        val hpR = d.er.copyOf()
        val hpG = d.eg.copyOf()
        val hpB = d.eb.copyOf()
        boxBlur3x(hpR, sw, sh, 2)
        boxBlur3x(hpG, sw, sh, 2)
        boxBlur3x(hpB, sw, sh, 2)
        for (i in 0 until n) {
            hpR[i] = (d.er[i] - hpR[i]).coerceAtLeast(0f)
            hpG[i] = (d.eg[i] - hpG[i]).coerceAtLeast(0f)
            hpB[i] = (d.eb[i] - hpB[i]).coerceAtLeast(0f)
        }

        // ---- 指数衰减 max 扩散：横向 + 纵向，各取 max ----
        // λ 按实际图宽缩放（和 σ 同一个口径）；每小图步进 8 全分辨率 px。
        val lambda = p.streakLength * (w / 4000f)
        val decay = kotlin.math.exp(-DOWNSAMPLE / lambda.coerceAtLeast(1f))
        val streakR = FloatArray(n)
        val streakG = FloatArray(n)
        val streakB = FloatArray(n)
        streakMaxPass(hpR, streakR, sw, sh, decay, horizontal = true)
        streakMaxPass(hpG, streakG, sw, sh, decay, horizontal = true)
        streakMaxPass(hpB, streakB, sw, sh, decay, horizontal = true)
        streakMaxPass(hpR, streakR, sw, sh, decay, horizontal = false)
        streakMaxPass(hpG, streakG, sw, sh, decay, horizontal = false)
        streakMaxPass(hpB, streakB, sw, sh, decay, horizontal = false)

        // ---- 全分辨率融合：Screen 叠回（单线程，融合本身很轻）----
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val fy = y.toFloat() / DOWNSAMPLE
            val row = y * w
            for (x in 0 until w) {
                val fx = x.toFloat() / DOWNSAMPLE
                val px = pixels[row + x]
                var r = ((px shr 16) and 0xFF) / 255f
                var g = ((px shr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f
                val sr = sampleBilinear(streakR, sw, sh, fx, fy)
                val sg = sampleBilinear(streakG, sw, sh, fx, fy)
                val sb = sampleBilinear(streakB, sw, sh, fx, fy)
                r = 1f - (1f - r) * (1f - sr * p.strength)
                g = 1f - (1f - g) * (1f - sg * p.strength)
                b = 1f - (1f - b) * (1f - sb * p.strength)
                val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt()
                val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt()
                val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt()
                out[row + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    /**
     * 指数衰减 max 扩散的一维两遍：前向 carry = max(E[i], carry*decay)，
     * 后向同理；out 取两遍的 max。horizontal = true 走行方向，否则走列方向。
     * out 是累加目标（调用方先横后竖，两次调用取 max，得到横竖十字）。
     */
    private fun streakMaxPass(
        src: FloatArray, out: FloatArray, w: Int, h: Int, decay: Float,
        horizontal: Boolean,
    ) {
        if (horizontal) {
            for (y in 0 until h) {
                val row = y * w
                var carry = 0f
                for (x in 0 until w) {
                    carry = maxOf(src[row + x], carry * decay)
                    if (carry > out[row + x]) out[row + x] = carry
                }
                carry = 0f
                for (x in w - 1 downTo 0) {
                    carry = maxOf(src[row + x], carry * decay)
                    if (carry > out[row + x]) out[row + x] = carry
                }
            }
        } else {
            for (x in 0 until w) {
                var carry = 0f
                for (y in 0 until h) {
                    carry = maxOf(src[y * w + x], carry * decay)
                    if (carry > out[y * w + x]) out[y * w + x] = carry
                }
                carry = 0f
                for (y in h - 1 downTo 0) {
                    carry = maxOf(src[y * w + x], carry * decay)
                    if (carry > out[y * w + x]) out[y * w + x] = carry
                }
            }
        }
    }

    private fun boxRadius(sigmaSmall: Float): Int =
        maxOf(1, (sigmaSmall * BOX_RADIUS_FACTOR).roundToInt())

    /** 一个尺度：能量缓冲做 box 模糊 ×3 遍，按权重累加进 bloom 缓冲。 */
    private fun accumulateScale(
        er: FloatArray, eg: FloatArray, eb: FloatArray,
        sw: Int, sh: Int, radius: Int, weight: Float,
        bloomR: FloatArray, bloomG: FloatArray, bloomB: FloatArray,
    ) {
        val tr = er.copyOf()
        val tg = eg.copyOf()
        val tb = eb.copyOf()
        boxBlur3x(tr, sw, sh, radius)
        boxBlur3x(tg, sw, sh, radius)
        boxBlur3x(tb, sw, sh, radius)
        for (i in bloomR.indices) {
            bloomR[i] += tr[i] * weight
            bloomG[i] += tg[i] * weight
            bloomB[i] += tb[i] * weight
        }
    }

    /** 可分离 box 模糊 ×3 遍（H+V 交替），就地改写。 */
    private fun boxBlur3x(data: FloatArray, w: Int, h: Int, radius: Int) {
        val tmp = FloatArray(data.size)
        repeat(3) {
            boxBlurH(data, tmp, w, h, radius)
            boxBlurV(tmp, data, w, h, radius)
        }
    }

    /** 横向 box 模糊（滑动窗口，边缘 clamp）。 */
    private fun boxBlurH(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val win = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (x in -r..r) sum += src[row + x.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = sum / win
                sum -= src[row + (x - r).coerceIn(0, w - 1)]
                sum += src[row + (x + r + 1).coerceIn(0, w - 1)]
            }
        }
    }

    /** 纵向 box 模糊（滑动窗口，边缘 clamp）。 */
    private fun boxBlurV(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val win = 2 * r + 1
        for (x in 0 until w) {
            var sum = 0f
            for (y in -r..r) sum += src[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum / win
                sum -= src[(y - r).coerceIn(0, h - 1) * w + x]
                sum += src[(y + r + 1).coerceIn(0, h - 1) * w + x]
            }
        }
    }

    /** 双线性采样（边缘 clamp），返回 0–1。 */
    private fun sampleBilinear(data: FloatArray, sw: Int, sh: Int, fx: Float, fy: Float): Float {
        val x = fx.coerceIn(0f, (sw - 1).toFloat())
        val y = fy.coerceIn(0f, (sh - 1).toFloat())
        val x0 = x.toInt().coerceAtMost(sw - 1)
        val y0 = y.toInt().coerceAtMost(sh - 1)
        val x1 = (x0 + 1).coerceAtMost(sw - 1)
        val y1 = (y0 + 1).coerceAtMost(sh - 1)
        val tx = x - x0
        val ty = y - y0
        val v00 = data[y0 * sw + x0]
        val v10 = data[y0 * sw + x1]
        val v01 = data[y1 * sw + x0]
        val v11 = data[y1 * sw + x1]
        return (v00 * (1f - tx) + v10 * tx) * (1f - ty) +
            (v01 * (1f - tx) + v11 * tx) * ty
    }

    /** 影调 LUT：Y 在固定节点 [0, 0.02, 0.10, 0.30, 0.60, 1.0] 上的加值，线性插值。 */
    private fun toneLift(y: Float, p: DiffusionParams): Float {
        val lift = p.toneLift
        val knots = floatArrayOf(0f, 0.02f, 0.10f, 0.30f, 0.60f, 1f)
        if (y <= knots[0]) return lift[0]
        for (k in 1 until knots.size) {
            if (y <= knots[k]) {
                val t = (y - knots[k - 1]) / (knots[k] - knots[k - 1])
                return lift[k - 1] + (lift[k] - lift[k - 1]) * t
            }
        }
        return lift.last()
    }

    /** 融合一行带：顺序和 GPU shader 完全一致。 */
    private fun fuseBand(
        pixels: IntArray, out: IntArray, w: Int, h: Int, y0: Int, y1: Int,
        bloomR: FloatArray, bloomG: FloatArray, bloomB: FloatArray,
        softR: FloatArray, softG: FloatArray, softB: FloatArray,
        sw: Int, sh: Int, p: DiffusionParams,
    ) {
        for (y in y0 until y1) {
            val fy = y.toFloat() / DOWNSAMPLE
            val row = y * w
            for (x in 0 until w) {
                val fx = x.toFloat() / DOWNSAMPLE
                val px = pixels[row + x]
                var r = ((px shr 16) and 0xFF) / 255f
                var g = ((px shr 8) and 0xFF) / 255f
                var b = (px and 0xFF) / 255f
                // 微柔化：紧尺度模糊混入中间调。
                val yBase = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val mid = smoothstep(0.15f, 0.35f, yBase) *
                    (1f - smoothstep(0.65f, 0.85f, yBase))
                val mixAmt = p.microSoften * mid
                if (mixAmt > 0f) {
                    r += (sampleBilinear(softR, sw, sh, fx, fy) - r) * mixAmt
                    g += (sampleBilinear(softG, sw, sh, fx, fy) - g) * mixAmt
                    b += (sampleBilinear(softB, sw, sh, fx, fy) - b) * mixAmt
                }
                // 影调 LUT：暗部微抬、高光微压（三通道同加，不偏色）。
                val tone = toneLift(yBase, p)
                r += tone
                g += tone
                b += tone
                // 光源压暗：亮像素本身被散射掉一部分光（实测 Tiffen 右半
                // 的亮点比左半暗 8–28%）；只压高于阈值的部分。
                val dim = p.sourceDim * smoothstep(p.threshold, 1f, yBase)
                r *= 1f - dim
                g *= 1f - dim
                b *= 1f - dim
                // Screen 叠回 bloom（暖晕只加在 R 上）。
                val br = sampleBilinear(bloomR, sw, sh, fx, fy) * p.warmth
                val bg = sampleBilinear(bloomG, sw, sh, fx, fy)
                val bb = sampleBilinear(bloomB, sw, sh, fx, fy)
                r = 1f - (1f - r) * (1f - br * p.strength)
                g = 1f - (1f - g) * (1f - bg * p.strength)
                b = 1f - (1f - b) * (1f - bb * p.strength)
                // 均匀雾 veil（白柔用；黑柔为 0）。
                if (p.veil > 0f) {
                    r += p.veil * (1f - r)
                    g += p.veil * (1f - g)
                    b += p.veil * (1f - b)
                }
                // 降饱和。
                val yOut = 0.2126f * r + 0.7152f * g + 0.0722f * b
                r = yOut + (r - yOut) * p.saturation
                g = yOut + (g - yOut) * p.saturation
                b = yOut + (b - yOut) * p.saturation
                val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt()
                val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt()
                val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt()
                out[row + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
    }
}
