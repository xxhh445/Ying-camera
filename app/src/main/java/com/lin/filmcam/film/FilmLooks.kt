package com.lin.filmcam.film

import app.grapheneos.camera.R

/**
 * 2026-12-11：删了 PAF/OFM/FXN + 隐藏的 12 台，只留 21 卷 spektrafilm 烘焙
 * LUT / Tri-X（PORTRA400、GOLD200、TRIX400、C200、PRO400H、PROVIA100F、VELVIA100、
 * EKTACHROME100、EKTAR100、KODACHROME64、PORTRA160、PORTRA800、PORTRA800P1、
 * PORTRA800P2、ULTRAMAX400、VERITA200D、VISION3200T、VISION3250D、VISION350D、
 * FQS_R、NT16）。删掉的定义、LUT、卡通图见备份 film-profiles-backup-20261211。
 * 下面的注释是 2026-11 的历史记录，提到的已删相机名已按删除口径改写。
 *
 * 内置的 14 台胶片机（2026-11-27 晚，lin 让把之前给的 12 台全部加进来；
 * 2026-11-28 上午又加了两台品牌影调（2026-12-11 已删））。
 *
 * 原来的 5 台（K2000 / C35 / D88 / F1 / B400）已删除；lin
 * 2026-11-27 18:07 给的 12 款 DAZZ 相机（docs/CAMERAS-12.md）当时全加了进来，
 * 其中 10 台已在 2026-12-11 删除（只留 FQS R、NT16 两卷 spektrafilm 烤的），
 * 完整名单见备份 film-profiles-backup-20261211。先上了其中三台
 * （2026-11-27 21:35），其余 9 台这次按真实影调补齐。
 *
 * 真实影调的依据（2026-11-27 晚做的专项调研，见
 * research_notes/dazz-9-cameras-real-tone-20261127-1437/report.md）：
 * 每台的影调按 DAZZ 用户指南/测评 + 它模拟的真实胶片/相机的公开色彩特性
 * 定，不抄 DAZZ 的任何代码或 LUT。关键区分点是交叉色调的方向，不是整体
 * 冷暖：FQS/Superia = 青绿暗部 + 暖高光；Kodak Gold = 暖金高光 + 绿青暗部；
 * NT16 = 深蓝暗部 + 炽橙高光；Portra 系 = 通体暖黄、暖灰浮黑（无青暗部）；
 * 两款一次性，前者艳、后者平褪；两款暖黄，前者浓、后者淡柔。DAZZ 没有公开数值参数，这里是按描述转成的算法参数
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
 * 2026-11-28 新增两台品牌影调（lin：再加两款影调，图标用品牌图标卡通化；
 * 2026-12-11 已删）：
 * 影调依据当时的专项调研报告（路径见备份前原文件）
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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



    /** FQS R：晴天外景胶片（富士 Superia）。青绿暗部 + 暖高光，绿蓝最艳。 */
    val FQS_R = FilmProfile(
        id = "fqsr",
        hidden = true, // 2026-12-13 lin 砍卷：只留 10 卷经典 + 4 台相机；隐藏不删，老配方重套不变样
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






    // ==================================================================
    // 2026-12-13 四台相机滤镜（lin 批准，参考 ProCCD 同名相机观感）。
    // LUT 离线烘好（~/workspace/camera-filters-show/，对真实样张三轮
    // 量化迭代）：SX70/BIGSHOT 底子是 G'MIC / Pat David CLUT
    // （CC BY-SA 4.0，App 设置里注明出处）；GRF/GOLD 底子是现有
    // spektrafilm LUT 混合微调（CC BY-SA 4.0）。
    // 特性层参数照 params.json：暗角/柔光/颗粒/边缘软/相框/日期戳/闪光。
    // 颗粒 sigma 换算：grainAmp 0.055 × grainStrength ≈ 离线 sigma 量级
    // （值噪声 RMS 约 0.36，weight 约 0.8）：sigma 0.006→0.30、
    // 0.003→0.15、0.004→0.20、0.016→0.80。颗粒克制，不刺眼。
    // 机型名是真实机型名（商标），内测无碍，公开上架前换代号；
    // 图标插图上无品牌字样。
    // ==================================================================

    /** SX70：宝丽来拍立得。偏蓝绿、柔和低对比、黑不黑白不白，适合蓝色。 */
    val SX70 = FilmProfile(
        id = "sx70",
        displayName = "SX70",
        cameraCode = "SX70",
        cameraTone = "拍立得蓝",
        description = "拍立得即时成像：偏蓝绿，柔和低对比",
        cartoonResId = R.drawable.camera_sx70,
        isDevice = true,
        lutAsset = "luts/sx70.cube", // G'MIC/Pat David PX-70 Cold CLUT 调参，CC BY-SA 4.0
        sharpenAmount = 0.15f, // 即时成像偏软，锐化收着
        grainStrength = 0.30f,
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.004f,
        vignetteStrength = 0.22f,
        glowStrength = 0.16f,
        defaultFrameId = "polaroid",
        previewTint = 0xFF9FC8E8.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.29f,
        previewGrainAlpha = 0.20f,
    )

    /** BIGSHOT：撕拉片（FP-100C）。高饱和通透绿，红艳蓝冷。 */
    val BIGSHOT = FilmProfile(
        id = "bigshot",
        displayName = "BIGSHOT",
        cameraCode = "BIGSHOT",
        cameraTone = "撕拉片绿",
        description = "撕拉片：高饱和通透绿，白边相纸",
        cartoonResId = R.drawable.camera_bigshot,
        isDevice = true,
        lutAsset = "luts/bigshot.cube", // G'MIC/Pat David Fuji FP-100c CLUT 调参，CC BY-SA 4.0
        sharpenAmount = 0.3f,
        grainStrength = 0.15f, // FP-100C 几乎无颗粒
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.002f,
        vignetteStrength = 0.10f,
        glowStrength = 0.05f,
        defaultFrameId = "peelapart",
        previewTint = 0xFF9FE8B0.toInt(),
        previewTintAlpha = 0.05f,
        previewVignetteAlpha = 0.13f,
        previewGrainAlpha = 0.10f,
    )

    /** GRF：理光 GR 正片感。干净通透、色彩克制，默认日期戳。 */
    val GRF = FilmProfile(
        id = "grf",
        displayName = "GRF",
        cameraCode = "GRF",
        cameraTone = "理光正片",
        description = "理光正片感：干净通透，色彩克制",
        cartoonResId = R.drawable.camera_grf,
        isDevice = true,
        lutAsset = "luts/grf.cube", // provia100f（spektrafilm）混合 + 理光配方方向微调，CC BY-SA 4.0
        sharpenAmount = 0.35f, // 理光的干净一半来自锐度
        grainStrength = 0.20f,
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.002f,
        vignetteStrength = 0.14f,
        glowStrength = 0.07f,
        previewTint = 0xFFB0E0D8.toInt(),
        previewTintAlpha = 0.04f,
        previewVignetteAlpha = 0.19f,
        previewGrainAlpha = 0.12f,
    )

    /** GOLD：一次性相机。暖黄、闪光直打、强暗角、边缘软，默认闪光+日期戳。 */
    val GOLDCAM = FilmProfile(
        id = "goldcam",
        displayName = "GOLD",
        cameraCode = "GOLD",
        cameraTone = "一次性暖黄",
        description = "一次性相机：暖黄闪光感，塑料镜头边缘软",
        cartoonResId = R.drawable.camera_goldcam,
        isDevice = true,
        lutAsset = "luts/goldcam.cube", // ultramax400+gold200（spektrafilm）推暖，CC BY-SA 4.0
        sharpenAmount = 0.2f,
        cornerSoften = 0.55f, // 塑料镜头边角软（params.json edge_soft）
        chromaticAberration = 0.004f,
        grainStrength = 0.80f,
        grainCell = 2.5f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.010f,
        vignetteStrength = 0.36f,
        glowStrength = 0.04f,
        defaultFlash = true,
        previewTint = 0xFFFFC46B.toInt(),
        previewTintAlpha = 0.07f,
        previewVignetteAlpha = 0.48f,
        previewGrainAlpha = 0.45f,
    )

    /**
     * 全部内置档案（21 卷，2026-12-11 删了调过的三款 + 隐藏的 12 台，
     * 只留 spektrafilm 烘焙 LUT 的 20 卷 + Tri-X）：顺序 = 相册二次换滤镜的顺序。
     * 底部选择器 / 左右滑动 / 自动选机不用 BUILTIN_ALL，用下面的 ALL。
     * （v0.3 新流程：ALL 就是内置表；影调只随 App 版本更新。）
     */
    private val BUILTIN_ALL: List<FilmProfile> = listOf(
        PORTRA400, GOLD200, TRIX400, C200, PRO400H, PROVIA100F, VELVIA100, EKTACHROME100, EKTAR100, KODACHROME64, PORTRA160, PORTRA800, PORTRA800P1, PORTRA800P2, ULTRAMAX400, VERITA200D, VISION3200T, VISION3250D, VISION350D, FQS_R, NT16,
        // 2026-12-13 四台相机排在胶片后面；可见 = 10 卷 + 4 台 = 14 张卡。
        SX70, BIGSHOT, GRF, GOLDCAM,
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
     *  2026-12-11：删了调过的三款（PAF/OFM/FXN）+ 隐藏的 12 台，只留 21 卷
     *  spektrafilm 烘焙 LUT / Tri-X；没有 hidden 的档案了，VISIBLE = ALL = 21 卷。
     */
    val VISIBLE: List<FilmProfile>
        get() = ALL.filter { !it.hidden }

    /** 2026-12-13 三段模式：胶片组（10 卷）/ 相机组（4 台）。 */
    val VISIBLE_FILMS: List<FilmProfile>
        get() = VISIBLE.filter { !it.isDevice }

    val VISIBLE_DEVICES: List<FilmProfile>
        get() = VISIBLE.filter { it.isDevice }

    fun byId(id: String?): FilmProfile {
        // 未知 id 回落到 PORTRA400（2026-12-11：FXN R 已删；Portra 400
        // 是通用人像卷，肤色友好，适合做默认机）。
        return BUILTIN_ALL.firstOrNull { it.id == id } ?: PORTRA400
    }
}
