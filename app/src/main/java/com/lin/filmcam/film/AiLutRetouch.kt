package com.lin.filmcam.film

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidxc.exifinterface.media.ExifInterface
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.lin.filmcam.album.AlbumRefilter
import com.lin.filmcam.album.Photo
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.FloatBuffer

/**
 * AI 修图（端侧 LUT 模型，v1.71.0 起替换云端 Qwen-VL 参数方案）：
 *
 * 模型是 LUTwithBGrid（3D LUT + 双边网格，空间自适应），基座在
 * MIT-Adobe FiveK（修图师成片配对）上训练，Apache-2.0（LICENSE 见
 * assets/models/LICENSE）。内置的已是微调版 v1（lut-finetuned-v1）：
 * 在 FiveK Expert D 的 20 对 + 手机域“保守自然增强”配方 14 对上
 * 只训了权重预测 CNN，修完像正常照片、保暖光、不发蓝；接口与原模型
 * 一致，文件 assets/models/lutwithbgrid_fivek.onnx（2.0MB）。
 * 它不是猜 7 个全局参数，而是学修图师的整图颜色映射：小 CNN 看缩略图
 * 预测权重，融合成一张图专属的 3D LUT + 双边网格，再应用到全图。
 *
 * v1.72.1 权重模型（修“修好的图太糊”）：1.72.0 的 enhanceBitmap 是
 * 把原片下采样到长边 512 跑端到端 ONNX、再把 512 输出放大回全分辨率，
 * 原片像素直接丢弃，6–8 倍放大后糊到键帽字母都看不清（离线实测
 * Laplacian 清晰度比值 0.43）。现在模型文件换成只预测权重的版本
 * （lut-weights-v2，输出 lut [1,3,17,17,17] + grid [1,6,17,17,17]
 * + conv_w [3,9] + conv_b [3]），推理仍在 512 缩略图上跑，融合后的
 * 体积由 LutApplier 应用到全分辨率原片——每个原像素只改颜色、不丢
 * 细节（离线验证：Laplacian 比值 1.11–2.17，颜色与 512 端到端版平均
 * RGB 差 <3.3/255）。注意 LUT 是 17³（不是胶片 .cube 的 33³），
 * slice 不能省：离线实测跳过 slice 只用 LUT，输出平均差 37–44/255，
 * 局部提亮基本全靠 slice。
 *
 * 在线升级（AiModelUpdate）：服务器推新模型时，App 启动静默下载、
 * SHA-256 校验后存 filesDir/models/lut-current.onnx，下次启动生效；
 * 内置模型永远是保底，下载的模型坏了自动回退。
 * 风格（v1.72.0，AiStyle）：自然 = 内置模型；暖调/冷调/鲜艳首次选用时
 * 按需下载风格模型（filesDir/models/style-<id>.onnx），切风格时
 * invalidateSession，下次修图按新风格重建 session；风格模型坏了回退自然。
 *
 * 管线（照片不出手机，全程端侧）：
 * 1. 底片（origFilePath）按 EXIF 转正；权重推理只在长边 512 的缩略图
 *    上跑（和离线 demo 一致；长宽比不变，模型输入高宽是动态维），
 *    融合后的 LUT + 双边网格由 LutApplier 应用到全分辨率原片；
 *    一次权重推理在手机 CPU 上是亚秒到 1 秒级，全分辨率应用按条带
 *    多线程做。
 * 2. 强度（intensity 0..1，默认 1）：修后图 = 原图与模型输出按强度
 *    线性混合（0 = 原图）；混合在位图层做，不用重新推理。
 * 3. 只修无滤镜原片（AI 模式完全独立）：不套 LUT/颗粒/暗角/光晕/
 *    不加水印、不叠调色盘；EXIF 从底片抄回，UserComment 不写胶片名。
 *
 * 内存：推理只持有 512 小图（约 3MB）；全分辨率应用时峰值约原图
 * 50MB + 输出 50MB + 条带缓冲，分块做，不开 largeHeap。推理失败返回
 * null，调用方按失败路径 toast，绝不静默死（线程体一律包 Throwable）。
 *
 * 色偏上限（guard）：模型学的是“把偏色纠正掉”，但 App 喂给它的是手机
 * 已经白平衡过的成片，模型会把已经正确的白平衡又“纠”一遍，中性场景
 * 整图发蓝（离线实测：中性街景 B-R 从 -2.8 变成 +74.2，教室更到 +80）。
 * 规则见 applyCastGuard：输出平均色度偏离中性的幅度，不得超过
 * （输入偏色度 + 0.02）。晚霞这类本身有偏色的输入几乎不受影响
 * （实测 B 通道只动 1.4/255，<1%），中性场景的蓝洗则被压掉约 70%。
 */
