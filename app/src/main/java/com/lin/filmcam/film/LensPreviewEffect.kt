package com.lin.filmcam.film

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * 镜头滤镜 GPU 预览（2026-12-11）：取景器实时看镜头效果。
 *
 * 做法：一段 AGSL shader，挂在 PreviewView 上（和 LutPreviewEffect
 * 同一套 RenderEffect 机制；PreviewView 是 COMPATIBLE/TextureView，
 * 效果挂得上）。输入是调色盘/LUT 处理后的画面（链在它们之后），
 * 输出 = 同一画面 + 镜头效果，所见即所得。
 *
 * 扩散 shader（黑柔/白柔）：单 pass，33 次采样——中心 + 3 个环（每环
 * 8 点，半径 = 三档 σ，按取景宽缩放）。每点算高光能量
 * E = RGB * smoothstep(threshold, threshold+knee, Y)（和 PhotonCamera
 * 的 EXTRACT 一样的遮罩思路，但阈值带软拐点、能量保留光的颜色）；
 * 三环按权重合成多尺度 bloom；Screen 叠回 + 影调 LUT + 降饱和/
 * 暖晕/微柔化/均匀雾 veil。顺序和 CPU 的 LensProcessor 完全一致，
 * 预览和成片才能对得上。
 * 峰值归一化：CPU 用帧内最大值真归一化；shader 算不出帧内最大值，
 * 改用固定增益 uPeakGain = 2.0 近似（典型场景下真归一化因子约
 * 1.25–10 倍，取中间值）。预览的光晕强度和成片可能差一点，以成片
 * （CPU）为准；取景器只负责看个大概。
 *
 * 星光 shader：同一套思路的 GPU 版——沿横/竖两个方向采样高光能量，
 * 每点乘 exp(−d/λ) 后取 max（指数衰减 max 扩散的 shader 近似），
 * 横竖取 max 后 Screen 叠回。背景估计用 0.15λ 环的平均能量（高通
 * 近似：大面积亮部内部减完接近 0，不出星芒；孤立亮点不受影响）。
 * 只在 Android 13+（RuntimeShader）可用；低版本预览看不到镜头，
 * 成片仍走 CPU 全分辨率照常出效果（和 LUT 预览一样的回落口径）。
 */
object LensPreviewEffect {

    private const val TAG = "LensPreviewEffect"

    /** 档位 σ 的基准图宽（§06 参数表按约 4000px 宽的图给）。 */
    private const val REFERENCE_WIDTH = 4000f

