package com.lin.filmcam.film

import app.grapheneos.camera.R

/**
 * 内置的 14 台胶片机（2026-11-27 晚，lin 让把之前给的 12 台全部加进来；
 * 2026-11-28 上午又加了 LEICA / HASSELBLAD 两台品牌影调）。
 *
 * 原来的 5 台（K2000 / C35 / D88 / F1 / B400）已删除；现在的 12 台是 lin
 * 2026-11-27 18:07 给的 12 款 DAZZ 相机（docs/CAMERAS-12.md）：
 * FXN R、FQS R、CCD R、GRD R、D FunS、DQS、S 67、Classic U、NT16、CPM35、
 * Inst C、KV88。先上了 FXN R / CCD R / GRD R（2026-11-27 21:35），
 * 其余 9 台这次按真实影调补齐。
 *
 * 真实影调的依据（2026-11-27 晚做的专项调研，见
 * research_notes/dazz-9-cameras-real-tone-20261127-1437/report.md）：
 * 每台的影调按 DAZZ 用户指南/测评 + 它模拟的真实胶片/相机的公开色彩特性
 * 定，不抄 DAZZ 的任何代码或 LUT。关键区分点是交叉色调的方向，不是整体
 * 冷暖：FQS/Superia = 青绿暗部 + 暖高光；Kodak Gold = 暖金高光 + 绿青暗部；
 * NT16 = 深蓝暗部 + 炽橙高光；CPM35/Portra = 通体暖黄、暖灰浮黑（无青暗部）；
 * D FunS 与 DQS 同为一次性，前者艳、后者平褪；S 67 与 CPM35 同为暖黄，
 * 前者浓、后者淡柔。DAZZ 没有公开数值参数，这里是按描述转成的算法参数
 * 起点——真机实拍后按台微调。
 *
 * CCD R 的基底 = 已按 lin 实拍调校过的 CCD 配方（knee 0.88 / slope 1.5 /
 * 对比 1.15 / 颗粒 0.03 / 暗角 0.30，见 docs/V1.2.md 实拍调校记录）
 * + 闪光灯 + 肤色稍柔；不是调校前的旧值。
 *
 * 参数调校参考（只借鉴参数和结构，**没有复制任何参考项目的代码**；
 * 配方数值是公开的摄影知识级数值，实现全部是本项目新写的 Kotlin）：
 * - 523co/aub-camera：2000s 数码 = 冷白平衡 + 高光硬裁 + 紫边 + 斑驳噪点 +
 *   强锐化；35mm 一次性 = 柔和肩部 + 褪色黑场 + 成团颗粒 + 红橙光晕 + 漏光；
 *   闪光 = 一次性配方 + 径向闪光衰减；
 * - Delectible/Darkroom：逐通道曲线（交叉色调）、抬升黑场、柔和高光肩；
 * - Nielk74/ricoh-gr3-android：物理颗粒（暗部更粗）、光晕双瓣。
 *
 * 颗粒全部是 v1.2 的平滑值噪声（格点哈希 + smoothstep 插值），两档混合
 * （细一档 + 2.3 倍粗一档），cell 约 2px，成团不刺眼。
 *
 * 2026-11-28 新增 LEICA / HASSELBLAD（lin：再加两款影调，图标用品牌图标卡通化）：
 * 影调依据专项调研 research_notes/leica-hasselblad-tone-data-20261128-0118/report.md
 * （徕卡 = 性格派：浓/饱和/高反差/深黑/品红倾向/暖高光冷阴影；哈苏 HNCS =
 * 准确派：中性/克制/阴影开阔/肤色逼真）。两台都是参数化档案、无 LUT——
 * 官方不公开数值曲线，开源 LUT 来源未注明。图标是简化的通用标记
 * （红圆盘 / 方框 H），不是品牌标志原样复刻（图片生成被内容检查拦下后改的方案）。
 *
 * 注意：这些参数是起点——在真机上拍几张、看效果再微调。
 * 新相机 = 在这里加一个 FilmProfile（或以后从 .cube 文件导入），
 * 不用改 FilmProcessor 和 UI 代码；选择器卡片会自动多一张。
 */
