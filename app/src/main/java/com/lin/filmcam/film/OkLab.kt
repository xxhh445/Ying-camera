package com.lin.filmcam.film

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * OKLab 色相 guard（风格优化 v5 P0，像素级，见 CLAUDE_STYLES_V5.md §6）：
 *
 * 只对冷调和鲜艳开，暖调和自然关掉（调用方在 AiLutRetouch 里门控）。
 * 三段，顺序固定（guard 最后，保证它的色度上限不被前两段推翻）：
 * 1. 品红 guard：比较输入色相与输出色相（OKLab 色相）。输出往品红带
 *    330°–20° 多转了 >6°、且输入属于橙红（20°–80°）或高亮
 *    （L≥0.70 且 C≤0.08）区域时，把多出来的转动量乘 0.3（即允许
 *    6° + 0.3×超出），色度增益限制 ≤1.1×输入色度。
 * 2. 鲜艳 vibrance：低色度提升 C' = C·(1 + k·(1 − C/Cmax))，k≈0.15；
 *    品红带（300°–20°）和肤色带（40°–70°、L 0.40–0.80）不提升。
 * 3. 冷调夜景蓝偏：缩略图平均 L 低于阈值时，往阴影段加一点蓝偏
 *    （输出 b −= 0.012·(1 − L_in/0.40)，L_in < 0.40 才生效）。
 *
 * 与离线验证 ~/workspace/ai-lut-test/guard_v5.py 逐行一致：同一批常量、
 * 同样的色相带、同样的系数；Python 用 float64，这里用 Double，逐像素
 * 换算只差浮点舍入，不影响阈值判断。OKLab 往返误差约 1.6e-6（10 位
 * 公开矩阵常数的精度上限，约 0.0004/255，远小于 1 LSB）。
 *
 * 色域安全：色相转动 / 色度提升可能把节点推出 sRGB 立方体，直接 clip
 * 会折色相（离线实测恒等 LUT 上某节点 R 被 clip 掉 0.25）。做法是把
 * Lab 改动量往原输出方向对半收，直到回落到色域内（原输出本身在色域
 * 内，所以一定收敛；最多 8 次）。
 */
object OkLab {
    // 品红 guard
    const val MAGENTA_LO = 330.0
    const val MAGENTA_HI = 20.0
    const val MAGENTA_MAX_FREE_DEG = 6.0
    const val MAGENTA_EXCESS_KEEP = 0.3
    const val MAGENTA_CHROMA_GAIN_MAX = 1.1
    const val ORANGE_RED_LO = 20.0
    const val ORANGE_RED_HI = 80.0
    const val HIGHLIGHT_L_MIN = 0.70
    const val HIGHLIGHT_C_MAX = 0.08
    const val GUARD_MIN_CHROMA = 0.02

    // 鲜艳 vibrance
    const val VIBRANCE_K = 0.15
    const val VIBRANCE_CMAX = 0.37
    const val VIBRANCE_MAGENTA_LO = 300.0
    const val VIBRANCE_MAGENTA_HI = 20.0
    const val SKIN_H_LO = 40.0
    const val SKIN_H_HI = 70.0
    const val SKIN_L_LO = 0.40
    const val SKIN_L_HI = 0.80

    // 冷调夜景蓝偏
    /** 缩略图平均 OKLab L 低于此值判定为夜景（离线探针：夜景 0.20/0.27，白天/黄昏 ≥0.47）。 */
    const val NIGHT_L_THRESHOLD = 0.37
    const val NIGHT_BLUE_SHIFT = 0.012
    const val NIGHT_SHADOW_L_MAX = 0.40

