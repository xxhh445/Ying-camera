package com.lin.filmcam.film

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import app.grapheneos.camera.BlurBitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 胶片成像管线：把一张拍好的 JPEG 按档案烤成「胶片照」。
 *
 * 顺序（每个环节都可开关、可调参，见 FilmProfile）：
 *   0. 柔焦（CCD）：色调之前把原图轻微模糊；边角柔焦用的低分辨率模糊副本
 *   1. 线性色调：白平衡 × ColorMatrix（饱和 / 色温 / 对比 / 亮度）
 *      → v1.2 全局参数：色温矩阵 → 曝光增益
 *   2. 逐通道特征曲线（标准 S 曲线，或一次性式的柔和肩部曲线）
 *      + 闪光（线性光里算）+ 后期染色 + 颗粒（亮度钟形加权 + 三档成团值噪声，
 *      1.9.1）+ 暗角 + 褪色黑场：一次像素遍历（分条处理，省内存），同时采样光晕掩码
 *      和紫边掩码
 *   2.5 紫边（CCD）：高光边缘的紫色镶边
 *   3. 光晕：高光提取 → 堆栈模糊（复用底包的 BlurBitmap）→ SCREEN 叠加
 *   4. 漏光：按种子生成的暖色光斑，SCREEN 叠加
 *   5. 锐化 USM（CCD）：收尾做 unsharp mask
 *   6. 日期戳：等宽字体、橙色、右下角
 *
 * 不是「套一层颜色」：曲线是逐通道的（交叉色调）、颗粒是亮度加权的多尺度
 * 成团值噪声（中间调最显、深黑/纯白消失，不是逐像素白噪点）、光晕是真实的
 * 高光模糊层、漏光每张位置都不同。
 *
 * 性能：长边超过 [MAX_DIMENSION] 的照片先下采样再处理（50MP 原图
 * 直接解码要 200MB+ 内存，手机上不安全）。取景器预览不走这里，
 * 走 FilmController 的轻量近似（色罩 + 颗粒浮层 + 暗角遮罩）。
 * 2026-11-28（1.8.0）：逐像素循环（主遍历 / USM / 紫边 / 盒式模糊）改成
 * 4 线程并行（条带分块，只写自己的行和掩码行），输出和单线程逐字节一致。
 * 2026-11-28（1.9.1）：颗粒重写为 cinegrain 模型——亮度钟形权重（峰值
 * 0.40，亮部紧收、暗部 3% 以下归零）+ 三档成团值噪声（细/2.3×/4×）+
 * smootherstep 插值；彩色颗粒同样按亮度钟形加权。旧的均匀两档噪声在草叶、
 * 暗部、高光上读作“数字脏点”，这是 2026-11-28 质感调研的第一项结论。
 */
object FilmProcessor {

    /** 处理上限：长边 4096px（约 1250 万像素，单张 ARGB 约 50MB）。 */
    const val MAX_DIMENSION = 4096

    /** 颗粒的像素遍历按 256 行分条，避免一次性分配整张图的 IntArray。 */
    private const val STRIP_HEIGHT = 256

    // ------------------------------------------------------------------
    // 多线程（2026-11-28，1.8.0）：逐像素循环改成多线程
    // ------------------------------------------------------------------
    /**
     * 并行工作线程数：4 个。小米 15 Pro 是 8 核，8 线程全开更快但峰值功耗高；
     * 4 个是速度和功耗的折中（主循环约 2.5–3.5 倍）。想再快可改成
     * Runtime.getRuntime().availableProcessors()。
     * 画质和单线程逐字节一致——每个像素的数学没变，只是分给多个核算；
     * 颗粒是 valueNoise(x, y, seed)，同一像素谁算结果都一样。
     */
    private const val PARALLEL_WORKERS = 4

    /** 共享并行线程池（守护线程，随进程结束）。拍照管线本身跑在单线程的
     *  imageWriterExecutor 上，这里只把“一张照片内部”的逐像素活分给多个核。 */
    private val parallelPool: ExecutorService =
        Executors.newFixedThreadPool(PARALLEL_WORKERS) { r ->
            Thread(r, "film-parallel").apply { isDaemon = true }
        }

    /**
     * 按 chunk 行把 [0, totalRows) 切成最多 workerCount 份，每份是整 chunk 数
     * （条带类任务 chunk = STRIP_HEIGHT；逐行类任务 chunk 可小一点）。
     * 返回每份的 [start, end) 行区间。
     */
    private fun splitBands(
        totalRows: Int,
        chunkRows: Int,
        workerCount: Int = PARALLEL_WORKERS,
    ): List<IntRange> {
        val chunks = (totalRows + chunkRows - 1) / chunkRows
        val bands = minOf(workerCount, chunks).coerceAtLeast(1)
        if (bands <= 1) return listOf(0 until totalRows)
        val base = chunks / bands
        val rem = chunks % bands
        val out = ArrayList<IntRange>(bands)
        var c = 0
        for (i in 0 until bands) {
            val n = base + if (i < rem) 1 else 0
            val y0 = c * chunkRows
            val y1 = minOf(totalRows, (c + n) * chunkRows)
            out.add(y0 until y1)
            c += n
        }
        return out
    }

    /**
     * 并行跑一组任务，全部完成才返回；任一任务抛异常时原样抛出
     * （调用方 ImageSaver.applyFilm 会捕获并回退到原图，不丢照片）。
     */
    private fun runParallel(tasks: List<Callable<Unit>>) {
        if (tasks.size <= 1) {
            tasks.forEach { it.call() }
            return
        }
        val futures = parallelPool.invokeAll(tasks)
        for (f in futures) f.get()
    }

    /** 高光阈值（亮度 > 0.82 的区域才会产生光晕）。 */
    private const val HALATION_THRESHOLD = 0.82f

    // ---- 人像保护（v1.10.0，六步方案里的 #1/#2/#3/#5 参数起点） ----
    // 来源：调研报告（Pixel / iPhone / DaVinci / Capture One / darktable），
    // 数值是综合起点，不是厂商实测值——实拍后按人脸效果微调。
    /** #3 肩部压平拐点：LUT 之前，脸部亮度超过它就开始压缩。 */
    private const val FACE_SHOULDER_KNEE = 0.6f
    /** #3 肩部压平强度：超过拐点的部分保留 65%（压掉 35%）。 */
    private const val FACE_SHOULDER_FACTOR = 0.65f
    /** #1 高光软截断拐点：LUT 之后，脸部亮度超过它就开始压向天花板。 */
    private const val FACE_CLIP_KNEE = 0.78f
    /** #1 高光软截断天花板：脸部亮度压向的目标上限（不压到 1.0，留纹理）。 */
    private const val FACE_CLIP_CEILING = 0.93f
    /** #1 高光软截断强度：0.8 = 压掉超限部分的 80%。 */
    private const val FACE_CLIP_STRENGTH = 0.8f
    /** #2 高光去饱和强度：亮度越接近白，去饱和越强（上限 60%）。 */
    private const val FACE_DESAT_STRENGTH = 0.6f
    /** #5 肤色钳制因子：往肤色线推 20%，因子 = 0.2 / (1.6² + 1)。 */
    private const val FACE_HUE_FACTOR = 0.0562f

