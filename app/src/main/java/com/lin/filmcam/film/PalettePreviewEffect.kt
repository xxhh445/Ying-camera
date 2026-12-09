package com.lin.filmcam.film

import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.camera.view.PreviewView

/**
 * 调色盘预览（v1.20.0）：原画模式下，取景器实时套调色盘的效果，
 * 和成片用同一个 ColorMatrix（Palette.colorMatrix），所见即所得。
 *
 * 用 RenderEffect.createColorFilterEffect（API 31+）直接挂 ColorMatrix，
 * 不用写 AGSL。PreviewView 在 API 33+ 是 COMPATIBLE/TextureView 模式，
 * RenderEffect 能作用到它身上；API 31/32 的 PreviewView 是 SurfaceView
 * 时效果可能挂不上（回落：预览不变，成片仍有盘的效果）。
 *
 * 原画模式才用；相机模式有 LUT shader（LutPreviewEffect），不上盘。
 */
object PalettePreviewEffect {

    /**
     * 造一个调色盘效果（不挂到 View 上）。盘不起作用（色调色彩暖度都为 0
     * 或强度 0）时返回 null。v1.32.0 叠加模式要把盘的效果链在 LUT 效果
     * 之后（RenderEffect.createChainEffect），所以把「造效果」从
     * 「挂效果」里拆出来。
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun buildEffect(
        tone: Float,
        color: Float,
        intensity: Float,
        warmth: Float = 0f,
    ): RenderEffect? {
        if (!Palette.isActive(tone, color, intensity, warmth)) return null
        val matrix = Palette.colorMatrix(tone, color, intensity, warmth)
        return RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix))
    }

    /**
     * 给取景器挂调色盘效果。盘不起作用（色调色彩暖度都为 0 或强度 0）时
     * 清掉效果，返回 false；挂上了返回 true。
     */
    @RequiresApi(Build.VERSION_CODES.S)
    fun applyTo(
        previewView: PreviewView,
        tone: Float,
        color: Float,
        intensity: Float,
        warmth: Float = 0f,
    ): Boolean {
        val effect = buildEffect(tone, color, intensity, warmth)
        if (effect == null) {
            clear(previewView)
            return false
        }
        previewView.setRenderEffect(effect)
        return true
    }

    /** 清掉取景器上的调色盘效果。 */
    fun clear(previewView: PreviewView) {
        previewView.setRenderEffect(null)
    }
}
