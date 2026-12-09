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
 * v1.17.0：成片强度按高分辨率收过一轮（豆包建议：预览和成片分开调，
 * 成片锐化/颗粒/晕影/暗角要更柔和）。颗粒强度、颗粒幅度、暗角、光晕
 * 统一 ×0.75，彩色颗粒（最像数码噪点）×0.6；颗粒 cell 不动，锐化
 * 1.15.0 已降过不再动。各台之间的相对强弱不变（S 67 仍是最浓的那台）。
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

    // ------------------------------------------------------------------
    // v1.57.0 新增三台（DAZZ 对照用，初始值按 DAZZ 的公开描述给的起点，
    // 等 lin 用 DAZZ 同场景实拍对比后再逐台调——不要把这里当定稿）：
    // PAF R 明信片 / OFM R 清淡黄蓝 / 135 SR 电影感。
    // ------------------------------------------------------------------
    /** PAF R：明信片风（DAZZ 描述：晴天户外最佳，明亮均匀的光线，天空鲜艳，
     *  复古又清新，像经典明信片）。参数化档案，无 LUT。
     *  v1.58.0：按 lin 2026-11-30 发的 DAZZ 对照（键盘暗光场景）校准——
     *  暗角 0.35、整体压暗（亮度 -0.22、白场 0.92、暗部收紧），暖调。
     *  v1.59.0：第二轮对照（我们 1.58.0 实拍 vs DAZZ）——实拍暗部比 DAZZ
     *  暗（单帧底片无 HDR 提亮 + 1.58.0 压暗过头），改用高光拐点做高光滚降
     *  （knee 0.25 / slope 0.465：亮部大幅压暗，暗部基本不动），暗部回升。
     *  注意：DAZZ 那张偏暗有一半是它的曝光（暗光 + 没开闪光，拍立得定曝光），
     *  这里只烤了影调部分；白天再拍一对（DAZZ PAF vs 我们 PAF）可再对。
     *  v1.60.0：第三轮对照（我们 1.59.0 实拍 vs DAZZ）——lin 说 PAF
     *  “完全就是降低曝光的感觉没有质感”：1.59.0 把 DAZZ 暗光场景的暗全烤
     *  进了影调（亮度 -0.184、对比 0.60、白场 0.925、gamma 1.6 + knee
     *  0.25/0.465 把白场压到 0.46），整张又暗又平，暗部纯黑、中间调没层次。
     *  这轮把“暗”还给曝光、把“质感”还给影调：目标提亮到 DAZZ 的 1.5 倍
     *  （保留暖色相，亮度提回明信片水平），去掉高光拐点（白场回 0.93），
     *  中性曲线（neutralCurve，灰不偏色），对比 1.10、黑场抬升 0.04
     *  （暗部留细节）、白平衡 B 0.95（影子不再压蓝发红）。明信片本来就该
     *  是明亮鲜艳的，暗是那间屋子的事，不是 PAF 的影调。 */
    val PAF_R = FilmProfile(
        id = "pafr",
        displayName = "PAF R",
        cameraCode = "PAF R",
        cameraTone = "明信片",
        description = "明信片：晴天户外，明亮鲜艳，复古又清新",
        cartoonResId = R.drawable.camera_pafr,
        sharpenAmount = 0.3f,
        wbGains = floatArrayOf(0.970f, 0.970f, 0.950f),
        saturation = 1.000f,
        warmth = 0.043f,
        contrast = 1.100f,
        brightness = -0.080f,
        curveGamma = floatArrayOf(1.300f, 1.300f, 1.300f),
        curveMid = floatArrayOf(0.649f, 0.649f, 0.649f),
        blackLift = 0.040f,
        whiteScale = 0.960f,
        neutralCurve = true,
        grainStrength = 0.5f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.35f,
        halationStrength = 0.10f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFB36B.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.30f,
    )

    /** OFM R：富士 CC × 理光 GR（DAZZ 描述：整体黄蓝色调，色彩过渡柔和，
     *  清淡、温柔、宁静，日常随拍、静物与街头）。参数化档案，无 LUT。
     *  v1.58.0：按 lin 2026-11-30 发的 DAZZ 对照（键盘暗光场景）校准——
     *  暗部压碎（亮度 -0.19、gamma 1.46、黑场 0.023）、高光保留、饱和 0.77
     *  （清淡）、暖调靠白平衡 B 压低 + 暖度（curveMid 三通道相同，避免
     *  中性灰偏绿）。
     *  v1.59.0：第二轮对照（我们 1.58.0 实拍 vs DAZZ）——把 1.58.0 的影调
     *  从实拍色块反推回底片再重拟合：中性曲线（neutralCurve，暗部不偏色），
     *  暖度 0.47 + 白平衡 B 0.90 给黄蓝分调，暗部压碎但高光保留。
     *  平台 11 对拟合（2026-12-03）：亮度 +0.22、饱和 -0.26、暖度 -0.24、
     *  对比 -0.2、暗部 +0.11、高光 -0.09（中位方向），已写进参数；
     *  旧 v1.64.2 值见 brightness 行注释。 */
    val OFM_R = FilmProfile(
        id = "ofmr",
        displayName = "OFM R",
        cameraCode = "OFM R",
        cameraTone = "清淡黄蓝",
        description = "富士CC × 理光GR：黄蓝清淡，过渡柔和，日常随拍、静物街头",
        cartoonResId = R.drawable.camera_ofmr,
        sharpenAmount = 0.3f,
        wbGains = floatArrayOf(0.933f, 0.932f, 0.900f),
        saturation = 0.500f,
        warmth = 0.226f,
        contrast = 0.705f,
        // 平台 11 对拟合中位方向（2026-12-03，lin 让写进代码）：
        // 日光户外 8 张 DAZZ 图 × 4 张原片，11 次拟合方向一致——
        // 更亮、更淡、更冷、更柔、暗部提起来。
        // 注意：11 对都是同类型粗配对（距离 0.71–1.22，远超自动配对
        // 0.55 的线），不是同取景；对比 -0.2 与暗部 +0.11 在 11 张里
        // 全一样，疑似拟合器步长顶格，数值别较真；饱和 0.5 已顶到下限。
        // 旧值（v1.64.2，键盘场景半步）：brightness -0.17、whiteScale 0.98。
        brightness = 0.05f,
        curveGamma = floatArrayOf(1.230f, 1.230f, 1.230f),
        curveMid = floatArrayOf(0.550f, 0.550f, 0.550f),
        blackLift = 0.147f,
        whiteScale = 0.89f,
        neutralCurve = true,
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.20f,
        halationStrength = 0.08f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.04f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    /** 135 SR：Lomo Sprocket Rocket，全景齿孔机（DAZZ 描述：电影感滤镜，
     *  默认添加暗角与胶片边框，城市、旅行及人像）。参数化档案，无 LUT。
     *  本轮只做影调（低饱和电影色 + 强暗角）；齿孔全景框是另外的功能，
     *  不在这台档案里做。
     *  v1.60.0：先隐藏（lin 2026-12-01：先只留 PAF/OFM/FXN 三台，
     *  一个相机一个相机来调）。135 SR 还没校准过（lin 没发过它的对照），
     *  等 PAF/OFM/FXN 调好了再回来。 */
    val SR135 = FilmProfile(
        id = "sr135",
        hidden = true,
        displayName = "135 SR",
        cameraCode = "135 SR",
        cameraTone = "电影感",
        description = "电影感：低饱和电影色调，默认暗角，城市旅行人像",
        cartoonResId = R.drawable.camera_sr135,
        sharpenAmount = 0.3f,
        wbGains = floatArrayOf(1.01f, 1.0f, 0.99f),
        saturation = 0.92f,
        warmth = 0.05f,
        contrast = 1.10f,
        brightness = 0f,
        curveGamma = floatArrayOf(1.05f, 1.00f, 1.00f),
        curveMid = floatArrayOf(0.50f, 0.50f, 0.50f),
        blackLift = 0.03f,
        whiteScale = 0.97f,
        grainStrength = 0.55f,
        grainCell = 2f,
        grainAmp = 0.035f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.01f,
        vignetteStrength = 0.45f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFF9A8A7A.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.45f,
        previewGrainAlpha = 0.35f,
    )

    /** FXN R：富士暖调胶片（小红书顶流）。NC 经典负片，高光暖、暗部微冷。 */
    val FXN_R = FilmProfile(
        id = "fxnr",
        displayName = "FXN R",
        cameraCode = "FXN R",
        cameraTone = "富士暖调",
        description = "富士暖调胶片：NC 经典负片，高光暖、暗部微冷",
        cartoonResId = R.drawable.camera_fxnr,
        lutAsset = "luts/fxnr-v3.cube", // v1.59.0：v2 + 暗部提亮（lift<=0.10，
        // L<=0.10 满额、L>=0.40 渐隐；我们实拍暗部比 DAZZ 暗，单帧底片无 HDR
        // 提亮，LUT 暗部适度补偿，亮部不动）。v2 / 原版 fxnr.cube 已删（2026-12-06 B 类清理，备份在 code-cleanup-backup-20261206/b-class/）；
        // v1.58.0 的 v2：亮部饱和色去饱和 + 偏冷的遮罩修正（粉键帽 R-20/G+22/B+36）
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.525f,
        grainCell = 2f,
        grainAmp = 0.038f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.225f,
        halationStrength = 0.188f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFB36B.toInt(),
        previewTintAlpha = 0.07f,
        previewVignetteAlpha = 0.30f,
        previewGrainAlpha = 0.40f,
    )

    /** Portra 400：柯达暖调人像卷。肤色柔和、高光暖，颗粒细腻。
     *  spektrafilm 烤出：Portra 400 + Portra Endura 印纸，stops_above_midgray=3.0，
     *  CC BY-SA 4.0（LUT 可商用、可分享、禁转售）。有 LUT 时颜色完全由 LUT 定。 */
    val PORTRA400 = FilmProfile(
        id = "portra400",
        displayName = "Portra 400",
        cameraCode = "P400",
        cameraTone = "暖调人像",
        description = "柯达 Portra 400：暖调人像，肤色柔和",
        cartoonResId = R.drawable.camera_portra400,
        lutAsset = "luts/portra400.cube", // spektrafilm 烤出：Portra 400 + Portra Endura 印纸，stops_above_midgray=3.0，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.45f, // Portra 400 颗粒细腻
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    /** Gold 200：柯达暖金日常卷。阳光感暖黄，颗粒比 Portra 400 稍重。
     *  spektrafilm 烤出：Gold 200 + Portra Endura 印纸，stops_above_midgray=3.0，
     *  CC BY-SA 4.0（LUT 可商用、可分享、禁转售）。有 LUT 时颜色完全由 LUT 定。 */
    val GOLD200 = FilmProfile(
        id = "gold200",
        displayName = "Gold 200",
        cameraCode = "G200",
        cameraTone = "暖金日常",
        description = "柯达 Gold 200：暖金日常，阳光感",
        cartoonResId = R.drawable.camera_gold200,
        lutAsset = "luts/gold200.cube", // spektrafilm 烤出：Gold 200 + Portra Endura 印纸，stops_above_midgray=3.0，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.55f, // Gold 200 颗粒比 Portra 400 稍重
        grainCell = 2f,
        grainAmp = 0.034f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.35f,
    )

    /** Tri-X 400：柯达经典黑白卷。粗颗粒、高反差，D-76 显影。
     *  negs 烤出：Tri-X 400 (D-76, 8 min) + Ilford Multigrade RC Deluxe 印纸，
     *  CC BY-SA 4.0（LUT 可商用、可分享、禁转售）。有 LUT 时颜色完全由 LUT 定；
     *  实测灰轴偏差 <0.001，纯黑白映射。 */
    val TRIX400 = FilmProfile(
        id = "trix400",
        displayName = "Tri-X 400",
        cameraCode = "TRX",
        cameraTone = "黑白颗粒",
        description = "柯达 Tri-X 400：经典黑白，粗颗粒",
        cartoonResId = R.drawable.camera_trix400,
        lutAsset = "luts/trix400.cube", // negs 烤出：Tri-X 400 (D-76) + Ilford Multigrade RC Deluxe 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.65f, // Tri-X 颗粒粗
        grainCell = 2.5f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0f, // 黑白：颗粒无色彩
        vignetteStrength = 0.2f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFF9A9A9A.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.40f,
    )

    /** spektrafilm 烘焙 LUT 系列（2026-12-05）：档案库 20 卷全进。Portra 400 /
     *  Gold 200 / X-Tra 400（FQS R）/ Vision3 500T（NT16）之前已有，剩下
     *  16 卷这次补上；Tri-X 是 negs 烤的，不在 spektrafilm 档案库里。
     *  印纸统一 Kodak Portra Endura，33³ sRGB→sRGB，stops_above_midgray=3.0。
     *  有 LUT 时颜色完全由 LUT 定；颗粒/暗角/光晕是按卷特性配的参数。 */
    val C200 = FilmProfile(
        id = "c200",
        displayName = "C200",
        cameraCode = "C200",
        cameraTone = "日常彩色",
        description = "富士 C200：日常彩色负片",
        cartoonResId = R.drawable.camera_c200,
        lutAsset = "luts/c200.cube", // spektrafilm 烤出：C200 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.5f,
        grainCell = 2f,
        grainAmp = 0.032f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFE8D9B0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val PRO400H = FilmProfile(
        id = "pro400h",
        displayName = "Pro 400H",
        cameraCode = "P400H",
        cameraTone = "柔和人像",
        description = "富士 Pro 400H：柔和人像，肤色细腻",
        cartoonResId = R.drawable.camera_pro400h,
        lutAsset = "luts/pro400h.cube", // spektrafilm 烤出：Pro 400H + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.4f,
        grainCell = 2f,
        grainAmp = 0.028f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFE8D0C8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val PROVIA100F = FilmProfile(
        id = "provia100f",
        displayName = "Provia 100F",
        cameraCode = "P100F",
        cameraTone = "通透正片",
        description = "富士 Provia 100F：通透正片，色彩干净",
        cartoonResId = R.drawable.camera_provia100f,
        lutAsset = "luts/provia100f.cube", // spektrafilm 烤出：Provia 100F + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.3f, // 正片颗粒细
        grainCell = 2f,
        grainAmp = 0.022f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.004f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFD0E0F0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val VELVIA100 = FilmProfile(
        id = "velvia100",
        displayName = "Velvia 100",
        cameraCode = "V100",
        cameraTone = "浓艳正片",
        description = "富士 Velvia 100：浓艳正片，风景利器",
        cartoonResId = R.drawable.camera_velvia100,
        lutAsset = "luts/velvia100.cube", // spektrafilm 烤出：Velvia 100 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.3f, // 正片颗粒细
        grainCell = 2f,
        grainAmp = 0.022f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.004f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFD0E8C8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val EKTACHROME100 = FilmProfile(
        id = "ektachrome100",
        displayName = "Ektachrome 100",
        cameraCode = "E100",
        cameraTone = "正片冷调",
        description = "柯达 Ektachrome 100：正片，中性冷调",
        cartoonResId = R.drawable.camera_ektachrome100,
        lutAsset = "luts/ektachrome100.cube", // spektrafilm 烤出：Ektachrome 100 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.3f, // 正片颗粒细
        grainCell = 2f,
        grainAmp = 0.022f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.004f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFD0D8E8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val EKTAR100 = FilmProfile(
        id = "ektar100",
        displayName = "Ektar 100",
        cameraCode = "EK100",
        cameraTone = "浓艳负片",
        description = "柯达 Ektar 100：浓艳负片，色彩最艳",
        cartoonResId = R.drawable.camera_ektar100,
        lutAsset = "luts/ektar100.cube", // spektrafilm 烤出：Ektar 100 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.35f,
        grainCell = 2f,
        grainAmp = 0.024f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFF0C8B8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val KODACHROME64 = FilmProfile(
        id = "kodachrome64",
        displayName = "Kodachrome 64",
        cameraCode = "K64",
        cameraTone = "经典正片",
        description = "柯达 Kodachrome 64：经典正片，暖红浓郁",
        cartoonResId = R.drawable.camera_kodachrome64,
        lutAsset = "luts/kodachrome64.cube", // spektrafilm 烤出：Kodachrome 64 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.35f,
        grainCell = 2f,
        grainAmp = 0.024f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFF0D0B8.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val PORTRA160 = FilmProfile(
        id = "portra160",
        displayName = "Portra 160",
        cameraCode = "P160",
        cameraTone = "柔和人像",
        description = "柯达 Portra 160：柔和人像，比 400 更细腻",
        cartoonResId = R.drawable.camera_portra160,
        lutAsset = "luts/portra160.cube", // spektrafilm 烤出：Portra 160 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.4f,
        grainCell = 2f,
        grainAmp = 0.026f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val PORTRA800 = FilmProfile(
        id = "portra800",
        displayName = "Portra 800",
        cameraCode = "P800",
        cameraTone = "暖调人像",
        description = "柯达 Portra 800：暖调人像，弱光能手",
        cartoonResId = R.drawable.camera_portra800,
        lutAsset = "luts/portra800.cube", // spektrafilm 烤出：Portra 800 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.5f,
        grainCell = 2f,
        grainAmp = 0.032f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val PORTRA800P1 = FilmProfile(
        id = "portra800p1",
        displayName = "Portra 800 +1",
        cameraCode = "P800+1",
        cameraTone = "暖调人像",
        description = "柯达 Portra 800 推一档：颗粒更粗，对比更高",
        cartoonResId = R.drawable.camera_portra800p1,
        lutAsset = "luts/portra800p1.cube", // spektrafilm 烤出：Portra 800 Push +1 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.6f, // 推档颗粒更粗
        grainCell = 2f,
        grainAmp = 0.038f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.35f,
    )

    val PORTRA800P2 = FilmProfile(
        id = "portra800p2",
        displayName = "Portra 800 +2",
        cameraCode = "P800+2",
        cameraTone = "暖调人像",
        description = "柯达 Portra 800 推两档：颗粒粗，高反差",
        cartoonResId = R.drawable.camera_portra800p2,
        lutAsset = "luts/portra800p2.cube", // spektrafilm 烤出：Portra 800 Push +2 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.65f, // 推档颗粒更粗
        grainCell = 2f,
        grainAmp = 0.04f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFD9A0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.35f,
    )

    val ULTRAMAX400 = FilmProfile(
        id = "ultramax400",
        displayName = "Ultramax 400",
        cameraCode = "U400",
        cameraTone = "日常彩色",
        description = "柯达 Ultramax 400：日常彩色，暖黄明快",
        cartoonResId = R.drawable.camera_ultramax400,
        lutAsset = "luts/ultramax400.cube", // spektrafilm 烤出：Ultramax 400 + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.55f,
        grainCell = 2f,
        grainAmp = 0.034f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.008f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFF0D890.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val VERITA200D = FilmProfile(
        id = "verita200d",
        displayName = "Verita 200D",
        cameraCode = "V200D",
        cameraTone = "电影日光",
        description = "柯达 Verita 200D：电影日光卷",
        cartoonResId = R.drawable.camera_verita200d,
        lutAsset = "luts/verita200d.cube", // spektrafilm 烤出：Verita 200D + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFE8D9C0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val VISION3200T = FilmProfile(
        id = "vision3200t",
        displayName = "Vision3 200T",
        cameraCode = "V200T",
        cameraTone = "电影钨丝",
        description = "柯达 Vision3 200T：电影钨丝灯卷",
        cartoonResId = R.drawable.camera_vision3200t,
        lutAsset = "luts/vision3200t.cube", // spektrafilm 烤出：Vision3 200T + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFD8C8F0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val VISION3250D = FilmProfile(
        id = "vision3250d",
        displayName = "Vision3 250D",
        cameraCode = "V250D",
        cameraTone = "电影日光",
        description = "柯达 Vision3 250D：电影日光卷",
        cartoonResId = R.drawable.camera_vision3250d,
        lutAsset = "luts/vision3250d.cube", // spektrafilm 烤出：Vision3 250D + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFE8D9C0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    val VISION350D = FilmProfile(
        id = "vision350d",
        displayName = "Vision3 50D",
        cameraCode = "V50D",
        cameraTone = "电影日光",
        description = "柯达 Vision3 50D：电影日光卷，颗粒最细",
        cartoonResId = R.drawable.camera_vision350d,
        lutAsset = "luts/vision350d.cube", // spektrafilm 烤出：Vision3 50D + Portra Endura 印纸，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.35f,
        grainCell = 2f,
        grainAmp = 0.024f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.005f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
        halationWarmth = 0.5f,
        lightLeakStrength = 0f,
        previewTint = 0xFFE8D9C0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.20f,
        previewGrainAlpha = 0.30f,
    )

    /** CCD R：Y2K 冷白 CCD 闪光灯人像。闪光灯照亮主体，肤色稍柔。 */
    val CCD_R = FilmProfile(
        id = "ccdr",
        hidden = true,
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
        sharpenAmount = 0.6f,
        fringeStrength = 1.0f,
        grainStrength = 0.75f,
        grainCell = 2f,
        grainAmp = 0.022f, // 实拍调校：0.02 → 0.03
        grainWeight = GrainWeight.SHADOW,
        grainChroma = 0.033f,
        vignetteStrength = 0.225f, // 实拍调校：0.22 → 0.30
        halationStrength = 0f,
        halationWarmth = 0.3f,
        lightLeakStrength = 0f,
        previewTint = 0xFF6E8FC4.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.22f,
        previewGrainAlpha = 0.35f, // 实拍调校：0.30 → 0.35
    )

    /** GRD R：理光蓝绿色调，静物风景。冷调，绿暗部。
     *  v1.60.0：先隐藏（lin 2026-12-01：先只留 PAF/OFM/FXN 三台，
     *  一个相机一个相机来调）。 */
    val GRD_R = FilmProfile(
        id = "grdr",
        hidden = true,
        displayName = "GRD R",
        cameraCode = "GRD R",
        cameraTone = "理光蓝绿",
        description = "理光蓝绿色调：冷调，绿暗部，静物风景",
        cartoonResId = R.drawable.camera_grdr,
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
        wbGains = floatArrayOf(0.97f, 1.02f, 1.05f),
        saturation = 1.05f,
        warmth = 0f,
        contrast = 1.08f,
        brightness = 0f,
        curveGamma = floatArrayOf(1.06f, 0.98f, 1.00f),
        curveMid = floatArrayOf(0.48f, 0.52f, 0.50f),
        blackLift = 0.02f,
        whiteScale = 0.98f,
        grainStrength = 0.6f,
        grainCell = 2f,
        grainAmp = 0.034f,
        grainWeight = GrainWeight.MIDTONE,
        vignetteStrength = 0.225f,
        halationStrength = 0.112f,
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
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.525f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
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
        hidden = true,
        displayName = "D FunS",
        cameraCode = "D FunS",
        cameraTone = "柯达高饱和",
        description = "高饱和柯达一次性：暖金高光 + 绿青暗部，颗粒重",
        cartoonResId = R.drawable.camera_dfuns,
        lutAsset = "luts/dfuns.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
        // Kodak Gold：暖黄红高饱和，黑场浮（不压黑），暗部绿青；ISO 800 颗粒成团
        wbGains = floatArrayOf(1.04f, 1.0f, 0.94f),
        saturation = 1.18f,
        warmth = 0.15f,
        contrast = 1.02f,
        brightness = 0.02f,
        filmGrade = true,
        filmShoulder = true,
        fadedBlack = floatArrayOf(0.04f, 0.045f, 0.045f),
        grainStrength = 0.675f,
        grainCell = 2.5f,
        grainAmp = 0.041f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.011f,
        vignetteStrength = 0.315f,
        halationStrength = 0.3f,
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
        hidden = true,
        displayName = "DQS",
        cameraCode = "DQS",
        cameraTone = "平价一次性",
        description = "平价一次性：比 D FunS 更平更褪，黑场浮，红还艳",
        cartoonResId = R.drawable.camera_dqs,
        lutAsset = "luts/dqs.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.675f,
        grainCell = 2.5f,
        grainAmp = 0.045f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.012f,
        vignetteStrength = 0.338f,
        halationStrength = 0.225f,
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
        hidden = true,
        displayName = "S 67",
        cameraCode = "S 67",
        cameraTone = "美食黄调",
        description = "美食复古黄调：暖黄 + 粉调高光，细颗粒，中画幅",
        cartoonResId = R.drawable.camera_s67,
        lutAsset = "luts/s67.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.525f,
        grainCell = 2f,
        grainAmp = 0.038f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.112f,
        halationStrength = 0.225f,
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
        hidden = true,
        displayName = "Classic U",
        cameraCode = "Classic U",
        cameraTone = "日落夜景",
        description = "日落夜景：金棕暖调，颗粒最重，光晕柔光",
        cartoonResId = R.drawable.camera_classicu,
        lutAsset = "luts/classicu.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.75f,
        grainCell = 2.5f,
        grainAmp = 0.06f,
        grainWeight = GrainWeight.SHADOW,
        grainChroma = 0.012f,
        vignetteStrength = 0.375f,
        halationStrength = 0.375f,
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
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.525f,
        grainCell = 2f,
        grainAmp = 0.038f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.3f,
        halationStrength = 0.262f,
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
        hidden = true,
        displayName = "CPM35",
        cameraCode = "CPM35",
        cameraTone = "室内暖黄",
        description = "室内暖黄氛围：暖黄粉彩，低反差，黑场浮，最柔",
        cartoonResId = R.drawable.camera_cpm35,
        lutAsset = "luts/cpm35.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.15f,
        halationStrength = 0.15f,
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
        hidden = true,
        displayName = "Inst C",
        cameraCode = "Inst C",
        cameraTone = "拍立得",
        description = "拍立得柔光人像：低反差，奶油黑场，柔焦代颗粒",
        cartoonResId = R.drawable.camera_instc,
        sharpenAmount = 0.35f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.225f,
        grainCell = 2f,
        grainAmp = 0.015f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0f,
        vignetteStrength = 0.188f,
        halationStrength = 0.165f,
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
        hidden = true,
        displayName = "KV88",
        cameraCode = "KV88",
        cameraTone = "日系清冷",
        description = "日系静谧清冷：绿冷低饱和，细颗粒，清晰",
        cartoonResId = R.drawable.camera_kv88,
        lutAsset = "luts/kv88.cube", // t3mujinpack HaldCLUT 烤出
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.45f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.112f,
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
        hidden = true,
        displayName = "LEICA",
        cameraCode = "LEICA",
        cameraTone = "德味浓郁",
        description = "徕卡德味：浓、饱和、高反差，深黑场，暖高光冷阴影",
        cartoonResId = R.drawable.camera_leica,
        sharpenAmount = 0.4f, // 微反差：比常规 0.5 稍强，暗示镜头的立体感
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
        grainStrength = 0.375f,
        grainCell = 2f,
        grainAmp = 0.03f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.006f,
        vignetteStrength = 0.112f,
        halationStrength = 0.15f, // 轻柔光，暗示“徕卡柔光”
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
        hidden = true,
        displayName = "HASSELBLAD",
        cameraCode = "HASSELBLAD",
        cameraTone = "自然真实",
        description = "哈苏自然色彩：中性准确，饱和克制，阴影开阔，肤色逼真",
        cartoonResId = R.drawable.camera_hasselblad,
        sharpenAmount = 0.3f, // 轻微锐化：收尾 USM，提清晰度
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
        grainStrength = 0.225f, // 颗粒极细（中画幅干净）
        grainCell = 2f,
        grainAmp = 0.022f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.003f,
        vignetteStrength = 0.188f, // 保留一点自然暗角，不抹平
        halationStrength = 0f, // 无柔光，干净的光学成像
        lightLeakStrength = 0f,
        previewTint = 0xFFE8E8E8.toInt(),
        previewTintAlpha = 0.03f,
        previewVignetteAlpha = 0.25f,
        previewGrainAlpha = 0.30f,
    )

    /**
     * 全部内置档案（36 台）：顺序 = 相册二次换滤镜的顺序，新三台排在前面。
     * 底部选择器 / 左右滑动 / 自动选机不用 BUILTIN_ALL，用下面的 ALL。
     * （v0.3 新流程：ALL 就是内置表；影调只随 App 版本更新。）
     */
    private val BUILTIN_ALL: List<FilmProfile> = listOf(
        PAF_R, OFM_R, SR135, FXN_R, PORTRA400, GOLD200, TRIX400, C200, PRO400H, PROVIA100F, VELVIA100, EKTACHROME100, EKTAR100, KODACHROME64, PORTRA160, PORTRA800, PORTRA800P1, PORTRA800P2, ULTRAMAX400, VERITA200D, VISION3200T, VISION3250D, VISION350D, FQS_R, CCD_R, GRD_R, D_FUNS, DQS, S_67, CLASSIC_U, NT16, CPM35, INST_C, KV88, LEICA, HASSELBLAD,
    )

    /**
     * 全部档案（内置）：影调只随 App 版本更新（v0.3 新流程：平台分析只存
     * 调参方案，攒够了统一写进这里、打包成新版本；App 不再在线同步影调）。
     */
    val ALL: List<FilmProfile>
        get() = BUILTIN_ALL

    /**
     *  v1.57.0：拍摄界面可见的 5 台（顺序照 lin 发的 DAZZ 截图）：
     *  PAF R、OFM R、135 SR、GRD R、FXN R。其余 12 台 hidden = true，
     *  只在相册二次换滤镜里出现。以后恢复某台 = 把它的 hidden 改回 false。
     *  v1.60.0：只剩 3 台（PAF R、OFM R、FXN R）——lin 2026-12-01：
     *  先隐藏其他相机，一个相机一个相机来调。135 SR 和 GRD R 也 hidden。
     *  2026-12-05：+ Portra 400 / Gold 200 两卷 spektrafilm 烘焙 LUT，拍摄选择器可见。
     *  2026-12-05：+ Tri-X 400（negs 烘焙 LUT），拍摄选择器可见。
     *  2026-12-05：lin 让全部 20 台都进拍摄选择器，hidden 全去掉，
     *  VISIBLE = ALL。以后再藏某台 = 给它加 hidden = true。
     *  2026-12-05 10:46 lin 澄清：那次放出是误解，他要的是加 spektrafilm
     *  的全部胶片，不是放出旧的 14 台——hidden 已恢复；新加的 16 卷
     *  spektrafilm 胶片默认可见，VISIBLE = 6 台旧的 + 16 卷新的。
     *  2026-12-05 10:54 lin 定了最终口径：选择器留之前调过的三款
     *  （PAF/OFM/FXN）+ spektrafilm 全部 20 卷 + Tri-X；FQS R（X-Tra 400）
     *  和 NT16（Vision3 500T）本来就是 spektrafilm 烤的，也放出来；
     *  其余 12 台继续 hidden。VISIBLE 共 24 台。
     */
    val VISIBLE: List<FilmProfile>
        get() = ALL.filter { !it.hidden }

    fun byId(id: String?): FilmProfile {
        // 未知 id 回落到 FXN R（通用机，以前就是 ALL.first()；现在 ALL
        // 的第一位是 PAF R，不适合做默认机）。
        return BUILTIN_ALL.firstOrNull { it.id == id } ?: FXN_R
    }
}
