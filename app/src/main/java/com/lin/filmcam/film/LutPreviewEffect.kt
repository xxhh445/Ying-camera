package com.lin.filmcam.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.camera.view.PreviewView
import kotlin.math.pow

/**
 * GPU LUT 预览（v1.15.0，治本：取景器真正套 LUT，所见即所得）。
 *
 * 背景（2026-11-28，lin 反馈）：预览框看着挺好看，成片却很黄很难看。
 * 原因是取景器只是一层淡淡的色罩（FQS R 还是冷蓝色，方向都反了），
 * 从来没套过真正的 LUT；而成片走完整的 spektrafilm 3D LUT，
 * 中间灰 0.5→0.636、树叶绿大幅偏黄绿。预览和成片是两张皮。
 *
 * 做法：PreviewView 切到 COMPATIBLE 模式（TextureView，是普通 View，
 * RenderEffect 能作用到它身上；SurfaceView 有独立 surface，效果挂不上），
 * 给它挂一个 RenderEffect，里面是一段 AGSL shader：先按用户色温/曝光
 * 增益调色，再用 3D LUT 做三线性插值——和烤片管线（FilmProcessor）
 * 同样的顺序（色温/曝光 → LUT），所以预览和成片的颜色一致。
 *
 * LUT 以 2D 位图形式传给 shader：边长为 size 的 LUT 打包成一张
 * size²×size 的图，像素 (r + g*size, b) = LUT[b][g][r]（33³ → 1089×33，
 * 25³ → 625×25；边长从文件读，不固定为 33）；shader 里对 8 个角点取样再三线性插值。
 * 取样点取在纹素正中心（+0.5），所以无论纹理是 nearest 还是 linear 过滤，
 * 采到的都是准确的格点值（已用 Python 对 fqsr.cube 验证过，
 * 和 CPU 三线性插值的结果最大误差 1.5e-07）。
 *
 * 只在 Android 13+（API 33，RuntimeShader）可用；低版本回落到原来的
 * 色罩近似（applyFilmPreview 里的 filmTint）。参数化档案（无 LUT 的）
 * 也走色罩近似；留下的 21 卷都有 LUT。
 */
object LutPreviewEffect {
    private const val TAG = "LutPreviewEffect"

