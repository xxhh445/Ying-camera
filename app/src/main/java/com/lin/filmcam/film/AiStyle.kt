package com.lin.filmcam.film

/**
 * AI 修图风格（v1.72.0）：风格 = 换模型文件，不是让同一个模型听话——
 * 每个模型的口味都训死在权重里（见 STYLES.md）。
 * - 自然 NATURAL：内置权重模型 v2（lut-weights-v2），不下载。
 * - 暖调 WARM / 冷调 COOL / 鲜艳 VIVID：首次选用时从服务器下载
 *   （AiModelUpdate.downloadStyle），存 filesDir/models/style-<id>.onnx。
 * 选中的风格存在 film_prefs（KEY_AI_STYLE），重启后仍有效；
 * 强度滑杆与风格正交，继续有效。
 * v1.72.1：模型文件换成只预测权重的版本（输出 lut/grid/conv_w/conv_b，
 * 由 LutApplier 应用到全分辨率），模型名相应改成 *-weights-v2。
 * v3：暖调 v3 + 冷调/鲜艳 v4（lin 2026-12-08 决定用 v4 替 v3）。
 */
enum class AiStyle(val id: String, val label: String, val modelName: String) {
    NATURAL("natural", "自然", "lut-weights-v2"),
    WARM("warm", "暖调", "lut-warm-weights-v3"),
    COOL("cool", "冷调", "lut-cool-weights-v4"),
    VIVID("vivid", "鲜艳", "lut-vivid-weights-v4");

    companion object {
        fun byId(id: String?): AiStyle =
            entries.firstOrNull { it.id == id } ?: NATURAL
    }
}