object AiLutRetouch {
    private const val TAG = "AiLutRetouch"

    /** 模型文件（assets 内置的权重模型 v2；文件名沿用旧名，内容已换）。 */
    const val MODEL_ASSET = "models/lutwithbgrid_fivek.onnx"

    /** 配方里记的模型名（editRecipe.ai.model）。 */
    const val MODEL_NAME = "lut-weights-v2"

    /** 权重模型输出的体积尺寸（LUT 17³；不是胶片 .cube 的 33³）。 */
    private const val LUT_ELEMS = 3 * 17 * 17 * 17 // 14739
    private const val GRID_ELEMS = 6 * 17 * 17 * 17 // 29478

    /** 推理输入长边（和离线 demo 一致；长宽比不变）。 */
    const val INFERENCE_LONG_SIDE = 512

    /** 混合条带高度（行数）：3072 宽的条带像素数组约 3MB。 */
    private const val STRIP_ROWS = 256

    /**
     * 色偏上限的允许余量（色度单位）：输出平均色度偏离中性的幅度，
     * 最多比输入偏色度大这么多。离线实测：中性街景 d_in=0.007、d_out=0.097
     * （B-R +74，整图发蓝）→ 限到 0.027，B-R 回到 +22；晚霞 d_in=0.034、
     * d_out=0.056 → 限到 0.054，B 通道只动 1.4/255（<1%），效果基本不变。
     */
    private const val CAST_GUARD_MARGIN = 0.02f

    /** 色偏上限的增益钳制：防止某通道均值接近 0 时增益爆炸。 */
    private const val CAST_GUARD_GAIN_MIN = 0.5f
    private const val CAST_GUARD_GAIN_MAX = 2.0f

    /** 平均亮度低于此值（近黑图）时色度无意义，guard 跳过。 */
    private const val CAST_GUARD_MIN_LUMA = 15f

    @Volatile
    private var cachedSession: OrtSession? = null
    private val sessionLock = Any()

    /** 缓存的 session 是给哪个风格建的（风格一切换就作废，下次修图重建）。 */
    @Volatile
    private var cachedStyle: AiStyle? = null

    /** 当前选中的风格（film_prefs，见 FilmController.KEY_AI_STYLE）。 */
    fun currentStyle(context: Context): AiStyle {
        val id = context.getSharedPreferences("film_prefs", Context.MODE_PRIVATE)
            .getString("ai_style", null)
        return AiStyle.byId(id)
    }

    /**
     * 丢弃缓存的 session（切风格时调；下次修图按新风格重建）。
     * 只关 session，不删模型文件。正在跑的推理极少会撞上（切风格时分析
     * 被拦着；万一撞上，runModel 接住异常返回 null，走失败 toast）。
     */
    fun invalidateSession() {
        synchronized(sessionLock) {
            try {
                cachedSession?.close()
            } catch (_: Exception) {
            }
            cachedSession = null
            cachedStyle = null
        }
    }

    /**
     * 取 ONNX 会话（懒加载；CPU provider）。
     * 只用 CPU：模型小（512 输入在 VM 的 CPU 上约 1 秒，手机只会更快），
     * NNAPI/GPU delegate 在不同机型上对部分算子的支持不稳定，没必要冒这个险。
     * 加载顺序（v1.72.0，风格）：
     * - 暖调/冷调/鲜艳：先试下载的风格模型（hash 已在 styleModelFile 里
     *   验过；加载失败就删文件、清记录、回退自然模型）；
     * - 自然：先试在线升级下载的模型（v>1），再试 assets 内置模型。
     * 建失败返回 null（调用方走失败路径）。
     */
    fun ensureSession(context: Context): OrtSession? {
        val style = currentStyle(context)
        cachedSession?.let { if (cachedStyle == style) return it }
        synchronized(sessionLock) {
            cachedSession?.let { if (cachedStyle == style) return it }
            val session = loadSessionForStyle(context, style)
            cachedSession = session
            cachedStyle = if (session != null) style else null
            return session
        }
    }