    /**
     * AGSL：色温/曝光增益 → 3D LUT 三线性插值 → 相机特性（柔光/边缘软）。
     * 柔光/边缘软（2026-12-13 四台相机）：8 点环采样原图平均成模糊色，
     * 同样过一遍 LUT（颜色和成片一致），再按保存管线同一公式叠：
     * 边缘软 = 按半径往模糊色混（GOLD 塑料镜头）；柔光 = 模糊色的
     * 亮部 clip((c-0.55)/0.45) 按强度 SCREEN 叠回。uGlow/uEdgeSoft
     * 为 0 时整段跳过，普通胶片预览不变。模糊半径按预览宽缩放，
     * 是单环近似（成片是真高斯模糊），取景器看个大概、以成片为准。
     */
    private const val SHADER = """
        uniform shader inputShader;
        uniform shader lutShader;
        uniform float lutSize;
        uniform float tempGainR;
        uniform float tempGainB;
        uniform float expGain;
        uniform float2 uSize;
        uniform float uGlow;
        uniform float uEdgeSoft;

        half3 lutSample(float r, float g, float b) {
            float u = (r + g * lutSize) + 0.5;
            float v = b + 0.5;
            return lutShader.eval(float2(u, v)).rgb;
        }

        half3 applyLut(float3 rgbIn) {
            float3 rgb = clamp(rgbIn * float3(tempGainR, 1.0, tempGainB) * expGain, 0.0, 1.0);
            float N = lutSize;
            float3 p = rgb * (N - 1.0);
            float3 p0 = floor(p);
            float3 p1 = min(p0 + 1.0, N - 1.0);
            float3 f = p - p0;
            half3 c000 = lutSample(p0.r, p0.g, p0.b);
            half3 c100 = lutSample(p1.r, p0.g, p0.b);
            half3 c010 = lutSample(p0.r, p1.g, p0.b);
            half3 c110 = lutSample(p1.r, p1.g, p0.b);
            half3 c001 = lutSample(p0.r, p0.g, p1.b);
            half3 c101 = lutSample(p1.r, p0.g, p1.b);
            half3 c011 = lutSample(p0.r, p1.g, p1.b);
            half3 c111 = lutSample(p1.r, p1.g, p1.b);
            half3 c00 = mix(c000, c100, f.r);
            half3 c10 = mix(c010, c110, f.r);
            half3 c01 = mix(c001, c101, f.r);
            half3 c11 = mix(c011, c111, f.r);
            half3 c0 = mix(c00, c10, f.g);
            half3 c1 = mix(c01, c11, f.g);
            return mix(c0, c1, f.b);
        }

        half4 main(float2 fragCoord) {
            half4 c = inputShader.eval(fragCoord);
            half3 out_ = applyLut(c.rgb);
            if (uGlow > 0.0 || uEdgeSoft > 0.0) {
                float r = max(uSize.x, uSize.y) * 0.006;
                float3 blur = float3(0.0);
                blur += inputShader.eval(fragCoord + float2(r, 0.0)).rgb;
                blur += inputShader.eval(fragCoord + float2(-r, 0.0)).rgb;
                blur += inputShader.eval(fragCoord + float2(0.0, r)).rgb;
                blur += inputShader.eval(fragCoord + float2(0.0, -r)).rgb;
                blur += inputShader.eval(fragCoord + float2(0.7071 * r, 0.7071 * r)).rgb;
                blur += inputShader.eval(fragCoord + float2(-0.7071 * r, 0.7071 * r)).rgb;
                blur += inputShader.eval(fragCoord + float2(0.7071 * r, -0.7071 * r)).rgb;
                blur += inputShader.eval(fragCoord + float2(-0.7071 * r, -0.7071 * r)).rgb;
                half3 lutBlur = applyLut(blur * 0.125);
                if (uEdgeSoft > 0.0) {
                    float2 d = (fragCoord - uSize * 0.5) / (uSize * 0.5);
                    float rr = clamp(dot(d, d) * 0.5, 0.0, 1.0);
                    float k = smoothstep(0.15, 0.85, rr) * uEdgeSoft;
                    out_ = mix(out_, lutBlur, k);
                }
                if (uGlow > 0.0) {
                    half3 bright = clamp((lutBlur - 0.55) / 0.45, 0.0, 1.0);
                    out_ = 1.0 - (1.0 - out_) * (1.0 - bright * uGlow);
                }
            }
            return half4(out_, c.a);
        }
    """

    /** 打包好的 LUT 位图缓存（按 asset 路径），避免每次切相机都重算。 */
    private val lutBitmapCache = mutableMapOf<String, Bitmap>()

