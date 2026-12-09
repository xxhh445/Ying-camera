package com.lin.filmcam.film

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import app.grapheneos.camera.BuildConfig
import app.grapheneos.camera.R
import app.grapheneos.camera.ui.activities.MainActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * App 在线更新（v0.6.0）：新版放 lin 自己的服务器上，App 启动时静默查一次。
 *
 * 流程：启动后查 GET /api/v1/app/latest（404 = 还没发过版，当没更新）→
 * 有比当前 versionCode 大的版就弹框（更新日志 + 大小；强制版不能跳过，
 * 普通版点了“以后再说”就记下来，这个版不再弹）→ 点更新走系统
 * DownloadManager 后台下载 → 下完按 latest.json 里的 sha256 校验，
 * 对得上才调安装（SHA-256 是必须的：全站是 HTTP，防中途篡改）。
 * 下载中途 App 被杀也没事：下完的包和下载记录都记在本地，下次启动
 * 查到就直接提示安装，不用重新下载。
 *
 * 安装要两样东西：清单里的 REQUEST_INSTALL_PACKAGES 权限 + 用户第一
 * 次去系统设置里允许一次“安装未知应用”。签名必须和手机上装的包一致
 * （现在是 debug 签名，换签名要卸载重装，所以别轻易换）。
 *
 * 发新版只有一条路：lin 给奶蛙下命令，奶蛙打包后把 APK 传到服务器
 * /srv/ying-updates/releases/，再改 latest.json 发布。App 只认
 * latest.json 里的那一个版本。
 */
object AppUpdate {
    private const val TAG = "AppUpdate"

    /** 在线更新的服务端地址：服务器上只剩极简发版服务（查新版 + 下 APK）。 */
    const val BASE_URL = "http://47.96.86.180"

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 服务端 /api/v1/app/latest 返回的一个版本。 */
    data class Release(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: String,
        val changelog: String,
        val sha256: String,
        val sizeBytes: Long,
        val force: Boolean,
    ) {
        companion object {
            fun fromJson(json: JSONObject): Release? {
                val code = json.optInt("version_code", 0)
                val name = json.optString("version_name", "")
                val url = json.optString("apk_url", "")
                val sum = json.optString("sha256", "")
                if (code <= 0 || name.isBlank() || url.isBlank() || sum.isBlank()) return null
                return Release(
                    versionCode = code,
                    versionName = name,
                    apkUrl = if (url.startsWith("http")) url else BASE_URL + url,
                    changelog = json.optString("changelog", ""),
                    sha256 = sum,
                    sizeBytes = json.optLong("size_bytes", 0),
                    force = json.optBoolean("force", false),
                )
            }
        }
    }