    /** 按风格建 session：风格模型 → 自然模型（下载的 → 内置的）。
     * v1.72.1：模型文件是只预测权重的版本，建完 session 要验输出名
     * （lut / grid / conv_w / conv_b 四个都在才是权重模型）；1.72.0
     * 升上来的用户手机里可能还留着 v1 端到端模型文件（只有一个
     * "output" 输出），验不过就删文件、清记录、回退下一个候选，
     * 绝不能拿旧模型当权重模型跑出垃圾图。 */
    private fun loadSessionForStyle(context: Context, style: AiStyle): OrtSession? {
        val env = OrtEnvironment.getEnvironment()
        if (style != AiStyle.NATURAL) {
            val styleFile = AiModelUpdate.styleModelFile(context, style.id)
            if (styleFile != null) {
                val session = openWeightsSession(env, styleFile.absolutePath)
                if (session != null) {
                    Log.i(TAG, "using style model ${style.id} (${style.modelName})")
                    return session
                }
                Log.w(TAG, "style model ${style.id} is not a weights model, discarding")
                styleFile.delete()
                AiModelUpdate.clearStyle(context, style.id)
            }
        }
        val downloaded = AiModelUpdate.downloadedModelFile(context)
        if (downloaded != null) {
            val session = openWeightsSession(env, downloaded.absolutePath)
            if (session != null) {
                Log.i(TAG, "using downloaded LUT model v" +
                    AiModelUpdate.downloadedVersion(context))
                return session
            }
            Log.w(TAG, "downloaded model is not a weights model, discarding")
            downloaded.delete()
            AiModelUpdate.clearDownloaded(context)
        }
        return try {
            val bytes = context.assets.open(MODEL_ASSET).use { it.readBytes() }
            openWeightsSession(env, bytes)
        } catch (e: Exception) {
            Log.w(TAG, "failed to load LUT model", e)
            null
        }
    }

    /**
     * 从文件路径或字节建 session，并验它是权重模型（输出名含
     * lut / grid / conv_w / conv_b）；不是就关掉返回 null。
     * 建失败也返回 null（调用方按候选顺序回退）。
     */
    private fun openWeightsSession(env: OrtEnvironment, path: String): OrtSession? {
        return try {
            val session = env.createSession(path, OrtSession.SessionOptions())
            if (!isWeightsSession(session)) {
                try {
                    session.close()
                } catch (_: Exception) {
                }
                return null
            }
            session
        } catch (e: Exception) {
            Log.w(TAG, "failed to create weights session from $path", e)
            null
        }
    }

    private fun openWeightsSession(env: OrtEnvironment, bytes: ByteArray): OrtSession? {
        return try {
            val session = env.createSession(bytes, OrtSession.SessionOptions())
            if (!isWeightsSession(session)) {
                try {
                    session.close()
                } catch (_: Exception) {
                }
                return null
            }
            session
        } catch (e: Exception) {
            Log.w(TAG, "failed to create weights session from assets", e)
            null
        }
    }

    /** 权重模型的 4 个输出名都在才算数（v1 端到端模型只有一个 "output"）。 */
    private fun isWeightsSession(session: OrtSession): Boolean {
        return try {
            val names = session.outputNames
            names.contains("lut") && names.contains("grid") &&
                names.contains("conv_w") && names.contains("conv_b")
        } catch (e: Exception) {
            Log.w(TAG, "failed to read session outputs", e)
            false
        }
    }

