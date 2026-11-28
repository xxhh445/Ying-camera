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
     * 相机名水印：开 = 成片右下角打上当前胶片机的名字（代号 · 影调，
     * 如“FXN R · 富士暖调”），方便测试期把照片发回来反馈、一眼认出是哪台拍的。
     * 默认开（测试期需要）。
     */
    var watermarkEnabled: Boolean = prefs.getBoolean(KEY_WATERMARK, true)
        private set

    /**
     * 人像提亮：开 = 拍完检测到人脸时，只提亮脸部（暗部多提、亮部不提，
     * 上限 +0.7 EV），背景不动；没脸 = 不做任何事。默认开。
     */
    var faceBrightenEnabled: Boolean = prefs.getBoolean(KEY_FACE_BRIGHTEN, true)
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

    /**
     * 全自动模式（v1.14.0）：开 = 按取景画面的光线自动挑相机、自动调曝光；
     * 关 = 全手动（现在的样子）。默认开（先给用户试一版）。
     * 开关在参数行里（「自动」入口），点一下就切。
     */
    var autoModeEnabled: Boolean = prefs.getBoolean(KEY_AUTO_MODE, true)
        private set

    /**
     * 焦段（mm）：固定六档 14 / 24 / 35 / 50 / 85 / 120，不支持连续滑动。
     * 预览始终显示当前镜头的完整视野（不整体放大）；取景框里的半透明方框
     * 标出当前焦段的裁切成像区域。拍照时只输出框内裁切后的图像，框外丢弃。
     * 14mm = 超广角原生镜头，24mm = 主摄原生镜头，120mm = 5x 潜望长焦原生
     * 镜头——这三档不裁切（cropFactor = 1）。35/50/85mm 是主摄画面裁切。
     * 默认 24mm = 主摄全视野。
     */
    var focalLengthMm: Int = prefs.getInt(KEY_FOCAL_LENGTH_MM, 24)
        .takeIf { it in FOCAL_LENGTHS } ?: 24
        private set

    /**
     * 裁切系数：框的宽高各占当前镜头预览的比例。
     * 14/24/120mm = 1.0（原生镜头全幅）；35mm = 24/35，50mm = 24/50，
     * 85mm = 24/85（主摄裁切，相对主摄 24mm 视野）。
     */
    val cropFactor: Float
        get() = when (focalLengthMm) {
            35 -> 24f / 35f
            50 -> 24f / 50f
            85 -> 24f / 85f
            else -> 1f
        }

    /** 当前焦段是不是主摄裁切档（35/50/85mm）。裁切档拍照用最高分辨率。 */
    val isCropped: Boolean
        get() = focalLengthMm in CROPPED_FOCALS

    /**
     * 当前焦段对应的相机变焦倍率（逻辑相机的 zoom ratio，换镜头用）：
     * 14mm = 0.6x（超广角），120mm = 5x（潜望长焦），其余 = 1x（主摄）。
     * 35/50/85mm 不靠变焦，靠软件裁切，所以变焦 stays 1x。
     */
    val zoomRatio: Float
        get() = when (focalLengthMm) {
            14 -> 0.6f
            120 -> 5f
            else -> 1f
        }

    /** 85mm 是 3.5 倍数字裁切，画质会下降，取景框右上角要标注提醒。 */
    val isDigitalCrop: Boolean
        get() = focalLengthMm == 85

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

    /** 设置相机名水印：开 = 成片右下角打相机名。 */
    fun setWatermark(enabled: Boolean) {
        watermarkEnabled = enabled
        prefs.edit().putBoolean(KEY_WATERMARK, enabled).apply()
    }

    /** 设置人像提亮。 */
    fun setFaceBrighten(enabled: Boolean) {
        faceBrightenEnabled = enabled
        prefs.edit().putBoolean(KEY_FACE_BRIGHTEN, enabled).apply()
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

    /** 全自动开关（v1.14.0）。 */
    fun setAutoModeEnabled(enabled: Boolean) {
        autoModeEnabled = enabled
        prefs.edit().putBoolean(KEY_AUTO_MODE, enabled).apply()
    }

    /** 设置焦段：只接受 14 / 24 / 35 / 50 / 85 / 120 六档（不在档位里的值忽略）。 */
    fun setFocalLength(mm: Int) {
        if (mm !in FOCAL_LENGTHS) return
        focalLengthMm = mm
        prefs.edit().putInt(KEY_FOCAL_LENGTH_MM, mm).apply()
    }

    /** 切换到下一个焦段档位（14→24→35→50→85→120→14）。 */
    fun cycleFocalLength() {
        val idx = FOCAL_LENGTHS.indexOf(focalLengthMm)
        setFocalLength(FOCAL_LENGTHS[(idx + 1) % FOCAL_LENGTHS.size])
    }

    companion object {
        private const val PREFS_NAME = "film_prefs"
        private const val KEY_LOOK = "selected_look"
        private const val KEY_HINT_SHOWN = "hint_shown"
        private const val KEY_TEMP_KELVIN = "temp_kelvin"
        private const val KEY_KEEP_ORIGINAL = "keep_original"
        private const val KEY_WATERMARK = "watermark"
        private const val KEY_FACE_BRIGHTEN = "face_brighten"
        private const val KEY_EXPOSURE_EV = "exposure_ev"
        private const val KEY_AUTO_MODE = "auto_mode"
        private const val KEY_MEDIA_PERMISSION_ASKED = "media_permission_asked"
        private const val KEY_FOCAL_LENGTH_MM = "focal_length_mm"
        /** 色温存 -1 表示「自动」。 */
        private const val TEMP_AUTO = -1
        /** 焦段档位（mm）：只提供这六档，不支持连续滑动。 */
        val FOCAL_LENGTHS: List<Int> = listOf(14, 24, 35, 50, 85, 120)

        /** 主摄裁切档：35/50/85mm（拍照用最高分辨率再裁）。 */
        val CROPPED_FOCALS: Set<Int> = setOf(35, 50, 85)

        /** 档位下方标注的变焦倍率（相对 24mm 主摄）。 */
        val FOCAL_ZOOM_LABELS: Map<Int, String> = mapOf(
            14 to "0.6x",
            24 to "1x",
            35 to "1.5x",
            50 to "2x",
            85 to "3.5x",
            120 to "5x",
        )

        /** 读持久化的焦段（mm）。不依赖 FilmController 实例，相机首次绑定时也能用。 */
        fun focalLengthPersisted(context: Context): Int {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_FOCAL_LENGTH_MM, 24)
                .takeIf { it in FOCAL_LENGTHS } ?: 24
        }

        /**
         * 读持久化的焦段是否裁切（35/50/85mm）。供 CamConfig 在绑定相机时
         * 判断拍照用不用最高分辨率；不依赖 FilmController 实例，
         * 相机首次绑定时也能用（持久化的值永远是最新的，切焦段时会写盘）。
         */
        fun isCroppedPersisted(context: Context): Boolean {
            return focalLengthPersisted(context) in CROPPED_FOCALS
        }

        /** 读持久化的焦段对应的相机变焦倍率（14mm=0.6x，120mm=5x，其余=1x）。 */
        fun zoomRatioPersisted(context: Context): Float {
            return when (focalLengthPersisted(context)) {
                14 -> 0.6f
                120 -> 5f
                else -> 1f
            }
        }
    }
}