    /** 峰值归一化的固定近似增益（shader 算不出帧内最大值；CPU 用真归一化）。 */
    private const val PEAK_GAIN = 2.0f

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private const val DIFFUSION_SHADER = """
        uniform shader inputShader;
        uniform float2 uSize;
        uniform float uThreshold;
        uniform float uKnee;
        uniform float uStrength;
        uniform float uRadius1;
        uniform float uRadius2;
        uniform float uRadius3;
        uniform float uWeight1;
        uniform float uWeight2;
        uniform float uWeight3;
        uniform float uWarmth;
        uniform float uVeil;
        uniform float uSaturation;
        uniform float uMicroSoften;
        uniform float uPeakGain;
        uniform float uSourceDim;
        uniform float uTone0;
        uniform float uTone1;
        uniform float uTone2;
        uniform float uTone3;
        uniform float uTone4;
        uniform float uTone5;

        // 采样一点：返回 rgb = 原色，a = 高光遮罩（软拐点）。
        half4 sampleAt(float2 p) {
            float2 q = clamp(p, float2(0.5), uSize - 0.5);
            half4 c = inputShader.eval(q);
            float y = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
            float m = smoothstep(uThreshold, uThreshold + uKnee, y);
            return half4(c.rgb, m);
        }

        // 一环 8 点的高光能量和（中心不对称，调用方另算）。
        half3 energyRing(float2 c, float r) {
            half3 s = half3(0.0);
            half4 t;
            t = sampleAt(c + float2(r, 0.0)); s += t.rgb * t.a;
            t = sampleAt(c + float2(0.7071 * r, 0.7071 * r)); s += t.rgb * t.a;
            t = sampleAt(c + float2(0.0, r)); s += t.rgb * t.a;
            t = sampleAt(c + float2(-0.7071 * r, 0.7071 * r)); s += t.rgb * t.a;
            t = sampleAt(c + float2(-r, 0.0)); s += t.rgb * t.a;
            t = sampleAt(c + float2(-0.7071 * r, -0.7071 * r)); s += t.rgb * t.a;
            t = sampleAt(c + float2(0.0, -r)); s += t.rgb * t.a;
            t = sampleAt(c + float2(0.7071 * r, -0.7071 * r)); s += t.rgb * t.a;
            return s;
        }

        // 一环 8 点的原色和（微柔化用：中间调的小半径模糊）。
        half3 colorRing(float2 c, float r) {
            half3 s = half3(0.0);
            s += sampleAt(c + float2(r, 0.0)).rgb;
            s += sampleAt(c + float2(0.7071 * r, 0.7071 * r)).rgb;
            s += sampleAt(c + float2(0.0, r)).rgb;
            s += sampleAt(c + float2(-0.7071 * r, 0.7071 * r)).rgb;
            s += sampleAt(c + float2(-r, 0.0)).rgb;
            s += sampleAt(c + float2(-0.7071 * r, -0.7071 * r)).rgb;
            s += sampleAt(c + float2(0.0, -r)).rgb;
            s += sampleAt(c + float2(0.7071 * r, -0.7071 * r)).rgb;
            return s;
        }

        // 影调 LUT：节点 Y = [0, 0.02, 0.10, 0.30, 0.60, 1.0]，线性插值。
        float toneLift(float y) {
            if (y <= 0.02) return mix(uTone0, uTone1, y / 0.02);
            if (y <= 0.10) return mix(uTone1, uTone2, (y - 0.02) / 0.08);
            if (y <= 0.30) return mix(uTone2, uTone3, (y - 0.10) / 0.20);
            if (y <= 0.60) return mix(uTone3, uTone4, (y - 0.30) / 0.30);
            return mix(uTone4, uTone5, (y - 0.60) / 0.40);
        }

        half4 main(float2 fragCoord) {
            half4 base4 = inputShader.eval(fragCoord);
            half3 base = base4.rgb;
            float yBase = dot(base, half3(0.2126, 0.7152, 0.0722));
            // 微柔化：紧尺度模糊混入中间调（皮肤），高光和暗部不动。
            half3 blurBase = (base + colorRing(fragCoord, uRadius1)) / 9.0;
            float mid = smoothstep(0.15, 0.35, yBase) * (1.0 - smoothstep(0.65, 0.85, yBase));
            half3 outColor = mix(base, blurBase, uMicroSoften * mid);
            // 影调 LUT：暗部微抬、高光微压（三通道同加，不偏色）。
            outColor += toneLift(yBase);
            // 光源压暗：亮像素本身被散射掉一部分光。
            outColor *= 1.0 - uSourceDim * smoothstep(uThreshold, 1.0, yBase);
            // 多尺度 bloom：紧环含中心点（9 点平均），中/宽环各 8 点平均。
            half4 c0 = sampleAt(fragCoord);
            half3 e0 = c0.rgb * c0.a;
            half3 s1 = (e0 + energyRing(fragCoord, uRadius1)) / 9.0;
            half3 s2 = energyRing(fragCoord, uRadius2) / 8.0;
            half3 s3 = energyRing(fragCoord, uRadius3) / 8.0;
            half3 bloom = uWeight1 * s1 + uWeight2 * s2 + uWeight3 * s3;
            bloom.r *= uWarmth;
            // Screen 叠回（只提亮，永不压暗暗部）；峰值增益近似 CPU 的归一化。
            outColor = 1.0 - (1.0 - outColor) * (1.0 - bloom * uPeakGain * uStrength);
            // 均匀雾 veil（白柔用；黑柔为 0）。
            outColor += uVeil * (1.0 - outColor);
            // 降饱和。
            float y = dot(outColor, half3(0.2126, 0.7152, 0.0722));
            outColor = mix(half3(y), outColor, uSaturation);
            return half4(clamp(outColor, 0.0, 1.0), base4.a);
        }
    """