    /** 是否可用（Android 13+ 才有 RuntimeShader）。 */
    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * 把 .cube 的 3D LUT 打包成一张 2D 位图：宽 = size²，高 = size，
     * 像素 (r + g*size, b) = LUT[b][g][r]。
     */
    private fun packLutToBitmap(lut: CubeLut): Bitmap {
        val n = lut.size
        val w = n * n
        val h = n
        val pixels = IntArray(w * h)
        val data = lut.data
        for (b in 0 until n) {
            for (g in 0 until n) {
                for (r in 0 until n) {
                    val idx = ((b * n + g) * n + r) * 3
                    val rr = (data[idx].coerceIn(0f, 1f) * 255f).toInt()
                    val gg = (data[idx + 1].coerceIn(0f, 1f) * 255f).toInt()
                    val bb = (data[idx + 2].coerceIn(0f, 1f) * 255f).toInt()
                    pixels[b * w + (r + g * n)] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                }
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }

    /** 读 assets 里的 .cube 并打包成位图（带缓存）；失败返回 null。 */
    private fun loadLutBitmap(context: Context, assetPath: String): Bitmap? {
        lutBitmapCache[assetPath]?.let { return it }
        return try {
            val text = context.assets.open(assetPath).bufferedReader().readText()
            val lut = CubeLut.parse(text)
            val bmp = packLutToBitmap(lut)
            lutBitmapCache[assetPath] = bmp
            bmp
        } catch (e: Exception) {
            Log.w(TAG, "LUT 打包失败 ($assetPath)，预览回落色罩", e)
            null
        }
    }

    /**
     * 造一个 LUT 预览效果（不挂到 View 上）。返回 null = 没 LUT / 加载失败 /
     * 挂载失败，调用方用色罩近似。v1.32.0 叠加模式要把 LUT 效果和调色盘
     * 效果链起来（RenderEffect.createChainEffect），所以把「造效果」
     * 从「挂效果」里拆出来。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun buildEffect(
        context: Context,
        lutAsset: String?,
        tempKelvin: Int?,
        exposureEv: Float,
        // 2026-12-13 相机特性预览：柔光/边缘软强度 + 预览尺寸（算半径/半径归一）。
        glowStrength: Float = 0f,
        edgeSoft: Float = 0f,
        previewWidth: Int = 0,
        previewHeight: Int = 0,
    ): RenderEffect? {
        if (lutAsset == null) return null
        val lutBitmap = loadLutBitmap(context, lutAsset) ?: return null
        // 打包图的高度就是 LUT 边长（从文件读：25³ 的 LUT 高 25，33³ 的高 33）
        val lutSize = lutBitmap.height.toFloat()
        // 用户色温增益（和烤片管线同一组参数）：kelvinMatrix 的对角线
        // （ColorMatrix 的 20 个值是行优先的 4×5 矩阵；kelvinMatrix 是对角阵，
        // R 增益在 [0]，B 增益在 [12]，G 恒为 1）
        val (tempGainR, tempGainB) = if (tempKelvin == null) {
            1f to 1f
        } else {
            val values = ColorTemperature.kelvinMatrix(tempKelvin).array
            values[0] to values[12]
        }
        val expGain =
            2f.pow(exposureEv.coerceIn(ColorTemperature.MIN_EV, ColorTemperature.MAX_EV))
        return try {
            val shader = RuntimeShader(SHADER)
            shader.setFloatUniform("lutSize", lutSize)
            shader.setFloatUniform("tempGainR", tempGainR)
            shader.setFloatUniform("tempGainB", tempGainB)
            shader.setFloatUniform("expGain", expGain)
            shader.setFloatUniform(
                "uSize",
                previewWidth.coerceAtLeast(1).toFloat(),
                previewHeight.coerceAtLeast(1).toFloat(),
            )
            shader.setFloatUniform("uGlow", glowStrength)
            shader.setFloatUniform("uEdgeSoft", edgeSoft)
            shader.setInputShader(
                "lutShader",
                BitmapShader(
                    lutBitmap,
                    Shader.TileMode.CLAMP,
                    Shader.TileMode.CLAMP,
                ),
            )
            RenderEffect.createRuntimeShaderEffect(shader, "inputShader")
        } catch (e: Exception) {
            Log.w(TAG, "LUT 预览效果挂载失败，回落色罩", e)
            null
        }
    }

    /**
     * 给 PreviewView 挂上 LUT 预览效果。
     * @param lutAsset 当前档案的 LUT（null = 参数化档案，不挂效果，返回 false）
     * @param tempKelvin 用户色温（null = 自动，不加色温偏移）
     * @param exposureEv 用户曝光（EV）
     * @return true = 效果已挂上；false = 没挂（低版本 / 无 LUT / 加载失败），
     *         调用方用色罩近似。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun applyTo(
        context: Context,
        previewView: PreviewView,
        lutAsset: String?,
        tempKelvin: Int?,
        exposureEv: Float,
        glowStrength: Float = 0f,
        edgeSoft: Float = 0f,
    ): Boolean {
        val effect = buildEffect(
            context, lutAsset, tempKelvin, exposureEv,
            glowStrength, edgeSoft, previewView.width, previewView.height,
        )
        if (effect == null) {
            previewView.setRenderEffect(null)
            return false
        }
        previewView.setRenderEffect(effect)
        return true
    }

    /** 摘掉 LUT 预览效果（切到参数化档案 / 低版本时调用）。 */
    fun clear(previewView: PreviewView) {
        previewView.setRenderEffect(null)
    }
}
