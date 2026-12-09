package com.lin.filmcam.film

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.grapheneos.camera.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * AI 修图模型的在线升级：
 *
 * 模型文件不再只能跟着 APK 走——服务器上放一份模型清单
 * （/srv/ying-updates/models/latest.json），App 启动时静默查一次，
 * 有比已装版本新的模型就后台下载（2MB 小文件）、SHA-256 校验通过后
 * 存进 filesDir/models/lut-current.onnx，下次启动修图直接用新的，
 * 用户无感。包里 assets 的内置模型永远留着当保底：新模型下载失败、
 * 校验对不上、加载失败，都会自动回退内置模型，绝不能因为模型文件
 * 坏了就修不了图。
 *
 * 版本规则：内置模型版本就是 [BUNDLED_MODEL_VERSION]（=2，权重模型
 * lut-weights-v2）；SharedPreferences 只记“下载的模型”的版本与
 * hash；只有清单 version 大于已存版本才下载。清单里带
 * min_app_version_code，App 自身 versionCode 更低就跳过（架构变了
 * 才需要它；只换权重、架构不变时，新模型在旧 App 上也能跑）。
 * v1.72.1 的权重模型是架构变化（端到端 → 只预测权重），所以清单
 * version 2 的 min_app_version_code 写 90，1.72.0 及更早的 App
 * 不会下载它。
 *
 * 新模型下次启动生效即可（已加载的 session 不中途重载）。
 * 不弹 toast、不打扰用户：没网、下失败、服务器没响应都静默跳过，
 * 下次启动再试。
 */
object AiModelUpdate {
    private const val TAG = "AiModelUpdate"

    /** 内置模型的版本：assets 里的就是 v2（权重模型 lut-weights-v2）。 */
    const val BUNDLED_MODEL_VERSION = 2

    /** 模型清单地址（静态 JSON，nginx 直接 alias，和 /api/v1/app/latest 同款做法）。 */
    private const val MANIFEST_URL = "${AppUpdate.BASE_URL}/api/v1/app/model/latest"

    /**
     * 风格目录地址（静态 JSON，nginx 直接 alias）。
     * v1.72.1：风格目录换成 styles-v2.json（权重模型），旧的 styles.json
     * 保持 v1 不动——1.72.0 的 App 还在按那个地址拉 v1 端到端模型，
     * 动了它，旧版用户第一次选风格会下到不兼容的权重模型、修图失败。
     * v3：暖调 v3 + 冷调/鲜艳 v4（lin 2026-12-08 决定用 v4 替 v3），
     * 目录换成 styles-v3.json；styles-v2.json 保持不动。
     */
    private const val STYLES_URL = "${AppUpdate.BASE_URL}/api/v1/app/model/styles-v3.json"

    private const val PREFS_NAME = "ai_model_update"
    private const val KEY_VERSION = "downloaded_version"
    private const val KEY_SHA256 = "downloaded_sha256"

    /** 下载的模型所在目录（filesDir/models/）与文件名。 */
    private const val MODEL_DIR = "models"
    private const val MODEL_FILE_NAME = "lut-current.onnx"
    private const val MODEL_TMP_NAME = "lut-download.tmp"

    /** 风格模型文件名：style-<id>.onnx / 下载临时文件 style-<id>.tmp。 */
    private fun styleFileName(styleId: String) = "style-$styleId.onnx"
    private fun styleTmpName(styleId: String) = "style-$styleId.tmp"
    private fun styleVersionKey(styleId: String) = "style_${styleId}_version"
    private fun styleShaKey(styleId: String) = "style_${styleId}_sha256"

    /** 服务端模型清单（/srv/ying-updates/models/latest.json）。 */
    data class ModelManifest(
        val version: Int,
        val versionName: String,
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
        val minAppVersionCode: Int,
    ) {
        companion object {
            fun fromJson(json: JSONObject): ModelManifest? {
                val version = json.optInt("version", 0)
                val name = json.optString("version_name", "")
                val url = json.optString("url", "")
                val sum = json.optString("sha256", "")
                if (version <= 0 || name.isBlank() || url.isBlank() || sum.isBlank()) return null
                return ModelManifest(
                    version = version,
                    versionName = name,
                    url = if (url.startsWith("http")) url else AppUpdate.BASE_URL + url,
                    sha256 = sum,
                    sizeBytes = json.optLong("size_bytes", 0),
                    minAppVersionCode = json.optInt("min_app_version_code", 0),
                )
            }
        }
    }

