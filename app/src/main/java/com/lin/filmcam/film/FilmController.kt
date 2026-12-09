package com.lin.filmcam.film

import android.content.Context
import android.content.SharedPreferences
import java.util.Date
import java.util.UUID

/**
 * 胶片机的状态持有者：当前选中的胶片机、首次启动提示、
 * 以及 v1.2 的全局参数（色温 / 曝光，不随胶片机切换重置）。
 *
 * 由 MainActivity 持有（在 ImageCapturer 创建之前初始化，
 * 这样拍照时 ImageSaver 能直接读到当前档案）。
 * 状态存在 SharedPreferences 里，重启 App 也不丢。
 */
/**
 * 拍摄模式（三态，v1.69.0 AI 模式）：
 * - CAMERA：胶片模式（选一台相机拍，带影调）；
 * - ORIGINAL：原画模式（不上任何胶片影调，所见即所得）；
 * - AI：AI 模式（拍法和相机模式一样——选相机、带影调；拍完自动跑 AI 修图）。
 * 只有原画模式有专属行为（调色盘、参数行隐藏、左右滑换盘风格、
 * 人像 toast 不弹、自动模式关）；AI 模式在这些地方都和相机模式一致。
 */
enum class FilmMode {
    CAMERA,
    ORIGINAL,
    AI,
}