    private const val STARBURST_SHADER = """
        uniform shader inputShader;
        uniform float2 uSize;
        uniform float uThreshold;
        uniform float uKnee;
        uniform float uStrength;
        uniform float uLambda;

        // 采样一点的高光能量 E = RGB * smoothstep(threshold, threshold+knee, Y)。
        half3 energyAt(float2 p) {
            float2 q = clamp(p, float2(0.5), uSize - 0.5);
            half4 c = inputShader.eval(q);
            float y = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
            float m = smoothstep(uThreshold, uThreshold + uKnee, y);
            return c.rgb * m;
        }

        half4 main(float2 fragCoord) {
            half4 base4 = inputShader.eval(fragCoord);
            half3 base = base4.rgb;
            float lam = max(uLambda, 1.0);
            // 背景估计：0.15λ 环的平均能量（高通近似）。
            half3 bg = (energyAt(fragCoord + float2(0.15 * lam, 0.0))
                + energyAt(fragCoord - float2(0.15 * lam, 0.0))
                + energyAt(fragCoord + float2(0.0, 0.15 * lam))
                + energyAt(fragCoord - float2(0.0, 0.15 * lam))) / 4.0;
            // 沿横/竖采样，指数衰减后取 max（6 档距离，0.03λ–2λ）。
            half3 streakH = max(half3(0.0), energyAt(fragCoord) - bg);
            half3 streakV = streakH;
            float fr[6] = float[6](0.03, 0.08, 0.18, 0.4, 0.9, 2.0);
            for (int i = 0; i < 6; i++) {
                float d = fr[i] * lam;
                float w = exp(-fr[i]);
                streakH = max(streakH, max(
                    max(half3(0.0), energyAt(fragCoord + float2(d, 0.0)) - bg),
                    max(half3(0.0), energyAt(fragCoord - float2(d, 0.0)) - bg)) * w);
                streakV = max(streakV, max(
                    max(half3(0.0), energyAt(fragCoord + float2(0.0, d)) - bg),
                    max(half3(0.0), energyAt(fragCoord - float2(0.0, d)) - bg)) * w);
            }
            half3 streak = max(streakH, streakV);
            half3 outColor = 1.0 - (1.0 - base) * (1.0 - streak * uStrength);
            return half4(clamp(outColor, 0.0, 1.0), base4.a);
        }
    """

    /**
     * 造一个镜头预览效果（不挂到 View 上）。selection 为 null（关）或
     * 不支持时返回 null。viewWidthPx/viewHeightPx 是取景框像素尺寸
     * （还没量好时传 0，内部按 1080 宽估）。
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun buildEffect(
        selection: LensSelection?,
        viewWidthPx: Int,
        viewHeightPx: Int,
    ): RenderEffect? {
        val params = selection?.params ?: return null
        val w = if (viewWidthPx > 0) viewWidthPx.toFloat() else 1080f
        val h = if (viewHeightPx > 0) viewHeightPx.toFloat() else w * 16f / 9f
        val scale = w / REFERENCE_WIDTH
        return try {
            if (selection.def.kind == LensKind.STARBURST) {
                val sp = params as StarburstParams
                val shader = RuntimeShader(STARBURST_SHADER)
                shader.setFloatUniform("uSize", w, h)
                shader.setFloatUniform("uThreshold", sp.threshold)
                shader.setFloatUniform("uKnee", sp.knee)
                shader.setFloatUniform("uStrength", sp.strength)
                shader.setFloatUniform("uLambda", (sp.streakLength * scale).coerceAtLeast(1f))
                return RenderEffect.createRuntimeShaderEffect(shader, "inputShader")
            }
            val dp = params as DiffusionParams
            val shader = RuntimeShader(DIFFUSION_SHADER)
            shader.setFloatUniform("uSize", w, h)
            shader.setFloatUniform("uThreshold", dp.threshold)
            shader.setFloatUniform("uKnee", dp.knee)
            shader.setFloatUniform("uStrength", dp.strength)
            shader.setFloatUniform("uRadius1", (dp.sigma1 * scale).coerceAtLeast(1f))
            shader.setFloatUniform("uRadius2", (dp.sigma2 * scale).coerceAtLeast(1f))
            shader.setFloatUniform("uRadius3", (dp.sigma3 * scale).coerceAtLeast(1f))
            shader.setFloatUniform("uWeight1", dp.weight1)
            shader.setFloatUniform("uWeight2", dp.weight2)
            shader.setFloatUniform("uWeight3", dp.weight3)
            shader.setFloatUniform("uWarmth", dp.warmth)
            shader.setFloatUniform("uVeil", dp.veil)
            shader.setFloatUniform("uSaturation", dp.saturation)
            shader.setFloatUniform("uMicroSoften", dp.microSoften)
            shader.setFloatUniform("uPeakGain", PEAK_GAIN)
            shader.setFloatUniform("uSourceDim", dp.sourceDim)
            val tone = dp.toneLift
            shader.setFloatUniform("uTone0", tone[0])
            shader.setFloatUniform("uTone1", tone[1])
            shader.setFloatUniform("uTone2", tone[2])
            shader.setFloatUniform("uTone3", tone[3])
            shader.setFloatUniform("uTone4", tone[4])
            shader.setFloatUniform("uTone5", tone[5])
            RenderEffect.createRuntimeShaderEffect(shader, "inputShader")
        } catch (e: Exception) {
            Log.w(TAG, "镜头预览效果挂载失败", e)
            null
        }
    }
}