    /** 启动时静默查一次：没新版/没网/下失败都一声不吭，下次启动再试。 */
    fun checkOnLaunch(context: Context) {
        thread {
            try {
                checkAndDownload(context.applicationContext)
            } catch (e: Exception) {
                Log.w(TAG, "model update check failed", e)
            }
        }
    }

    private fun checkAndDownload(context: Context) {
        val manifest = fetchManifest() ?: return
        val storedVersion = downloadedVersion(context)
        if (manifest.version <= storedVersion) return
        if (manifest.minAppVersionCode > BuildConfig.VERSION_CODE) {
            Log.i(TAG, "model v${manifest.version} needs app " +
                "${manifest.minAppVersionCode}, skipping")
            return
        }
        downloadAndInstall(context, manifest)
    }

    private fun fetchManifest(): ModelManifest? {
        val conn = (URL(MANIFEST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "model manifest HTTP $code")
                return null
            }
            return ModelManifest.fromJson(
                JSONObject(conn.inputStream.bufferedReader().readText()))
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadAndInstall(context: Context, manifest: ModelManifest) {
        val dir = File(context.filesDir, MODEL_DIR).apply { if (!exists()) mkdirs() }
        val tmp = File(dir, MODEL_TMP_NAME)
        val dest = File(dir, MODEL_FILE_NAME)
        try {
            val conn = (URL(manifest.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) {
                    Log.w(TAG, "model download HTTP ${conn.responseCode}")
                    return
                }
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
            } finally {
                conn.disconnect()
            }
            if (manifest.sizeBytes > 0 && tmp.length() != manifest.sizeBytes) {
                Log.w(TAG, "model size mismatch: ${tmp.length()} != ${manifest.sizeBytes}")
                tmp.delete()
                return
            }
            val sum = sha256Hex(tmp)
            if (sum != manifest.sha256.lowercase()) {
                Log.w(TAG, "model sha256 mismatch, discarding")
                tmp.delete()
                return
            }
            // 先删旧文件再改名，避免 renameTo 在目标存在时失败。
            dest.delete()
            if (!tmp.renameTo(dest)) {
                Log.w(TAG, "model rename failed")
                tmp.delete()
                return
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putInt(KEY_VERSION, manifest.version)
                .putString(KEY_SHA256, manifest.sha256.lowercase())
                .apply()
            Log.i(TAG, "model updated to v${manifest.version} (${manifest.versionName})")
        } catch (e: Exception) {
            Log.w(TAG, "model download failed", e)
            tmp.delete()
        }
    }

    /** 已下载的模型版本（没下过 = 内置版本）。 */
    fun downloadedVersion(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_VERSION, BUNDLED_MODEL_VERSION)
    }

    /**
     * 可用的下载模型文件：文件在 + hash 和记录一致才返回；
     * 对不上就删掉文件、把记录清回内置版本，返回 null（调用方回退内置模型）。
     */
    fun downloadedModelFile(context: Context): File? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val version = prefs.getInt(KEY_VERSION, BUNDLED_MODEL_VERSION)
        if (version <= BUNDLED_MODEL_VERSION) return null
        val expected = prefs.getString(KEY_SHA256, null) ?: return null
        val file = File(File(context.filesDir, MODEL_DIR), MODEL_FILE_NAME)
        if (!file.isFile) return null
        val ok = try {
            sha256Hex(file) == expected.lowercase()
        } catch (e: Exception) {
            Log.w(TAG, "verify downloaded model failed", e)
            false
        }
        if (!ok) {
            Log.w(TAG, "downloaded model hash mismatch, discarding")
            file.delete()
            clearDownloaded(context)
            return null
        }
        return file
    }

