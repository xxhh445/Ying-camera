package com.lin.filmcam.film

import android.graphics.Bitmap
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * 把 LUTwithBGrid 融合后的体积应用到全分辨率位图（v1.72.1，修“修好的图太糊”）：
 *
 * 背景：1.72.0 的 enhanceBitmap 是把原片下采样到长边 512 跑端到端 ONNX，
 * 再把 512 输出放大回全分辨率——原片像素直接丢弃，6–8 倍放大后键帽字母
 * 都糊了（离线实测 Laplacian 清晰度比值 0.43）。正确做法是模型本来
 * 的设计：小 CNN 只在 512 缩略图上预测权重，融合成一张图专属的
 * 3D LUT + 双边网格，再应用到全分辨率原片——每个原像素只改颜色、不丢细节。
 *
 * 结构（离线验证过，见 ~/workspace/ai-lut-test/verify_split.py）：
 * - 权重模型输出 4 个张量：lut [1,3,17,17,17]、grid [1,6,17,17,17]、
 *   conv_w [3,9]、conv_b [3]。LUT 是 17³（不是 33³）；权重向量有两份，
 *   各 8 维（LUT 一份、双边网格一份），都已融进输出的体积里。
 * - 每像素：双边网格 slice（3 对通道，分别在 (x, y, R/G/B) 处采样）
 *   → 1x1 conv（9→3，输入是 slice 的 6 通道 + 原 RGB）→ clamp 0..1
 *   → 3D LUT 三线性采样 → ReLU → clip 0..1。
 * - slice 不是小修小补：离线实测，跳过 slice 只用 LUT，输出平均差
 *   37–44/255——局部提亮基本全靠 slice，绝不能省。
 *
 * 坐标约定（和 lut_torch.py / verify_appflow.py 逐一对过）：
 * - LUT 采样坐标 (x, y, z) = (R, G, B) * 16；体积按 [通道][z][y][x]
 *   展平，即 flat[((c*17+b)*17+g)*17+r]。
 * - slice 采样坐标 (x, y) 是归一化像素位置（x = 列*16/(W-1)，
 *   y = 行*16/(H-1)，全局行号），z = 该通道值 * 16；R 通道采 grid
 *   的 0、1 通道，G 采 2、3，B 采 4、5。
 *
 * 性能：纯 Kotlin 逐像素，3072×4096 约 1260 万像素；按 128 行条带分块、
 * 最多 4 线程并行，峰值内存约原图 50MB + 输出 50MB + 条带缓冲。
 * 失败返回 null（调用方 toast，不改照片）。
 */
object LutApplier {
    private const val TAG = "LutApplier"

    /** LUT / 双边网格的边长（17³，不是胶片 .cube 的 33³）。 */
    const val SIZE = 17

    private const val LUT_ELEMS = 3 * SIZE * SIZE * SIZE // 14739
    private const val GRID_ELEMS = 6 * SIZE * SIZE * SIZE // 29478
    private const val VOL_ELEMS = SIZE * SIZE * SIZE // 4913

    /** 混合条带高度（行数）：3072 宽的条带 IntArray 约 1.5MB。 */
    private const val STRIP_ROWS = 128

    private const val MAX_THREADS = 4

    /**
     * 融合后的体积（权重模型一次推理的输出，原样搬进来）：
     * - lut：3×17³，flat[((c*17+b)*17+g)*17+r]。
     * - grid：6×17³，flat[((ch*17+b)*17+g)*17+r]。
     * - convW：27，[3][9] 行优先；convB：3。
     */
    data class FusedVolumes(
        val lut: FloatArray,
        val grid: FloatArray,
        val convW: FloatArray,
        val convB: FloatArray,
    ) {
        fun isValid(): Boolean =
            lut.size == LUT_ELEMS && grid.size == GRID_ELEMS &&
                convW.size == 27 && convB.size == 3
    }

    /**
     * P0 色相 guard 的开关（风格 v5，像素级；见 OkLab）：
     * - vivid：鲜艳风格，开 vibrance；
     * - nightBlue：冷调且缩略图平均 L < [OkLab.NIGHT_L_THRESHOLD]，开夜景蓝偏。
     * 暖调/自然不建这个对象（guard 为 null），行为与原来完全一致。
     */
    data class HueGuard(val vivid: Boolean, val nightBlue: Boolean)