object FilmLooks {

    /** FXN R：富士暖调胶片（小红书顶流）。NC 经典负片，高光暖、暗部微冷。 */
    val FXN_R = FilmProfile(
        id = "fxnr",
        displayName = "FXN R",
        cameraCode = "FXN R",
        cameraTone = "富士暖调",
        description = "富士暖调胶片：NC 经典负片，高光暖、暗部微冷",
        cartoonResId = R.drawable.camera_fxnr,
        lutAsset = "luts/fxnr.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // 基底 C35（彩色负片）再加暖
        wbGains = floatArrayOf(1.03f, 1.0f, 0.95f),
        saturation = 1.10f,
        warmth = 0.15f,
        contrast = 0.98f,
        brightness = 0.01f,
        curveGamma = floatArrayOf(1.00f, 1.00f, 0.96f),
        curveMid = floatArrayOf(0.54f, 0.50f, 0.46f),
        blackLift = 0.04f,
        whiteScale = 0.98f,
        filmShoulder = true,
        grainStrength = 0.7f,
        grainCell = 2f,
        grainAmp = 0.05f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.014f,
        vignetteStrength = 0.30f,
        halationStrength = 0.25f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFB36B.toInt(),
        previewTintAlpha = 0.07f,
        previewVignetteAlpha = 0.30f,
        previewGrainAlpha = 0.40f,
    )

    /** CCD R：Y2K 冷白 CCD 闪光灯人像。闪光灯照亮主体，肤色稍柔。 */
    val CCD_R = FilmProfile(
        id = "ccdr",
        displayName = "CCD R",
        cameraCode = "CCD R",
        cameraTone = "Y2K闪光",
        description = "Y2K 冷白 CCD 闪光灯人像：闪光灯照亮主体，肤色稍柔",
        cartoonResId = R.drawable.camera_ccdr,
        // 基底 = 已调校的 CCD 配方（实拍调校值）+ 闪光
        wbGains = floatArrayOf(0.965f, 1.0f, 1.07f),
        saturation = 1.22f,
        warmth = 0f,
        contrast = 1.15f, // 实拍调校 2026-11-27：1.10 → 1.15
        brightness = 0f,
        curveGamma = floatArrayOf(1.15f, 1.12f, 1.18f),
        curveMid = floatArrayOf(0.46f, 0.46f, 0.46f), // 实拍调校：0.48 → 0.46
        blackLift = 0.0f,
        whiteScale = 1.0f,
        redHot = 0.08f,
        highlightKnee = 0.88f, // 实拍调校：0.86 → 0.88
        highlightSlope = 1.5f, // 实拍调校：1.9 → 1.5
        flash = true, // 径向闪光衰减（中心增益 2.0 → 边缘 0.28）
        soften = true,
        sharpenAmount = 0.95f,
        fringeStrength = 1.0f,
        grainStrength = 1.0f,
        grainCell = 2f,
        grainAmp = 0.03f, // 实拍调校：0.02 → 0.03
        grainWeight = GrainWeight.SHADOW,
        grainChroma = 0.055f,
        vignetteStrength = 0.30f, // 实拍调校：0.22 → 0.30
        halationStrength = 0f,
        halationWarmth = 0.3f,
        lightLeakStrength = 0f,
        previewTint = 0xFF6E8FC4.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.22f,
        previewGrainAlpha = 0.35f, // 实拍调校：0.30 → 0.35
    )

