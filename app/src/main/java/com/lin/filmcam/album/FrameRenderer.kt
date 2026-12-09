package com.lin.filmcam.album

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * v1.38.0 相册 v2：相框绘制。
 *
 * 相框只记在配方里（editRecipe 的 frameId），不改文件：
 * 详情页看图时现画、导出时烤进导出的 JPEG 里、网格缩略图不带框。
 * 输入一张位图，返回一张带框的新位图（原图不动，调用方负责回收）。
 * frameId = "none" 时原样返回输入（不复制）。
 */
object FrameRenderer {

    const val NONE = "none"
    const val WHITE = "white"
    const val POLAROID = "polaroid"
    const val SPROCKET = "sprocket"

    /** 四个选项，按面板里的顺序。 */
    val ALL = listOf(NONE, WHITE, POLAROID, SPROCKET)

    fun isNone(frameId: String?): Boolean =
        frameId.isNullOrBlank() || frameId == NONE

    /** 给位图加框。frameId 不是四个之一时原样返回。 */
    fun apply(src: Bitmap, frameId: String?): Bitmap {
        if (isNone(frameId)) return src
        return when (frameId) {
            WHITE -> applyWhiteBorder(src)
            POLAROID -> applyPolaroid(src)
            SPROCKET -> applySprocket(src)
            else -> src
        }
    }

    /**
     * 白边：四周均匀白边，宽度 = 短边的 3%。
     * 白色 #FFFFFF。
     */
    private fun applyWhiteBorder(src: Bitmap): Bitmap {
        val b = (minOf(src.width, src.height) * 0.03f).roundToInt().coerceAtLeast(2)
        val out = Bitmap.createBitmap(
            src.width + 2 * b, src.height + 2 * b, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(src, b.toFloat(), b.toFloat(), null)
        }
        return out
    }

    /**
     * 拍立得：米白边，左右和上边 = 短边的 3%，下边加厚到短边的 12%
     *（留白写字的地方）。米白 #FAFAF5。
     */
    private fun applyPolaroid(src: Bitmap): Bitmap {
        val shortSide = minOf(src.width, src.height)
        val side = (shortSide * 0.03f).roundToInt().coerceAtLeast(2)
        val bottom = (shortSide * 0.12f).roundToInt().coerceAtLeast(side)
        val out = Bitmap.createBitmap(
            src.width + 2 * side, src.height + side + bottom, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(0xFFFAFAF5.toInt())
            drawBitmap(src, side.toFloat(), side.toFloat(), null)
        }
        return out
    }

    /**
     * 胶片齿孔：上下各一条黑条（各占高 8%），每条里一排圆角小孔（浅灰）。
     * 孔高 = 条高的一半，孔宽 = 孔高的 1.6 倍，孔距 = 一个孔宽，整排居中。
     */
    private fun applySprocket(src: Bitmap): Bitmap {
        val barH = (src.height * 0.08f).roundToInt().coerceAtLeast(8)
        val out = Bitmap.createBitmap(
            src.width, src.height + 2 * barH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(src, 0f, barH.toFloat(), null)
        val holeH = barH * 0.5f
        val holeW = holeH * 1.6f
        val gap = holeW
        val count = ((src.width + gap) / (holeW + gap)).toInt().coerceAtLeast(1)
        val totalW = count * holeW + (count - 1) * gap
        var x = (src.width - totalW) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFC9C9C9.toInt()
        }
        val radius = holeH / 2f
        for (i in 0 until count) {
            val topRect = RectF(x, (barH - holeH) / 2f, x + holeW, (barH + holeH) / 2f)
            canvas.drawRoundRect(topRect, radius, radius, paint)
            val bottomRect = RectF(
                x, barH + src.height + (barH - holeH) / 2f,
                x + holeW, barH + src.height + (barH + holeH) / 2f)
            canvas.drawRoundRect(bottomRect, radius, radius, paint)
            x += holeW + gap
        }
        return out
    }
}
