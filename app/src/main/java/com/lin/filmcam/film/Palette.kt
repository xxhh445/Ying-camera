package com.lin.filmcam.film

import android.graphics.Color
import android.graphics.ColorMatrix

/**
 * 调色盘算法（v1.20.0 建，v1.21.0 加风格预设与底色暖度）。
 *
 * 复刻 iOS 摄影风格第二代的调色盘（Photographic Styles Gen 2）：
 * - 纵轴 = 色调（Tone）：往上更亮、影调更平；往下更暗、反差更大。
 * - 横轴 = 色彩（Color）：往左去饱和（到头是黑白）；往右色彩更深。
 * - 强度（Palette）：盘的效果打几折，0 = 盘完全不起作用。
 * - 底色暖度（Warmth）：每个风格自带的冷暖底色，不在盘上调，
 *   是风格本身的性格（冷调玫瑰偏冷、金色/琥珀偏暖）。苹果把暖度
 *   藏进风格里，盘的横轴只是饱和度，不是色温——这里照抄。
 *
 * 预览（PalettePreviewEffect）和成片（ImageSaver.applyPalette）用
 * 同一个 colorMatrix，所以拖盘所见即所得。
 */
object Palette {

    const val TONE_MIN = -100f
    const val TONE_MAX = 100f
    const val COLOR_MIN = -100f
    const val COLOR_MAX = 100f
    const val INTENSITY_MIN = 0f
    const val INTENSITY_MAX = 100f

    const val DEFAULT_TONE = 0f
    const val DEFAULT_COLOR = 0f
    const val DEFAULT_INTENSITY = 100f

    // ---- 风格预设 ----
    // 顺序照苹果的挑选器（左→右）：底色在左，标准在中，心情在右。
    // 名字照苹果的官方名（英文全对；中文是 SSPai 采访苹果工程师确认的
    // 底色名 + 各渠道通用的心情名，未逐一核对过苹果中国官网）。
    // v1.31.0 按 GSMArena 的模型改默认值：苹果不公布每个风格的色调/色彩
    // 数值，但 GSMArena（iPhone 16 Plus 评测）说心情风格三个参数都有
    // 预设值（Palette 恒为 100），底色风格只改 Palette、色调/色彩默认
    // 都是 0。之前那张表是按官方描述拟的起步值，其中金色 −61/100 是
    // Huxsterized 的一条用户配方（不是默认值），同一作者另一张照片的
    // 金色配方是 +49/100——同一个风格互相打架，证明那不是默认值。
    // 所以底色全部归 0/0，五个底色只靠底色暖度区分（我们拿暖度当
    // Palette 的代理——苹果的底色是肤色色相映射，不是全局色温增益，
    // 这里只是近似）。中性暖度 −10：苹果的中性会主动去黄/去暖，
    // 暖度 0 等于没动，会跟标准一模一样，所以给一点冷。
    // 心情的色调/色彩仍是拟的起步值（苹果不公布，GSMArena 只说有预设），
    // Palette 恒为 100。
    enum class Group { UNDERTONE, STANDARD, MOOD }

    data class Style(
        val id: String,
        val nameCn: String,
        val group: Group,
        /** 该风格的默认色调。 */
        val tone: Float,
        /** 该风格的默认色彩。 */
        val color: Float,
        /** 该风格的默认强度。 */
        val intensity: Float,
        /** 该风格的底色暖度（−100 偏冷 … +100 偏暖），盘上不调。 */
        val warmth: Float,
        /**
         * 该风格的盘面底色（v1.34.0）：苹果的盘每切一个风格底色就跟着变，
         * 每个风格的盘是它自己的色系（冷调玫瑰粉、金色金黄、黑白灰……）。
         * 苹果不公布每种底色的具体数值，这里按风格的色系各配一个，
         * 让切风格时盘面一眼就能看出变了。
         */
        val padColor: Int,
    )

