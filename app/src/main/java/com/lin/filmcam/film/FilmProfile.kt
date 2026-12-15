package com.lin.filmcam.film

import android.graphics.ColorMatrix
import kotlin.math.roundToInt

/**
 * 一卷「胶片」的完整成像档案。
 *
 * 设计参考：
 * - Delectible/Darkroom 的 FilmProfile 思路：档案 = 参数 + 3D LUT + 逐通道特征曲线，
 *   而不是写死的颜色矩阵；
 * - 523co/aub-camera：每种模式是一组可调参数（高光裁切、颗粒、光晕、漏光…）。
 *
 * v1 的四个胶片机都是 FilmProfile 的实例（见 FilmLooks.kt）。
 * 以后加新滤镜 = 新建一个 FilmProfile（参数 + 可选 .cube 文件），
 * 不用改管线代码，也不用写 if-else 分支。
 *
 * 管线顺序（见 FilmProcessor.process）：
 *   0. 柔焦（CCD 轻微柔焦，色调之前）/ 边角柔焦用的低分辨率模糊副本
 *   1. LUT / 线性色调：白平衡 × ColorMatrix（饱和、色温、对比、亮度）
 *      → v1.2 全局参数：色温矩阵 → 曝光增益
 *   2. 逐通道特征曲线（标准 S 曲线，或一次性式的柔和肩部曲线）
 *      + 闪光（线性光里算）+ 后期染色 + 颗粒 + 暗角 + 褪色黑场：
 *      一次像素遍历（分条处理，省内存）
 *   2.5 紫边（CCD 高光边缘，单独一遍）
 *   3. 光晕：真实高光提取 → 堆栈模糊（复用底包的 BlurBitmap）→ SCREEN 叠加
 *   4. 漏光：按种子生成的暖色光斑，SCREEN 叠加
 *   5. 锐化 USM（CCD，收尾）
 *   6. 日期戳
 *
 * 每个环节都有独立的强度参数，设为 0 即关闭该环节。
 */
/**
 * 颗粒的亮度权重：颗粒在哪个亮度最强。
 * - MIDTONE：中间调最强（一次性、35mm、黑白等胶片，aub 配方
 *   `0.35 + 0.65 * 4L(1-L)`）；
 * - SHADOW：暗部最强、亮部干净（CCD 的斑驳彩色噪点，
 *   `1 - smoothstep(0.05, 0.6, L)`）。
 */
enum class GrainWeight {
    MIDTONE,
    SHADOW,
}