    /** GRD R：理光蓝绿色调，静物风景。冷调，绿暗部。 */
    val GRD_R = FilmProfile(
        id = "grdr",
        displayName = "GRD R",
        cameraCode = "GRD R",
        cameraTone = "理光蓝绿",
        description = "理光蓝绿色调：冷调，绿暗部，静物风景",
        cartoonResId = R.drawable.camera_grdr,
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        wbGains = floatArrayOf(0.97f, 1.02f, 1.05f),
        saturation = 1.05f,
        warmth = 0f,
        contrast = 1.08f,
        brightness = 0f,
        curveGamma = floatArrayOf(1.06f, 0.98f, 1.00f),
        curveMid = floatArrayOf(0.48f, 0.52f, 0.50f),
        blackLift = 0.02f,
        whiteScale = 0.98f,
        grainStrength = 0.8f,
        grainCell = 2f,
        grainAmp = 0.045f,
        grainWeight = GrainWeight.MIDTONE,
        vignetteStrength = 0.30f,
        halationStrength = 0.15f,
        halationWarmth = 0.3f,
        lightLeakStrength = 0f,
        previewTint = 0xFF7FB8A8.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.30f,
        previewGrainAlpha = 0.35f,
    )

    /** FQS R：晴天外景胶片（富士 Superia）。青绿暗部 + 暖高光，绿蓝最艳。 */
    val FQS_R = FilmProfile(
        id = "fqsr",
        displayName = "FQS R",
        cameraCode = "FQS R",
        cameraTone = "晴天外景",
        description = "晴天外景胶片：富士 Superia，青绿暗部 + 暖高光",
        cartoonResId = R.drawable.camera_fqsr,
        lutAsset = "luts/fqsr.cube", // spektrafilm 烤出：Superia X-Tra 400 + Fuji Crystal Archive Type II 印纸，stops_above_midgray=3.0，CC BY-SA 4.0（1.9.1 替换了 t3mujinpack 手调预设）
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // Superia：整体偏冷，绿蓝最强；暗部青绿、高光暖（交叉色调）
        wbGains = floatArrayOf(0.98f, 1.0f, 1.05f),
        saturation = 1.15f,
        warmth = 0f,
        contrast = 1.05f,
        brightness = 0.02f,
        curveGamma = floatArrayOf(1.02f, 1.00f, 1.00f),
        curveMid = floatArrayOf(0.54f, 0.46f, 0.46f),
        blackLift = 0.02f,
        whiteScale = 0.98f,
        highlightKnee = 0.90f,
        highlightSlope = 1.3f,
        grainStrength = 0.7f,
        grainCell = 2f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.20f,
        halationStrength = 0.20f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFF9FC4E8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.35f,
    )

    /** D FunS：高饱和柯达一次性（Kodak Gold）。暖金高光 + 绿青暗部，颗粒重。 */
    val D_FUNS = FilmProfile(
        id = "dfuns",
        displayName = "D FunS",
        cameraCode = "D FunS",
        cameraTone = "柯达高饱和",
        description = "高饱和柯达一次性：暖金高光 + 绿青暗部，颗粒重",
        cartoonResId = R.drawable.camera_dfuns,
        lutAsset = "luts/dfuns.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // Kodak Gold：暖黄红高饱和，黑场浮（不压黑），暗部绿青；ISO 800 颗粒成团
        wbGains = floatArrayOf(1.04f, 1.0f, 0.94f),
        saturation = 1.18f,
        warmth = 0.15f,
        contrast = 1.02f,
        brightness = 0.02f,
        filmGrade = true,
        filmShoulder = true,
        fadedBlack = floatArrayOf(0.04f, 0.045f, 0.045f),
        grainStrength = 0.9f,
        grainCell = 2.5f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.019f,
        vignetteStrength = 0.42f,
        halationStrength = 0.40f,
        halationWarmth = 0.85f,
        lightLeakStrength = 0.5f,
        cornerSoften = 1.0f,
        chromaticAberration = 0.006f,
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.10f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.50f,
    )

