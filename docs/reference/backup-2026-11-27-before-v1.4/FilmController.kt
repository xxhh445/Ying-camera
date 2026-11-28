package com.lin.filmcam.film

import android.content.Context
import android.content.SharedPreferences
import java.util.Date

/**
 * 胶片机的状态持有者：当前选中的胶片机、首次启动提示、
 * 以及 v1.2 的全局参数（色温 / 曝光，不随胶片机切换重置）。
 *
 * 由 MainActivity 持有（在 ImageCapturer 创建之前初始化，
 * 这样拍照时 ImageSaver 能直接读到当前档案）。
 * 状态存在 SharedPreferences 里，重启 App 也不丢。
 */
class FilmController(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前胶片机。 */
    var current: FilmProfile = FilmLooks.byId(prefs.getString(KEY_LOOK, null))
        private set

    /**
     * 色温：null = 自动（不额外加色温偏移，用相机自带白平衡）；
     * 否则 2500..9000K。全局参数，切换胶片机不重置。
     */
    var tempKelvin: Int? =
        prefs.getInt(KEY_TEMP_KELVIN, TEMP_AUTO).takeIf { it != TEMP_AUTO }
        private set

    /**
     * 保留原始照片：开 = 拍照时除了存胶片成片，再存一张没加影调的原片
     * （同名 + _original 后缀）。默认关。
     */
    var keepOriginal: Boolean = prefs.getBoolean(KEY_KEEP_ORIGINAL, false)
        private set

    /**
     * 曝光补偿：-2..+2 EV，默认 0。全局参数，切换胶片机不重置。
     * v1.2 是后处理曝光（烤片时加），不动相机硬件曝光补偿。
     */
    var exposureEv: Float = prefs.getFloat(KEY_EXPOSURE_EV, 0f)
        .coerceIn(ColorTemperature.MIN_EV, ColorTemperature.MAX_EV)
        private set

    /** 首次启动提示是否已展示过。 */
    val hintShown: Boolean
        get() = prefs.getBoolean(KEY_HINT_SHOWN, false)

    fun markHintShown() {
        prefs.edit().putBoolean(KEY_HINT_SHOWN, true).apply()
    }

    /**
     * v1.2：启动时是否已经问过读相册权限（只问一次的门）。
     * 用户拒绝后，启动时不再重复弹；点缩略图时再给一次提示。
     */
    val mediaPermissionAsked: Boolean
        get() = prefs.getBoolean(KEY_MEDIA_PERMISSION_ASKED, false)

    fun markMediaPermissionAsked() {
        prefs.edit().putBoolean(KEY_MEDIA_PERMISSION_ASKED, true).apply()
    }

    /** 切换胶片机（返回是否真的换了）。 */
    fun select(profile: FilmProfile): Boolean {
        if (profile.id == current.id) return false
        current = profile
        prefs.edit().putString(KEY_LOOK, profile.id).apply()
        return true
    }

    /** 设置是否保留原始照片。 */
    fun setKeepOriginal(enabled: Boolean) {
        keepOriginal = enabled
        prefs.edit().putBoolean(KEY_KEEP_ORIGINAL, enabled).apply()
    }

    /** 设置色温：null = 自动，否则 2500..9000K（存 -1 表示自动）。 */
    fun setTempKelvin(kelvin: Int?) {
        tempKelvin = kelvin?.coerceIn(
            ColorTemperature.MIN_KELVIN, ColorTemperature.MAX_KELVIN)
        prefs.edit().putInt(KEY_TEMP_KELVIN, tempKelvin ?: TEMP_AUTO).apply()
    }

    /** 设置曝光补偿：-2..+2 EV。 */
    fun setExposureEv(ev: Float) {
        exposureEv = ev.coerceIn(ColorTemperature.MIN_EV, ColorTemperature.MAX_EV)
        prefs.edit().putFloat(KEY_EXPOSURE_EV, exposureEv).apply()
    }

    companion object {
        private const val PREFS_NAME = "film_prefs"
        private const val KEY_LOOK = "selected_look"
        private const val KEY_HINT_SHOWN = "hint_shown"
        private const val KEY_TEMP_KELVIN = "temp_kelvin"
        private const val KEY_KEEP_ORIGINAL = "keep_original"
        private const val KEY_EXPOSURE_EV = "exposure_ev"
        private const val KEY_MEDIA_PERMISSION_ASKED = "media_permission_asked"
        /** 色温存 -1 表示「自动」。 */
        private const val TEMP_AUTO = -1
    }
}
