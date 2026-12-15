package com.lin.filmcam.film

import app.grapheneos.camera.R

/**
 * 镜头滤镜（2026-12-11）：叠在任何画面上的镜头效果，不是胶片。
 *
 * 和胶片的区别：胶片是整套影调（LUT/曲线/颗粒），镜头只做光学层面的
 * 一件事（扩散/星光），修饰的是任何一部相机拍出的画面。第一版一次
 * 只开一个镜头：选新的就替换掉旧的，不叠加（以后再说）。
 *
 * 结构：新镜头 = 在 [Lenses.ALL] 里加一个 [LensDef]（id + 中文名 +
 * 种类 + 档位表），不用改选择器、持久化、配方、预览、保存的结构。
 * 档位表第一项永远是“关”（[LensLevel.params] 为 null）。
 *
 * 黑柔算法（资料：黑柔滤镜资料 §06；Tiffen 对比图 01/04/05 的 ΔY 实测校准，
 * 见 ~/workspace/lens-show/ 下的校准记录）：
 *   亮度 Y（Rec.709）→ 高光能量 E = smoothstep(threshold, threshold+knee, Y) * RGB
 *   → 降采样到 1/8（块内遮罩取最大值，细亮线不断）→ 3 个尺度可分离
 *   box 模糊（近似高斯）按权重合成 → 峰值归一化（÷ 帧内最大值，
 *   PhotonCamera HighlightDiffusion 的做法；不做的话小光源的晕会被
 *   模糊稀释掉 10 倍）→ 双线性升采样 → Screen 混合叠回。
 *   再加一段影调 LUT（toneLift）：暗部微抬、高光微压——实测 Tiffen
 *   右半的 ΔY 就是这个形状（暗部 +0.01~0.05、高光 −0.06~−0.12，
 *   零点在 Y≈0.15–0.3）；§06 表里的“黑位 +2–4、对比 −5%、高光 −4%”
 *   按字面实现会错（绕中灰压平会把深黑抬 +0.04，而实测深黑基本不动），
 *   所以黑位/对比/高光三项改成这段 LUT。
 *   底子是 PhotonCamera 的 HighlightDiffusion（Apache-2.0，本地副本
 *   ~/workspace/research/PhotonCamera/）：高光遮罩、分离高斯模糊、
 *   峰值归一化的思路；GLSL 代码是按 §06 伪代码新写的，没有抄
 *   PhotonCamera 的 shader 文本（那是 Snapseed Bloom/Halation 的逆向，
 *   不是黑柔）；CPU 实现同理。
 * 红线：spektrafilm C++（cpp/spektrafilm/、fotufilm/DiffusionFilter.cpp）、
 * ComfyUI-Spektrafilm 都是 GPL，代码一行都不能进；ProMist-5K 数据集
 * 授权未核实，不能用。算法思路（线性空间多层高斯模糊、黑颗粒吸收致
 * 抬暗部）可以借。
 *
 * 白柔（2026-12-11 定，第四阶段）：和黑柔共用扩散 stage，只换参数——
 * 白色颗粒、整张雾感更重、对比度掉得更多、没有黑颗粒的吸光（所以不
 * 做“吸收致抬暗部”，改成均匀雾 veil + 更强的 bloom）。
 * 星光（第四阶段）：不走扩散，复用高光遮罩 + 模糊管线，把全方向高斯
 * 模糊改成沿直线的条纹模糊——横 + 竖 = 4 角星，再加两条对角线 = 8 角星。
 */
enum class LensKind {
    /** 扩散类：黑柔 / 白柔（高光能量 → 多尺度模糊 → Screen）。 */
    DIFFUSION,
    /** 星光类：高光遮罩 → 方向条纹模糊 → 叠回（第四阶段）。 */
    STARBURST,
}

/**
 * 星光类镜头的一个档位的全部参数（Kenko R-CROSS 参考图 13 校准）。
 */