    val STYLES: List<Style> = listOf(
        // ---- 底色（Undertones）：肤色底色，偏含蓄 ----
        Style("cool_rose", "冷调玫瑰色", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = -40f,
            padColor = Color.rgb(217, 108, 138)),
        Style("neutral", "中性", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = -10f,
            padColor = Color.rgb(176, 168, 160)),
        Style("rose_gold", "玫瑰金色", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = 25f,
            padColor = Color.rgb(226, 158, 138)),
        Style("gold", "金色", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = 50f,
            padColor = Color.rgb(232, 178, 74)),
        Style("amber", "琥珀色", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = 60f,
            padColor = Color.rgb(255, 138, 61)),
        // iOS 26 新增：提亮肤色、一点鲜艳
        Style("bright", "明亮", Group.UNDERTONE,
            tone = 0f, color = 0f, intensity = 100f, warmth = 10f,
            padColor = Color.rgb(255, 182, 110)),
        // ---- 标准（baseline）----
        Style("standard", "标准", Group.STANDARD,
            tone = 0f, color = 0f, intensity = 0f, warmth = 0f,
            padColor = Color.rgb(205, 170, 135)),
        // ---- 心情（Moods）：整张照片的氛围，更浓烈 ----
        Style("vibrant", "耀目", Group.MOOD,
            tone = 20f, color = 60f, intensity = 100f, warmth = 0f,
            padColor = Color.rgb(255, 110, 60)),
        Style("natural", "自然", Group.MOOD,
            tone = 0f, color = 10f, intensity = 100f, warmth = 0f,
            padColor = Color.rgb(222, 178, 130)),
        Style("luminous", "珠光", Group.MOOD,
            tone = 40f, color = 20f, intensity = 100f, warmth = 15f,
            padColor = Color.rgb(240, 205, 150)),
        Style("dramatic", "反差色", Group.MOOD,
            tone = -50f, color = 30f, intensity = 100f, warmth = 0f,
            padColor = Color.rgb(110, 90, 105)),
        Style("quiet", "安静", Group.MOOD,
            tone = -10f, color = -30f, intensity = 100f, warmth = 20f,
            padColor = Color.rgb(140, 150, 168)),
        Style("cozy", "温馨", Group.MOOD,
            tone = -10f, color = 40f, intensity = 100f, warmth = 40f,
            padColor = Color.rgb(210, 140, 88)),
        Style("ethereal", "空灵", Group.MOOD,
            tone = 30f, color = -20f, intensity = 100f, warmth = -30f,
            padColor = Color.rgb(180, 175, 210)),
        Style("muted_bw", "柔和黑白", Group.MOOD,
            tone = 0f, color = -100f, intensity = 100f, warmth = 0f,
            padColor = Color.rgb(150, 150, 150)),
        Style("stark_bw", "黑白对比", Group.MOOD,
            tone = -30f, color = -100f, intensity = 100f, warmth = 0f,
            padColor = Color.rgb(90, 90, 90)),
    )

    fun styleById(id: String): Style = STYLES.firstOrNull { it.id == id } ?: STYLES[6] // 标准

    /**
     * 调色盘 → ColorMatrix。顺序：色调（亮度+对比）→ 色彩（饱和度）→ 底色暖度（冷暖）。
     *
     * - 色调：亮度 t×0.002（±0.2），对比 1 − t×0.003（0.7…1.3），绕 0.5 转。
     * - 色彩：饱和度。往左去饱和（−100 → 0 真黑白）；往右加饱和，
     *   但上限收在 1.5（v1.25.0 之前是 2.0，拖到右下角整个画面会
     *   发绿：饱和拉满后暖色先顶到 255 被钳住，绿通道相对抬头，
     *   低色调的高反差再把这个偏色放大）。正向用 1 + c×0.005
     *   （+100 → 1.5），负向仍 1 + c×0.01（−100 → 0）。
     * - 暖度：R 增益 1 + w×0.0025，B 增益 1 − w×0.0025（±100 → ±25%）。
     * 三个量都先按强度/100 缩放再夹到范围里；强度 0 或色调色彩暖度
     * 全为 0 时返回单位矩阵（等于没动）。
     */
    fun colorMatrix(
        tone: Float,
        color: Float,
        intensity: Float,
        warmth: Float = 0f,
    ): ColorMatrix {
        val k = (intensity / 100f).coerceIn(0f, 1f)
        val t = (tone * k).coerceIn(TONE_MIN, TONE_MAX)
        val c = (color * k).coerceIn(COLOR_MIN, COLOR_MAX)
        val w = (warmth * k).coerceIn(-100f, 100f)
        val result = ColorMatrix()
        if (t == 0f && c == 0f && w == 0f) return result
        // 1. 色调：亮度 + 对比（绕 0.5）
        if (t != 0f) {
            val brightness = t * 0.002f
            val contrast = 1f - t * 0.003f
            val offset = (0.5f - 0.5f * contrast + brightness) * 255f
            val toneMatrix = ColorMatrix(floatArrayOf(
                contrast, 0f, 0f, 0f, offset,
                0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            ))
            result.postConcat(toneMatrix)
        }
        // 2. 色彩：饱和度（正向封顶 1.5，见上面注释）
        if (c != 0f) {
            val saturation = if (c > 0f) 1f + c * 0.005f else 1f + c * 0.01f
            val satMatrix = ColorMatrix()
            satMatrix.setSaturation(saturation)
            result.postConcat(satMatrix)
        }
        // 3. 底色暖度：R/B 增益（冷暖）
        if (w != 0f) {
            val rGain = 1f + w * 0.0025f
            val bGain = 1f - w * 0.0025f
            val warmMatrix = ColorMatrix(floatArrayOf(
                rGain, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, bGain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ))
            result.postConcat(warmMatrix)
        }
        return result
    }

    /** 盘是否起作用：强度 > 0 且色调/色彩/暖度至少一个不为 0。 */
    fun isActive(tone: Float, color: Float, intensity: Float, warmth: Float = 0f): Boolean =
        intensity > 0f && (tone != 0f || color != 0f || warmth != 0f)
}