    /** 日期戳格式：'27 11 26（日 月 年，前面带一个撇号，像胶片机打上去的）。 */
    /**
     * 解码 JPEG，长边超过 [MAX_DIMENSION] 时按 2 的幂下采样。
     * 返回的 Bitmap 一定是 ARGB_8888、可变的。
     */
    fun decodeCapped(jpeg: ByteArray, maxDim: Int = MAX_DIMENSION): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (longEdge / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
        }
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts)
            ?: throw IllegalArgumentException("failed to decode jpeg")
    }

    /**
     * 完整管线。输入是已按拍摄方向旋转好的位图（调用方负责旋转，
     * 见 [rotateIfNeeded]），输出一张新的位图（输入的 Bitmap 会被回收）。
     *
     * [tempKelvin] 色温：null = 自动（不加色温偏移）；否则 2500..9000K。
     * [exposureEv] 曝光补偿：-2..+2 EV，后处理增益（2^EV）。
     * 两者都是全局参数，不随胶片机切换重置；拍照瞬间由调用方锁定传入。
     *
     * [lut] 内置 3D LUT（t3mujinpack 的真实胶卷颜色，见 FilmProfile.lutAsset）：
     * 有 LUT 时，颜色/影调完全由 LUT 定——跳过档案的线性色调矩阵和逐通道
     * 曲线（LUT 里已经包含了），只保留用户调的色温/曝光（LUT 之前）和
     * 颗粒/暗角/光晕/漏光（LUT 之后）。没 LUT 时走原来的参数化管线。
     */
    fun process(
        input: Bitmap,
        profile: FilmProfile,
        captureDate: Date,
        seed: Long = captureDate.time,
        tempKelvin: Int? = null,
        exposureEv: Float = 0f,
        lut: CubeLut? = null,
        // 2026-12-13 日期戳（全局开关）：右下橙色等宽日期，
        // 拍照/重套时由调用方按全局开关 FilmController.dateStampEnabled 决定。
        dateStamp: Boolean = false,
        faceMask: FloatArray? = null,
        faceMaskW: Int = 0,
        faceMaskH: Int = 0,
        // 1.10.0 人像保护：有符号的人脸增益（正 = 提亮暗脸，负 = 压暗亮脸），
        // 由 FaceBrighten.detect() 按脸部亮度统计算出；遮罩本身还要给
        // LUT 后的高光保护用，即使 faceEv = 0 也传。
        faceEv: Float = 0f,
        // 1.8.1 裁切锐化补偿：裁切后像素少，观感上更需要锐化；1.0 = 不加强，
        // ImageSaver 按裁切比例传 1.0..1.5。
        sharpenBoost: Float = 1f,
    ): Bitmap {
        var bmp = input

        // ---- 0. 柔焦（CCD）：色调之前把原图轻微模糊（廉价镜头的软） ----
        // 2026-11-28：半径从 2 降到 1——之前 4096px 图用半径 2（5x5 盒式模糊）
        // 太糊，配合颗粒看更糊；半径 1（3x3）只留一点柔焦的味道，清晰度回来。
        if (profile.soften) {
            bmp = softenBitmap(bmp, 1)
        }

        // ---- 1. 线性色调：有 LUT 时只做用户调的色温/曝光（LUT 之前），
        //      档案自己的色调矩阵跳过（LUT 里已经有了）；没 LUT 时照旧 ----
        val toneMatrix = if (lut != null) {
            ColorMatrix()
        } else {
            profile.toneMatrix()
        }
        if (tempKelvin != null) {
            toneMatrix.postConcat(ColorTemperature.kelvinMatrix(tempKelvin))
        }
        if (exposureEv != 0f) {
            toneMatrix.postConcat(ColorTemperature.exposureMatrix(exposureEv))
        }
        val toned = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val toneCanvas = Canvas(toned)
        val tonePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(toneMatrix)
        }
        toneCanvas.drawBitmap(bmp, 0f, 0f, tonePaint)
        bmp.recycle()
        bmp = toned

        // ---- 0.5 边角柔焦用的低分辨率模糊副本（一次性；色调之后、主遍历之前） ----
        val softCopy = if (profile.cornerSoften > 0f) makeSoftCopy(bmp) else null

        // ---- 2. 曲线/LUT + 闪光 + 染色 + 颗粒 + 暗角 + 褪色黑场（一次遍历），
        //      同时采样光晕掩码和紫边掩码 ----
        //      有 LUT 时：LUT 代替逐通道曲线，filmGrade/redHot/fadedBlack 跳过
        //      （颜色已经在 LUT 里了，再叠一层会 double）；没 LUT 时照旧。
        val curves = if (lut == null) profile.curveLuts() else null
        val maskScale = 4 // 光晕/紫边掩码 1/4 分辨率就够了（反正要模糊）
        val maskW = (bmp.width / maskScale).coerceAtLeast(1)
        val maskH = (bmp.height / maskScale).coerceAtLeast(1)
        val halationMask = if (profile.halationStrength > 0f) IntArray(maskW * maskH) else null
        val fringeMask = if (profile.fringeStrength > 0f) IntArray(maskW * maskH) else null
        applyCurvesGrainVignette(
            bmp, profile, curves, lut, seed, halationMask, fringeMask, maskW, maskH, maskScale, softCopy,
            faceMask, faceMaskW, faceMaskH, faceEv)

        // ---- 2.5 紫边（CCD）：高光边缘的紫色镶边 ----
        if (fringeMask != null && profile.fringeStrength > 0f) {
            applyPurpleFringe(bmp, fringeMask, maskW, maskH, maskScale, profile.fringeStrength)
        }

        // ---- 3. 光晕：掩码模糊后 SCREEN 叠加 ----
        if (halationMask != null && profile.halationStrength > 0f) {
            val maskBmp = Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)
            maskBmp.setPixels(halationMask, 0, maskW, 0, 0, maskW, maskH)
            val glow = BlurBitmap[maskBmp] // 内部再缩到 10% 并堆栈模糊
            maskBmp.recycle()
            val canvas = Canvas(bmp)
            val paint = Paint().apply {
                alpha = (profile.halationStrength * 255f).roundToInt().coerceIn(0, 255)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                isFilterBitmap = true
            }
            canvas.drawBitmap(glow, null, RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), paint)
            glow.recycle()
        }

        // ---- 3.5 柔光（2026-12-13 相机滤镜）：亮部（>0.55）提取模糊后
        //      中性色 SCREEN 叠回，强度 = profile.glowStrength。
        //      和离线对照渲染同一公式：bright = clip((a-0.55)/0.45) 模糊，
        //      out = 1-(1-a)(1-glow*strength)。光晕是暖色高光晕开，
        //      柔光是整片亮部一起发雾，两者可叠加（四台相机只开柔光）。 ----
        if (profile.glowStrength > 0f) {
            applyGlow(bmp, profile.glowStrength)
        }

        // ---- 4. 漏光 ----
        if (profile.lightLeakStrength > 0f) {
            val leak = generateLightLeak(bmp.width, bmp.height, seed)
            val canvas = Canvas(bmp)
            val paint = Paint().apply {
                alpha = (profile.lightLeakStrength * 200f).roundToInt().coerceIn(0, 200)
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                isFilterBitmap = true
            }
            canvas.drawBitmap(leak, null, RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), paint)
            leak.recycle()
        }

        // ---- 5. 锐化 USM：收尾做 unsharp mask（半径按图片尺寸算） ----
        // 2026-11-28：全部 12 台都有 sharpenAmount（之前只有 CCD R 有），
        // 轻微锐化提清晰度，抵消柔焦+颗粒带来的发糊感。
        if (profile.sharpenAmount > 0f) {
            val unit = maxOf(bmp.width, bmp.height) / 1600f
            val radius = maxOf(1, (1.5f * unit).roundToInt())
            bmp = unsharpMask(bmp, radius, profile.sharpenAmount * sharpenBoost)
        }

        // ---- 6. 日期戳（2026-12-13 全局开关）：右下橙色等宽日期。
        // 相机名水印同日已移除，日期戳直接落右下角正常位置。 ----
        if (dateStamp) {
            bmp = drawDateStamp(bmp, captureDate)
        }

        return bmp
    }

    /**
     * 柔光：1/4 分辨率提取亮部（每通道 clip((c-0.55)/0.45)），
     * BlurBitmap 模糊后按强度 SCREEN 叠回全图。原地画在 [bmp] 上。
     */
    private fun applyGlow(bmp: Bitmap, strength: Float) {
        val smallW = (bmp.width / 4).coerceAtLeast(1)
        val smallH = (bmp.height / 4).coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bmp, smallW, smallH, true)
        val pixels = IntArray(smallW * smallH)
        small.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        for (i in pixels.indices) {
            val p = pixels[i]
            fun bright(c: Int): Int =
                (((c / 255f - 0.55f) / 0.45f).coerceIn(0f, 1f) * 255f).roundToInt()
            pixels[i] = (0xFF shl 24) or
                (bright((p shr 16) and 0xFF) shl 16) or
                (bright((p shr 8) and 0xFF) shl 8) or
                bright(p and 0xFF)
        }
        small.setPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        val glow = BlurBitmap[small]
        small.recycle()
        val canvas = Canvas(bmp)
        val paint = Paint().apply {
            alpha = (strength * 255f).roundToInt().coerceIn(0, 255)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            isFilterBitmap = true
        }
        canvas.drawBitmap(glow, null, RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), paint)
        glow.recycle()
    }

    /**
     * 右下角打橙色日期戳（如“2026 / 12 / 13”，理光/一次性相机打的
     * 那种）：等宽字体、橙色 #FF8C28（离线对照图同色）、带一点阴影。
     * 字号按短边缩放（短边 4.5%），和离线渲染（300px 宽图 15px 字）
     * 观感一致。
     */
    /**
     * 给任意位图打日期戳（原画模式无胶片管线时 ImageSaver 直接调这里；
     * 胶片管线内走 process 的 dateStamp 参数，同一套绘制）。
     * 输入位图会被回收，返回新位图。
     */
    fun applyDateStamp(bmp: Bitmap, date: Date): Bitmap = drawDateStamp(bmp, date)

    private fun drawDateStamp(bmp: Bitmap, date: Date): Bitmap {
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val shortSide = minOf(out.width, out.height).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF8C28.toInt()
            textSize = shortSide * 0.045f
            typeface = Typeface.MONOSPACE
            setShadowLayer(shortSide / 300f, 0f, shortSide / 600f, 0x99000000.toInt())
        }
        val text = SimpleDateFormat("yyyy / MM / dd", Locale.US).format(date)
        val pad = shortSide * 0.035f
        val x = out.width - pad - paint.measureText(text)
        val y = out.height - pad - paint.descent()
        canvas.drawText(text, x, y, paint)
        bmp.recycle()
        return out
    }

    /** 按 EXIF 方向旋转位图（0/90/180/270）。不需要旋转时原样返回。 */
    fun rotateIfNeeded(bmp: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bmp
        val m = Matrix().apply { postRotate(degrees.toFloat()) }
        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        bmp.recycle()
        return out
    }

    // ------------------------------------------------------------------
    // 阶段 2：曲线 + 闪光 + 染色 + 颗粒 + 暗角 + 褪色黑场
    // ------------------------------------------------------------------
    private fun applyCurvesGrainVignette(
        bmp: Bitmap,
        profile: FilmProfile,
        curves: Array<IntArray>?,
        lut: CubeLut?,
        seed: Long,
        halationMask: IntArray?,
        fringeMask: IntArray?,
        maskW: Int,
        maskH: Int,
        maskScale: Int,
        softCopy: SoftCopy?,
        faceMask: FloatArray? = null,
        faceMaskW: Int = 0,
        faceMaskH: Int = 0,
        faceEv: Float = 0f,
    ) {
        val w = bmp.width
        val h = bmp.height
        val grain = profile.grainStrength
        // 1.18.0 管线级：颗粒 cell 按输出分辨率缩放。颗粒是胶片的物理属性，
        // 相对尺寸应随画面走，不能是固定像素。基准 4096（管线长边上限，
        // 1.9.1 cinegrain 调校时的尺寸）：4096 时 cell 不变；裁切焦段
        // （35/50/85mm 长边更小）cell 跟着变小，颗粒相对尺寸不变，
        // 不会在小图上显得更粗。预览（低分辨率）和成片（高分辨率）
        // 从此天然用不同的有效颗粒尺寸——这就是豆包说的“两条管线”。
        val resScale = maxOf(w, h) / 4096f
        val grainCell = (profile.grainCell * resScale).coerceAtLeast(1f)
        val grainAmp = profile.grainAmp
        val grainChroma = profile.grainChroma
        val vignette = profile.vignetteStrength
        val faded = profile.fadedBlack

        // 暗角查找表：按 r²（中心 0，角落 ~2）查 factor
        val vigTable = FloatArray(256)
        for (i in vigTable.indices) {
            val r2 = i / 255f * 2f
            val t = ((r2 - 0.45f) / 0.9f).coerceIn(0f, 1f)
            vigTable[i] = 1f - vignette * t * t
        }
        val cx = w / 2f
        val cy = h / 2f
        val rx = w / 2f
        val ry = h / 2f
        // 边角柔焦：模糊副本的采样比例
        val softBx = if (softCopy != null) softCopy.w.toFloat() / w else 0f
        val softBy = if (softCopy != null) softCopy.h.toFloat() / h else 0f

        // 光晕暖色
        val halR = 255
        val halG = (110 + (1f - profile.halationWarmth) * 90f).roundToInt()
        val halB = 40

        // 人像保护（v1.10.0）：2^EV 换算成线性增益，逐像素循环外算一次。
        // faceEv 有符号：正 = 提亮，负 = 压暗；0 = 不动（但遮罩还要用）。
        val faceGain = if (faceMask != null && faceEv != 0f) {
            Math.pow(2.0, faceEv.toDouble()).toFloat()
        } else 1f

        // 多线程：把行按 256 行条带切成最多 4 个区间并行跑。
        // 每个区间用自己的 strip/lutOut，只写自己的行和掩码行，所以结果和
        // 单线程逐字节一致；掩码行按 y/4 对齐、区间按条带对齐，不会跨区间写同一格。
        fun processBand(y0: Int, y1: Int) {
            // LUT 采样输出缓冲：每像素复用，不分配（见 CubeLut.sampleInto）
            val lutOut = FloatArray(3)
            val strip = IntArray(w * STRIP_HEIGHT)
            var y = y0
            while (y < y1) {
                val rows = minOf(STRIP_HEIGHT, h - y)
                bmp.getPixels(strip, 0, w, 0, y, w, rows)
                for (row in 0 until rows) {
                    val yy = y + row
                    val dy = (yy - cy) / ry
                    val dy2 = dy * dy
                    val rowBase = row * w
                    for (x in 0 until w) {
                        val idx = rowBase + x
                        val p = strip[idx]
                        var rf = ((p shr 16) and 0xFF).toFloat()
                        var gf = ((p shr 8) and 0xFF).toFloat()
                        var bf = (p and 0xFF).toFloat()

                        val dx = (x - cx) / rx
                        // rr01：中心 0，角落 1（边角柔焦用）；暗角查表用 r2 = rr01 * 2
                        val rr01 = ((dx * dx + dy2) / 2f).coerceIn(0f, 1f)

                        // 边角柔焦 + 色散（一次性）：越往边角越往模糊副本混，
                        // 红蓝通道落在略微不同的半径上
                        if (softCopy != null && profile.cornerSoften > 0f) {
                            val kSoft = smoothstep(0.15f, 0.85f, rr01) * profile.cornerSoften
                            if (kSoft > 0f) {
                                val fx = (x + 0.5f) * softBx - 0.5f
                                val fy = (yy + 0.5f) * softBy - 0.5f
                                val ox = dx * rx * softBx * profile.chromaticAberration
                                val oy = dy * ry * softBy * profile.chromaticAberration
                                val sr = sampleSoftChannel(
                                    softCopy.pixels, softCopy.w, softCopy.h, fx + ox, fy + oy, 16)
                                val sg = sampleSoftChannel(
                                    softCopy.pixels, softCopy.w, softCopy.h, fx, fy, 8)
                                val sb = sampleSoftChannel(
                                    softCopy.pixels, softCopy.w, softCopy.h, fx - ox, fy - oy, 0)
                                rf += (sr - rf) * kSoft
                                gf += (sg - gf) * kSoft
                                bf += (sb - bf) * kSoft
                            }
                        }

                        // 闪光（闪光灯）：线性光里算——中央主体照亮、背景迅速暗下去
                        var flashF = 0f
                        if (profile.flash) {
                            flashF = flashFalloff((x + 0.5f) / w, (yy + 0.5f) / h)
                            var lr = (rf / 255f).let { it * it }
                            var lg = (gf / 255f).let { it * it }
                            var lb = (bf / 255f).let { it * it }
                            val lumLin = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb
                            var gain = lerp(0.28f, 2.0f, flashF)
                            // 暗部背景再压暗（只在远离闪光中心的地方）
                            gain *= lerp(
                                lerp(0.55f, 1.0f, smoothstep(0.01f, 0.12f, lumLin)),
                                1.0f, flashF)
                            val warm = 0.16f * (1f - flashF) // 背景保留室内灯光的暖色
                            lr *= gain * (1f + warm)
                            lg *= gain
                            lb *= gain * (1f - 1.6f * warm)
                            rf = sqrt(lr) * 255f
                            gf = sqrt(lg) * 255f
                            bf = sqrt(lb) * 255f
                        }

                        // 红色格外艳（CCD）：R 是最亮通道时额外加红，曲线之前。
                        // 有 LUT 时跳过（颜色在 LUT 里，CCD 才用这个）。
                        if (lut == null && profile.redHot > 0f && rf > gf && rf > bf) {
                            val k = minOf(1f, (rf - maxOf(gf, bf)) / 255f * 3f) *
                                profile.redHot * 255f
                            rf += k
                            gf -= k * 0.4f
                        }

                        // 人像保护（v1.10.0，LUT 之前）：先把脸的输入收进安全区。
                        // #4 双向增益：脸暗提亮（暗部多提、亮部不提）、脸亮压暗
                        // （亮部多压、暗部不压），只动亮度（R/G/B 同乘，不偏色）。
                        // #3 肩部压平：脸部亮度 >0.6 的部分压缩 35%，让 LUT 收到的
                        // 脸没那么亮——胶片曲线 0.5→0.74 的提亮就是从这里治起。
                        // 两层都按遮罩强度 m 混合，边缘羽化，不会有“贴上去”的界。
                        if (faceMask != null) {
                            val m = FaceBrighten.sampleMask(faceMask, faceMaskW, faceMaskH, x, yy, w, h)
                            if (m > 0.001f) {
                                var lumF = (0.299f * rf + 0.587f * gf + 0.114f * bf) / 255f
                                if (faceEv != 0f) {
                                    val wgt = if (faceEv > 0f) {
                                        // 提亮权重：亮度 ≤0.25 全提，≥0.85 不提
                                        ((0.85f - lumF) / 0.6f).coerceIn(0f, 1f)
                                    } else {
                                        // 压暗权重：亮度 ≤0.5 不压，≥0.85 全压
                                        smoothstep(0.5f, 0.85f, lumF)
                                    }
                                    val gain = 1f + (faceGain - 1f) * m * wgt
                                    rf = (rf * gain).coerceIn(0f, 255f)
                                    gf = (gf * gain).coerceIn(0f, 255f)
                                    bf = (bf * gain).coerceIn(0f, 255f)
                                    lumF = (0.299f * rf + 0.587f * gf + 0.114f * bf) / 255f
                                }
                                if (lumF > FACE_SHOULDER_KNEE) {
                                    val lum2 = FACE_SHOULDER_KNEE +
                                        (lumF - FACE_SHOULDER_KNEE) * FACE_SHOULDER_FACTOR
                                    val k = 1f + (lum2 / lumF - 1f) * m
                                    rf = (rf * k).coerceIn(0f, 255f)
                                    gf = (gf * k).coerceIn(0f, 255f)
                                    bf = (bf * k).coerceIn(0f, 255f)
                                }
                            }
                        }

                        // 曲线：没 LUT 时逐通道查表；有 LUT 时三线性采样 LUT
                        // （LUT 输出 0..1，乘回 0..255）。
                        var r: Int
                        var g: Int
                        var b: Int
                        if (lut != null) {
                            lut.sampleInto(rf / 255f, gf / 255f, bf / 255f, lutOut)
                            r = (lutOut[0] * 255f).roundToInt().coerceIn(0, 255)
                            g = (lutOut[1] * 255f).roundToInt().coerceIn(0, 255)
                            b = (lutOut[2] * 255f).roundToInt().coerceIn(0, 255)
                        } else {
                            r = curves!![0][rf.roundToInt().coerceIn(0, 255)]
                            g = curves[1][gf.roundToInt().coerceIn(0, 255)]
                            b = curves[2][bf.roundToInt().coerceIn(0, 255)]
                        }

                        // 一次性式后期染色：暖调、黄高光、绿暗部，饱和向两端衰减。
                        // 有 LUT 时跳过（颜色在 LUT 里了）。
                        if (lut == null && profile.filmGrade) {
                            val fr = r / 255f
                            val fg = g / 255f
                            val fb = b / 255f
                            val l0 = 0.2126f * fr + 0.7152f * fg + 0.0722f * fb
                            val sat = 1f + 0.16f * (1f - abs(2f * l0 - 1f))
                            var pr = l0 + (fr - l0) * sat
                            var pg = l0 + (fg - l0) * sat
                            var pb = l0 + (fb - l0) * sat
                            val hi = l0 * l0
                            val sh2 = (1f - l0) * (1f - l0)
                            pr = pr * 1.03f + 0.035f * hi - 0.012f * sh2
                            pg = pg + 0.018f * hi + 0.014f * sh2
                            pb = pb * 0.93f - 0.035f * hi + 0.010f * sh2
                            r = (pr * 255f).roundToInt().coerceIn(0, 255)
                            g = (pg * 255f).roundToInt().coerceIn(0, 255)
                            b = (pb * 255f).roundToInt().coerceIn(0, 255)
                        }

                        // 亮度（曲线之后），用于颗粒权重和光晕提取
                        var lum = (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f

                        // 人像保护（v1.10.0，LUT 之后）：人脸高光软截断 + 高光去饱和
                        // + 肤色钳制，一趟做完。只在遮罩里、只动亮部，14 台相机共用。
                        // #1 软截断：亮度过拐点（0.78）后平滑压向天花板（0.93），
                        // 只动亮度（R/G/B 同比缩放，不偏色），C1 连续，拐点处没有台阶。
                        // #2 去饱和：越接近白越往灰里收，解决 LUT 把肤色推黄、推品红的问题。
                        // #5 肤色钳制：YCbCr 里把肤色往肤色线方向推 20%，只动高光里的肤色，
                        // 强度低、范围宽——起点值，跨肤色实测后再调。
                        if (faceMask != null) {
                            val m = FaceBrighten.sampleMask(faceMask, faceMaskW, faceMaskH, x, yy, w, h)
                            if (m > 0.001f) {
                                if (lum > FACE_CLIP_KNEE) {
                                    val t = (lum - FACE_CLIP_KNEE) / (1f - FACE_CLIP_KNEE)
                                    val s = t * t * (3f - 2f * t)
                                    val target = lum + (FACE_CLIP_CEILING - lum) * s * FACE_CLIP_STRENGTH
                                    val k = 1f + (target / lum - 1f) * m
                                    r = (r * k).roundToInt().coerceIn(0, 255)
                                    g = (g * k).roundToInt().coerceIn(0, 255)
                                    b = (b * k).roundToInt().coerceIn(0, 255)
                                    lum = (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f
                                }
                                if (lum > 0.7f) {
                                    val t2 = (lum - 0.7f) / 0.3f
                                    val s2 = t2 * t2 * (3f - 2f * t2)
                                    val w2 = s2 * m * FACE_DESAT_STRENGTH
                                    if (w2 > 0.001f) {
                                        val grey = lum * 255f
                                        r = (grey + (r - grey) * (1f - w2)).roundToInt().coerceIn(0, 255)
                                        g = (grey + (g - grey) * (1f - w2)).roundToInt().coerceIn(0, 255)
                                        b = (grey + (b - grey) * (1f - w2)).roundToInt().coerceIn(0, 255)
                                        lum = (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f
                                    }
                                }
                                if (lum > 0.65f) {
                                    // YCbCr 肤色门：宽范围（Chai & Ngan 阈值放宽），
                                    // 只把遮罩里的肤色往肤色线 Cr = 1.6·Cb − 26 方向推。
                                    val cb = -0.168736f * r - 0.331264f * g + 0.5f * b + 128f
                                    val cr = 0.5f * r - 0.418688f * g - 0.081312f * b + 128f
                                    if (cb in 70f..135f && cr in 125f..180f) {
                                        val t3 = (lum - 0.65f) / 0.25f
                                        val hlW = (t3 * t3 * (3f - 2f * t3)).coerceIn(0f, 1f)
                                        // 往肤色线方向推 20%：因子 = 0.2 / (1.6²+1)，
                                        // 乘遮罩强度 m 和高光权重，不用 sqrt。
                                        val d = 1.6f * cb - cr - 26f
                                        val f = FACE_HUE_FACTOR * m * hlW
                                        val cb2 = cb - 1.6f * d * f
                                        val cr2 = cr + d * f
                                        val yv = lum * 255f
                                        r = (yv + 1.402f * (cr2 - 128f)).roundToInt().coerceIn(0, 255)
                                        g = (yv - 0.344136f * (cb2 - 128f) - 0.714136f * (cr2 - 128f))
                                            .roundToInt().coerceIn(0, 255)
                                        b = (yv + 1.772f * (cb2 - 128f)).roundToInt().coerceIn(0, 255)
                                        lum = (r * 0.2126f + g * 0.7152f + b * 0.0722f) / 255f
                                    }
                                }
                            }
                        }

                        // 颗粒（1.9.1 重写，cinegrain 模型）：亮度钟形权重 + 三档成团值噪声。
                        // 真颗粒是染料云：成团、多尺度、中间调最显、深黑/纯白消失、主要
                        // 是亮度颗粒。旧的均匀两档噪声在草叶、暗部、高光上全是“数字脏点”。
                        if (grain > 0f) {
                            val rolloff = when (profile.grainWeight) {
                                GrainWeight.MIDTONE -> 0.25f
                                GrainWeight.SHADOW -> 0.35f
                            }
                            val weight = grainLuminanceWeight(lum, rolloff)
                            // 三档：细（cell）+ 中（2.3×）+ 粗（4×，约 8px，染料云成团）。
                            // 各档不相关，均方根只比原来高约 6%，峰值强度不变，不用重调 grainAmp。
                            val n = valueNoise(x / grainCell, yy / grainCell, seed) +
                                0.5f * valueNoise(
                                    x / (2.3f * grainCell), yy / (2.3f * grainCell), seed + 101) +
                                0.4f * valueNoise(
                                    x / (4f * grainCell), yy / (4f * grainCell), seed + 404)
                            val delta = (n * grainAmp * grain * weight * 255f).roundToInt()
                            r = (r + delta).coerceIn(0, 255)
                            g = (g + delta).coerceIn(0, 255)
                            b = (b + delta).coerceIn(0, 255)
                            // 彩色颗粒（CCD 暗部斑驳 / 一次性微量）：另一档值噪声，
                            // 同样按亮度钟形加权（以前只按暗部加权，深黑里全是彩色噪点）。
                            if (grainChroma > 0f) {
                                val cAmp = grainChroma * grain * weight * 255f
                                val ncR = valueNoise(
                                    x / (grainCell * 2f), yy / (grainCell * 2f), seed + 202)
                                val ncB = valueNoise(
                                    x / (grainCell * 2f), yy / (grainCell * 2f), seed + 303)
                                r = (r + (ncR * cAmp).roundToInt()).coerceIn(0, 255)
                                g = (g + (-0.5f * (ncR + ncB) * cAmp).roundToInt())
                                    .coerceIn(0, 255)
                                b = (b + (ncB * cAmp).roundToInt()).coerceIn(0, 255)
                            }
                        }

                        // 暗角
                        if (vignette > 0f) {
                            val f = vigTable[(rr01 * 255f).roundToInt().coerceIn(0, 255)]
                            r = (r * f).roundToInt().coerceIn(0, 255)
                            g = (g * f).roundToInt().coerceIn(0, 255)
                            b = (b * f).roundToInt().coerceIn(0, 255)
                        }

                        // 褪色黑场（一次性）：黑永远到不了纯黑。
                        // 有 LUT 时跳过（LUT 的黑点已经是抬起的了，再抬就 double）。
                        if (lut == null && (faded[0] > 0f || faded[1] > 0f || faded[2] > 0f)) {
                            r = (faded[0] * 255f + r * (1f - faded[0])).roundToInt()
                                .coerceIn(0, 255)
                            g = (faded[1] * 255f + g * (1f - faded[1])).roundToInt()
                                .coerceIn(0, 255)
                            b = (faded[2] * 255f + b * (1f - faded[2])).roundToInt()
                                .coerceIn(0, 255)
                        }

                        strip[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

                        // 光晕掩码：只采高光，1/4 分辨率（闪光灯中央多发一点光）
                        if (halationMask != null && lum > HALATION_THRESHOLD) {
                            val mx = x / maskScale
                            val my = yy / maskScale
                            if (mx < maskW && my < maskH) {
                                val lumMask = if (profile.flash) {
                                    (lum * lerp(0.6f, 1.25f, flashF)).coerceIn(0f, 1f)
                                } else {
                                    lum
                                }
                                val t = (lumMask - HALATION_THRESHOLD) / (1f - HALATION_THRESHOLD)
                                val s = (t * 255f).roundToInt()
                                halationMask[my * maskW + mx] =
                                    (0xFF shl 24) or
                                        ((halR * s / 255) shl 16) or
                                        ((halG * s / 255) shl 8) or
                                        (halB * s / 255)
                            }
                        }

                        // 紫边掩码：只采接近裁切的高光，1/4 分辨率（之后模糊再用）
                        if (fringeMask != null) {
                            val mx = x / maskScale
                            val my = yy / maskScale
                            if (mx < maskW && my < maskH) {
                                val clip = smoothstep(0.93f, 0.99f, lum)
                                val v = (clip * 255f).roundToInt()
                                val cell = my * maskW + mx
                                // 同一格多个像素取最大（高光边缘不能漏）
                                if (v > fringeMask[cell]) fringeMask[cell] = v
                            }
                        }
                    }
                }
                bmp.setPixels(strip, 0, w, 0, y, w, rows)
                y += rows
            }
        }
        runParallel(splitBands(h, STRIP_HEIGHT).map { band ->
            Callable { processBand(band.first, band.last + 1) }
        })
    }

    /**
     * 格点整数哈希（确定性，无随机数表）：同一张照片用同一个 seed，
     * 所以颗粒是「这张照片的」，不是每次刷新都变的电视雪花。
     * v1 的 grainNoise 用的就是这个哈希；v1.2 起只用它做值噪声的格点，
     * 不再逐像素撒白噪点。
     */
    private fun latticeHash(x: Int, y: Int, seed: Long): Int {
        var h = x * 374761393 + y * 668265263 + seed.toInt() * 974634
        h = h xor (h shr 13)
        h *= 1274126177
        h = h xor (h shr 16)
        return h
    }

    /** 格点哈希转 0..1 均匀值。 */
    private fun hash01(x: Int, y: Int, seed: Long): Float =
        ((latticeHash(x, y, seed) and 0xFFFF).toFloat() / 65535f)

    /**
     * 平滑值噪声（value noise）：格点哈希 + smootherstep 插值，返回 [-1, 1]。
     * 特征尺寸 1 单位——调用方用 x / grainCell 传参，cell 越大颗粒越粗、
     * 越成团。真胶片颗粒就是这种成团的、平滑的，不是逐像素白噪点。
     * 1.9.1：插值从 smoothstep（三 次）换成 smootherstep（五次），格点边缘
     * 更软，颗粒是柔和的团块而不是方格子。
     */
    private fun valueNoise(fx: Float, fy: Float, seed: Long): Float {
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val tx = fx - x0
        val ty = fy - y0
        val sx = tx * tx * tx * (tx * (tx * 6f - 15f) + 10f)
        val sy = ty * ty * ty * (ty * (ty * 6f - 15f) + 10f)
        val a = hash01(x0, y0, seed)
        val b = hash01(x0 + 1, y0, seed)
        val c = hash01(x0, y0 + 1, seed)
        val d = hash01(x0 + 1, y0 + 1, seed)
        val top = a + (b - a) * sx
        val bot = c + (d - c) * sx
        return (top + (bot - top) * sy) * 2f - 1f
    }

    /** smoothstep（edge0 > edge1 时反向，即 1 - smoothstep(edge1, edge0, x)）。 */
    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge0 == edge1) return 0f
        val t = if (edge0 < edge1) {
            ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        } else {
            1f - ((x - edge1) / (edge0 - edge1)).coerceIn(0f, 1f)
        }
        return t * t * (3f - 2f * t)
    }

    /**
     * 颗粒的亮度权重（1.9.1 颗粒重写，cinegrain 模型——见 2026-11-28 质感调研 §1.3）：
     * 真胶片颗粒不是均匀的——中间调最明显，深黑和纯白几乎没有。
     * weight = bell * shadow：
     * - bell：以 PEAK（0.40）为峰的高斯钟形；亮部一侧收得紧（r × 0.35），
     *   暗部一侧宽（r）；ROLLOFF 由档案的 grainWeight 决定（MIDTONE 0.25，
     *   SHADOW 0.35——暗部颗粒更宽、更显）。
     * - shadow：暗部幂律爬升（pow(lum/PEAK, 0.18)），3% 以下亮度平滑归零，
     *   颗粒不抬黑场、不脏暗部。
     * 峰值处权重为 1（和旧的 MIDTONE 抛物线峰值一致），所以中间调的颗粒
     * 强度不变；变的是两端——以前 0.35 的底噪在黑场和高光上全是“脏点”。
     */
    private fun grainLuminanceWeight(lum: Float, rolloff: Float): Float {
        val peak = 0.40f
        val r = if (lum > peak) rolloff * 0.35f else rolloff
        val d = (lum - peak) / r
        val bell = exp(-0.5f * d * d)
        val shadow = minOf((lum / peak).pow(0.18f), 1f) * smoothstep(0f, 0.03f, lum)
        return bell * shadow
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /**
     * 闪光灯照亮强度（aub DisposableFilter 的 flashFalloff，参数是公开数值）：
     * 画面中央（略高于正中，人脸常在的位置）为 1，向边缘衰减到 0。
     * u、v 是 0..1 的画面坐标。
     */
    private fun flashFalloff(u: Float, v: Float): Float {
        val dx = (u - 0.5f) * 1.6f
        val dy = (v - 0.46f) * 1.8f
        return 1f - smoothstep(0.12f, 1.05f, sqrt(dx * dx + dy * dy))
    }

    // ------------------------------------------------------------------
    // 边角柔焦用的低分辨率模糊副本
    // ------------------------------------------------------------------
    private class SoftCopy(val pixels: IntArray, val w: Int, val h: Int)

    /**
     * 做一张低分辨率模糊副本（长边 ≤1000 且 ≤ 原图 1/3，再做半径 1 的盒式模糊），
     * 供主遍历做边角柔焦 + 色散时双线性采样。
     */
    private fun makeSoftCopy(bmp: Bitmap): SoftCopy {
        val longSide = maxOf(bmp.width, bmp.height)
        val targetLong = minOf(1000, longSide / 3).coerceAtLeast(2)
        val scale = targetLong.toFloat() / longSide
        val sw = maxOf(2, (bmp.width * scale).roundToInt())
        val sh = maxOf(2, (bmp.height * scale).roundToInt())
        val small = Bitmap.createScaledBitmap(bmp, sw, sh, true)
        boxBlurBitmap(small, 1)
        val pixels = IntArray(sw * sh)
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh)
        small.recycle()
        return SoftCopy(pixels, sw, sh)
    }

    /** 在模糊副本里双线性采样某通道（0..255）。fx、fy 是像素坐标，可略微越界。 */
    private fun sampleSoftChannel(
        pixels: IntArray, w: Int, h: Int, fx: Float, fy: Float, shift: Int,
    ): Float {
        val x0f = floor(fx)
        val y0f = floor(fy)
        val x0 = x0f.toInt().coerceIn(0, w - 1)
        val y0 = y0f.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceIn(0, w - 1)
        val y1 = (y0 + 1).coerceIn(0, h - 1)
        val tx = (fx - x0f).coerceIn(0f, 1f)
        val ty = (fy - y0f).coerceIn(0f, 1f)
        fun ch(px: Int) = ((px shr shift) and 0xFF).toFloat()
        val a = ch(pixels[y0 * w + x0])
        val b = ch(pixels[y0 * w + x1])
        val c = ch(pixels[y1 * w + x0])
        val d = ch(pixels[y1 * w + x1])
        val top = a + (b - a) * tx
        val bot = c + (d - c) * tx
        return top + (bot - top) * ty
    }

    // ------------------------------------------------------------------
    // 阶段 2.5：紫边（CCD）
    // ------------------------------------------------------------------
    /**
     * 高光边缘的紫色镶边（aub DigicamFilter 的配方，参数是公开数值）：
     * clip 掩码（亮度 0.93→0.99）先做小半径模糊，再按
     * k = min(1, fringe*3) * (1-clip) * smoothstep(0.85, 0.35, L)
     * 加紫（R+0.16、G-0.07、B+0.30）。
     */
    private fun applyPurpleFringe(
        bmp: Bitmap,
        fringeMask: IntArray,
        maskW: Int,
        maskH: Int,
        maskScale: Int,
        strength: Float,
    ) {
        // 掩码是 1/4 分辨率，半径 1 的模糊 ≈ 全分辨率 4px（aub 是 2*unit ≈ 4px）
        boxBlurGray(fringeMask, maskW, maskH, 1)
        val w = bmp.width
        val h = bmp.height
        // 按条带并行：只读掩码，只写自己的行
        fun fringeBand(y0: Int, y1: Int) {
            val strip = IntArray(w * STRIP_HEIGHT)
            var y = y0
            while (y < y1) {
                val rows = minOf(STRIP_HEIGHT, h - y)
                bmp.getPixels(strip, 0, w, 0, y, w, rows)
                for (row in 0 until rows) {
                    val yy = y + row
                    val my = (yy / maskScale).coerceIn(0, maskH - 1)
                    val rowBase = row * w
                    for (x in 0 until w) {
                        val idx = rowBase + x
                        val p = strip[idx]
                        val r0 = (p shr 16) and 0xFF
                        val g0 = (p shr 8) and 0xFF
                        val b0 = p and 0xFF
                        val lum = (r0 * 0.2126f + g0 * 0.7152f + b0 * 0.0722f) / 255f
                        val clip = smoothstep(0.93f, 0.99f, lum)
                        val fringe = fringeMask[my * maskW + (x / maskScale).coerceIn(0, maskW - 1)] / 255f
                        val k = minOf(1f, fringe * 3f) * (1f - clip) *
                            smoothstep(0.85f, 0.35f, lum) * strength
                        if (k > 0f) {
                            val r = (r0 + 0.16f * k * 255f).roundToInt().coerceIn(0, 255)
                            val g = (g0 - 0.07f * k * 255f).roundToInt().coerceIn(0, 255)
                            val b = (b0 + 0.30f * k * 255f).roundToInt().coerceIn(0, 255)
                            strip[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                        }
                    }
                }
                bmp.setPixels(strip, 0, w, 0, y, w, rows)
                y += rows
            }
        }
        runParallel(splitBands(h, STRIP_HEIGHT).map { band ->
            Callable { fringeBand(band.first, band.last + 1) }
        })
    }

    /** 单通道（0..255 存成 Int）盒式模糊，就地做（掩码很小，一份临时数组够了）。 */
    private fun boxBlurGray(data: IntArray, w: Int, h: Int, radius: Int) {
        if (radius < 1 || w < 2 || h < 2) return
        val tmp = IntArray(data.size)
        // 水平
        for (y in 0 until h) {
            var sum = 0
            val rowBase = y * w
            for (x in -radius..radius) {
                sum += data[rowBase + x.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                tmp[rowBase + x] = sum / (2 * radius + 1)
                val xOut = x - radius
                val xIn = x + radius + 1
                sum -= data[rowBase + xOut.coerceIn(0, w - 1)]
                sum += data[rowBase + xIn.coerceIn(0, w - 1)]
            }
        }
        // 垂直
        for (x in 0 until w) {
            var sum = 0
            for (y in -radius..radius) {
                sum += tmp[y.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                data[y * w + x] = sum / (2 * radius + 1)
                val yOut = y - radius
                val yIn = y + radius + 1
                sum -= tmp[yOut.coerceIn(0, h - 1) * w + x]
                sum += tmp[yIn.coerceIn(0, h - 1) * w + x]
            }
        }
    }

    // ------------------------------------------------------------------
    // 盒式模糊（RGB 打包 IntArray 的位图，就地做；条带 + halo，省内存）
    // ------------------------------------------------------------------
    /**
     * 对位图做半径 radius 的盒式模糊（水平 + 垂直两次滑动窗口），就地修改。
     * 水平按行做；垂直按条带做（上下各留 radius 行 halo），
     * 所以除了位图本身只用少量临时数组。柔焦和 USM 都用它。
     */
    private fun boxBlurBitmap(bmp: Bitmap, radius: Int) {
        if (radius < 1) return
        val w = bmp.width
        val h = bmp.height
        // 水平：逐行并行（每行独立，每区间自己的 row 数组）
        fun blurRowsBand(y0: Int, y1: Int) {
            val row = IntArray(w)
            for (y in y0 until y1) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                boxBlurRowInPlace(row, radius)
                bmp.setPixels(row, 0, w, 0, y, w, 1)
            }
        }
        runParallel(splitBands(h, 64).map { band ->
            Callable { blurRowsBand(band.first, band.last + 1) }
        })
        // 垂直：按条带并行（带 halo；halo 读重叠区域只读，写只写自己的行）
        fun blurColsBand(y0: Int, y1: Int) {
            var y = y0
            while (y < y1) {
                val rows = minOf(STRIP_HEIGHT, y1 - y)
                val yStart = maxOf(0, y - radius)
                val yEnd = minOf(h, y + rows + radius)
                val regionH = yEnd - yStart
                val region = IntArray(w * regionH)
                bmp.getPixels(region, 0, w, 0, yStart, w, regionH)
                val out = IntArray(w * rows)
                boxBlurColumns(region, w, regionH, y - yStart, rows, radius, out)
                bmp.setPixels(out, 0, w, 0, y, w, rows)
                y += rows
            }
        }
        runParallel(splitBands(h, STRIP_HEIGHT).map { band ->
            Callable { blurColsBand(band.first, band.last + 1) }
        })
    }

    /** 单行盒式模糊（就地，边缘复制；先拷一份原行，滑动窗口不能读已覆盖的值）。 */
    private fun boxBlurRowInPlace(row: IntArray, radius: Int) {
        val w = row.size
        val src = row.copyOf()
        val div = 2 * radius + 1
        var sumR = 0
        var sumG = 0
        var sumB = 0
        for (x in -radius..radius) {
            val p = src[x.coerceIn(0, w - 1)]
            sumR += (p shr 16) and 0xFF
            sumG += (p shr 8) and 0xFF
            sumB += p and 0xFF
        }
        for (x in 0 until w) {
            row[x] = (0xFF shl 24) or ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
            val pOut = src[(x - radius).coerceIn(0, w - 1)]
            val pIn = src[(x + radius + 1).coerceIn(0, w - 1)]
            sumR += ((pIn shr 16) and 0xFF) - ((pOut shr 16) and 0xFF)
            sumG += ((pIn shr 8) and 0xFF) - ((pOut shr 8) and 0xFF)
            sumB += (pIn and 0xFF) - (pOut and 0xFF)
        }
    }

    /**
     * 对 region（w × regionH 的打包像素）做垂直盒式模糊，
     * 只输出其中 [rowOffset, rowOffset + rows) 这几行。
     */
    private fun boxBlurColumns(
        region: IntArray, w: Int, regionH: Int,
        rowOffset: Int, rows: Int, radius: Int, out: IntArray,
    ) {
        val div = 2 * radius + 1
        for (x in 0 until w) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            // 初始窗口以第一个输出行 rowOffset 为中心
            for (y in rowOffset - radius..rowOffset + radius) {
                val p = region[y.coerceIn(0, regionH - 1) * w + x]
                sumR += (p shr 16) and 0xFF
                sumG += (p shr 8) and 0xFF
                sumB += p and 0xFF
            }
            for (r in 0 until rows) {
                val y = rowOffset + r
                out[r * w + x] = (0xFF shl 24) or
                    ((sumR / div) shl 16) or ((sumG / div) shl 8) or (sumB / div)
                val yOut = (y - radius).coerceIn(0, regionH - 1)
                val yIn = (y + radius + 1).coerceIn(0, regionH - 1)
                val pOut = region[yOut * w + x]
                val pIn = region[yIn * w + x]
                sumR += ((pIn shr 16) and 0xFF) - ((pOut shr 16) and 0xFF)
                sumG += ((pIn shr 8) and 0xFF) - ((pOut shr 8) and 0xFF)
                sumB += (pIn and 0xFF) - (pOut and 0xFF)
            }
        }
    }

    /** 轻微柔焦：复制一张再做盒式模糊（aub soften 的近似，sigma 0.55*unit 很小）。 */
    private fun softenBitmap(bmp: Bitmap, radius: Int): Bitmap {
        val out = bmp.copy(Bitmap.Config.ARGB_8888, true)
        boxBlurBitmap(out, radius)
        bmp.recycle()
        return out
    }

    /**
     * Unsharp mask：out = orig + amount * (orig - blurred)。
     * blurred 是原图的盒式模糊副本（半径 radius），amount 0.95 时光晕很明显。
     */
    private fun unsharpMask(bmp: Bitmap, radius: Int, amount: Float): Bitmap {
        val blurred = bmp.copy(Bitmap.Config.ARGB_8888, true)
        boxBlurBitmap(blurred, radius)
        val w = bmp.width
        val h = bmp.height
        // 减法按条带并行：每区间自己的 strip/stripB，只写自己的行
        fun subtractBand(y0: Int, y1: Int) {
            val strip = IntArray(w * STRIP_HEIGHT)
            val stripB = IntArray(w * STRIP_HEIGHT)
            var y = y0
            while (y < y1) {
                val rows = minOf(STRIP_HEIGHT, h - y)
                bmp.getPixels(strip, 0, w, 0, y, w, rows)
                blurred.getPixels(stripB, 0, w, 0, y, w, rows)
                for (i in strip.indices) {
                    val o = strip[i]
                    val b = stripB[i]
                    val r = (((o shr 16) and 0xFF) +
                        (amount * (((o shr 16) and 0xFF) - ((b shr 16) and 0xFF))).roundToInt())
                        .coerceIn(0, 255)
                    val g = (((o shr 8) and 0xFF) +
                        (amount * (((o shr 8) and 0xFF) - ((b shr 8) and 0xFF))).roundToInt())
                        .coerceIn(0, 255)
                    val bb = ((o and 0xFF) +
                        (amount * ((o and 0xFF) - (b and 0xFF))).roundToInt())
                        .coerceIn(0, 255)
                    strip[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bb
                }
                bmp.setPixels(strip, 0, w, 0, y, w, rows)
                y += rows
            }
        }
        runParallel(splitBands(h, STRIP_HEIGHT).map { band ->
            Callable { subtractBand(band.first, band.last + 1) }
        })
        blurred.recycle()
        return bmp
    }

    // ------------------------------------------------------------------
    // 阶段 4：漏光（每张照片按种子随机生成）
    // ------------------------------------------------------------------
    private fun generateLightLeak(w: Int, h: Int, seed: Long): Bitmap {
        // 小图生成再放大，省内存；反正是柔和光斑
        val lw = 256
        val lh = (256f * h / w).roundToInt().coerceAtLeast(128)
        val leak = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(leak)
        val rnd = Random(seed xor 0x5DEECE66DL)

        // 1~2 个主光斑：从某个边缘/角落漏进来
        val spots = 1 + rnd.nextInt(2)
        repeat(spots) {
            val edge = rnd.nextInt(4)
            val sx = when (edge) {
                0 -> rnd.nextFloat() * lw * 0.3f        // 左
                1 -> lw * (0.7f + rnd.nextFloat() * 0.3f) // 右
                else -> rnd.nextFloat() * lw             // 上/下
            }
            val sy = when (edge) {
                2 -> rnd.nextFloat() * lh * 0.3f
                3 -> lh * (0.7f + rnd.nextFloat() * 0.3f)
                else -> rnd.nextFloat() * lh
            }
            val radius = lw * (0.5f + rnd.nextFloat() * 0.4f)
            val warm = rnd.nextFloat() // 0 = 偏黄，1 = 偏红
            val color = Color.rgb(
                255,
                (140 + warm * 60).roundToInt(),
                (40 + (1 - warm) * 60).roundToInt(),
            )
            val paint = Paint().apply {
                shader = RadialGradient(
                    sx, sy, radius,
                    intArrayOf(Color.argb(200, Color.red(color), Color.green(color), Color.blue(color)), Color.TRANSPARENT),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, lw.toFloat(), lh.toFloat(), paint)
        }

        // 一条横向的柔和光带（很多一次性相机漏光是这种）
        if (rnd.nextBoolean()) {
            val bandY = rnd.nextFloat() * lh
            val bandH = lh * (0.06f + rnd.nextFloat() * 0.08f)
            val paint = Paint().apply {
                shader = LinearGradient(
                    0f, bandY, 0f, bandY + bandH,
                    intArrayOf(Color.TRANSPARENT, Color.argb(90, 255, 120, 30), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, bandY, lw.toFloat(), bandY + bandH, paint)
        }
        return leak
    }

    // ------------------------------------------------------------------
    // 预览用：颗粒贴片（取景器上的浮层）
    // ------------------------------------------------------------------
    /**
     * 生成一张可无缝平铺的颗粒贴片（灰度值噪声），给取景器浮层用。
     * 和烤片用同一套值噪声（细一档 + 2 倍粗一档），只是格点数取整、
     * 格点哈希按格数取模，保证贴片左右上下接缝处连续——
     * v1 的逐像素噪点贴片没有接缝问题（白噪点看不出缝），
     * 平滑值噪声有结构，必须做成可平铺的。
     */
    fun grainTile(tileSize: Int = 256, seed: Long = 0L): Bitmap {
        val cellsFine = 96 // 细一档：cell ≈ 2.67px
        val cellsCoarse = 48 // 粗一档：2 倍
        val tile = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(tileSize * tileSize)
        for (y in 0 until tileSize) {
            for (x in 0 until tileSize) {
                val n = tileValueNoise(
                    x.toFloat() / tileSize * cellsFine,
                    y.toFloat() / tileSize * cellsFine, cellsFine, seed) +
                    0.5f * tileValueNoise(
                        x.toFloat() / tileSize * cellsCoarse,
                        y.toFloat() / tileSize * cellsCoarse, cellsCoarse, seed + 101)
                val g = ((n / 1.5f * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255)
                pixels[y * tileSize + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
            }
        }
        tile.setPixels(pixels, 0, tileSize, 0, 0, tileSize, tileSize)
        return tile
    }

    /** 可平铺的值噪声：格点哈希按格数取模，贴片边缘连续。 */
    private fun tileValueNoise(fx: Float, fy: Float, cells: Int, seed: Long): Float {
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val tx = fx - x0
        val ty = fy - y0
        val sx = tx * tx * (3f - 2f * tx)
        val sy = ty * ty * (3f - 2f * ty)
        fun h(lx: Int, ly: Int): Float {
            val wx = ((lx % cells) + cells) % cells
            val wy = ((ly % cells) + cells) % cells
            return hash01(wx, wy, seed)
        }
        val top = h(x0, y0) + (h(x0 + 1, y0) - h(x0, y0)) * sx
        val bot = h(x0, y0 + 1) + (h(x0 + 1, y0 + 1) - h(x0, y0 + 1)) * sx
        return (top + (bot - top) * sy) * 2f - 1f
    }
}