    /** 清掉下载记录（回到内置模型）。 */
    fun clearDownloaded(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_VERSION, BUNDLED_MODEL_VERSION)
            .remove(KEY_SHA256)
            .apply()
    }

    // ==================== 风格模型（v1.72.0，按需下载） ====================

    /** 服务端风格目录（/srv/ying-updates/models/styles.json）里的一条。 */
    data class StyleEntry(
        val id: String,
        val label: String,
        val version: Int,
        val versionName: String,
        val url: String,
        val sha256: String,
        val sizeBytes: Long,
    ) {
        companion object {
            fun fromJson(json: JSONObject): StyleEntry? {
                val id = json.optString("id", "")
                val url = json.optString("url", "")
                val sum = json.optString("sha256", "")
                if (id.isBlank() || url.isBlank() || sum.isBlank()) return null
                return StyleEntry(
                    id = id,
                    label = json.optString("label", id),
                    version = json.optInt("version", 0),
                    versionName = json.optString("version_name", ""),
                    url = if (url.startsWith("http")) url else AppUpdate.BASE_URL + url,
                    sha256 = sum,
                    sizeBytes = json.optLong("size_bytes", 0),
                )
            }
        }
    }

    /** 拉风格目录（失败返回 null；调用方在后台线程调）。 */
    private fun fetchStyles(): List<StyleEntry>? {
        val conn = (URL(STYLES_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) {
                Log.w(TAG, "styles manifest HTTP ${conn.responseCode}")
                return null
            }
            val arr = JSONObject(conn.inputStream.bufferedReader().readText())
                .optJSONArray("styles") ?: return null
            val out = mutableListOf<StyleEntry>()
            for (i in 0 until arr.length()) {
                StyleEntry.fromJson(arr.optJSONObject(i) ?: continue)?.let { out.add(it) }
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 可用的已下载风格模型文件：文件在 + hash 和记录一致才返回；
     * 对不上就删掉文件、清记录、返回 null（调用方回退自然模型）。
     * 自然风格不走这里（内置模型，不下载）。
     */
    fun styleModelFile(context: Context, styleId: String): File? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val expected = prefs.getString(styleShaKey(styleId), null) ?: return null
        val file = File(File(context.filesDir, MODEL_DIR), styleFileName(styleId))
        if (!file.isFile) return null
        val ok = try {
            sha256Hex(file) == expected.lowercase()
        } catch (e: Exception) {
            Log.w(TAG, "verify style model $styleId failed", e)
            false
        }
        if (!ok) {
            Log.w(TAG, "style model $styleId hash mismatch, discarding")
            file.delete()
            clearStyle(context, styleId)
            return null
        }
        return file
    }

    /** 清掉指定风格的下载记录（文件一并删掉；调用方回退自然模型）。 */
    fun clearStyle(context: Context, styleId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(styleVersionKey(styleId))
            .remove(styleShaKey(styleId))
            .apply()
        File(File(context.filesDir, MODEL_DIR), styleFileName(styleId)).delete()
    }

    /**
     * 按需下载一个风格模型（后台线程跑；结果回主线程调 [onDone]）。
     * 每次都重新下载（文件丢了/坏了也能补回来），下载完先对大小、再算
     * SHA-256，对不上就删掉、不保存，返回 false；对上才存盘、记版本与
     * hash，返回 true。没网、目录拉不到、下失败都返回 false，不抛异常。
     */
    fun downloadStyle(context: Context, styleId: String, onDone: (Boolean) -> Unit) {
        thread {
            val ok = try {
                downloadStyleBlocking(context.applicationContext, styleId)
            } catch (e: Exception) {
                Log.w(TAG, "style download $styleId failed", e)
                false
            }
            Handler(Looper.getMainLooper()).post { onDone(ok) }
        }
    }

    private fun downloadStyleBlocking(context: Context, styleId: String): Boolean {
        val entry = fetchStyles()?.firstOrNull { it.id == styleId } ?: return false
        val dir = File(context.filesDir, MODEL_DIR).apply { if (!exists()) mkdirs() }
        val tmp = File(dir, styleTmpName(styleId))
        val dest = File(dir, styleFileName(styleId))
        try {
            val conn = (URL(entry.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) {
                    Log.w(TAG, "style download HTTP ${conn.responseCode}")
                    return false
                }
                conn.inputStream.use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
            } finally {
                conn.disconnect()
            }
            if (entry.sizeBytes > 0 && tmp.length() != entry.sizeBytes) {
                Log.w(TAG, "style size mismatch: ${tmp.length()} != ${entry.sizeBytes}")
                tmp.delete()
                return false
            }
            val sum = sha256Hex(tmp)
            if (sum != entry.sha256.lowercase()) {
                Log.w(TAG, "style sha256 mismatch, discarding")
                tmp.delete()
                return false
            }
            dest.delete()
            if (!tmp.renameTo(dest)) {
                Log.w(TAG, "style rename failed")
                tmp.delete()
                return false
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putInt(styleVersionKey(styleId), entry.version)
                .putString(styleShaKey(styleId), entry.sha256.lowercase())
                .apply()
            Log.i(TAG, "style $styleId downloaded (${entry.versionName})")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "style download $styleId failed", e)
            tmp.delete()
            return false
        }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