data class StarburstParams(
    /** 星芒强度（Screen 混合时 streak 的倍率）。 */
    val strength: Float,
    /** 阈值（显示域亮度 0–1）：只有高于它的亮点才出星芒。 */
    val threshold: Float,
    /** 软拐点宽度（smoothstep 的第二边 = threshold + knee）。 */
    val knee: Float,
    /**
     * 星芒长度 λ（全分辨率等效 px，约 4000px 宽的图为基准；实现时按
     * 实际宽缩放）：沿星芒方向亮度衰到 1/e 的距离。弱 / 中 / 强 =
     * 150 / 300 / 500（Kenko R-CROSS 参考图 13 校准 + 霓虹街景实测：
     * 强度再大，满街亮点的星芒带会横贯人脸、整幅洗白；星芒近光处亮、
     * 远处渐淡）。
     */
    val streakLength: Float,
) : LensParams

/**
 * 扩散类镜头的一个档位的全部参数（§06 参数表为起点，Tiffen 对比图
 * 01/04/05 的 ΔY 实测校准后定稿；σ 以约 4000px 宽的图为基准，实现
 * 时按实际宽缩放——预览按取景宽，保存按 1/8 分辨率 ÷8）。
 */
data class DiffusionParams(
    /** 晕染强度（Screen 混合时峰值归一化后 B 的倍率）。 */
    val strength: Float,
    /** 阈值（显示域亮度 0–1）：高于它才参与晕染。1/2 档降到 0.50，
     * 让皮肤高光也参与晕染（实测人像中调的提亮就靠它）。 */
    val threshold: Float,
    /** 软拐点宽度（smoothstep 的第二边 = threshold + knee）。 */
    val knee: Float,
    /** 三尺度模糊 σ（全分辨率等效 px）：紧 / 中 / 宽。 */
    val sigma1: Float,
    val sigma2: Float,
    val sigma3: Float,
    /** 三尺度权重（紧 : 中 : 宽），和为 1。 */
    val weight1: Float,
    val weight2: Float,
    val weight3: Float,
    /**
     * 影调 LUT（6 点）：亮度 Y 在固定节点 [0, 0.02, 0.10, 0.30, 0.60, 1.0]
     * 上的加值（−1~1），线性插值后加到 R/G/B 三通道。形状是实测拟合：
     * 暗部微抬（Y≈0.1 处峰值）、中调回落、高光微压；Y=0 和 Y=0.02
     * 都是 0（最深的黑不动，这是 Tiffen 实测的要求）。
     */
    val toneLift: List<Float>,
    /**
     * 光源压暗（0–1）：亮像素本身被滤镜散射掉一部分光（实测：1/8 档亮点
     * −8%、1/2 档 −28%）；只压高于阈值的亮部，smoothstep(threshold, 1, Y)。
     * 只做乘法压暗，不叠加光晕——光晕由 bloom 负责。
     */
    val sourceDim: Float,
    /** 饱和度因子（<1 = 略降饱和；实测几乎不变，只留 2–4%）。 */
    val saturation: Float,
    /** 光晕暖度（仅晕染层的 R 增益；1.00 中性，1/2 档 1.02）。 */
    val warmth: Float,
    /** 微柔化（小半径模糊混入中间调/皮肤的比例；表中 5% / 10% / 15–20%）。 */
    val microSoften: Float,
    /** 锐化强度因子（黑柔开启时锐化调低；表中 ×0.8 / ×0.6–0.7 / ×0.5）。 */
    val sharpenFactor: Float,
    /**
     * 均匀雾 veil（0–1）：白柔用，整张均匀起雾（out += veil * (1 - out)）；
     * 黑柔为 0（黑柔的雾只收在高光周围，不雾满全幅）。
     */
    val veil: Float = 0f,
) : LensParams

/** 一个档位的参数（扩散类 / 星光类）。关 = params 为 null。 */
sealed interface LensParams

/** 一个档位：id + 显示标签 + 参数（关 = params 为 null）。 */
data class LensLevel(
    val id: String,
    val label: String,
    val params: LensParams?,
)

/** 一个镜头：id + 中文名 + 种类 + 档位表 + 首次选中时的默认档位。 */
data class LensDef(
    val id: String,
    val nameCn: String,
    val kind: LensKind,
    val levels: List<LensLevel>,
    /** 首次点这个镜头时默认给的档位 id（如黑柔默认 "quarter"）。 */
    val defaultLevelId: String,
    /**
     * 选择弹窗里显示的效果示意图（默认档的效果，点强度换档不用换图）。
     * 图是 640×480 JPEG（镜头算法自己在样张上跑出来的效果），放
     * drawable-nodpi，弹窗里 72×54dp 固定尺寸 + centerCrop 只缩小
     * 显示、不放大；以后加新镜头时在这里一起配一张。
     */
    @androidx.annotation.DrawableRes val thumbRes: Int,
) {
    fun levelById(levelId: String?): LensLevel? = levels.find { it.id == levelId }
    val offLevel: LensLevel get() = levels.first()
}

