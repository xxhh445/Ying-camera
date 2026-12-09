package com.lin.filmcam.film

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.sqrt

/**
 * 镜头探测（v1.54.0，多机型适配第一步：先探测、记录，不改焦段行为）。
 *
 * 首次进入软件时，在后台线程读一遍 CameraCharacteristics 元数据，
 * 摸清这台手机到底有几颗镜头、每颗的真实焦距 / 传感器尺寸 / 等效焦距 /
 * 最大 JPEG / 变焦范围，结果存 SharedPreferences、打 LensProbe 日志。
 * 以后做动态焦段表（不同机型自动生成焦段档位）就直接读这份记录，
 * 不用每次启动都重新问相机服务。
 *
 * 关键点：
 * - 只读元数据（CameraManager.getCameraCharacteristics），不需要相机权限，
 *   也不打开相机，所以可以在授权之前跑，不会弹权限、不会拖慢取景器启动。
 * - 逻辑多摄（LOGICAL_MULTI_CAMERA）背后有多颗物理镜头：每颗物理镜头
 *   单独记一条（parentId = 逻辑相机 id），逻辑相机本身也记一条
 *   （变焦范围、最大 JPEG 以逻辑相机为准，CameraX 看到的就是它）。
 * - 等效焦距 = 真实焦距 × 43.27 / 传感器对角线（mm）。传感器尺寸读不到
 *   的机型（个别厂商不报），等效焦距留空，只记真实焦距。
 * - 单颗镜头读失败不影响整表（try/catch 到镜头级）；整表失败也只记 error，
 *   不崩、不重试——下次启动不再探测（flag 已置位）。手动重测入口 probeNow() 已于
 *   2026-12-06 清理删除（备份在 code-cleanup-backup-20261206/b-class/），想重测可清掉
 *   lens_probe_done 后重启。
 * - 探测结果只影响记录，不影响拍照：焦段档位、裁切系数、变焦倍率
 *   目前仍是写死的 15 Pro 配置（FilmController），直到动态焦段表那轮再接。
 */
object LensProbe {

    private const val TAG = "LensProbe"

    /** 与 FilmController 共用同一个 SharedPreferences 文件（film_prefs）。 */
    private const val PREFS_NAME = "film_prefs"
    private const val KEY_DONE = "lens_probe_done"
    private const val KEY_RESULT = "lens_probe_result_json"

    /** 35mm 胶片对角线（mm）：36×24 → sqrt(36²+24²) ≈ 43.27。 */
    private const val FULL_FRAME_DIAGONAL_MM = 43.27f

    /** 一颗镜头（物理镜头，或逻辑相机本身）。 */
    data class ProbedLens(
        val cameraId: String,
        /** 逻辑相机的物理子镜头才有值（= 逻辑相机的 id），否则 null。 */
        val parentId: String?,
        /** "back" / "front" / "external" / "unknown"。 */
        val facing: String,
        /** 真实焦距（mm），逻辑多摄可能有多个值。 */
        val focalLengthsMm: List<Float>,
        /** 等效焦距（mm），传感器尺寸未知时为空。 */
        val equivMm: List<Float>,
        /** 传感器尺寸（宽 × 高，mm），读不到时 null。 */
        val sensorMm: Pair<Float, Float>?,
        /** 最大 JPEG 输出尺寸（"宽x高"），读不到时 null。 */
        val maxJpeg: String?,
        /** 逻辑相机背后的物理镜头 id（非逻辑相机为空）。 */
        val physicalIds: List<String>,
        val isLogicalMulti: Boolean,
        /** 变焦倍率范围（min..max），API 30 以下读不到时 null。 */
        val zoomRange: Pair<Float, Float>?,
    )

    data class LensProbeResult(
        val model: String,
        val manufacturer: String,
        val probedAt: Long,
        val back: List<ProbedLens>,
        val front: List<ProbedLens>,
        val error: String?,
    ) {
        val succeeded: Boolean get() = error == null

        /** 后摄等效焦距（去重、排序、取整），给 Toast / 以后动态焦段表用。 */
        val backEquivMm: List<Int>
            get() = back.flatMap { it.equivMm }.map { it.toInt() }
                .distinct().sorted()
    }

    /**
     * 首次进入时调用：已经探测过就什么都不做（返回 false，不回调）；
     * 否则起后台线程探测，完成后存盘，并在主线程回调一次。
     */
    fun probeOnFirstLaunch(context: Context, onDone: (LensProbeResult) -> Unit = {}): Boolean {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return false
        Thread({
            val result = probe(appContext)
            save(appContext, result)
            Handler(Looper.getMainLooper()).post { onDone(result) }
        }, "lens-probe").start()
        return true
    }