    /**
     * 解码底片并按 EXIF 转正（预览用；长边封顶 [maxDim]）。
     * 返回 null = 没底片/解码失败（调用方 toast，不改照片）。
     */
    fun decodeOriginal(photo: Photo, maxDim: Int): Bitmap? {
        val origPath = photo.origFilePath ?: return null
        val origFile = File(origPath)
        if (!origFile.exists()) return null
        return try {
            val origBytes = origFile.readBytes()
            val srcExif = ExifInterface(ByteArrayInputStream(origBytes))
            val degrees = when (srcExif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            FilmProcessor.rotateIfNeeded(
                FilmProcessor.decodeCapped(origBytes, maxDim), degrees)
        } catch (e: Throwable) {
            Log.w(TAG, "decode original failed for photo ${photo.id}", e)
            null
        }
    }

    /**
     * 对一张位图跑模型，返回同尺寸的修后图（[input] 不回收）。
     * v1.72.1：512 缩略图只跑权重模型，融合后的体积由 LutApplier
     * 应用到全分辨率原片——不再放大输出图，原片细节不丢。
     * 失败返回 null。
     */
    fun enhanceBitmap(context: Context, input: Bitmap): Bitmap? {
        val session = ensureSession(context) ?: return null
        return try {
            val w = input.width
            val h = input.height
            val scale = (INFERENCE_LONG_SIDE.toFloat() / maxOf(w, h)).coerceAtMost(1f)
            val smallW = (w * scale).toInt().coerceAtLeast(1)
            val smallH = (h * scale).toInt().coerceAtLeast(1)
            val small = if (smallW == w && smallH == h) {
                input
            } else {
                Bitmap.createScaledBitmap(input, smallW, smallH, true)
            }
            try {
                val volumes = runWeights(session, small) ?: return null
                // P0 色相 guard（风格 v5，像素级）：只对冷/鲜艳开，
                // 暖调和自然为 null，LutApplier 行为与原来完全一致。
                val applied = LutApplier.apply(input, volumes, hueGuardFor(context, small))
                    ?: return null
                // 色偏上限：在强度混合之前纠——强度滑杆语义不变
                // （0=原图，100%=guard 后的输出），预览与保存走同一条路。
                // guard 在全分辨率输出上做（只看平均 RGB，与分辨率无关）。
                applyCastGuard(input, applied)
                applied
            } finally {
                if (small !== input) small.recycle()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "LUT inference failed", e)
            null
        }
    }

    /**
     * 跑一次权重模型：位图 → float32 [1,3,H,W] RGB 0..1 → 融合后的
     * 体积（lut / grid / conv_w / conv_b）。输入位图不回收。
     * 输出尺寸不对（比如误拿了 v1 端到端模型）返回 null。
     * 注意：OrtSession.Result.get(String) 返回 Optional<OnnxValue>，
     * 不能直接 as? OnnxTensor；这里用下标取输出，再用
     * getFloatBuffer() 读 float 数据，不做嵌套数组 cast。
     */
    private fun runWeights(session: OrtSession, input: Bitmap): LutApplier.FusedVolumes? {
        val w = input.width
        val h = input.height
        val pixels = IntArray(w * h)
        input.getPixels(pixels, 0, w, 0, 0, w, h)
        val buffer = FloatBuffer.allocate(3 * w * h)
        for (c in 0..2) {
            val shift = (2 - c) * 8 // 通道 0=R、1=G、2=B；像素是 ARGB
            for (i in pixels.indices) {
                buffer.put(((pixels[i] shr shift) and 0xFF) / 255f)
            }
        }
        buffer.rewind()
        val env = OrtEnvironment.getEnvironment()
        val inputTensor = OnnxTensor.createTensor(
            env, buffer, longArrayOf(1, 3, h.toLong(), w.toLong()))
        return try {
            inputTensor.use {
                session.run(mapOf("input" to it)).use { result ->
                    val lutT = result.get(0) as? OnnxTensor ?: return null
                    val gridT = result.get(1) as? OnnxTensor ?: return null
                    val convWT = result.get(2) as? OnnxTensor ?: return null
                    val convBT = result.get(3) as? OnnxTensor ?: return null
                    val lut = lutT.floatBuffer?.let { buf ->
                        FloatArray(buf.remaining()).also { buf.get(it) }
                    } ?: return null
                    val grid = gridT.floatBuffer?.let { buf ->
                        FloatArray(buf.remaining()).also { buf.get(it) }
                    } ?: return null
                    val convW = convWT.floatBuffer?.let { buf ->
                        FloatArray(buf.remaining()).also { buf.get(it) }
                    } ?: return null
                    val convB = convBT.floatBuffer?.let { buf ->
                        FloatArray(buf.remaining()).also { buf.get(it) }
                    } ?: return null
                    if (lut.size != LUT_ELEMS || grid.size != GRID_ELEMS ||
                        convW.size != 27 || convB.size != 3
                    ) {
                        Log.w(TAG, "weights output size mismatch: lut=${lut.size} " +
                            "grid=${grid.size} convW=${convW.size} convB=${convB.size}")
                        return null
                    }
                    LutApplier.FusedVolumes(lut, grid, convW, convB)
                }
            }
        } catch (e: Throwable) {
            Log.w(TAG, "LUT weights run failed", e)
            null
        }
    }

    /**
     * P0 色相 guard 的开关（风格 v5，像素级；见 OkLab）：
     * 冷调开品红 guard，缩略图平均 OKLab L < 0.37 时再开夜景蓝偏；
     * 鲜艳开品红 guard + vibrance；暖调和自然不开（null）。
     * [small] 是跑权重用的 512 缩略图（与离线验证同口径）。
     */
    private fun hueGuardFor(context: Context, small: Bitmap): LutApplier.HueGuard? {
        return when (currentStyle(context)) {
            AiStyle.COOL -> LutApplier.HueGuard(
                vivid = false,
                nightBlue = meanOkLabL(small) < OkLab.NIGHT_L_THRESHOLD,
            )
            AiStyle.VIVID -> LutApplier.HueGuard(vivid = true, nightBlue = false)
            else -> null
        }
    }

    /** 一张位图的平均 OKLab L（分块算，不整图分配；与离线 guard_v5.py 同口径）。 */
    private fun meanOkLabL(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        var sum = 0.0
        val pixels = IntArray(w * STRIP_ROWS)
        var y0 = 0
        while (y0 < h) {
            val sh = minOf(STRIP_ROWS, h - y0)
            bitmap.getPixels(pixels, 0, w, 0, y0, w, sh)
            for (i in 0 until w * sh) {
                val p = pixels[i]
                sum += OkLab.lightness(
                    ((p shr 16) and 0xFF) / 255.0,
                    ((p shr 8) and 0xFF) / 255.0,
                    (p and 0xFF) / 255.0,
                )
            }
            y0 += sh
        }
        return (sum / (w * h)).toFloat()
    }

    /** 一张位图的平均 RGB（FloatArray [R, G, B]，0..255）。分块算，
     * 不整图分配（全分辨率 3072×4096 的 IntArray 要 50MB）。 */
    private fun meanRgb(bitmap: Bitmap): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        var r = 0L
        var g = 0L
        var b = 0L
        val pixels = IntArray(w * STRIP_ROWS)
        var y0 = 0
        while (y0 < h) {
            val sh = minOf(STRIP_ROWS, h - y0)
            bitmap.getPixels(pixels, 0, w, 0, y0, w, sh)
            for (i in 0 until w * sh) {
                val p = pixels[i]
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
            }
            y0 += sh
        }
        val n = (w * h).toFloat()
        return floatArrayOf(r / n, g / n, b / n)
    }