    /** 色域安全循环上限。 */
    const val GAMUT_MAX_ITERS = 8

    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)

    private fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) c * 12.92
        else 1.055 * Math.pow(maxOf(c, 0.0), 1.0 / 2.4) - 0.055

    /** sRGB 0..1 -> OKLab，写入 lab[0]=L、[1]=a、[2]=b。 */
    fun rgbToLab(r: Double, g: Double, b: Double, lab: DoubleArray) {
        val rl = srgbToLinear(r)
        val gl = srgbToLinear(g)
        val bl = srgbToLinear(b)
        val l = 0.4122214708 * rl + 0.5363325363 * gl + 0.0514459929 * bl
        val m = 0.2119034982 * rl + 0.6806995451 * gl + 0.1073969566 * bl
        val s = 0.0883024619 * rl + 0.2817188376 * gl + 0.6299787005 * bl
        val lq = Math.cbrt(l)
        val mq = Math.cbrt(m)
        val sq = Math.cbrt(s)
        lab[0] = 0.2104542553 * lq + 0.7936177850 * mq - 0.0040720468 * sq
        lab[1] = 1.9779984951 * lq - 2.4285922050 * mq + 0.4505937099 * sq
        lab[2] = 0.0259040371 * lq + 0.7827717662 * mq - 0.8086757660 * sq
    }

    /** OKLab -> sRGB（可能越界，由调用方判断），写入 rgb[0..2]。 */
    fun labToRgb(l: Double, a: Double, b: Double, rgb: DoubleArray) {
        val lq = l + 0.3963377774 * a + 0.2158037573 * b
        val mq = l - 0.1055613458 * a - 0.0638541728 * b
        val sq = l - 0.0894841775 * a - 1.2914855480 * b
        val ll = lq * lq * lq
        val mm = mq * mq * mq
        val ss = sq * sq * sq
        rgb[0] = linearToSrgb(+4.0767416621 * ll - 3.3077115913 * mm + 0.2309699292 * ss)
        rgb[1] = linearToSrgb(-1.2684380046 * ll + 2.6097574011 * mm - 0.3413193965 * ss)
        rgb[2] = linearToSrgb(-0.0041960863 * ll - 0.7034186147 * mm + 1.7076147010 * ss)
    }

    /** 仅算 OKLab L（缩略图平均亮度用）。 */
    fun lightness(r: Double, g: Double, b: Double): Double {
        val rl = srgbToLinear(r)
        val gl = srgbToLinear(g)
        val bl = srgbToLinear(b)
        val l = 0.4122214708 * rl + 0.5363325363 * gl + 0.0514459929 * bl
        val m = 0.2119034982 * rl + 0.6806995451 * gl + 0.1073969566 * bl
        val s = 0.0883024619 * rl + 0.2817188376 * gl + 0.6299787005 * bl
        val lq = Math.cbrt(l)
        val mq = Math.cbrt(m)
        val sq = Math.cbrt(s)
        return 0.2104542553 * lq + 0.7936177850 * mq - 0.0040720468 * sq
    }

    /** atan2 色相，[0, 360)。 */
    fun hueDeg(a: Double, b: Double): Double {
        var h = Math.toDegrees(atan2(b, a))
        if (h < 0.0) h += 360.0
        return h
    }

    /** 从 hIn 到 hOut 的最短有向转动，[-180, 180)。 */
    fun angDiff(hOut: Double, hIn: Double): Double {
        var d = (hOut - hIn + 180.0) % 360.0
        if (d < 0.0) d += 360.0
        return d - 180.0
    }

    /** h 是否在 [lo, hi] 内（lo > hi 时绕过 0°）。 */
    fun inBand(h: Double, lo: Double, hi: Double): Boolean =
        if (lo <= hi) h >= lo && h <= hi else h >= lo || h <= hi

    /** h 到色相带 [lo, hi] 的角距离；带内为 0。 */
    fun distToBand(h: Double, lo: Double, hi: Double): Double {
        if (inBand(h, lo, hi)) return 0.0
        return minOf(abs(angDiff(h, lo)), abs(angDiff(h, hi)))
    }

    /**
     * 像素级 guard（与 guard_v5.py guard_lab 逐行一致）：
     * in = 原像素，out = 模型输出像素（均已 clamp 到 0..1）。
     * vivid = 鲜艳风格（开 vibrance）；nightBlue = 冷调且缩略图平均 L
     * < [NIGHT_L_THRESHOLD]（开夜景蓝偏）。
     * 改了返回 true（guarded[0..2] 为 0..1 的新 RGB），没改返回 false。
     * inLab/outLab/guarded 是调用方复用的 DoubleArray(3)，避免逐像素分配。
     */
    fun guardPixel(
        inR: Double, inG: Double, inB: Double,
        outR: Double, outG: Double, outB: Double,
        vivid: Boolean, nightBlue: Boolean,
        guarded: DoubleArray, inLab: DoubleArray, outLab: DoubleArray,
    ): Boolean {
        rgbToLab(inR, inG, inB, inLab)
        rgbToLab(outR, outG, outB, outLab)
        val lIn = inLab[0]
        val lOut = outLab[0]
        var aOut = outLab[1]
        var bOut = outLab[2]
        val cIn = sqrt(inLab[1] * inLab[1] + inLab[2] * inLab[2])
        var cOut = sqrt(aOut * aOut + bOut * bOut)
        val hIn = hueDeg(inLab[1], inLab[2])
        var hOut = hueDeg(aOut, bOut)
        var changed = false

        // 1. 鲜艳 vibrance（只改色度，不改色相/L；品红带和肤色带不提升）。
        if (vivid) {
            val prot = inBand(hOut, VIBRANCE_MAGENTA_LO, VIBRANCE_MAGENTA_HI) ||
                (inBand(hOut, SKIN_H_LO, SKIN_H_HI) &&
                    lOut >= SKIN_L_LO && lOut <= SKIN_L_HI)
            if (!prot) {
                val gain = 1.0 + VIBRANCE_K * (1.0 - cOut / VIBRANCE_CMAX)
                if (gain != 1.0) {
                    cOut *= gain
                    val rad = Math.toRadians(hOut)
                    aOut = cOut * cos(rad)
                    bOut = cOut * sin(rad)
                    changed = true
                }
            }
        }
        // 2. 冷调夜景蓝偏（只对暗输入像素，往 b 负方向推）。
        if (nightBlue) {
            val w = (1.0 - lIn / NIGHT_SHADOW_L_MAX).coerceIn(0.0, 1.0)
            if (w > 0.0) {
                bOut -= NIGHT_BLUE_SHIFT * w
                cOut = sqrt(aOut * aOut + bOut * bOut)
                hOut = hueDeg(aOut, bOut)
                changed = true
            }
        }
        // 3. 品红 guard（最后，保证色度上限不被前两段推翻）。
        val dh = angDiff(hOut, hIn)
        val toward = distToBand(hOut, MAGENTA_LO, MAGENTA_HI) <
            distToBand(hIn, MAGENTA_LO, MAGENTA_HI) - 1e-9
        val gate = inBand(hIn, ORANGE_RED_LO, ORANGE_RED_HI) ||
            (lIn >= HIGHLIGHT_L_MIN && cIn <= HIGHLIGHT_C_MAX)
        if (toward && abs(dh) > MAGENTA_MAX_FREE_DEG && gate &&
            cIn > GUARD_MIN_CHROMA && cOut > GUARD_MIN_CHROMA
        ) {
            val excess = abs(dh) - MAGENTA_MAX_FREE_DEG
            val hNew = hIn + Math.signum(dh) *
                (MAGENTA_MAX_FREE_DEG + MAGENTA_EXCESS_KEEP * excess)
            val cNew = minOf(cOut, MAGENTA_CHROMA_GAIN_MAX * cIn)
            val rad = Math.toRadians(hNew)
            aOut = cNew * cos(rad)
            bOut = cNew * sin(rad)
            changed = true
        }
        if (!changed) return false
        // 色域安全：Lab 改动可能让 RGB 越界；把改动量往原输出方向对半收，
        // 直到回落到 sRGB 立方体内（原输出本身在色域内，所以一定收敛）。
        var curL = lOut
        var curA = aOut
        var curB = bOut
        for (i in 0 until GAMUT_MAX_ITERS) {
            labToRgb(curL, curA, curB, guarded)
            val bad = guarded[0] < 0.0 || guarded[0] > 1.0 ||
                guarded[1] < 0.0 || guarded[1] > 1.0 ||
                guarded[2] < 0.0 || guarded[2] > 1.0
            if (!bad) break
            curL = (outLab[0] + curL) / 2.0
            curA = (outLab[1] + curA) / 2.0
            curB = (outLab[2] + curB) / 2.0
        }
        labToRgb(curL, curA, curB, guarded)
        for (i in 0..2) guarded[i] = guarded[i].coerceIn(0.0, 1.0)
        return true
    }
}
