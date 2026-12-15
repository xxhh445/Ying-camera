package com.lin.filmcam.album

import org.json.JSONObject

/**
 * v1.38.0 相册 v2：编辑配方（Photo.editRecipe，JSON）。
 *
 * 配方只记「怎么编」，不动底片和成片文件：
 * 现在只有相框（frameId）；换滤镜直接重写成片文件 + 更新 Photo 的
 * cameraId/cameraCode，不进配方（配方里那套滤镜字段以后再说）。
 * AI 模式 2026-12-11 已删：老配方里的 "ai" 对象（模型名 + 强度）只读
 * 不写，aiIntensity() 照常解析，读出来仅作记录、不再触发任何修图。
 * 用 org.json，不加新依赖。配方坏了/没有 = 当作没相框。
 */
object EditRecipe {

    private const val KEY_FRAME = "frameId"
    private const val KEY_AI = "ai"
    private const val KEY_LENS = "lens"

    /**
     * 镜头（2026-12-11）：拍照时用的镜头 + 档位，存在配方里，相册二次换
     * 滤镜时跟着保留、重新套用（见 AlbumRefilter）。返回 null = 没用镜头。
     */
    fun lensSelection(recipeJson: String?): Pair<String, String>? {
        if (recipeJson.isNullOrBlank()) return null
        return try {
            val obj = JSONObject(recipeJson).optJSONObject(KEY_LENS) ?: return null
            val lensId = obj.optString("id", "").ifBlank { return null }
            val levelId = obj.optString("level", "").ifBlank { return null }
            lensId to levelId
        } catch (e: Exception) {
            null
        }
    }

    /** 记一次拍照用的镜头（lensId 为 null = 清掉镜头记录）。 */
    fun withLens(recipeJson: String?, lensId: String?, levelId: String?): String {
        val obj = try {
            if (recipeJson.isNullOrBlank()) JSONObject() else JSONObject(recipeJson)
        } catch (e: Exception) {
            JSONObject()
        }
        if (lensId == null) {
            obj.remove(KEY_LENS)
        } else {
            obj.put(KEY_LENS, JSONObject().apply {
                put("id", lensId)
                put("level", levelId ?: "")
            })
        }
        return obj.toString()
    }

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
     * AI 模式已删，此函数只留给老配方读取兼容，不再有调用方写入；
     * [modelName] 是这次实际用的风格模型名（纯字符串，如 lut-weights-v2）。 */
    fun withAi(recipeJson: String?, intensity: Float, modelName: String = "lut-weights-v2"): String {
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
