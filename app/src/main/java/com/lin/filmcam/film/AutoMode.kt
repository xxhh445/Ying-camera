package com.lin.filmcam.film

/**
 * 全自动模式（v1.14.0）：按取景画面的光线自动挑相机、自动调曝光。
 *
 * 输入：取景帧测到的场景数据（SceneStats）——平均亮度、冷暖、人脸、时间。
 * 输出：AutoDecision——该用哪台相机、曝光补多少、为什么（给界面上显示）。
 *
 * 规则是启发式的（不是 AI 识图），按亮度 / 冷暖 / 人脸 / 时间分档匹配。
 * v1.57.0：只在可见的 5 台里挑（其余 12 台已隐藏）：
 * - 很暗（夜里）→ 135 SR（电影感，夜景城市）；
 * - 有人脸 → FXN R（富士 NC，肤色友好）；
 * - 很暖 + 够亮（日落）→ FXN R（暖调通用）；
 * - 偏暖 → FXN R；偏冷（阴天）→ GRD R（蓝绿冷调）；中性晴天 → PAF R
 *   （明信片，晴天均匀光线最佳）。
 * 2026-12-11：删了 PAF/OFM/FXN + 隐藏的 12 台，只留 21 卷 spektrafilm
 * 烘焙 LUT / Tri-X，自动选机只在 21 卷里挑：
 * - 很暗（夜里）→ Portra 800（高感，夜景）；
 * - 有人脸 → Portra 400（暖调人像，肤色友好）；
 * - 很暖 + 够亮（日落）→ Gold 200（暖金）；
 * - 偏暖 → Portra 400；偏冷（阴天）→ Pro 400H（冷调柔和）；中性晴天 → Ektar 100
 *   （鲜艳，晴天均匀光线最佳）。
 *
 * 曝光只做后处理曝光（不动相机硬件曝光）：亮场景压一点保高光，
 * 暗场景提一点；NT16 在白天额外再压（它的 2383 打印 LUT 会提亮中间调，
 * 白天容易过曝——2026-11-28 实拍反馈）。
 *
 * 阈值说明：亮度是取景 Y 平面均值（0..1），相机 AE 的目标在 0.45 左右，
 * 所以亮 / 暗的分界取 0.6 / 0.25；冷暖是 YUV 的 V-U 差（见
 * FaceMeteringAnalyzer.computeSceneStats），AWB 会削弱这个信号，
 * 所以阈值取小一点（暖 > 0.07、金黄 > 0.18、冷 < -0.07），
 * 都是先凭经验给的初值，实拍后按反馈再调。
 */
object AutoMode {

    /** 取景帧测到的场景数据。 */
    data class SceneStats(
        /** 平均亮度 0..1（Y 平面均值 / 255）。 */
        val luminance: Float,
        /** 冷暖 -1..1（YUV 的 V-U，>0 偏暖，<0 偏冷）。 */
        val warmth: Float,
        /** 最近 3 秒内是否在取景里看到人脸。 */
        val hasFace: Boolean,
        /** 当前小时（0..23），v1 暂不用，先留着给以后按时段微调用。 */
        @Suppress("unused") val hour: Int,
    )

    /** 自动模式的一次决策：相机 + 曝光 + 原因 + 场景类别。 */
    data class AutoDecision(
        /** 该用的相机 id（FilmLooks 里的 id）。 */
        val cameraId: String,
        /** 后处理曝光补偿（EV），已按 1/3 档取整。 */
        val exposureEv: Float,
        /** 给界面上显示的原因，如“日落暖调”。 */
        val reason: String,
        /** 场景粗分类：night / portrait / golden / warm / cool / daylight，
         *  切换类别时自动模式恢复选片（用户手动选过片也会恢复）。 */
        val sceneCategory: String,
    )

    /** 场景分类 + 选相机。 */
    fun decideCamera(stats: SceneStats): Triple<String, String, String> {
        val lum = stats.luminance
        val warm = stats.warmth
        return when {
            lum < 0.22f ->
                // 2026-12-11：夜景原来给 135 SR（已删），改 Portra 800
                // （高感 + 暖调人像卷，夜里最合适）。
                Triple("portra800", "夜景", "night")
            stats.hasFace ->
                Triple("portra400", "人像", "portrait")
            warm > 0.18f && lum > 0.4f ->
                Triple("gold200", "日落暖调", "golden")
            warm > 0.07f ->
                Triple("portra400", "暖调", "warm")
            warm < -0.07f ->
                // 2026-12-11：阴天冷调原来给 GRD R（已删），改 Pro 400H
                // （冷调柔和、暗部偏冷，21 卷里最冷的一卷）。
                Triple("pro400h", "阴天冷调", "cool")
            else ->
                Triple("ektar100", "晴天", "daylight")
        }
    }

    /**
     * 后处理曝光。cameraId 是最终会用的那台相机（自动选的，
     * 或用户手动选的）——NT16 白天要额外压，抵掉它 LUT 的提亮。
     */
    fun decideExposure(luminance: Float, cameraId: String): Float {
        var ev = when {
            luminance > 0.6f -> -0.3f
            luminance < 0.25f -> 0.3f
            else -> 0f
        }
        // NT16 的 2383 打印 LUT 提亮中间调约 +0.23，白天用会过曝；
        // 白天（够亮）且是 NT16 时额外再压 0.3。夜里用 NT16 不压。
        if (cameraId == "nt16" && luminance > 0.45f) ev -= 0.3f
        // 按 1/3 档取整，和曝光滑条的步进一致，避免来回微调。
        val stepped = (ev * 3f).let { kotlin.math.round(it) / 3f }
        return stepped.coerceIn(-1f, 1f)
    }

    /** 一次算全：先选相机，再按那台相机算曝光。 */
    fun decide(stats: SceneStats): AutoDecision {
        val (cameraId, reason, category) = decideCamera(stats)
        return AutoDecision(
            cameraId = cameraId,
            exposureEv = decideExposure(stats.luminance, cameraId),
            reason = reason,
            sceneCategory = category,
        )
    }
}
