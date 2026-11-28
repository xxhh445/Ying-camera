package com.lin.filmcam.film

/**
 * v1.2 内置的五个胶片机（v1 是四个，v1.2 加了「闪光」）。
 *
 * 参数调校参考（只借鉴参数和结构，**没有复制任何参考项目的代码**；
 * 配方数值是公开的摄影知识级数值，实现全部是本项目新写的 Kotlin）：
 * - 523co/aub-camera：2000s 数码 = 冷白平衡 + 高光硬裁 + 紫边 + 斑驳噪点 +
 *   强锐化；35mm 一次性 = 柔和肩部 + 褪色黑场 + 成团颗粒 + 红橙光晕 + 漏光；
 *   闪光 = 一次性配方 + 径向闪光衰减；
 * - Delectible/Darkroom：逐通道曲线（交叉色调）、抬升黑场、柔和高光肩；
 * - Nielk74/ricoh-gr3-android：物理颗粒（暗部更粗）、光晕双瓣。
 *
 * v1.2 颗粒全部重做：平滑值噪声（格点哈希 + smoothstep 插值），两档混合
 * （细一档 + 2.3 倍粗一档），cell 约 2px，成团不刺眼——lin 反馈 v1 的
 * 逐像素哈希噪点看起来就是数码噪点，不是胶片感。
 *
 * 注意：这些参数是起点——在真机上拍几张、看效果再微调。
 * 新滤镜 = 在这里加一个 FilmProfile（或以后从 .cube 文件导入），
 * 不用改 FilmProcessor 和 UI 代码。
 */
object FilmLooks {

    /** CCD：2000 年代初的数码卡片机。冷、硬、艳，高光说裁就裁。 */
    val CCD = FilmProfile(
        id = "ccd",
        displayName = "CCD",
        cameraCode = "K2000",
        cameraTone = "千禧卡片",
        description = "2000s 数码卡片机：冷白平衡，高光硬裁，紫边，强锐化",
        // aub DigicamFilter：冷白平衡 R×0.965 / G×1.0 / B×1.07，饱和 1.22
        wbGains = floatArrayOf(0.965f, 1.0f, 1.07f),
        saturation = 1.22f,
        warmth = 0f,
        contrast = 1.15f, // 实拍调校 2026-11-27：1.10 → 1.15，中间调再立一点
        brightness = 0f,
        curveGamma = floatArrayOf(1.15f, 1.12f, 1.18f),
        curveMid = floatArrayOf(0.46f, 0.46f, 0.46f), // 实拍调校：0.48 → 0.46
        blackLift = 0.0f,
        whiteScale = 1.0f,
        redHot = 0.08f, // 红色格外艳
        highlightKnee = 0.88f, // 实拍调校：0.86 → 0.88，高光留一点层次，别整片死白
        highlightSlope = 1.5f, // 实拍调校：1.9 → 1.5，肩部收软一点
        soften = true, // 轻微柔焦（廉价镜头）
        sharpenAmount = 0.95f, // 强锐化 USM（带光晕感）
        fringeStrength = 1.0f, // 高光边缘紫边
        grainStrength = 1.0f,
        grainCell = 2f,
        grainAmp = 0.03f, // 实拍调校：0.02 → 0.03，颗粒略明显一点，仍是平滑成团值噪声
        grainWeight = GrainWeight.SHADOW, // 暗部最强，亮部干净
        grainChroma = 0.055f, // 暗部成团彩色噪点（低分辨率斑驳场）
        vignetteStrength = 0.30f, // 实拍调校：0.22 → 0.30，暗角略加强
        halationStrength = 0f, // aub 的 CCD 没有光晕
        halationWarmth = 0.3f,
        lightLeakStrength = 0f,
        previewTint = 0xFF6E8FC4.toInt(),
        previewTintAlpha = 0.06f,
        previewVignetteAlpha = 0.22f,
        previewGrainAlpha = 0.35f, // 实拍调校：0.30 → 0.35
    )

    /** 35MM 彩色：35mm 彩色负片。暖、柔、黑场带一点灰，像洗出来的照片。 */
    val COLOR_35MM = FilmProfile(
        id = "35mm",
        displayName = "35MM",
        cameraCode = "C35",
        cameraTone = "彩色负片",
        description = "35mm 彩色负片：暖调，黑场微抬，高光柔和",
        saturation = 1.06f,
        warmth = 0.12f,
        contrast = 0.95f,
        brightness = 0.01f,
        // R 通道 m 偏大、g 偏小 → 高光偏暖；B 通道反过来 → 暗部偏冷：交叉色调
        curveGamma = floatArrayOf(1.02f, 1.0f, 0.94f),
        curveMid = floatArrayOf(0.54f, 0.50f, 0.46f),
        blackLift = 0.06f,
        whiteScale = 0.98f,
        grainStrength = 0.7f, // v1.2：平滑值噪声，幅度约 v1 的一半
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.014f,
        vignetteStrength = 0.35f,
        halationStrength = 0.35f,
        halationWarmth = 0.6f,
        lightLeakStrength = 0f,
        previewTint = 0xFFFFB36B.toInt(),
        previewTintAlpha = 0.07f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.40f,
    )