    /** 读缓存的探测结果（没有 / 解析失败返回 null）。 */
    fun loadCached(context: Context): LensProbeResult? {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RESULT, null) ?: return null
        return try {
            fromJson(JSONObject(json))
        } catch (e: Exception) {
            Log.w(TAG, "lens probe: cached result parse failed", e)
            null
        }
    }

    private fun save(context: Context, result: LensProbeResult) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_DONE, true)
            .putString(KEY_RESULT, toJson(result).toString())
            .apply()
    }

    /**
     * 同步探测（调用方负责放后台线程）。
     * 只读 CameraCharacteristics，不需要相机权限、不打开相机。
     */
    fun probe(context: Context): LensProbeResult {
        val model = Build.MODEL ?: "unknown"
        val manufacturer = Build.MANUFACTURER ?: "unknown"
        val back = mutableListOf<ProbedLens>()
        val front = mutableListOf<ProbedLens>()
        var error: String? = null
        try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            // 物理镜头 id 可能同时出现在 cameraIdList 里（个别厂商），记过一次就跳过，
            // 避免同一颗镜头在表里出现两次。
            val seenPhysical = mutableSetOf<String>()
            for (id in manager.cameraIdList) {
                if (id in seenPhysical) continue
                try {
                    val chars = manager.getCameraCharacteristics(id)
                    val facing = facingString(chars.get(CameraCharacteristics.LENS_FACING))
                    val target = if (facing == "back") back else front
                    val physicalIds = physicalIds(chars)
                    if (physicalIds.isNotEmpty()) {
                        // 逻辑多摄：先记每颗物理镜头，再记逻辑相机本身。
                        for (pid in physicalIds) {
                            seenPhysical += pid
                            try {
                                val pchars = manager.getCameraCharacteristics(pid)
                                probeOne(pid, id, facing, pchars, isLogicalMulti = true)
                                    ?.let { target += it }
                            } catch (e: Exception) {
                                Log.w(TAG, "lens probe: physical camera $pid failed", e)
                            }
                        }
                        probeOne(id, null, facing, chars, isLogicalMulti = true,
                            physicalIds = physicalIds)?.let { target += it }
                    } else {
                        probeOne(id, null, facing, chars, isLogicalMulti = false)
                            ?.let { target += it }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "lens probe: camera $id failed", e)
                }
            }
        } catch (e: Exception) {
            error = e.toString()
            Log.w(TAG, "lens probe failed", e)
        }
        val result = LensProbeResult(model, manufacturer, System.currentTimeMillis(),
            back, front, error)
        logResult(result)
        return result
    }

    /** 读一颗镜头（或一个逻辑相机）的全部字段；读不到关键字段时返回 null。 */
    private fun probeOne(
        id: String,
        parentId: String?,
        facing: String,
        chars: CameraCharacteristics,
        isLogicalMulti: Boolean,
        physicalIds: List<String> = emptyList(),
    ): ProbedLens? {
        val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.toList().orEmpty()
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val sensorMm = sensorSize?.let { it.width to it.height }
        val equiv = if (sensorMm != null) {
            val diag = sqrt(sensorMm.first * sensorMm.first +
                sensorMm.second * sensorMm.second)
            if (diag > 0) focals.map { it * FULL_FRAME_DIAGONAL_MM / diag } else emptyList()
        } else {
            emptyList()
        }
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                    ?.let { it.lower to it.upper }
            } catch (e: Exception) {
                null
            }
        } else {
            null
        }
        return ProbedLens(
            cameraId = id,
            parentId = parentId,
            facing = facing,
            focalLengthsMm = focals,
            equivMm = equiv,
            sensorMm = sensorMm,
            maxJpeg = maxJpegSize(chars),
            physicalIds = physicalIds.ifEmpty { physicalIds(chars) },
            isLogicalMulti = isLogicalMulti,
            zoomRange = zoomRange,
        )
    }

    /** 每颗镜头的最大 JPEG 输出尺寸（标准尺寸 + API 31+ 高分辨率尺寸，取面积最大）。 */
    private fun maxJpegSize(chars: CameraCharacteristics): String? {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return null
        var best: Size? = null
        var bestArea = 0
        val consider = { s: Size? ->
            if (s != null) {
                val area = s.width * s.height
                if (area > bestArea) {
                    bestArea = area
                    best = s
                }
            }
        }
        try {
            map.getOutputSizes(ImageFormat.JPEG)?.forEach { consider(it) }
        } catch (e: Exception) {
            Log.w(TAG, "lens probe: getOutputSizes failed", e)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.forEach { consider(it) }
            } catch (e: Exception) {
                Log.w(TAG, "lens probe: getHighResolutionOutputSizes failed", e)
            }
        }
        return best?.let { "${it.width}x${it.height}" }
    }

    private fun physicalIds(chars: CameraCharacteristics): List<String> =
        try {
            chars.getPhysicalCameraIds()?.toList().orEmpty()
        } catch (e: Exception) {
            emptyList()
        }

    private fun facingString(facing: Int?): String = when (facing) {
        CameraCharacteristics.LENS_FACING_BACK -> "back"
        CameraCharacteristics.LENS_FACING_FRONT -> "front"
        CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
        else -> "unknown"
    }

    private fun logResult(result: LensProbeResult) {
        Log.d(TAG, "lens probe: model=${result.model} manufacturer=${result.manufacturer} " +
            "back=${result.back.size} front=${result.front.size} error=${result.error}")
        (result.back + result.front).forEach { lens ->
            Log.d(TAG, "lens: id=${lens.cameraId} parent=${lens.parentId} " +
                "facing=${lens.facing} focalMm=${lens.focalLengthsMm} " +
                "equivMm=${lens.equivMm.joinToString(",") { "%.1f".format(it) }} " +
                "sensorMm=${lens.sensorMm} maxJpeg=${lens.maxJpeg} " +
                "physical=${lens.physicalIds} logicalMulti=${lens.isLogicalMulti} " +
                "zoom=${lens.zoomRange}")
        }
    }

    // ---- 持久化（org.json，不加新依赖；坏了 / 没有 = 当作没探测过） ----

    private fun toJson(result: LensProbeResult): JSONObject {
        val o = JSONObject()
        o.put("model", result.model)
        o.put("manufacturer", result.manufacturer)
        o.put("probedAt", result.probedAt)
        if (result.error != null) o.put("error", result.error)
        o.put("back", JSONArray(result.back.map { lensToJson(it) }))
        o.put("front", JSONArray(result.front.map { lensToJson(it) }))
        return o
    }

    private fun lensToJson(l: ProbedLens): JSONObject {
        val o = JSONObject()
        o.put("cameraId", l.cameraId)
        if (l.parentId != null) o.put("parentId", l.parentId)
        o.put("facing", l.facing)
        o.put("focalMm", JSONArray(l.focalLengthsMm.map { it.toDouble() }))
        o.put("equivMm", JSONArray(l.equivMm.map { it.toDouble() }))
        l.sensorMm?.let {
            o.put("sensorMm", JSONArray(listOf(it.first.toDouble(), it.second.toDouble())))
        }
        if (l.maxJpeg != null) o.put("maxJpeg", l.maxJpeg)
        o.put("physicalIds", JSONArray(l.physicalIds))
        o.put("isLogicalMulti", l.isLogicalMulti)
        l.zoomRange?.let {
            o.put("zoomMin", it.first.toDouble())
            o.put("zoomMax", it.second.toDouble())
        }
        return o
    }

    private fun fromJson(o: JSONObject): LensProbeResult {
        fun lenses(key: String): List<ProbedLens> {
            val arr = o.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).map { lensFromJson(arr.getJSONObject(it)) }
        }
        return LensProbeResult(
            model = o.optString("model", "unknown"),
            manufacturer = o.optString("manufacturer", "unknown"),
            probedAt = o.optLong("probedAt", 0L),
            back = lenses("back"),
            front = lenses("front"),
            error = o.optString("error").takeIf { it.isNotEmpty() },
        )
    }

    private fun lensFromJson(o: JSONObject): ProbedLens {
        fun floatList(key: String): List<Float> {
            val arr = o.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).map { arr.optDouble(it).toFloat() }
        }
        val sensor = o.optJSONArray("sensorMm")?.let {
            if (it.length() >= 2) it.optDouble(0).toFloat() to it.optDouble(1).toFloat() else null
        }
        val zoom = if (o.has("zoomMin") && o.has("zoomMax")) {
            o.optDouble("zoomMin").toFloat() to o.optDouble("zoomMax").toFloat()
        } else {
            null
        }
        return ProbedLens(
            cameraId = o.optString("cameraId", "?"),
            parentId = o.optString("parentId").takeIf { it.isNotEmpty() },
            facing = o.optString("facing", "unknown"),
            focalLengthsMm = floatList("focalMm"),
            equivMm = floatList("equivMm"),
            sensorMm = sensor,
            maxJpeg = o.optString("maxJpeg").takeIf { it.isNotEmpty() },
            physicalIds = o.optJSONArray("physicalIds")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }
            }.orEmpty(),
            isLogicalMulti = o.optBoolean("isLogicalMulti", false),
            zoomRange = zoom,
        )
    }
}
