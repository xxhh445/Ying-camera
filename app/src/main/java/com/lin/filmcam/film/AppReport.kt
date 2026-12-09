package com.lin.filmcam.film

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.grapheneos.camera.BuildConfig
import app.grapheneos.camera.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 管理后台（v0.7.0）：App 启动时悄悄上报一次安装信息，再拉一次新通知。
 *
 * 上报的只有安装 ID（首次启动随机生成，存在本地）+ 版本 + 机型，后台
 * 只看得到安装数、版本分布和活跃情况，看不到任何个人信息。没网就静默
 * 跳过，不打扰用户。
 *
 * 通知是 lin 在后台写的公告（新版说明、内测通知之类）：启动时拉一次，
 * 没看过的按新的在前一个个弹出来，关掉就是看过了，不再弹。
 */
object AppReport {
    private const val TAG = "AppReport"
    private val mainHandler = Handler(Looper.getMainLooper())

    data class Notice(val id: Long, val title: String, val body: String)

    /** 启动时上报一次安装信息（安装 ID + 版本 + 机型）。 */
    fun reportLaunch(controller: FilmController) {
        thread {
            try {
                val body = JSONObject().apply {
                    put("install_id", controller.installId)
                    put("version_name", BuildConfig.VERSION_NAME)
                    put("version_code", BuildConfig.VERSION_CODE)
                    put("model", Build.MODEL)
                }
                val conn = (URL("${AppUpdate.BASE_URL}/api/v1/app/report")
                    .openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) Log.w(TAG, "report failed: $code")
                conn.disconnect()
            } catch (e: Exception) {
                Log.w(TAG, "report failed", e)
            }
        }
    }

    /** 拉一次新通知，没看过的按新的在前一个个弹。 */
    fun checkNotices(activity: Activity, controller: FilmController) {
        thread {
            val notices = fetchNotices() ?: return@thread
            val unseen = notices.filter { it.id.toString() !in controller.seenNoticeIds }
            if (unseen.isEmpty()) return@thread
            mainHandler.post { showNotice(activity, controller, unseen, 0) }
        }
    }

    private fun fetchNotices(): List<Notice>? {
        try {
            val conn = (URL("${AppUpdate.BASE_URL}/api/v1/app/notices")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = JSONObject(text).optJSONArray("notices") ?: JSONArray()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Notice(o.optLong("id"), o.optString("title"), o.optString("body"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "fetch notices failed", e)
            return null
        }
    }

    private fun showNotice(
        activity: Activity,
        controller: FilmController,
        notices: List<Notice>,
        index: Int,
    ) {
        if (index >= notices.size || activity.isFinishing || activity.isDestroyed) return
        val notice = notices[index]
        MaterialAlertDialogBuilder(activity)
            .setTitle(notice.title)
            .setMessage(notice.body)
            .setPositiveButton(R.string.app_notice_ok) { dialog, _ -> dialog.dismiss() }
            .setOnDismissListener {
                controller.seenNoticeIds = controller.seenNoticeIds + notice.id.toString()
                showNotice(activity, controller, notices, index + 1)
            }
            .setCancelable(true)
            .show()
    }
}