    /**
     * 一次性相机：一次性胶片机。暖、糊、漏光，黑永远到不了纯黑。
     * 按 aub DisposableFilter 的配方重调：暖调（黄高光、绿暗部）、
     * 高光柔和肩部不硬裁、黑场上浮到约 0.05、重暗角 0.42、红橙光晕、
     * 漏光、边角柔焦 + 轻微色散。
     */
    val DISPOSABLE = FilmProfile(
        id = "disposable",
        displayName = "一次性",
        cameraCode = "D88",
        cameraTone = "一次性胶片",
        description = "一次性胶片机：暖糊，漏光，黑场上浮",
        saturation = 1.0f,
        warmth = 0f, // 暖调由 filmGrade 后期染色负责
        contrast = 1.0f,
        brightness = 0.02f,
        curveGamma = floatArrayOf(1.0f, 1.0f, 1.0f),
        curveMid = floatArrayOf(0.5f, 0.5f, 0.5f),
        blackLift = 0.0f,
        whiteScale = 1.0f,
        filmShoulder = true, // 高光柔和肩部（aub filmCurve）
        fadedBlack = floatArrayOf(0.045f, 0.05f, 0.05f), // 黑场上浮到约 0.05
        filmGrade = true, // 黄高光、绿暗部，饱和向两端衰减
        cornerSoften = 1.0f, // 边角柔焦（廉价塑料镜头）
        chromaticAberration = 0.006f, // 轻微色散
        grainStrength = 1.0f,
        grainCell = 2f,
        grainAmp = 0.055f, // 颗粒幅值下调到 v1 约一半
        grainWeight = GrainWeight.MIDTONE, // 中间调最强
        grainChroma = 0.019f, // 轻微色斑（aub chroma 0.019）
        vignetteStrength = 0.42f, // 重暗角
        halationStrength = 0.4f, // 红橙光晕
        halationWarmth = 0.85f,
        lightLeakStrength = 0.5f, // 漏光
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.10f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.50f,
    )

    /**
     * 闪光：DAZZ 式闪光灯照片。按 aub DisposableFilter 的 flash=true：
     * 画面中央主体被闪光灯照亮、背景迅速暗下去，背景保留室内灯光暖色。
     * 其余按一次性配方。
     */
    val FLASH = FilmProfile(
        id = "flash",
        displayName = "闪光",
        cameraCode = "F1",
        cameraTone = "闪光灯",
        description = "闪光灯：中央主体照亮，背景迅速暗下去",
        saturation = 1.0f,
        warmth = 0f,
        contrast = 1.0f,
        brightness = 0.02f,
        curveGamma = floatArrayOf(1.0f, 1.0f, 1.0f),
        curveMid = floatArrayOf(0.5f, 0.5f, 0.5f),
        blackLift = 0.0f,
        whiteScale = 1.0f,
        filmShoulder = true,
        fadedBlack = floatArrayOf(0.045f, 0.05f, 0.05f),
        filmGrade = true,
        flash = true, // 径向闪光衰减（中心增益 2.0 → 边缘 0.28）
        cornerSoften = 1.0f,
        chromaticAberration = 0.006f,
        grainStrength = 1.0f,
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0.019f,
        vignetteStrength = 0.42f,
        halationStrength = 0.4f, // 闪光灯中央多发一点光（掩码里有加成）
        halationWarmth = 0.85f,
        lightLeakStrength = 0.5f,
        previewTint = 0xFFFFD28A.toInt(),
        previewTintAlpha = 0.08f,
        previewVignetteAlpha = 0.35f,
        previewGrainAlpha = 0.50f,
    )

    /** 黑白 400：黑白胶片（ISO 400）。高反差、粗颗粒、暗角重。 */
    val BW400 = FilmProfile(
        id = "bw400",
        displayName = "黑白 400",
        cameraCode = "B400",
        cameraTone = "黑白胶片",
        description = "黑白胶片：高反差，粗颗粒，经典暗角",
        saturation = 0f,
        warmth = 0f,
        contrast = 1.25f,
        brightness = 0f,
        curveGamma = floatArrayOf(1.22f, 1.22f, 1.22f),
        curveMid = floatArrayOf(0.48f, 0.48f, 0.48f),
        blackLift = 0.03f,
        whiteScale = 0.97f,
        grainStrength = 0.9f, // v1.2：平滑值噪声，幅度约 v1 的一半
        grainCell = 2f,
        grainAmp = 0.055f,
        grainWeight = GrainWeight.MIDTONE,
        grainChroma = 0f, // 黑白不需要彩色颗粒
        vignetteStrength = 0.45f,
        halationStrength = 0.10f,
        halationWarmth = 0.2f,
        lightLeakStrength = 0f,
        // 黑白的预览色罩无法模拟去色（纯色罩只会染色），所以不设色罩，
        // 只靠颗粒 + 暗角 + 日期戳提示；最终成片以 JPEG 为准。
        previewTint = 0,
        previewTintAlpha = 0f,
        previewVignetteAlpha = 0.45f,
        previewGrainAlpha = 0.45f,
    )

    /** 顺序 = 底部选择器的顺序：K2000 → C35 → D88 → F1 → B400。 */
    val ALL: List<FilmProfile> = listOf(CCD, COLOR_35MM, DISPOSABLE, FLASH, BW400)

    fun byId(id: String?): FilmProfile = ALL.firstOrNull { it.id == id } ?: CCD
}