/** 当前选中的镜头（已解析成定义 + 档位 + 参数）；null = 关。 */
data class LensSelection(
    val def: LensDef,
    val level: LensLevel,
) {
    val params: LensParams? get() = level.params
    /** 按钮上显示的状态，如“黑柔 1/4”。 */
    val buttonLabel: String get() = "${def.nameCn} ${level.label}"
}

/** 镜头注册表。以后加新镜头 = 在这里加一个 LensDef，不用改别处。 */
object Lenses {
    private fun diffusion(
        strength: Float, threshold: Float, knee: Float,
        s1: Float, s2: Float, s3: Float,
        w1: Float, w2: Float, w3: Float,
        toneLift: List<Float>,
        saturationDrop: Float, warmth: Float, microSoften: Float,
        sharpenFactor: Float, sourceDim: Float, veil: Float = 0f,
    ) = DiffusionParams(
        strength = strength, threshold = threshold, knee = knee,
        sigma1 = s1, sigma2 = s2, sigma3 = s3,
        weight1 = w1, weight2 = w2, weight3 = w3,
        toneLift = toneLift,
        sourceDim = sourceDim,
        saturation = 1f - saturationDrop, warmth = warmth,
        microSoften = microSoften, sharpenFactor = sharpenFactor, veil = veil,
    )

    /** 黑柔 Black Pro-Mist（Tiffen 对比图 01/04/05/06 校准，见 black-mist-show）。 */
    val BLACK_MIST = LensDef(
        id = "black_mist",
        nameCn = "黑柔",
        kind = LensKind.DIFFUSION,
        levels = listOf(
            LensLevel("off", "关", null),
            LensLevel(
                "eighth", "1/8",
                diffusion(
                    strength = 0.45f, threshold = 0.75f, knee = 0.15f,
                    s1 = 8f, s2 = 25f, s3 = 50f, w1 = 0.55f, w2 = 0.30f, w3 = 0.15f,
                    toneLift = listOf(0f, 0f, 0.016f, -0.020f, -0.060f, -0.070f),
                    saturationDrop = 0.02f, warmth = 1.00f, microSoften = 0.05f,
                    sharpenFactor = 0.8f, sourceDim = 0.08f,
                ),
            ),
            LensLevel(
                "quarter", "1/4",
                diffusion(
                    strength = 0.55f, threshold = 0.70f, knee = 0.15f,
                    s1 = 12f, s2 = 30f, s3 = 70f, w1 = 0.55f, w2 = 0.30f, w3 = 0.15f,
                    toneLift = listOf(0f, 0f, 0.030f, 0.000f, -0.070f, -0.100f),
                    saturationDrop = 0.03f, warmth = 1.01f, microSoften = 0.10f,
                    sharpenFactor = 0.65f, sourceDim = 0.15f,
                ),
            ),
            LensLevel(
                "half", "1/2",
                diffusion(
                    strength = 0.70f, threshold = 0.58f, knee = 0.20f,
                    s1 = 20f, s2 = 60f, s3 = 120f, w1 = 0.45f, w2 = 0.35f, w3 = 0.20f,
                    toneLift = listOf(0f, 0f, 0.050f, 0.020f, -0.080f, -0.120f),
                    saturationDrop = 0.04f, warmth = 1.02f, microSoften = 0.175f,
                    sharpenFactor = 0.5f, sourceDim = 0.25f,
                ),
            ),
        ),
        defaultLevelId = "quarter",
        thumbRes = R.drawable.lens_thumb_black_mist,
    )