    /** DQS：平价一次性（Agfa Vista）。比 D FunS 更平更褪，黑场浮得更高，红还艳。 */
    val DQS = FilmProfile(
        id = "dqs",
        displayName = "DQS",
        cameraCode = "DQS",
        cameraTone = "平价一次性",
        description = "平价一次性：比 D FunS 更平更褪，黑场浮，红还艳",
        cartoonResId = R.drawable.camera_dqs,
        lutAsset = "luts/dqs.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // DAZZ 里 DQS 是“平褪版”：饱和度明显低于 D FunS，黑场浮更高、锐度更差；
        // 但 Vista 本身红很艳，所以红通道单独保一点（redHot）
        wbGains = floatArrayOf(1.02f, 1.0f, 0.96f),
        saturation = 0.95f,
        warmth = 0.05f,
        contrast = 0.92f,
        brightness = 0.02f,
        filmGrade = true,
        filmShoulder = true,
        fadedBlack = floatArrayOf(0.06f, 0.06f, 0.06f),
        redHot = 0.05f,
        grainStrength = 0.9f,
        grainCell = 2.5f,
        grainAmp = 0.06f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.02f,
        vignetteStrength = 0.45f,
        halationStrength = 0.30f,
        halationWarmth = 0.85f,
        lightLeakStrength = 0.5f,
        cornerSoften = 1.0f,
        chromaticAberration = 0.008f,
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.08f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.50f,
    )

    /** S 67：美食复古黄调（Pentax 67 中画幅）。暖黄 + 粉调高光，细颗粒。 */
    val S_67 = FilmProfile(
        id = "s67",
        displayName = "S 67",
        cameraCode = "S 67",
        cameraTone = "美食黄调",
        description = "美食复古黄调：暖黄 + 粉调高光，细颗粒，中画幅",
        cartoonResId = R.drawable.camera_s67,
        lutAsset = "luts/s67.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // 中画幅 120 底：颗粒细而平滑，暗部暖灰不发青；高光带一点粉调
        wbGains = floatArrayOf(1.06f, 1.0f, 0.92f),
        saturation = 1.12f,
        warmth = 0.20f,
        contrast = 0.95f,
        brightness = 0.01f,
        curveGamma = floatArrayOf(1.00f, 1.00f, 0.96f),
        curveMid = floatArrayOf(0.52f, 0.50f, 0.50f),
        blackLift = 0.05f,
        filmShoulder = true,
        grainStrength = 0.7f,
        grainCell = 2f,
        grainAmp = 0.05f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.15f,
        halationStrength = 0.30f,
        halationWarmth = 0.8f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFC46B.toInt(),
        previewTintAlpha = 0.08f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.40f,
    )

    /** Classic U：日落夜景重颗粒。金棕暖调，12 台里颗粒最重，光晕柔光。 */
    val CLASSIC_U = FilmProfile(
        id = "classicu",
        displayName = "Classic U",
        cameraCode = "Classic U",
        cameraTone = "日落夜景",
        description = "日落夜景：金棕暖调，颗粒最重，光晕柔光",
        cartoonResId = R.drawable.camera_classicu,
        lutAsset = "luts/classicu.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // 日落光本身就是金橙：暖调拉满，冷色天空压暗；颗粒 12 台最重，暗部尤其明显
        wbGains = floatArrayOf(1.06f, 1.0f, 0.90f),
        saturation = 1.15f,
        warmth = 0.25f,
        contrast = 1.12f,
        brightness = -0.02f,
        curveGamma = floatArrayOf(1.08f, 1.05f, 1.10f),
        curveMid = floatArrayOf(0.50f, 0.50f, 0.50f),
        blackLift = 0.02f,
        whiteScale = 0.98f,
        grainStrength = 1.0f,
        grainCell = 2.5f,
        grainAmp = 0.08f,
        grainWeight = GrainWeight.SHADOW,
        grainChroma = 0.02f,
        vignetteStrength = 0.50f,
        halationStrength = 0.50f,
        halationWarmth = 0.9f,
        lightLeakStrength = 0.3f,
        previewTint = 0xFFFF9A5C.toInt(),
        previewTintAlpha = 0.09f,
        previewVignetteAlpha = 0.45f,
        previewGrainAlpha = 0.55f,
    )