    /** 查服务器最新版：没发过版（404）= null；没网/其他错 = failure。回调在主线程。 */
    fun checkLatest(onResult: (Result<Release?>) -> Unit) {
        thread {
            val r = try {
                val conn = (URL("$BASE_URL/api/v1/app/latest")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                try {
                    val code = conn.responseCode
                    if (code == 404) {
                        Result.success(null)
                    } else {
                        val body = conn.inputStream.bufferedReader().readText()
                        if (code !in 200..299) throw IOException("HTTP $code")
                        Result.success(Release.fromJson(JSONObject(body)))
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                Log.w(TAG, "check latest failed", e)
                Result.failure(e)
            }
            mainHandler.post { onResult(r) }
        }
    }

    /** 启动时静默查一次：没更新/没网/用户点过“以后再说”都一声不吭。 */
    fun checkOnLaunch(activity: MainActivity) {
        // 先看有没有上次下完还没装的包：有就直接提示安装，不再联网查。
        val pending = pendingDownloadedRelease(activity)
        if (pending != null) {
            val (file, release) = pending
            if (release.versionCode <= BuildConfig.VERSION_CODE) {
                // 装过了（升级后旧包还在）：清掉记录，别再弹安装。
                activity.filmController.clearPendingUpdate()
            } else {
                promptInstall(activity, file, release)
                return
            }
        }
        checkLatest { result ->
            val release = result.getOrNull() ?: return@checkLatest
            if (release.versionCode <= BuildConfig.VERSION_CODE) return@checkLatest
            if (!release.force &&
                activity.filmController.dismissedUpdateCode == release.versionCode
            ) return@checkLatest
            showUpdateDialog(activity, release)
        }
    }

    /** 设置里手动查：有更新弹框，没更新/查失败都用 Toast 告诉用户。 */
    fun checkNow(activity: MainActivity) {
        checkLatest { result ->
            val release = result.getOrNull()
            if (result.isFailure) {
                activity.showMessage(activity.getString(R.string.app_update_check_failed))
                return@checkLatest
            }
            if (release == null || release.versionCode <= BuildConfig.VERSION_CODE) {
                activity.showMessage(activity.getString(R.string.app_update_no_update))
                return@checkLatest
            }
            showUpdateDialog(activity, release)
        }
    }

    /** 下载完成广播（MainActivity 注册）：只处理我们自己下的那个包。 */
    fun onDownloadComplete(activity: MainActivity, downloadId: Long) {
        if (downloadId < 0 ||
            downloadId != activity.filmController.pendingUpdateDownloadId
        ) return
        val release = pendingRelease(activity) ?: return
        val file = downloadedApkFile(activity, release) ?: run {
            activity.showMessage(activity.getString(R.string.app_update_download_failed))
            activity.filmController.clearPendingUpdate()
            return
        }
        verifyAndInstall(activity, file, release)
    }

    private fun showUpdateDialog(activity: MainActivity, release: Release) {
        val size = if (release.sizeBytes > 0) {
            "（约 ${"%.1f".format(release.sizeBytes / 1024f / 1024f)} MB）"
        } else ""
        val msg = buildString {
            append("新版本 ${release.versionName}$size")
            if (release.changelog.isNotBlank()) append("\n\n${release.changelog}")
            if (release.force) append("\n\n这是紧急修复版，需要更新后才能继续使用。")
        }
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(activity.getString(R.string.app_update_title))
            .setMessage(msg)
            .setPositiveButton(activity.getString(R.string.app_update_now)) { _, _ ->
                startDownload(activity, release)
            }
            .setCancelable(!release.force)
        if (!release.force) {
            builder.setNegativeButton(activity.getString(R.string.app_update_later)) { _, _ ->
                activity.filmController.dismissedUpdateCode = release.versionCode
            }
        }
        builder.show()
    }

    private fun startDownload(activity: MainActivity, release: Release) {
        val fileName = "app-${release.versionCode}.apk"
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val req = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle("影 ${release.versionName}")
            .setDescription("正在下载新版本")
            .setDestinationInExternalFilesDir(
                activity, Environment.DIRECTORY_DOWNLOADS, fileName)
            .setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        val id = dm.enqueue(req)
        activity.filmController.pendingUpdateDownloadId = id
        activity.filmController.pendingUpdateJson = JSONObject().apply {
            put("version_code", release.versionCode)
            put("version_name", release.versionName)
            put("sha256", release.sha256)
        }.toString()
        activity.showMessage(activity.getString(R.string.app_update_downloading))
    }

    /** 下完的包还在不在、下载状态成没成功：成功才返回文件，否则 null。 */
    private fun downloadedApkFile(activity: MainActivity, release: Release): File? {
        val dm = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = activity.filmController.pendingUpdateDownloadId
        if (id < 0) return null
        dm.query(DownloadManager.Query().setFilterById(id)).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val status = cursor.getInt(
                cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            if (status != DownloadManager.STATUS_SUCCESSFUL) return null
        }
        val file = File(activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "app-${release.versionCode}.apk")
        return file.takeIf { it.isFile }
    }

    private fun pendingRelease(activity: MainActivity): Release? {
        val json = activity.filmController.pendingUpdateJson ?: return null
        return try {
            val obj = JSONObject(json)
            val code = obj.optInt("version_code", 0)
            val name = obj.optString("version_name", "")
            val sum = obj.optString("sha256", "")
            if (code <= 0 || name.isBlank() || sum.isBlank()) null
            else Release(code, name, "", "", sum, 0, false)
        } catch (e: Exception) {
            null
        }
    }

    /** 上次下完还没装的包：文件在 + 记录在就返回（file, release）。 */
    private fun pendingDownloadedRelease(activity: MainActivity): Pair<File, Release>? {
        val release = pendingRelease(activity) ?: return null
        val file = downloadedApkFile(activity, release) ?: return null
        return file to release
    }

    private fun verifyAndInstall(activity: MainActivity, file: File, release: Release) {
        thread {
            val ok = try {
                sha256Hex(file) == release.sha256.lowercase()
            } catch (e: Exception) {
                Log.w(TAG, "verify apk failed", e)
                false
            }
            mainHandler.post {
                if (!ok) {
                    file.delete()
                    activity.filmController.clearPendingUpdate()
                    activity.showMessage(
                        activity.getString(R.string.app_update_verify_failed))
                    return@post
                }
                promptInstall(activity, file, release)
            }
        }
    }

    private fun promptInstall(activity: MainActivity, file: File, release: Release) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            // 第一次要用户去系统设置里允许一次“安装未知应用”；回来后
            // 下次启动还会再提示安装（包和记录都在，不用重新下载）。
            activity.showMessage(activity.getString(R.string.app_update_install_blocked))
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${activity.packageName}")
            }
            activity.startActivity(intent)
            return
        }
        val uri = FileProvider.getUriForFile(
            activity, "${activity.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(intent)
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