    /**
     * 色偏上限（guard）：只限制整体色温漂移，不限制亮度/对比/局部细节。
     *
     * 做法：算输入与输出的平均色度（通道均值 / 三通道均值之和）。
     * 输出平均色度偏离中性（1/3, 1/3, 1/3）的幅度不得超过
     * （输入偏色度 + [CAST_GUARD_MARGIN]）；超了就把输出色度往中性
     * 方向拉回（保持色偏方向、只压幅度），换算成逐通道增益乘到整图上。
     * 增益按目标色度 / 输出色度算，目标色度之和为 1，所以输出平均亮度
     * 不变；增益是全局白平衡式修正，LUT 的局部映射与空间自适应不受影响。
     *
     * 为什么按“输出偏色 ≤ 输入偏色 + 余量”，而不是直接限漂移量：
     * 晚霞输入本身就暖（d_in=0.034），模型把它推凉是用户认可的风格，
     * 直接限漂移会把晚霞也压回去；按输入偏色放行，晚霞几乎不动，
     * 而中性输入（d_in≈0）本来就没有偏色可“纠”，模型凭空造出来的
     * 蓝洗就被压住。近黑图跳过（色度无意义）。
     *
     * 就地修改 [output]（runModel 每次返回的新位图，可安全改写）。
     */
    private fun applyCastGuard(input: Bitmap, output: Bitmap) {
        val inMean = meanRgb(input)
        val outMean = meanRgb(output)
        val inSum = inMean[0] + inMean[1] + inMean[2]
        val outSum = outMean[0] + outMean[1] + outMean[2]
        if (inSum < CAST_GUARD_MIN_LUMA || outSum < CAST_GUARD_MIN_LUMA) return
        if (outMean[0] <= 0f || outMean[1] <= 0f || outMean[2] <= 0f) return
        val inChroma = floatArrayOf(
            inMean[0] / inSum, inMean[1] / inSum, inMean[2] / inSum)
        val outChroma = floatArrayOf(
            outMean[0] / outSum, outMean[1] / outSum, outMean[2] / outSum)
        var dIn = 0f
        var dOut = 0f
        for (c in 0..2) {
            dIn = maxOf(dIn, kotlin.math.abs(inChroma[c] - 1f / 3f))
            dOut = maxOf(dOut, kotlin.math.abs(outChroma[c] - 1f / 3f))
        }
        val limit = dIn + CAST_GUARD_MARGIN
        if (dOut <= limit) return
        // 目标色度：往中性方向拉回至偏色度 == limit。
        val k = limit / dOut
        val gains = FloatArray(3) { c ->
            val target = 1f / 3f + (outChroma[c] - 1f / 3f) * k
            (target / outChroma[c]).coerceIn(CAST_GUARD_GAIN_MIN, CAST_GUARD_GAIN_MAX)
        }
        val w = output.width
        val h = output.height
        val pixels = IntArray(w * STRIP_ROWS)
        var y0 = 0
        while (y0 < h) {
            val sh = minOf(STRIP_ROWS, h - y0)
            output.getPixels(pixels, 0, w, 0, y0, w, sh)
            for (i in 0 until w * sh) {
                val p = pixels[i]
                val r = (((p shr 16) and 0xFF) * gains[0] + 0.5f).toInt().coerceIn(0, 255)
                val g = (((p shr 8) and 0xFF) * gains[1] + 0.5f).toInt().coerceIn(0, 255)
                val b = ((p and 0xFF) * gains[2] + 0.5f).toInt().coerceIn(0, 255)
                pixels[i] = (p and -0x1000000) or (r shl 16) or (g shl 8) or b
            }
            output.setPixels(pixels, 0, w, 0, y0, w, sh)
            y0 += sh
        }
        Log.i(TAG, "cast guard: dIn=%.3f dOut=%.3f limit=%.3f gains=[%.3f, %.3f, %.3f]"
            .format(dIn, dOut, limit, gains[0], gains[1], gains[2]))
    }