    /** NT16：冷暖大对比蓝调时刻。深蓝暗部 + 炽橙高光，高反差，颗粒轻。 */
    val NT16 = FilmProfile(
        id = "nt16",
        displayName = "NT16",
        cameraCode = "NT16",
        cameraTone = "蓝调时刻",
        description = "蓝调时刻：深蓝暗部 + 炽橙高光，冷暖大对比",
        cartoonResId = R.drawable.camera_nt16,
        lutAsset = "luts/nt16.cube", // spektrafilm 烤出：Vision3 500T（CineStill 800T 同款乳剂）+ Kodak 2383 电影印片，CC BY-SA 4.0
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // 蓝调时刻：整体冷，但暖高光必须留住（中和掉就没了）；颗粒是 12 台里最轻的
        wbGains = floatArrayOf(0.96f, 1.0f, 1.08f),
        saturation = 1.10f,
        warmth = 0f,
        contrast = 1.10f,
        brightness = 0f,
        curveGamma = floatArrayOf(1.08f, 1.00f, 0.94f),
        curveMid = floatArrayOf(0.54f, 0.50f, 0.46f),
        blackLift = 0.03f,
        whiteScale = 1.0f,
        grainStrength = 0.7f,
        grainCell = 2f,
        grainAmp = 0.05f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.40f,
        halationStrength = 0.35f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFF6E8FD8.toInt(),
        previewTintAlpha = 0.07f,
        previewVignetteAlpha = 0.40f,
        previewGrainAlpha = 0.40f,
    )

    /** CPM35：室内暖黄氛围感（Portra）。暖黄粉彩，低反差，黑场浮，最柔。 */
    val CPM35 = FilmProfile(
        id = "cpm35",
        displayName = "CPM35",
        cameraCode = "CPM35",
        cameraTone = "室内暖黄",
        description = "室内暖黄氛围：暖黄粉彩，低反差，黑场浮，最柔",
        cartoonResId = R.drawable.camera_cpm35,
        lutAsset = "luts/cpm35.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // Portra：通体暖黄不交叉，饱和度略降、反差低、黑场浮；肤色是 12 台里最好看的
        wbGains = floatArrayOf(1.07f, 1.0f, 0.90f),
        saturation = 1.02f,
        warmth = 0.22f,
        contrast = 0.92f,
        brightness = 0.03f,
        curveGamma = floatArrayOf(1.00f, 1.00f, 0.96f),
        curveMid = floatArrayOf(0.52f, 0.50f, 0.50f),
        blackLift = 0.06f,
        filmShoulder = true,
        grainStrength = 0.6f,
        grainCell = 2f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.20f,
        halationStrength = 0.20f,
        halationWarmth = 0.85f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.09f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.40f,
    )

    /** Inst C：拍立得柔光人像。低反差，奶油黑场，柔焦代颗粒。 */
    val INST_C = FilmProfile(
        id = "instc",
        displayName = "Inst C",
        cameraCode = "Inst C",
        cameraTone = "拍立得",
        description = "拍立得柔光人像：低反差，奶油黑场，柔焦代颗粒",
        cartoonResId = R.drawable.camera_instc,
        sharpenAmount = 0.6f, // 轻微锐化：收尾 USM，提清晰度
        // Instax 是染料扩散不是银盐颗粒：颗粒几乎不要，靠柔焦 + 低反差 + 奶油黑场；
        // 整体微冷，肤色保暖；白边框是展示功能，不在影调里
        // 2026-11-28（1.9.2）：压暗修正——旧版色调矩阵 +29（全场唯一正向提亮）+
        // 黑场抬升 0.08（全场最高），叠加曲线的中灰提亮后人脸 0.65 会被推到 0.83
        // 以上，过了光晕阈值 0.82，人脸糊白。改后色调矩阵 +5，黑场 0.04，光晕 0.22。
        wbGains = floatArrayOf(1.00f, 1.0f, 1.03f),
        saturation = 0.95f,
        warmth = 0f,
        contrast = 0.92f,
        brightness = -0.02f,
        curveGamma = floatArrayOf(1.00f, 1.00f, 1.00f),
        curveMid = floatArrayOf(0.52f, 0.50f, 0.48f),
        blackLift = 0.04f,
        whiteScale = 0.96f,
        soften = true,
        grainStrength = 0.3f,
        grainCell = 2f,
        grainAmp = 0.02f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0f,
        vignetteStrength = 0.25f,
        halationStrength = 0.22f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFE8C8.toInt(),
        previewTintAlpha = 0.08f,
        previewVignetteAlpha = 0.25f,
        previewGrainAlpha = 0.35f,
    )

