package com.lin.filmcam.album

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.lin.filmcam.film.FilmLooks
import java.util.Locale
import kotlin.math.roundToInt

/**
 * v1.38.0 相册 v2：相框绘制。
 *
 * 相框只记在配方里（editRecipe 的 frameId），不改文件：
 * 详情页看图时现画、导出时烤进导出的 JPEG 里、网格缩略图不带框。
 * 输入一张位图，返回一张带框的新位图（原图不动，调用方负责回收）。
 *
 * 2026-12-11：旧的四个相框（无/白边/拍立得/胶片齿孔）全部删除，只剩
 * 一个胶片条相框（FILMSTRIP），从 lin 发的截图里提取：上下黑条 + 各 8 个
 * 白色圆角齿孔，下条印当前胶片名。几何尺寸实测截图后按比例换算
 * （见 ~/workspace/frame-filmstrip/render_filmstrip.py，数学一致）。
 * 同日 21:33 lin 定：补回“无”选项，套上框后能取消。
 * 同日 23:07 lin 定：从 12 个候选里挑 15 号“底部题字”加进来
 * （白边 + 底部加高印胶片名，见
 * ~/workspace/frame_options/render_previews_2.py 里 15 号那段，数学一致）。
 *
 * NONE 既是选择器里的“无”选项，也是内部“没有相框”的哨兵：配方缺失/
 * 损坏、老配方里的 none/white/sprocket、以及 frameId 不是
 * 已实现的相框的，一律按无框处理（isNone），不崩、不画框。
 * 2026-12-13 新增 POLAROID/PEELAPART 两框（SX70/BIGSHOT 默认框）；
 * 更老配方里的 "polaroid"（旧拍立得框，2026-12-11 曾删）会按新
 * 宝丽来框渲染，等于恢复它原来的样子。
 */
object FrameRenderer {

    /** 没有相框：选择器里的“无”选项，同时是内部兜底哨兵。 */
    const val NONE = "none"

    /** 胶片条相框。 */
    const val FILMSTRIP = "filmstrip"

    /** 底部题字相框：白边，底部加高，居中印当前胶片名。 */
    const val CAPTION = "caption"

    /** 宝丽来相框（2026-12-13，SX70 默认）：三边窄 + 底边宽的白边相纸。 */
    const val POLAROID = "polaroid"

    /** 撕拉片相框（2026-12-13，BIGSHOT 默认）：四边等宽白边相纸。 */
    const val PEELAPART = "peelapart"

    /** 选择器里的选项，按面板里的顺序。 */
    val ALL = listOf(NONE, FILMSTRIP, CAPTION, POLAROID, PEELAPART)

    /** 没胶片时（原画模式照片）下条印的兜底文字，即截图里那行字。 */
    const val FALLBACK_EDGE_TEXT = "EASTMAN 5203 50D"

    fun isNone(frameId: String?): Boolean =
        frameId.isNullOrBlank() || frameId !in ALL || frameId == NONE

    /**
     * 胶片名 → 下条要印的文字：胶片的 displayName 转大写
     * （如 "Portra 400" → "PORTRA 400"）。
     * cameraId 不是 21 卷之一（原画照片的 "original"、老数据）时，
     * 兜底印 [FALLBACK_EDGE_TEXT]。注意不用 FilmLooks.byId：它对未知 id
     * 会回落到 PORTRA400，那会给原画照片错印上 PORTRA 400。
     */
    fun edgeTextFor(cameraId: String?): String {
        val name = cameraId?.let { id ->
            FilmLooks.ALL.firstOrNull { it.id == id }?.displayName
        }
        return name?.uppercase(Locale.ROOT) ?: FALLBACK_EDGE_TEXT
    }

    /**
     * 给位图加框。frameId 不是已实现的相框时原样返回（不复制）。
     * [edgeText] 是要印的文字（胶片名大写），不传时用兜底文字。
     */
    fun apply(src: Bitmap, frameId: String?, edgeText: String? = null): Bitmap {
        if (isNone(frameId)) return src
        val text = edgeText ?: FALLBACK_EDGE_TEXT
        return when (frameId) {
            FILMSTRIP -> applyFilmstrip(src, text)
            CAPTION -> applyCaption(src, text)
            POLAROID -> applyPaperFrame(src, sideFrac = 0.045f, bottomFrac = 0.17f, color = 0xFFFBFAF6.toInt())
            PEELAPART -> applyPaperFrame(src, sideFrac = 0.04f, bottomFrac = 0.04f, color = 0xFFF7F5EF.toInt())
            else -> src
        }
    }