    /**
     * 白柔 White Pro-Mist（Tiffen 对比图 11/12 校准，见 black-mist-show）。
     * 和黑柔共用扩散 stage，只换参数：白色颗粒、没有黑颗粒的吸光，
     * 所以雾是均匀的 veil + 更强的 bloom；影调 LUT 的零点更低（Y≈0.13），
     * 暗部抬、高光压得更多，对比度掉得比同档黑柔多；暖度 1.00（中性）。
     * 档位同样是关 / 1/8 / 1/4 / 1/2，首次点默认 1/4。
     * 校准注：实验室 ΔY 上，白柔 1/4 的 5–30px 光晕带比模型强约 2 倍，
     * 全局 stdY 实测几乎不动而模型掉 ~0.04——视觉上仍是“更雾、对比更低”，
     * 先按这套参数出效果，真机看过再微调。
     */
    val WHITE_MIST = LensDef(
        id = "white_mist",
        nameCn = "白柔",
        kind = LensKind.DIFFUSION,
        levels = listOf(
            LensLevel("off", "关", null),
            LensLevel(
                "eighth", "1/8",
                diffusion(
                    strength = 0.80f, threshold = 0.75f, knee = 0.15f,
                    s1 = 12f, s2 = 40f, s3 = 90f, w1 = 0.40f, w2 = 0.30f, w3 = 0.30f,
                    toneLift = listOf(0f, 0.008f, 0.012f, -0.050f, -0.090f, -0.120f),
                    saturationDrop = 0.03f, warmth = 1.00f, microSoften = 0.05f,
                    sharpenFactor = 0.8f, sourceDim = 0.15f, veil = 0.005f,
                ),
            ),
            LensLevel(
                "quarter", "1/4",
                diffusion(
                    strength = 1.00f, threshold = 0.70f, knee = 0.15f,
                    s1 = 20f, s2 = 60f, s3 = 140f, w1 = 0.30f, w2 = 0.30f, w3 = 0.40f,
                    toneLift = listOf(0f, 0.012f, 0.015f, -0.080f, -0.160f, -0.200f),
                    saturationDrop = 0.04f, warmth = 1.00f, microSoften = 0.10f,
                    sharpenFactor = 0.65f, sourceDim = 0.20f, veil = 0.010f,
                ),
            ),
            LensLevel(
                "half", "1/2",
                diffusion(
                    strength = 1.20f, threshold = 0.58f, knee = 0.20f,
                    s1 = 30f, s2 = 90f, s3 = 200f, w1 = 0.25f, w2 = 0.30f, w3 = 0.45f,
                    toneLift = listOf(0f, 0.018f, 0.030f, -0.110f, -0.200f, -0.240f),
                    saturationDrop = 0.06f, warmth = 1.00f, microSoften = 0.175f,
                    sharpenFactor = 0.5f, sourceDim = 0.25f, veil = 0.020f,
                ),
            ),
        ),
        defaultLevelId = "quarter",
        thumbRes = R.drawable.lens_thumb_white_mist,
    )

    /**
     * 星光镜 Starburst（第四阶段，Kenko R-CROSS 参考图 13 校准）。
     * 做法：高光遮罩 → 高通（只留孤立亮点，大面积亮部如天空/皮肤
     * 不出星芒）→ 沿横/竖两个方向做指数衰减 max 扩散（条纹模糊）→
     * Screen 叠回。第一版只做 4 角星（横 + 竖），8 角以后再加。
     * 强度三档：弱 / 中 / 强（星芒长度 + 亮度一起变），首次点默认中。
     */
    val STARBURST = LensDef(
        id = "starburst",
        nameCn = "星光",
        kind = LensKind.STARBURST,
        levels = listOf(
            LensLevel("off", "关", null),
            LensLevel("weak", "弱", StarburstParams(0.30f, 0.75f, 0.15f, 150f)),
            LensLevel("medium", "中", StarburstParams(0.45f, 0.75f, 0.15f, 300f)),
            LensLevel("strong", "强", StarburstParams(0.65f, 0.75f, 0.15f, 500f)),
        ),
        defaultLevelId = "medium",
        thumbRes = R.drawable.lens_thumb_starburst,
    )

    val ALL: List<LensDef> = listOf(BLACK_MIST, WHITE_MIST, STARBURST)

    fun byId(id: String?): LensDef? = ALL.find { it.id == id }

    /**
     * 解析一组存下来的 (lensId, levelId)。返回 null = 关 / id 对不上 /
     * 档位对不上 / 档位是“关”。调用方把 null 当作“没有镜头”处理。
     */
    fun selection(lensId: String?, levelId: String?): LensSelection? {
        val def = byId(lensId) ?: return null
        val level = def.levelById(levelId) ?: return null
        if (level.params == null) return null
        return LensSelection(def, level)
    }
}