    /** KV88：日系静谧清冷感。绿冷低饱和，细颗粒，清晰（不柔焦、不光晕）。 */
    val KV88 = FilmProfile(
        id = "kv88",
        displayName = "KV88",
        cameraCode = "KV88",
        cameraTone = "日系清冷",
        description = "日系静谧清冷：绿冷低饱和，细颗粒，清晰",
        cartoonResId = R.drawable.camera_kv88,
        lutAsset = "luts/kv88.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        // 日系清冷：绿冷通体，饱和度压低，高光要保住（强光户外不爆）；清晰不柔焦
        wbGains = floatArrayOf(0.97f, 1.0f, 1.06f),
        saturation = 0.92f,
        warmth = 0f,
        contrast = 0.90f,
        brightness = 0.02f,
        curveGamma = floatArrayOf(1.04f, 1.00f, 0.98f),
        curveMid = floatArrayOf(0.50f, 0.50f, 0.50f),
        blackLift = 0.05f,
        filmShoulder = true,
        grainStrength = 0.6f,
        grainCell = 2f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.15f,
        halationStrength = 0f,
        lightLeakStrength = 0f,
        previewTint = 0xFF9FC4D8.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.28f,
        previewGrainAlpha = 0.35f,
    )

    /** LEICA：徕卡德味（现代 M11/Q3/SL3）。浓、饱和、高反差，深黑场，暖高光冷阴影。
     *  参数依据 2026-11-28 的徕卡/哈苏影调专项调研
     *  （research_notes/leica-hasselblad-tone-data-20261128-0118/report.md §3a）：
     *  白平衡 1.03/1.00/1.02 是 M11 一代的品红倾向；亮度 -0.06 是徕卡保高光、
     *  整体偏暗半档的性格；高光膝点 0.80 + 斜率 0.55 是柔和肩部；红艳 0.05
     *  是 Classic Look 的暖红；微反差用稍强的锐化 0.65 暗示；光晕 0.20 是
     *  “徕卡柔光” 的轻提示。交叉色调走逐通道曲线：R 陡峭（暗部沉）+ B 平缓
     *  （暗部冷），R 中点低（高光暖）+ B 中点高（高光少蓝）。
     *  注意：这些是按文字描述翻译的参考值，不是官方实测数据，实拍后微调。
     *  无 LUT——官方 Leica Look 不公开 LUT，开源的 LookLite/V-Log-Alchemy
     *  LUT 来源未注明，本版只用参数化管线。 */
    val LEICA = FilmProfile(
        id = "leica",
        displayName = "LEICA",
        cameraCode = "LEICA",
        cameraTone = "德味浓郁",
        description = "徕卡德味：浓、饱和、高反差，深黑场，暖高光冷阴影",
        cartoonResId = R.drawable.camera_leica,
        sharpenAmount = 0.65f, // 微反差：比常规 0.5 稍强，暗示镜头的立体感
        wbGains = floatArrayOf(1.03f, 1.0f, 1.02f), // 品红倾向：R+B 高于 G
        saturation = 1.08f,
        warmth = 0.08f,
        contrast = 1.12f,
        brightness = -0.06f, // 整体偏暗半档，保高光
        curveGamma = floatArrayOf(1.08f, 1.02f, 0.96f), // R 陡（暗部沉）/ B 平（暗部冷）
        curveMid = floatArrayOf(0.48f, 0.50f, 0.52f), // R 亮（高光暖）/ B 暗（高光少蓝）
        blackLift = 0.0f, // 深黑场，不抬
        whiteScale = 0.98f,
        redHot = 0.05f, // 暖红冲
        highlightKnee = 0.80f, // 柔和肩部
        highlightSlope = 0.55f,
        grainStrength = 0.5f,
        grainCell = 2f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.15f,
        halationStrength = 0.20f, // 轻柔光，暗示“徕卡柔光”
        halationWarmth = 0.7f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFF9A7A.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.15f,
        previewGrainAlpha = 0.35f,
    )