data class FilmProfile(
    /** 唯一 id，如 "fxnr"；会写进照片文件名后缀和 EXIF UserComment。 */
    val id: String,
    /** 显示名，如 "CCD"、"35MM"、"一次性"、"黑白 400"。 */
    val displayName: String,
    /** 一句话说明。 */
    val description: String,
    /** v1.4 相机代号，如 "FXN R"；选择器显示代号 + 影调，不再显示滤镜术语名。
     *  默认 = displayName，.cube 导入等没配代号的档案仍能显示。 */
    val cameraCode: String = displayName,
    /** v1.4 影调小字，如 "千禧卡片"；空着就不显示第二行。 */
    val cameraTone: String = "",
    /** 选择器卡通图（drawable 资源 id，0 = 没有）：卡片顶部显示的相机卡通抠图。 */
    val cartoonResId: Int = 0,
    /**
     * v1.57.0：隐藏（不删档案）。隐藏的相机不在底部选择器、左右滑动、
     * 自动选机里出现；相册二次换滤镜仍列出全部（老照片还能换回它），
     * byId 也仍能按 id 找到它。以后想恢复 = 把这行改回 false。
     */
    val hidden: Boolean = false,
    /**
     * 2026-12-13 三段模式：true = 「相机」组（SX70/BIGSHOT/GRF/GOLD
     * 四台相机滤镜），false = 「胶片」组（10 卷胶片）。拍摄页主条、
     * 左右滑动、收藏/最近展示都按组过滤；相册编辑和原画叠加仍是全组。
     */
    val isDevice: Boolean = false,
    /**
     * 内置 3D LUT（assets 里的 .cube 文件，如 "luts/dfuns.cube"，null = 不用 LUT）。
     * 有 LUT 时，颜色/影调完全由 LUT 定（t3mujinpack 的真实胶卷 Lab 曲线烤出来的），
     * 管线会跳过档案的线性色调矩阵（wbGains/饱和/色温/对比/亮度）和逐通道曲线，
     * 只保留用户调的色温/曝光（在 LUT 之前）和颗粒/暗角/光晕/漏光（在 LUT 之后）。
     * 没有 LUT 的档案走原来的参数化管线（2026-12-11：留下的 21 卷都有 LUT，
     *  参数化管线只作回落）。
     */
    val lutAsset: String? = null,

    // ---- 1. 线性色调（ColorMatrix） ----
    /** 白平衡增益 [R, G, B]：乘在色调矩阵最前面。CCD 冷白平衡 0.965/1.0/1.07。 */
    val wbGains: FloatArray = floatArrayOf(1f, 1f, 1f),
    /** 饱和度：1.0 正常，0 = 黑白，>1 更艳。 */
    val saturation: Float = 1f,
    /** 色温：-1..1，正数偏暖（R↑B↓），负数偏冷。 */
    val warmth: Float = 0f,
    /** 对比：1.0 正常，>1 更硬，<1 更柔。 */
    val contrast: Float = 1f,
    /** 亮度：-1..1，整体提亮/压暗。 */
    val brightness: Float = 0f,

    // ---- 2. 逐通道特征曲线 ----
    /**
     * 每通道的曲线指数 g（[R, G, B]）。g > 1 对比更硬、暗部更沉；
     * 三通道 g / m 不同时，会出现真实的交叉色调（暗部偏冷、高光偏暖等），
     * 这是「套颜色」和「胶片感」最大的区别之一。
     */
    val curveGamma: FloatArray = floatArrayOf(1f, 1f, 1f),
    /** 每通道的曲线中点 m（[R, G, B]），一般 0.45~0.55。 */
    val curveMid: FloatArray = floatArrayOf(0.5f, 0.5f, 0.5f),
    /**
     * 中性曲线（候选模式，成像校准 2026-11-30）：用接近恒等的轻微 S 曲线
     * 代替标准有理曲线。标准曲线在 g=1、m=0.5 时把 0.5 推到约 0.75
     * （y = 1.5·t/(t+0.5)），暗部与中间调被无理由大幅提亮；
     * 中性曲线在 0、0.5、1 三点与恒等一致，暗部微压、高光微提，
     * 黑场抬升 / 白场缩放 / 高光膝点仍沿用本档案的值。
     * 默认 false，只影响显式开启的档案，旧档案输出不变。
     */
    val neutralCurve: Boolean = false,
    /** 黑场抬升：0..0.25。>0 时最黑的地方不再是纯黑，呈褪色灰黑（胶片扫描感）。 */
    val blackLift: Float = 0f,
    /** 白场缩放：0.85..1.0。<1 时高光被柔和压顶（shoulder rolloff），不会硬裁。 */
    val whiteScale: Float = 1f,
    /** 红色格外艳（CCD）：R 是最亮通道时额外加红。0 = 关闭，aub 配方 0.08。 */
    val redHot: Float = 0f,
    /**
     * 高光硬裁（CCD）：曲线值超过 knee 后按 slope 继续走（slope > 1 更陡、
     * 更早到纯白）。knee = 1 关闭。aub 配方 knee 0.86 / slope 1.9。
     */
    val highlightKnee: Float = 1f,
    val highlightSlope: Float = 1f,
    /**
     * 柔和肩部曲线（一次性/闪光）：用 aub 的 filmCurve 代替标准 S 曲线——
     * 中段轻微 S + 0.70 以上的指数肩部，高光奶油般化开、不硬裁。
     * 开启时忽略 curveGamma/curveMid/blackLift（黑场改由 fadedBlack 管）。
     */
    val filmShoulder: Boolean = false,
    /**
     * 褪色黑场（一次性）：终值 = fb + v * (1 - fb)，每通道。
     * aub 配方 R 0.045 / G 0.050 / B 0.050：黑永远到不了纯黑。
     */
    val fadedBlack: FloatArray = floatArrayOf(0f, 0f, 0f),
    /**
     * 一次性式后期染色：暖调、黄高光、绿暗部，饱和向两端衰减。
     * 在曲线之后、颗粒之前应用（aub DisposableFilter 的 film colour 步）。
     */
    val filmGrade: Boolean = false,
    /** 闪光灯（闪光）：径向衰减 + 背景压暗（线性光里算，见 FilmProcessor）。 */
    val flash: Boolean = false,

    // ---- 0/5. 柔焦与锐化 ----
    /** 轻微柔焦（CCD）：色调之前把原图模糊一点。半径按图片尺寸算（unit = 长边/1600）。 */
    val soften: Boolean = false,
    /** 锐化 USM（CCD）：收尾做 unsharp mask。0 = 关闭，aub 配方 0.95。 */
    val sharpenAmount: Float = 0f,
    /** 紫边（CCD）：高光边缘的紫色镶边。0 = 关闭，1 = aub 配方强度。 */
    val fringeStrength: Float = 0f,
    /** 边角柔焦（一次性）：向低分辨率模糊副本混合的强度，0 = 关闭，1 = 全混。 */
    val cornerSoften: Float = 0f,
    /** 横向色散（一次性）：红蓝通道在边角的半径偏移，aub 配方 0.006。 */
    val chromaticAberration: Float = 0f,

    // ---- 3. 颗粒（v1.2 重做：平滑值噪声，不再是逐像素白噪点） ----
    /** 颗粒强度：0..1，主开关（乘在颗粒幅度上）。 */
    val grainStrength: Float = 0f,
    /** 颗粒 cell（像素）：值噪声一格的大小，约 2–3px 成团。 */
    val grainCell: Float = 2f,
    /** 峰值亮度颗粒幅度（0..1 单位）：aub 一次性配方 0.055。 */
    val grainAmp: Float = 0.055f,
    /** 颗粒亮度权重：MIDTONE 中间调最强 / SHADOW 暗部最强。 */
    val grainWeight: GrainWeight = GrainWeight.MIDTONE,
    /** 成团彩色颗粒幅度（0..1 单位）：CCD 暗部 0.055，一次性 0.019，黑白 0。 */
    val grainChroma: Float = 0f,

    // ---- 4. 暗角 ----
    /** 暗角强度：0..1，0 = 关闭。 */
    val vignetteStrength: Float = 0f,

    // ---- 5. 光晕 ----
    /** 光晕强度：0..1，0 = 关闭。只作用于高光（亮度 > 0.82 的区域）。 */
    val halationStrength: Float = 0f,
    /** 光晕色温：0..1，越大越偏红橙。 */
    val halationWarmth: Float = 0.5f,

    // ---- 6. 漏光 ----
    /** 漏光强度：0..1，0 = 关闭。每张照片按种子随机生成不同位置的光斑。 */
    val lightLeakStrength: Float = 0f,

    // ---- 7. 相机滤镜特性（2026-12-13，四台相机 SX70/BIGSHOT/GRF/GOLD） ----
    /**
     * 柔光强度：0..1，0 = 关闭。高光（亮度 > 0.55 部分）模糊后 SCREEN
     * 叠回，中性色（不像光晕偏暖）。参数来自离线对照渲染
     * （~/workspace/camera-filters-show/params.json 的 glow）。
     */
    val glowStrength: Float = 0f,
    /**
     * 默认相框 id（FrameRenderer 的 polaroid/peelapart 等，null = 无默认）。
     * 拍照时写进配方；用户在相册编辑里可改，改完以配方为准。
     */
    val defaultFrameId: String? = null,
    // 日期戳 2026-12-13 改为设置里的全局开关（FilmController.dateStampEnabled），
    // 不再有单台相机默认开的字段。
    /**
     * 默认闪光（GOLD 一次性）：选中这台时闪光灯默认开，切走恢复
     * 选中前的状态（见 MainActivity.applyCameraFlashDefault）。
     */
    val defaultFlash: Boolean = false,

    // ---- 实时预览近似（取景器上用，轻量） ----
    /** 预览色罩颜色（ARGB）。 */
    val previewTint: Int = 0,
    /** 预览色罩不透明度：0..0.25。 */
    val previewTintAlpha: Float = 0f,
    /** 预览暗角不透明度：0..1。 */
    val previewVignetteAlpha: Float = 0f,
    /** 预览颗粒不透明度：0..1。 */
    val previewGrainAlpha: Float = 0f,
) {
    /**
     * 线性色调矩阵：白平衡 × 饱和 × 色温 × 对比/亮度。
     * 注意：这里只做线性部分；非线性的 S 曲线在 curveLuts() 里。
     */
    fun toneMatrix(): ColorMatrix {
        val m = ColorMatrix()

        // 白平衡：R/G/B 三通道增益（CCD 冷白平衡），最先乘
        if (wbGains[0] != 1f || wbGains[1] != 1f || wbGains[2] != 1f) {
            val wb = ColorMatrix(
                floatArrayOf(
                    wbGains[0], 0f, 0f, 0f, 0f,
                    0f, wbGains[1], 0f, 0f, 0f,
                    0f, 0f, wbGains[2], 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
            m.postConcat(wb)
        }

        // 饱和
        if (saturation != 1f) {
            val s = saturation
            val lumR = 0.2126f
            val lumG = 0.7152f
            val lumB = 0.0722f
            val sat = ColorMatrix(
                floatArrayOf(
                    lumR + (1 - lumR) * s, lumG * (1 - s), lumB * (1 - s), 0f, 0f,
                    lumR * (1 - s), lumG + (1 - lumG) * s, lumB * (1 - s), 0f, 0f,
                    lumR * (1 - s), lumG * (1 - s), lumB + (1 - lumB) * s, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
            m.postConcat(sat)
        }

        // 色温：R 和 B 反向缩放
        if (warmth != 0f) {
            val w = warmth
            val temp = ColorMatrix(
                floatArrayOf(
                    1f + w * 0.12f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f - w * 0.12f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
            m.postConcat(temp)
        }

        // 对比 + 亮度（绕 0.5 中灰缩放）
        if (contrast != 1f || brightness != 0f) {
            val c = contrast
            val b = brightness * 255f
            val offset = (1f - c) * 127.5f + b
            val con = ColorMatrix(
                floatArrayOf(
                    c, 0f, 0f, 0f, offset,
                    0f, c, 0f, 0f, offset,
                    0f, 0f, c, 0f, offset,
                    0f, 0f, 0f, 1f, 0f,
                )
            )
            m.postConcat(con)
        }

        return m
    }

    /**
     * 逐通道特征曲线查找表：3 × 256。
     *
     * 标准曲线公式：y = W * t^g / (t^g + m^g)，再叠加黑场抬升。
     * t = 输入亮度 0..1；g、m 每通道不同 → 交叉色调。
     *
     * filmShoulder = true 时改用柔和肩部曲线（aub filmCurve）：
     * 中段轻微 S + 0.70 以上的指数肩部，高光奶油般化开、不硬裁。
     *
     * 两种曲线之后都走高光硬裁（highlightKnee < 1 时）：超过 knee 的部分
     * 按 highlightSlope 继续走（CCD 的 0.86 / 1.9，高光说裁就裁）。
     *
     * neutralCurve = true 时改用中性曲线（见字段注释）：接近恒等的轻微 S 曲线，
     * 黑场抬升与白场缩放沿用档案值，高光硬裁同样适用。
     */
    fun curveLuts(): Array<IntArray> {
        val luts = Array(3) { IntArray(256) }
        for (ch in 0..2) {
            val g = curveGamma[ch].toDouble()
            val mid = curveMid[ch].toDouble()
            val midPow = Math.pow(mid, g)
            val lut = luts[ch]
            for (i in 0..255) {
                val t = i / 255.0
                var y = if (neutralCurve) {
                    // 中性曲线（候选）：y = u + 0.15·u(1−u)(2u−1)，u 为黑场抬升后的输入。
                    // 在 0、0.5、1 处与恒等一致（0.5 处修正量为 0），单调（导数 ≥ 1−0.15 > 0），
                    // 暗部微压、高光微提；白场缩放与高光膝点随后与标准分支共用同一处理。
                    val lifted = t + blackLift.toDouble() * (1.0 - t)
                    val u = lifted.coerceIn(0.0, 1.0)
                    (u + 0.15 * u * (1.0 - u) * (2.0 * u - 1.0)) * whiteScale.toDouble()
                } else if (filmShoulder) {
                    filmCurveValue(t) * whiteScale.toDouble()
                } else {
                    // 黑场抬升：越暗抬得越多
                    val lifted = t + blackLift.toDouble() * (1.0 - t)
                    val tp = Math.pow(lifted.coerceIn(0.0, 1.0), g)
                    var v = whiteScale.toDouble() * tp / (tp + midPow)
                    // 归一化：让 t=1 时 y 接近 whiteScale
                    val one = 1.0 / (1.0 + midPow)
                    v / one
                }
                // 高光硬裁
                if (highlightKnee < 1f && y > highlightKnee) {
                    y = highlightKnee + (y - highlightKnee) * highlightSlope
                }
                lut[i] = (y * 255.0).roundToInt().coerceIn(0, 255)
            }
        }
        return luts
    }

    /**
     * 柔和肩部曲线（aub DisposableFilter 的 filmCurve，参数是公开的摄影数值）：
     * 中段轻微 S（0.22 混合），0.70 以上指数肩部，输入超过 1（闪光灯打爆的脸）
     * 也只刚好到白。输入 0..1（超过 1 的在调用方先 clamp 到 255 查表）。
     */
    private fun filmCurveValue(t: Double): Double {
        var v = t.coerceIn(0.0, 1.0)
        val s = v
        val ss = s * s * (3.0 - 2.0 * s)
        v += 0.22 * (ss - s)
        val knee = 0.70
        val vMax = 1.3
        val k = 1.25
        if (v > knee) {
            val range = 1.0 - knee
            val norm = 1.0 - Math.exp(-k * (vMax - knee) / range)
            v = knee + range * (1.0 - Math.exp(-k * (v - knee) / range)) / norm
        }
        return v
    }
}
