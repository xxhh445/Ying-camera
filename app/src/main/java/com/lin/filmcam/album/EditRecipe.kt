package com.lin.filmcam.album

import com.lin.filmcam.film.AiLutRetouch
import org.json.JSONObject

/**
 * v1.38.0 相册 v2：编辑配方（Photo.editRecipe，JSON）。
 *
 * 配方只记「怎么编」，不动底片和成片文件：
 * 现在只有相框（frameId）；换滤镜直接重写成片文件 + 更新 Photo 的
 * cameraId/cameraCode，不进配方（配方里那套滤镜字段以后再说）。
 * v1.69.0：AI 修图的参数也记进配方（"ai" 对象：AI 返回的原始 7 个数 +
 * reason + model），应用后可复现、可撤销（撤销 = 按原配方重跑一次，
 * 不带 ai 字段）。分区修图后 "ai" 里还多一个 "regions" 数组（0 或 1 个
 * 地平线分区，和服务端字段名一致），读回时按同一套宽容解析恢复。
 * v1.71.0：AI 修图改走端侧 LUT 模型（AiLutRetouch），不再有 7 个参数和
 * 分区，"ai" 只记模型名 + 强度（0..1）：{"model": "lut-finetuned-v1",
 * "intensity": 0.85}。老配方里的 7 个数读出来也修不了（管线已删），
 * aiIntensity() 只认新格式，老格式返回 null（当作没修过）。
 * 微调版 v1：内置模型换成 lut-finetuned.onnx，MODEL_NAME 改为
 * lut-finetuned-v1；aiIntensity() 不认模型名，旧配方（lutwithbgrid-fivek）
 * 的强度照样能读，不影响。
 * v1.72.1：模型文件换成只预测权重的版本（见 AiLutRetouch），模型名
 * 相应改成 *-weights-v2（自然 lut-weights-v2 / 暖调 lut-warm-weights-v2
 * / 冷调 lut-cool-weights-v2 / 鲜艳 lut-vivid-weights-v2）。
 * 用 org.json，不加新依赖。配方坏了/没有 = 当作没相框。
 */
object EditRecipe {

    private const val KEY_FRAME = "frameId"
    private const val KEY_AI = "ai"

    /** 这张照片的相框 id，没有/坏了 = "none"。 */
    fun frameId(recipeJson: String?): String {
        if (recipeJson.isNullOrBlank()) return FrameRenderer.NONE
        return try {
            JSONObject(recipeJson).optString(KEY_FRAME, FrameRenderer.NONE)
                .ifBlank { FrameRenderer.NONE }
        } catch (e: Exception) {
            FrameRenderer.NONE
        }
    }

    /** 换一个相框（保留配方里别的字段，以后加了裁切之类也不会丢）。 */
    fun withFrameId(recipeJson: String?, frameId: String): String {
        val obj = try {
            if (recipeJson.isNullOrBlank()) JSONObject() else JSONObject(recipeJson)
        } catch (e: Exception) {
            JSONObject()
        }
        obj.put(KEY_FRAME, frameId)
        return obj.toString()
    }

    /** 记一次 AI 修图（保留配方里别的字段；同一张照片再修一次就覆盖掉上次的）。
     * [modelName] 是这次实际用的风格模型（自然 lut-weights-v2 /
     * 暖调 lut-warm-weights-v2 / 冷调 lut-cool-weights-v2 / 鲜艳 lut-vivid-weights-v2）。 */
    fun withAi(recipeJson: String?, intensity: Float, modelName: String = AiLutRetouch.MODEL_NAME): String {
        val obj = try {
            if (recipeJson.isNullOrBlank()) JSONObject() else JSONObject(recipeJson)
        } catch (e: Exception) {
            JSONObject()
        }
        obj.put(KEY_AI, JSONObject().apply {
            put("model", modelName)
            put("intensity", intensity.coerceIn(0f, 1f).toDouble())
        })
        return obj.toString()
    }

    /** 这张照片最后一次 AI 修图的强度（0..1），没有/坏了/老格式 = null。 */
    fun aiIntensity(recipeJson: String?): Float? {
        if (recipeJson.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(recipeJson).optJSONObject(KEY_AI) ?: return null
            if (!obj.has("intensity")) return null
            val v = obj.optDouble("intensity", Double.NaN)
            if (!v.isFinite()) return null
            v.toFloat().coerceIn(0f, 1f)
        } catch (e: Exception) {
            null
        }
    }
}