    /**
     * 白边相纸框（宝丽来/撕拉片共用）：左右和顶部 = 短边的 [sideFrac]，
     * 底部 = 短边的 [bottomFrac]（宝丽来底边宽、撕拉片四边等宽），
     * 相纸色 [color]（params.json：宝丽来 #FBFAF6、撕拉片 #F7F5EF）。
     * 不印字——真宝丽来/撕拉片的白边就是留白给人写字的。
     * 离线对照图里边宽按画布宽/高算，这里统一按短边算，竖图横图
     * 边宽观感一致（和底部题字框同一口径）。
     */
    private fun applyPaperFrame(src: Bitmap, sideFrac: Float, bottomFrac: Float, color: Int): Bitmap {
        val short = minOf(src.width, src.height)
        val side = (short * sideFrac).roundToInt().coerceAtLeast(1)
        val bot = (short * bottomFrac).roundToInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(src.width + 2 * side, src.height + side + bot, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(color)
        canvas.drawBitmap(src, side.toFloat(), side.toFloat(), null)
        return out
    }

    /**
     * 底部题字：白边（左右和顶部 = 短边的 4%，底部 = 短边的 14%），
     * 底部居中印一行小字（当前胶片名大写，深灰 #3C3C3C，等宽粗体，
     * 字号 = 短边的 2.2%，文字顶部落在底部区域约 35% 高处；名字超长时
     * 自动缩小字号，不溢出）。几何照搬
     * ~/workspace/frame_options/render_previews_2.py 里 15 号那段。
     */
    private fun applyCaption(src: Bitmap, edgeText: String): Bitmap {
        val photoW = src.width
        val photoH = src.height
        val short = minOf(photoW, photoH)
        val side = (short * 0.04f).roundToInt()
        val top = side
        val bot = (short * 0.14f).roundToInt()
        val outW = photoW + 2 * side
        val outH = photoH + top + bot
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, side.toFloat(), top.toFloat(), null)

        // 文字：深灰等宽粗体，居中；字号先按短边 2.2% 起步，超长逐步缩小。
        val maxTextW = outW * 0.92f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(60, 60, 60)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        var textSize = short * 0.022f
        textPaint.textSize = textSize
        while (textPaint.measureText(edgeText) > maxTextW && textSize > short * 0.012f) {
            textSize *= 0.9f
            textPaint.textSize = textSize
        }
        // 预览里文字顶部落在底部区域 35% 高处；Canvas 要的是基线，
        // 用 fontMetrics 把“顶部”换算成基线。
        val fm = textPaint.fontMetrics
        val textTop = top + photoH + bot * 0.35f
        val baseline = textTop - fm.ascent
        val textX = (outW - textPaint.measureText(edgeText)) / 2f
        canvas.drawText(edgeText, textX, baseline, textPaint)
        return out
    }

    /**
     * 胶片条：上下各一条黑条（条高 = 照片高的 19%），照片宽 = 整个相框宽
     * 的 95.2%（左右居中）；每条里 8 个白色圆角齿孔（孔宽 = 相框宽的 5%，
     * 孔高 = 条高的 57%，间距 12.5%，第一个孔 x 在 3.8% 处；上条孔垂直居中，
     * 下条孔贴条顶）；下条齿孔下方居中印胶片名（等宽粗体、白字、带字间距，
     * 名字超长时自动缩小字号），左下角一个小横杠“—”。
     */
    private fun applyFilmstrip(src: Bitmap, edgeText: String): Bitmap {
        val photoW = src.width
        val photoH = src.height
        val outW = (photoW / 0.952f).roundToInt()
        val marginX = (outW - photoW) / 2
        val barH = (photoH * 0.19f).roundToInt().coerceAtLeast(8)
        val out = Bitmap.createBitmap(outW, photoH + 2 * barH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(src, marginX.toFloat(), barH.toFloat(), null)

        // 齿孔：8 个一排，白色圆角矩形。
        val holeW = outW * 0.05f
        val holeH = barH * 0.57f
        val pitch = outW * 0.125f
        val firstX = outW * 0.038f
        val radius = minOf(holeW, holeH) * 0.18f
        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val topHoleY = (barH - holeH) / 2f
        val bottomHoleY = barH + photoH + barH * 0.06f
        for (i in 0 until 8) {
            val x = firstX + i * pitch
            canvas.drawRoundRect(RectF(x, topHoleY, x + holeW, topHoleY + holeH),
                radius, radius, holePaint)
            canvas.drawRoundRect(RectF(x, bottomHoleY, x + holeW, bottomHoleY + holeH),
                radius, radius, holePaint)
        }

        // 下条文字：等宽粗体，白字，字间距 0.12em；先按 2.8% 宽起步，
        // 名字太长（KODACHROME 64 / EKTACHROME 100 约 14 字符）就逐步缩小，
        // 直到塞进 92% 宽，不溢出、不压齿孔。
        val maxTextW = outW * 0.92f
        val bottomMargin = (barH * 0.06f).coerceAtLeast(4f)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.12f
        }
        var textSize = outW * 0.028f
        textPaint.textSize = textSize
        while (textPaint.measureText(edgeText) > maxTextW && textSize > outW * 0.012f) {
            textSize *= 0.9f
            textPaint.textSize = textSize
        }
        val fm = textPaint.fontMetrics
        val baseline = out.height - bottomMargin - fm.descent
        val textX = (outW - textPaint.measureText(edgeText)) / 2f
        canvas.drawText(edgeText, textX, baseline, textPaint)

        // 左下角小横杠：和文字同一基线，对齐第一个齿孔中心。
        val dash = "\u2014"
        val dashX = firstX + holeW / 2f - textPaint.measureText(dash) / 2f
        canvas.drawText(dash, dashX, baseline, textPaint)
        return out
    }
}