    /**
     * 原图与模型输出按强度线性混合成一张新图（两图必须同尺寸；
     * intensity 0 = 原图，1 = 模型输出）。分块做，像素数组不超 3MB。
     * [before]/[after] 都不回收。
     */
    fun blendBitmaps(before: Bitmap, after: Bitmap, intensity: Float): Bitmap {
        require(before.width == after.width && before.height == after.height)
        val w = before.width
        val h = before.height
        val t = intensity.coerceIn(0f, 1f)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val aRow = IntArray(w * STRIP_ROWS)
        val bRow = IntArray(w * STRIP_ROWS)
        var y0 = 0
        while (y0 < h) {
            val sh = minOf(STRIP_ROWS, h - y0)
            before.getPixels(aRow, 0, w, 0, y0, w, sh)
            after.getPixels(bRow, 0, w, 0, y0, w, sh)
            for (i in 0 until w * sh) {
                val a = aRow[i]
                val b = bRow[i]
                aRow[i] = (a and -0x1000000) or
                    ((((a shr 16) and 0xFF) + (((b shr 16) and 0xFF) - ((a shr 16) and 0xFF)) * t + 0.5f)
                        .toInt().coerceIn(0, 255) shl 16) or
                    ((((a shr 8) and 0xFF) + (((b shr 8) and 0xFF) - ((a shr 8) and 0xFF)) * t + 0.5f)
                        .toInt().coerceIn(0, 255) shl 8) or
                    (((a and 0xFF) + ((b and 0xFF) - (a and 0xFF)) * t + 0.5f)
                        .toInt().coerceIn(0, 255))
            }
            out.setPixels(aRow, 0, w, 0, y0, w, sh)
            y0 += sh
        }
        return out
    }