    /** 把体积应用到 [input] 全分辨率，返回新位图；[input] 不回收。失败返回 null。 */
    fun apply(input: Bitmap, volumes: FusedVolumes, hueGuard: HueGuard? = null): Bitmap? {
        if (!volumes.isValid()) {
            Log.w(TAG, "invalid fused volumes")
            return null
        }
        val w = input.width
        val h = input.height
        if (w <= 0 || h <= 0) return null
        val out = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (e: Throwable) {
            Log.w(TAG, "create output bitmap failed", e)
            return null
        }
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS)
        val bands = ArrayList<Int>()
        var y = 0
        while (y < h) {
            bands.add(y)
            y += STRIP_ROWS
        }
        val pool = Executors.newFixedThreadPool(cores)
        val latch = CountDownLatch(bands.size)
        val error = AtomicReference<Throwable?>(null)
        try {
            for (y0 in bands) {
                pool.execute {
                    try {
                        applyBand(input, out, volumes, y0, minOf(STRIP_ROWS, h - y0), hueGuard)
                    } catch (e: Throwable) {
                        error.compareAndSet(null, e)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            try {
                latch.await()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "apply failed", e)
            return null
        } finally {
            pool.shutdown()
        }
        val e = error.get()
        if (e != null) {
            Log.w(TAG, "apply band failed", e)
            return null
        }
        return out
    }

    /**
     * 对一个体积做三线性采样（单通道）：坐标已换算到 [0,16]，体积按
     * [z][y][x] 展平、通道基址 [base]。和 lut_torch._trilinear_sample
     * 等价（格点钳制 + 顺序 lerp）。
     */
    private inline fun sampleCh(
        vol: FloatArray,
        base: Int,
        x0: Int, x1: Int, fx0: Float, fx: Float,
        y0: Int, y1: Int, fy0: Float, fy: Float,
        z0: Int, z1: Int, fz0: Float, fz: Float,
    ): Float {
        val i000 = base + (z0 * SIZE + y0) * SIZE + x0
        val i100 = base + (z0 * SIZE + y0) * SIZE + x1
        val i010 = base + (z0 * SIZE + y1) * SIZE + x0
        val i110 = base + (z0 * SIZE + y1) * SIZE + x1
        val i001 = base + (z1 * SIZE + y0) * SIZE + x0
        val i101 = base + (z1 * SIZE + y0) * SIZE + x1
        val i011 = base + (z1 * SIZE + y1) * SIZE + x0
        val i111 = base + (z1 * SIZE + y1) * SIZE + x1
        val c000 = vol[i000]
        val c100 = vol[i100]
        val c010 = vol[i010]
        val c110 = vol[i110]
        val c001 = vol[i001]
        val c101 = vol[i101]
        val c011 = vol[i011]
        val c111 = vol[i111]
        val x00 = c000 + (c100 - c000) * fx
        val x10 = c010 + (c110 - c010) * fx
        val x01 = c001 + (c101 - c001) * fx
        val x11 = c011 + (c111 - c011) * fx
        val y0v = x00 + (x10 - x00) * fy
        val y1v = x01 + (x11 - x01) * fy
        return y0v + (y1v - y0v) * fz
    }

    private fun applyBand(input: Bitmap, out: Bitmap, v: FusedVolumes, y0: Int, sh: Int, hueGuard: HueGuard?) {
        val w = input.width
        val h = input.height
        val pixels = IntArray(w * sh)
        input.getPixels(pixels, 0, w, 0, y0, w, sh)
        val lut = v.lut
        val grid = v.grid
        val convW = v.convW
        val convB = v.convB
        // 色相 guard 的复用 scratch（每条带每线程一份，不逐像素分配）。
        val inLab = DoubleArray(3)
        val outLab = DoubleArray(3)
        val guardedRgb = DoubleArray(3)
        // 每列的 slice x 坐标（行内共用；只和列有关）。
        val gx0 = IntArray(w)
        val gfx = FloatArray(w)
        val xDenom = maxOf(w - 1, 1).toFloat()
        for (col in 0 until w) {
            val xx = col * 16f / xDenom
            val xi0 = xx.toInt().coerceIn(0, SIZE - 2)
            gx0[col] = xi0
            gfx[col] = (xx - xi0).coerceIn(0f, 1f)
        }
        val yDenom = maxOf(h - 1, 1).toFloat()
        for (row in 0 until sh) {
            val grow = y0 + row
            val yy = grow * 16f / yDenom
            val gy0 = yy.toInt().coerceIn(0, SIZE - 2)
            val gy1 = gy0 + 1
            val gfy = (yy - gy0).coerceIn(0f, 1f)
            val gfy0 = 1f - gfy
            var idx = row * w
            for (col in 0 until w) {
                val p = pixels[idx]
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val x0 = gx0[col]
                val x1 = x0 + 1
                val fx = gfx[col]
                val fx0 = 1f - fx
                // slice：R 采 grid 0、1 通道，G 采 2、3，B 采 4、5；
                // 采样点 (x, y, 该通道值*16)。
                val rz = r * 16f
                val rz0 = rz.toInt().coerceIn(0, SIZE - 2)
                val rz1 = rz0 + 1
                val rfz = (rz - rz0).coerceIn(0f, 1f)
                val rfz0 = 1f - rfz
                val s0 = sampleCh(grid, 0 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, rz0, rz1, rfz0, rfz)
                val s1 = sampleCh(grid, 1 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, rz0, rz1, rfz0, rfz)
                val gz = g * 16f
                val gz0 = gz.toInt().coerceIn(0, SIZE - 2)
                val gz1 = gz0 + 1
                val gfz = (gz - gz0).coerceIn(0f, 1f)
                val gfz0 = 1f - gfz
                val s2 = sampleCh(grid, 2 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, gz0, gz1, gfz0, gfz)
                val s3 = sampleCh(grid, 3 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, gz0, gz1, gfz0, gfz)
                val bz = b * 16f
                val bz0 = bz.toInt().coerceIn(0, SIZE - 2)
                val bz1 = bz0 + 1
                val bfz = (bz - bz0).coerceIn(0f, 1f)
                val bfz0 = 1f - bfz
                val s4 = sampleCh(grid, 4 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, bz0, bz1, bfz0, bfz)
                val s5 = sampleCh(grid, 5 * VOL_ELEMS, x0, x1, fx0, fx,
                    gy0, gy1, gfy0, gfy, bz0, bz1, bfz0, bfz)
                // 1x1 conv：输入 [s0..s5, r, g, b]，9→3。
                val midR = (convW[0] * s0 + convW[1] * s1 + convW[2] * s2 +
                    convW[3] * s3 + convW[4] * s4 + convW[5] * s5 +
                    convW[6] * r + convW[7] * g + convW[8] * b + convB[0])
                    .coerceIn(0f, 1f)
                val midG = (convW[9] * s0 + convW[10] * s1 + convW[11] * s2 +
                    convW[12] * s3 + convW[13] * s4 + convW[14] * s5 +
                    convW[15] * r + convW[16] * g + convW[17] * b + convB[1])
                    .coerceIn(0f, 1f)
                val midB = (convW[18] * s0 + convW[19] * s1 + convW[20] * s2 +
                    convW[21] * s3 + convW[22] * s4 + convW[23] * s5 +
                    convW[24] * r + convW[25] * g + convW[26] * b + convB[2])
                    .coerceIn(0f, 1f)
                // 3D LUT：坐标 (midR, midG, midB) * 16。
                val lx = midR * 16f
                val lx0 = lx.toInt().coerceIn(0, SIZE - 2)
                val lx1 = lx0 + 1
                val lfx = (lx - lx0).coerceIn(0f, 1f)
                val lfx0 = 1f - lfx
                val ly = midG * 16f
                val ly0 = ly.toInt().coerceIn(0, SIZE - 2)
                val ly1 = ly0 + 1
                val lfy = (ly - ly0).coerceIn(0f, 1f)
                val lfy0 = 1f - lfy
                val lz = midB * 16f
                val lz0 = lz.toInt().coerceIn(0, SIZE - 2)
                val lz1 = lz0 + 1
                val lfz = (lz - lz0).coerceIn(0f, 1f)
                val lfz0 = 1f - lfz
                val outR = sampleCh(lut, 0 * VOL_ELEMS, lx0, lx1, lfx0, lfx,
                    ly0, ly1, lfy0, lfy, lz0, lz1, lfz0, lfz)
                val outG = sampleCh(lut, 1 * VOL_ELEMS, lx0, lx1, lfx0, lfx,
                    ly0, ly1, lfy0, lfy, lz0, lz1, lfz0, lfz)
                val outB = sampleCh(lut, 2 * VOL_ELEMS, lx0, lx1, lfx0, lfx,
                    ly0, ly1, lfy0, lfy, lz0, lz1, lfz0, lfz)
                // P0 色相 guard（风格 v5，像素级；只对冷/鲜艳开）：
                // 在 LUT 输出上逐像素做 OKLab 判断（见 OkLab.guardPixel），
                // 输入像素 r/g/b 与输出像素 outR/outG/outB 都在手边。
                // 没触发时走原来的 ReLU + 量化，输出与原来完全一致。
                val rr: Int
                val gg: Int
                val bb: Int
                if (hueGuard != null && OkLab.guardPixel(
                        r.toDouble(), g.toDouble(), b.toDouble(),
                        outR.coerceIn(0f, 1f).toDouble(),
                        outG.coerceIn(0f, 1f).toDouble(),
                        outB.coerceIn(0f, 1f).toDouble(),
                        hueGuard.vivid, hueGuard.nightBlue,
                        guardedRgb, inLab, outLab,
                    )
                ) {
                    rr = (guardedRgb[0] * 255.0 + 0.5).toInt().coerceIn(0, 255)
                    gg = (guardedRgb[1] * 255.0 + 0.5).toInt().coerceIn(0, 255)
                    bb = (guardedRgb[2] * 255.0 + 0.5).toInt().coerceIn(0, 255)
                } else {
                    // ReLU（模型在 LUT 之后有 ReLU）+ clip 到 0..1。
                    rr = (outR.coerceAtLeast(0f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                    gg = (outG.coerceAtLeast(0f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                    bb = (outB.coerceAtLeast(0f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                }
                pixels[idx] = (p and -0x1000000) or (rr shl 16) or (gg shl 8) or bb
                idx++
            }
        }
        out.setPixels(pixels, 0, w, 0, y0, w, sh)
    }
}