class FilmController(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 当前胶片机。v1.57.0：存着的那台如果被隐藏了，回落到 FXN R（通用机），
     *  避免选择器里找不到当前选中的那张卡。 */
    var current: FilmProfile =
        FilmLooks.byId(prefs.getString(KEY_LOOK, null))
            .takeIf { !it.hidden } ?: FilmLooks.FXN_R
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
     * 构图框（v1.48.0）：开 = 取景器上显示焦段裁切框（圆角框 + 焦段标签），
     * 关 = 不显示（只影响取景预览，拍照仍按当前焦段裁切）。默认开。
     */
    var cropFrameEnabled: Boolean = prefs.getBoolean(KEY_CROP_FRAME, true)
        private set

    /**
     * 人脸识别框（v1.62.0）：开 = 取景器上用圆角框标记检测到的人脸，
     * 关 = 不画框（只影响取景预览，不影响拍照和人像保护）。默认关。
     */
    var faceBoxEnabled: Boolean = prefs.getBoolean(KEY_FACE_BOX, false)
        private set

    /**
     * 保留原始照片：开 = 拍照时除了存胶片成片，再存一张没加影调的原片
     * （同名 + _original 后缀）。默认开：底片是相册换影调和传平台原片的
     * 前提，新装默认关的话，内测用户拍的照片既换不了影调也传不上去。
     */
    var keepOriginal: Boolean = prefs.getBoolean(KEY_KEEP_ORIGINAL, true)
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
     * 拍摄模式（v1.69.0：原画布尔值改成三态）。
     * 存新 key "film_mode"（名字）；启动时从旧 KEY_ORIGINAL_MODE 迁移一次
     * （true → ORIGINAL，false → CAMERA），迁移完就写新 key，旧 key 不再读。
     * 当前选中的胶片机保留着，切模式时还在。
     */
    var mode: FilmMode = run {
        val saved = prefs.getString(KEY_FILM_MODE, null)
        if (saved != null) {
            runCatching { FilmMode.valueOf(saved) }.getOrDefault(FilmMode.CAMERA)
        } else {
            val migrated =
                if (prefs.getBoolean(KEY_ORIGINAL_MODE, false)) FilmMode.ORIGINAL
                else FilmMode.CAMERA
            prefs.edit().putString(KEY_FILM_MODE, migrated.name).apply()
            migrated
        }
    }
        private set

    /**
     * AI 修图风格（v1.72.0）：存在 film_prefs，重启后仍有效。
     * 自然 = 内置模型；暖调/冷调/鲜艳 = 首次选用时下载的风格模型。
     */
    var aiStyle: AiStyle = AiStyle.byId(prefs.getString(KEY_AI_STYLE, null))
        set(value) {
            field = value
            prefs.edit().putString(KEY_AI_STYLE, value.id).apply()
        }

    /**
     * 调色盘（v1.20.0，复刻 iOS 摄影风格第二代的二维盘）：色调 −100…+100、
     * 色彩 −100…+100、强度 0…100。只在原画模式用（相机模式有胶片影调，
     * 不上盘）。强度默认 100（备好，拖盘即见效）；强度 0 = 盘不起作用。
     */
    var paletteTone: Float = prefs.getFloat(KEY_PALETTE_TONE, Palette.DEFAULT_TONE)
        .coerceIn(Palette.TONE_MIN, Palette.TONE_MAX)
        private set

    var paletteColor: Float = prefs.getFloat(KEY_PALETTE_COLOR, Palette.DEFAULT_COLOR)
        .coerceIn(Palette.COLOR_MIN, Palette.COLOR_MAX)
        private set

    /**
     * 调色盘强度：0…100（0 = 盘不起作用）。v1.22.0 删了强度滑杆时
     * 改成恒为 100（不读磁盘，老版本存的强度一律作废）；v1.32.0
     * 滑杆回来了（竖向，盘左侧），重新从磁盘读。
     */
    var paletteIntensity: Float =
        prefs.getFloat(KEY_PALETTE_INTENSITY, Palette.DEFAULT_INTENSITY)
            .coerceIn(Palette.INTENSITY_MIN, Palette.INTENSITY_MAX)
        private set

    /**
     * 叠加模式（v1.32.0）：在原画模式里叠一台相机的胶片影调，再套调色盘。
     * 存叠加的相机 id；null = 不叠加（纯原画）。
     * 只有在调色盘界面点了「叠加」按钮、选了一台相机后才有值；相机模式
     * 和原画模式平时各自独立，不会因为这个串味。
     */
    var overlayCameraId: String? = prefs.getString(KEY_OVERLAY_CAMERA, null)
        private set

    /** 叠加的相机档案（null = 不叠加）。id 对不上时当作没叠加。 */
    val overlayProfile: FilmProfile?
        get() = overlayCameraId?.let { id -> FilmLooks.ALL.find { it.id == id } }

    /** 设置叠加的相机（null = 取消叠加）。 */
    fun setOverlayCamera(id: String?) {
        overlayCameraId = id
        if (id == null) {
            prefs.edit().remove(KEY_OVERLAY_CAMERA).apply()
        } else {
            prefs.edit().putString(KEY_OVERLAY_CAMERA, id).apply()
        }
    }

    /**
     * 调色盘风格（v1.21.0，苹果 16 个摄影风格：底色 6 + 标准 + 心情 9）。
     * 存风格 id；换风格 = 把色调/色彩/强度设成该风格的默认值（暖度是
     * 风格自带的，不在盘上调）。拖盘细调后数值会偏离默认值，风格名
     * 仍保留（相当于该风格的自定义版，和苹果一致）。
     */
    var paletteStyleId: String = prefs.getString(KEY_PALETTE_STYLE, "standard") ?: "standard"
        private set

    /** 当前风格。 */
    val paletteStyle: Palette.Style
        get() = Palette.styleById(paletteStyleId)

    /** 当前风格的底色暖度（−100 偏冷 … +100 偏暖）。 */
    val paletteWarmth: Float
        get() = paletteStyle.warmth

    /**
     * 本机的焦段表（v1.56.0）：按 LensProbe 探测到的实际镜头生成，
     * 进程内只建一次。15 Pro 上就是以前的六档；别的手机按它的镜头来
     * （有几颗镜头显示几档，35/50/85 从最近的更广镜头裁切）。
     * 必须在 focalLengthMm 之前初始化（它要拿表做校验）。
     */
    val focalTable: FocalTable.Table = FocalTable.tableFor(context)

    /**
     * 焦段（mm）：只提供表里的档位，不支持连续滑动。
     * 预览始终显示当前镜头的完整视野（不整体放大）；取景框里的半透明方框
     * 标出当前焦段的裁切成像区域。拍照时只输出框内裁切后的图像，框外丢弃。
     * 原生档不裁切（cropFactor = 1）；中间档从底镜头画面裁切。
     * 默认 = 主摄全视野。
     */
    var focalLengthMm: Int = run {
        val saved = prefs.getInt(KEY_FOCAL_LENGTH_MM, focalTable.mainEquivMm)
        focalTable.entryFor(saved)?.equivMm ?: focalTable.nearestEntry(saved).equivMm
    }
        private set

    /**
     * 裁切系数：框的宽高各占当前镜头预览的比例。
     * 原生档 = 1.0；中间档 = 底镜头等效 / 目标等效（15 Pro 上 35mm =
     * 24/35，50mm = 24/50，85mm = 24/85）。
     */
    val cropFactor: Float
        get() = focalTable.entryFor(focalLengthMm)?.cropFactor ?: 1f

    /**
     * 当前焦段对应的相机变焦倍率（逻辑相机的 zoom ratio，换镜头用）：
     * 原生档 = 该镜头等效 / 主摄等效（15 Pro 上 14mm = 14/24 ≈ 0.58x，
     * 120mm = 5x）；中间档 = 底镜头的倍率（35/50/85 从主摄裁，= 1x）。
     */
    val zoomRatio: Float
        get() = focalTable.entryFor(focalLengthMm)?.zoomRatio ?: 1f

    /** 当前焦段是不是重度数字裁切（保留不足 1/3 画面），取景框右上角要标注提醒。 */
    val isDigitalCrop: Boolean
        get() = focalTable.entryFor(focalLengthMm)?.isDigitalCrop ?: false

    /** 首次启动提示是否已展示过。 */
    val hintShown: Boolean
        get() = prefs.getBoolean(KEY_HINT_SHOWN, false)

    fun markHintShown() {
        prefs.edit().putBoolean(KEY_HINT_SHOWN, true).apply()
    }

    /** v1.65.0 开场动画只播一次：开始播就记下来（播一半被杀掉也不重播）。 */
    val introShown: Boolean
        get() = prefs.getBoolean(KEY_INTRO_SHOWN, false)

    fun markIntroShown() {
        prefs.edit().putBoolean(KEY_INTRO_SHOWN, true).apply()
    }

    /**
     * 在线更新（v0.6.0）：用户点了某个版的“以后再说”，这个版启动时不再弹
     * （手动查更新不受影响；强制版没有“以后再说”）。下完的包和下载记录
     * 也记在这里：下载中途 App 被杀，下次启动查到就直接提示安装。
     */
    var dismissedUpdateCode: Int
        get() = prefs.getInt(KEY_DISMISSED_UPDATE, 0)
        set(value) {
            prefs.edit().putInt(KEY_DISMISSED_UPDATE, value).apply()
        }
    var pendingUpdateDownloadId: Long
        get() = prefs.getLong(KEY_PENDING_UPDATE_ID, -1L)
        set(value) {
            prefs.edit().putLong(KEY_PENDING_UPDATE_ID, value).apply()
        }
    var pendingUpdateJson: String?
        get() = prefs.getString(KEY_PENDING_UPDATE_JSON, null)
        set(value) {
            prefs.edit().putString(KEY_PENDING_UPDATE_JSON, value).apply()
        }

    fun clearPendingUpdate() {
        prefs.edit().remove(KEY_PENDING_UPDATE_ID)
            .remove(KEY_PENDING_UPDATE_JSON).apply()
    }

    /**
     * 管理后台（v0.7.0）：每台手机一个安装 ID（首次启动随机生成，存在本地，
     * 不用填昵称、不弹窗），启动时悄悄上报一次（版本 + 机型 + 活跃时间），
     * 后台只看得到安装数、版本分布和活跃情况，看不到任何个人信息。
     * 看过的通知 ID 也记在这里，关过的通知不再弹。
     */
    val installId: String
        get() {
            val saved = prefs.getString(KEY_INSTALL_ID, null)
            if (!saved.isNullOrBlank()) return saved
            val id = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_INSTALL_ID, id).apply()
            return id
        }
    var seenNoticeIds: Set<String>
        get() = prefs.getStringSet(KEY_SEEN_NOTICES, emptySet()) ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_SEEN_NOTICES, value).apply()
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

    /** 设置构图框：开 = 取景器显示焦段裁切框。 */
    fun setCropFrameEnabled(enabled: Boolean) {
        cropFrameEnabled = enabled
        prefs.edit().putBoolean(KEY_CROP_FRAME, enabled).apply()
    }

    /** 设置人脸识别框：开 = 取景器显示人脸圆角框。 */
    fun setFaceBoxEnabled(enabled: Boolean) {
        faceBoxEnabled = enabled
        prefs.edit().putBoolean(KEY_FACE_BOX, enabled).apply()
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

    /** 拍摄模式开关（v1.69.0：原画布尔值改成三态）。进原画/AI 时自动模式自动关
     * （这两个模式都不上胶片，自动选机没有意义）。 */
    fun setFilmMode(newMode: FilmMode) {
        mode = newMode
        prefs.edit().putString(KEY_FILM_MODE, newMode.name).apply()
        if (newMode == FilmMode.ORIGINAL || newMode == FilmMode.AI) setAutoModeEnabled(false)
    }

    /** 调色盘：色调 −100…+100（纵轴，往上更亮）。 */
    fun setPaletteTone(tone: Float) {
        paletteTone = tone.coerceIn(Palette.TONE_MIN, Palette.TONE_MAX)
        prefs.edit().putFloat(KEY_PALETTE_TONE, paletteTone).apply()
    }

    /** 调色盘：色彩 −100…+100（横轴，往右更饱和）。 */
    fun setPaletteColor(color: Float) {
        paletteColor = color.coerceIn(Palette.COLOR_MIN, Palette.COLOR_MAX)
        prefs.edit().putFloat(KEY_PALETTE_COLOR, paletteColor).apply()
    }

    /**
     * 调色盘：同时设色调/色彩。persist=false 时只改内存不写磁盘
     * （v1.26.0 切风格动画每帧调用，结束时再写一次，少写十几次磁盘）。
     */
    fun setPaletteToneColor(tone: Float, color: Float, persist: Boolean = true) {
        paletteTone = tone.coerceIn(Palette.TONE_MIN, Palette.TONE_MAX)
        paletteColor = color.coerceIn(Palette.COLOR_MIN, Palette.COLOR_MAX)
        if (persist) {
            prefs.edit()
                .putFloat(KEY_PALETTE_TONE, paletteTone)
                .putFloat(KEY_PALETTE_COLOR, paletteColor)
                .apply()
        }
    }

    /** 调色盘：强度 0…100（0 = 盘不起作用）。persist=false 时只改内存不写磁盘
     * （切风格动画每帧调用，结束时再写一次，和色调/色彩一个路子）。 */
    fun setPaletteIntensity(intensity: Float, persist: Boolean = true) {
        paletteIntensity = intensity.coerceIn(Palette.INTENSITY_MIN, Palette.INTENSITY_MAX)
        if (persist) {
            prefs.edit().putFloat(KEY_PALETTE_INTENSITY, paletteIntensity).apply()
        }
    }

    /** 调色盘复位：回到当前风格的默认值（色调/色彩/强度）。 */
    fun resetPalette() {
        val style = paletteStyle
        setPaletteTone(style.tone)
        setPaletteColor(style.color)
        setPaletteIntensity(style.intensity)
    }

    /**
     * 调色盘：换风格。把色调/色彩/强度设成该风格的默认值（暖度跟着
     * 风格走，不在盘上调），并记住风格 id。标准风格的强度是 0，
     * 换到标准 = 盘不起作用（和苹果一致）。
     */
    fun setPaletteStyle(style: Palette.Style) {
        paletteStyleId = style.id
        prefs.edit().putString(KEY_PALETTE_STYLE, style.id).apply()
        setPaletteTone(style.tone)
        setPaletteColor(style.color)
        setPaletteIntensity(style.intensity)
    }

    /** 调色盘：按苹果挑选器顺序换到上/下一个风格（direction +1 往右，−1 往左）。 */
    fun cyclePaletteStyle(direction: Int) {
        val styles = Palette.STYLES
        val idx = styles.indexOf(paletteStyle)
        setPaletteStyle(styles[(idx + direction + styles.size) % styles.size])
    }

    /** 设置焦段：只接受表里的档位（不在档位里的值忽略）。 */
    fun setFocalLength(mm: Int) {
        if (focalTable.entryFor(mm) == null) return
        focalLengthMm = mm
        prefs.edit().putInt(KEY_FOCAL_LENGTH_MM, mm).apply()
    }

    companion object {
        private const val PREFS_NAME = "film_prefs"
        private const val KEY_LOOK = "selected_look"
        private const val KEY_HINT_SHOWN = "hint_shown"
        private const val KEY_TEMP_KELVIN = "temp_kelvin"
        private const val KEY_KEEP_ORIGINAL = "keep_original"
        private const val KEY_WATERMARK = "watermark"
        private const val KEY_FACE_BRIGHTEN = "face_brighten"
        private const val KEY_CROP_FRAME = "crop_frame"
        private const val KEY_FACE_BOX = "face_box"
        private const val KEY_EXPOSURE_EV = "exposure_ev"
        private const val KEY_AUTO_MODE = "auto_mode"
        private const val KEY_ORIGINAL_MODE = "original_mode"
        private const val KEY_FILM_MODE = "film_mode"
        private const val KEY_PALETTE_TONE = "palette_tone"
        private const val KEY_PALETTE_COLOR = "palette_color"
        private const val KEY_PALETTE_INTENSITY = "palette_intensity"
        private const val KEY_PALETTE_STYLE = "palette_style"
        private const val KEY_OVERLAY_CAMERA = "overlay_camera"
        private const val KEY_MEDIA_PERMISSION_ASKED = "media_permission_asked"
        private const val KEY_FOCAL_LENGTH_MM = "focal_length_mm"
        private const val KEY_AI_STYLE = "ai_style"
        private const val KEY_INTRO_SHOWN = "intro_shown"
        private const val KEY_DISMISSED_UPDATE = "dismissed_update_code"
        private const val KEY_PENDING_UPDATE_ID = "pending_update_download_id"
        private const val KEY_PENDING_UPDATE_JSON = "pending_update_json"
        private const val KEY_INSTALL_ID = "install_id"
        private const val KEY_SEEN_NOTICES = "seen_notice_ids"
        /** 色温存 -1 表示「自动」。 */
        private const val TEMP_AUTO = -1
        /** 读持久化的焦段（mm）。不依赖 FilmController 实例，相机首次绑定时也能用。 */
        fun focalLengthPersisted(context: Context): Int {
            val table = FocalTable.tableFor(context)
            val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_FOCAL_LENGTH_MM, table.mainEquivMm)
            return table.entryFor(saved)?.equivMm ?: table.nearestEntry(saved).equivMm
        }

        /** 读持久化的焦段对应的相机变焦倍率（查表：原生档 = 该镜头等效 / 主摄等效）。 */
        fun zoomRatioPersisted(context: Context): Float {
            val table = FocalTable.tableFor(context)
            return table.entryFor(focalLengthPersisted(context))?.zoomRatio ?: 1f
        }
    }
}