    /**
     * 按强度从底片重渲染一张 JPEG（保存用）：
     * 解码底片（长边封顶 [maxDim]）→ 模型修图 → 按强度混合 → 编码 JPEG。
     * 强度 100% 时直接用模型输出，不留原图副本；强度 <100% 时把模型输出
     * 分块混进原图的可变副本里。EXIF 从底片抄回（UserComment 保持底片原样，
     * 不写胶片名）。失败返回 null（调用方 toast，不改照片）。
     */
    fun render(
        context: Context,
        photo: Photo,
        intensity: Float,
        maxDim: Int,
    ): ByteArray? {
        val origPath = photo.origFilePath ?: return null
        val origFile = File(origPath)
        if (!origFile.exists()) return null
        return try {
            val origBytes = origFile.readBytes()
            val srcExif = ExifInterface(ByteArrayInputStream(origBytes))
            val degrees = when (srcExif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
            val bmp = FilmProcessor.rotateIfNeeded(
                FilmProcessor.decodeCapped(origBytes, maxDim), degrees)
            val t = intensity.coerceIn(0f, 1f)
            val result: Bitmap = if (t >= 1f) {
                val enhanced = enhanceBitmap(context, bmp) ?: run {
                    bmp.recycle()
                    return null
                }
                bmp.recycle()
                enhanced
            } else {
                val enhanced = enhanceBitmap(context, bmp) ?: run {
                    bmp.recycle()
                    return null
                }
                // 原图的可变副本里分块混合（bmp 是解码出来的，不可变，先拷一份）。
                val mutable = bmp.copy(Bitmap.Config.ARGB_8888, true) ?: run {
                    bmp.recycle()
                    enhanced.recycle()
                    return null
                }
                bmp.recycle()
                val w = mutable.width
                val h = mutable.height
                val aRow = IntArray(w * STRIP_ROWS)
                val bRow = IntArray(w * STRIP_ROWS)
                var y0 = 0
                while (y0 < h) {
                    val sh = minOf(STRIP_ROWS, h - y0)
                    mutable.getPixels(aRow, 0, w, 0, y0, w, sh)
                    enhanced.getPixels(bRow, 0, w, 0, y0, w, sh)
                    for (i in 0 until w * sh) {
                        val a = aRow[i]
                        val b = bRow[i]
                        aRow[i] = (a and -0x1000000) or
                            ((((a shr 16) and 0xFF) + (((b shr 16) and 0xFF) - ((a shr 16) and 0xFF)) * t + 0.5f)
                                .toInt().coerceIn(0, 255) shl 16) or
                            ((((a shr 8) and 0xFF) + (((b shr 8) and 0xFF) - ((a shr 8) and 0xFF)) * t + 0.5f)
                                .toInt().coerceIn(0, 255) shl 8) or
                            (((a and 0xFF) + ((b and 0xFF) - (a and 0xFF)) * t + 0.5f)
                                .toInt().coerceIn(0, 255))
                    }
                    mutable.setPixels(aRow, 0, w, 0, y0, w, sh)
                    y0 += sh
                }
                enhanced.recycle()
                mutable
            }
            AlbumRefilter.encodeBitmapWithExif(
                context, result, srcExif, AlbumRefilter.JPEG_QUALITY,
                srcExif.getAttribute(ExifInterface.TAG_USER_COMMENT),
            )
        } catch (e: Throwable) {
            Log.w(TAG, "AI LUT render failed for photo ${photo.id}", e)
            null
        }
    }
}