    /** HASSELBLAD：哈苏自然色彩 HNCS。中性准确，饱和克制，阴影开阔，肤色逼真。
     *  参数依据同一份调研（report.md §3b）：HNCS 是“准确第一”的色彩管理，
     *  不是风格预设——白平衡 1.00/1.00/1.00、无分调、无光晕、颗粒极细、
     *  暗角保留一点自然的（Phocus 只补 +8.1 L*，不像 Lightroom 那样抹平）。
     *  结构说明：HNCS 是跟白平衡走的渲染流程（ illuminant 矩阵 → 色度 LUT →
     *  胶片曲线），单个静态 LUT 无法完整复现；本版是日光平衡下的参数化近似，
     *  标为“日光近似”。无 LUT——同徕卡，开源 HNCS LUT 来源未注明，不直接用。 */
    val HASSELBLAD = FilmProfile(
        id = "hasselblad",
        displayName = "HASSELBLAD",
        cameraCode = "HASSELBLAD",
        cameraTone = "自然真实",
        description = "哈苏自然色彩：中性准确，饱和克制，阴影开阔，肤色逼真",
        cartoonResId = R.drawable.camera_hasselblad,
        sharpenAmount = 0.5f, // 轻微锐化：收尾 USM，提清晰度
        wbGains = floatArrayOf(1.0f, 1.0f, 1.0f), // 中性准确
        saturation = 0.98f, // 克制
        warmth = 0f,
        contrast = 1.03f, // 适中，层次靠平滑过渡不是硬 S 曲线
        brightness = 0f,
        curveGamma = floatArrayOf(1.00f, 1.00f, 1.00f), // 无分调
        curveMid = floatArrayOf(0.50f, 0.50f, 0.50f),
        blackLift = 0.01f, // 阴影开阔，留细节
        whiteScale = 1.0f,
        highlightKnee = 0.88f, // 极柔和的高光肩
        highlightSlope = 0.7f,
        grainStrength = 0.3f, // 颗粒极细（中画幅干净）
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.005f,
        vignetteStrength = 0.25f, // 保留一点自然暗角，不抹平
        halationStrength = 0f, // 无柔光，干净的光学成像
        lightLeakStrength = 0f,
        previewTint = 0xFFE8E8E8.toInt(),
        previewTintAlpha = 0.03f,
        previewVignetteAlpha = 0.25f,
        previewGrainAlpha = 0.30f,
    )

    /** 顺序 = 底部选择器的顺序：FXN R、FQS R、CCD R、GRD R、D FunS、DQS、S 67、Classic U、NT16、CPM35、Inst C、KV88、LEICA、HASSELBLAD。 */
    val ALL: List<FilmProfile> = listOf(
        FXN_R, FQS_R, CCD_R, GRD_R, D_FUNS, DQS, S_67, CLASSIC_U, NT16, CPM35, INST_C, KV88, LEICA, HASSELBLAD,
    )

    fun byId(id: String?): FilmProfile = ALL.firstOrNull { it.id == id } ?: ALL.first()
}
