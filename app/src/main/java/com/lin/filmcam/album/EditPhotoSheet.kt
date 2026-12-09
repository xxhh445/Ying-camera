package com.lin.filmcam.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.grapheneos.camera.R
import app.grapheneos.camera.databinding.AlbumEditSheetBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.lin.filmcam.film.FilmLooks
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * v1.38.0 相册 v2：编辑面板（BottomSheetDialog）。
 *
 * 上面预览、中间换相机（全部相机横向滑）、下面选相框、底部取消 / 完成。
 * 预览是降采样底片重跑管线（长边 1024，快）；点完成才由详情页全分辨率重跑。
 * 没留底片时相机那行置灰（只写一句提示），相框照常用。
 * 点完成回调 onDone(选中的相机 id, 选中的相框 id)；没选过相机时传 null
 * （= 相机不动）；详情页负责写回文件 + 更新数据库。
 */
class EditPhotoSheet(
    private val context: Context,
    private val photo: Photo,
    private val onDone: (cameraId: String?, frameId: String) -> Unit,
    /** v1.69.0：点「AI 修图」后的回调（详情页负责跑 AI 流程、刷新界面）。 */
    private val onAiRetouch: () -> Unit = {},
) {

    /** 预览用降采样长边（快，够看清影调）。 */
    private val previewMaxDim = 1024

    private val hasNegative: Boolean =
        photo.origFilePath != null && File(photo.origFilePath).exists()

    /** 当前选中的相机（没点过 = 拍照那台；原画照片一开始没选中任何一台）。 */
    private var selectedCameraId: String? =
        if (FilmLooks.ALL.any { it.id == photo.cameraId }) photo.cameraId else null
    private var selectedFrameId: String = EditRecipe.frameId(photo.editRecipe)

    private lateinit var binding: AlbumEditSheetBinding
    private lateinit var dialog: BottomSheetDialog

    /** 预览渲染线程（单线程，串行跑，旧的渲染直接丢弃）。 */
    private val previewExecutor = Executors.newSingleThreadExecutor()
    private var previewGeneration = 0

    /** 预览的底图（不带框）；换框时直接在这张上画，不用重跑管线。 */
    private var basePreview: Bitmap? = null

    /** 当前显示在预览里的图（带框的新图时和底图不是同一张，要回收）。 */
    private var displayedPreview: Bitmap? = null

    fun show() {
        binding = AlbumEditSheetBinding.inflate(LayoutInflater.from(context))
        dialog = BottomSheetDialog(context)
        dialog.setContentView(binding.root)
        dialog.setOnDismissListener { previewExecutor.shutdownNow() }

        buildCameraRow()
        buildFrameRow()
        binding.editNoNegative.visibility =
            if (hasNegative) View.GONE else View.VISIBLE
        // v1.69.0 AI 修图：只在有底片时显示；点了先关面板，再跑 AI 流程。
        binding.editAiRetouch.visibility = if (hasNegative) View.VISIBLE else View.GONE
        binding.editAiRetouch.setOnClickListener {
            dialog.dismiss()
            onAiRetouch()
        }
        binding.editCancel.setOnClickListener { dialog.dismiss() }
        binding.editDone.setOnClickListener {
            dialog.dismiss()
            onDone(selectedCameraId, selectedFrameId)
        }

        // 打开时先显示当前成片（降采样），再等用户点相机。
        previewExecutor.execute {
            val bmp = ThumbnailLoader.decodeSampled(photo.filePath, 1024, 1024)
            if (bmp != null) {
                basePreview = bmp
                binding.root.post { showPreview() }
            }
        }

        dialog.show()
        // 默认半展开会把预览裁掉，直接全展开。
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.let { sheet ->
                BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
            }
    }

    // ------------------------------------------------------------------
    // 相机行（全部相机，卡通 + 代号 + 影调；没底片时全置灰不可点）
    // v1.45.0：卡片复用拍摄页的样式（buildFilmSelector）——卡通抠图在上、
    // 代号 13sp 等宽在中、影调 11sp 在下；选中 = 1dp 琥珀细边 + 微亮底 +
    // 代号琥珀橙加粗，未选中不整卡大面积淡出（代号 0.75、影调 0.7、卡通
    // 0.85），清楚可读。卡片 88dp 定宽（比拍摄页 100dp 窄一点，底片里
    // 14 台横滑更顺），代号超长用 … 截断不撑宽。
    // ------------------------------------------------------------------
    private fun buildCameraRow() {
        val row = binding.editCameraRow
        row.removeAllViews()
        for (profile in FilmLooks.ALL) {
            val selected = profile.id == selectedCameraId
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), dp(6))
                background = chipBackground(selected)
                alpha = if (hasNegative) 1f else 0.5f
                isClickable = hasNegative
                isFocusable = hasNegative
            }
            val params = LinearLayout.LayoutParams(
                dp(88),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) }
            chip.layoutParams = params
            // 没有内置卡通图的相机（cartoonResId = 0）用默认占位图，
            // 卡片布局不变、不会崩。
            val cartoon = ImageView(context).apply {
                setImageResource(
                    if (profile.cartoonResId != 0) profile.cartoonResId
                    else R.drawable.film_camera_placeholder,
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(40)).apply {
                    gravity = Gravity.CENTER
                }
                alpha = if (selected) 1f else 0.85f
            }
            chip.addView(cartoon)
            val codeView = TextView(context).apply {
                text = profile.cameraCode
                setTypeface(
                    Typeface.MONOSPACE,
                    if (selected) Typeface.BOLD else Typeface.NORMAL,
                )
                textSize = 13f
                setTextColor(
                    if (selected) context.getColor(R.color.film_accent)
                    else context.getColor(R.color.film_text_primary),
                )
                alpha = if (selected) 1f else 0.75f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
            }
            val toneView = TextView(context).apply {
                text = profile.cameraTone.ifBlank { " " }
                textSize = 11f
                setTextColor(context.getColor(R.color.film_text_primary))
                alpha = if (selected) 0.9f else 0.7f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
            }
            chip.addView(codeView)
            chip.addView(toneView)
            if (hasNegative) {
                chip.setOnClickListener {
                    if (selectedCameraId == profile.id) return@setOnClickListener
                    selectedCameraId = profile.id
                    buildCameraRow()
                    renderPreview(profile.id)
                }
            }
            row.addView(chip)
        }
    }

    // ------------------------------------------------------------------
    // 相框行（无 / 白边 / 拍立得 / 胶片齿孔）
    // v1.45.0：和相机卡片同一套选中样式（1dp 琥珀细边 + 微亮底 + 琥珀字），
    // 不再是整块琥珀底 + 深色字；未选中透明底 + 暖白字。
    // ------------------------------------------------------------------
    private fun buildFrameRow() {
        val row = binding.editFrameRow
        row.removeAllViews()
        val labels = mapOf(
            FrameRenderer.NONE to context.getString(R.string.album_frame_none),
            FrameRenderer.WHITE to context.getString(R.string.album_frame_white),
            FrameRenderer.POLAROID to context.getString(R.string.album_frame_polaroid),
            FrameRenderer.SPROCKET to context.getString(R.string.album_frame_sprocket),
        )
        for (frameId in FrameRenderer.ALL) {
            val selected = frameId == selectedFrameId
            val chip = TextView(context).apply {
                text = labels[frameId] ?: frameId
                textSize = 13f
                gravity = Gravity.CENTER
                val padH = dp(16)
                val padV = dp(9)
                setPadding(padH, padV, padH, padV)
                // v1.71.0：触摸目标补到 48dp（原来约 34dp）。
                minimumHeight = dp(48)
                background = chipBackground(selected)
                setTextColor(
                    if (selected) context.getColor(R.color.film_accent)
                    else context.getColor(R.color.film_text_primary),
                )
                setTypeface(
                    Typeface.DEFAULT,
                    if (selected) Typeface.BOLD else Typeface.NORMAL,
                )
                isClickable = true
                isFocusable = true
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) }
            chip.layoutParams = params
            chip.setOnClickListener {
                if (selectedFrameId == frameId) return@setOnClickListener
                selectedFrameId = frameId
                buildFrameRow()
                showPreview()
            }
            row.addView(chip)
        }
    }

    /**
     * 卡片背景（v1.45.0，和拍摄页选择器同一套）：
     * 选中 = 1dp 琥珀细边 + 微亮底（#1AFFFFFF），未选中 = 透明底无边框；
     * 圆角 12dp。选中靠边框 + 底色 + 文字颜色三重区分，不只靠颜色。
     * v1.71.0：外面包一层 RippleDrawable，点按有涟漪反馈（之前是纯色，
     * 点下去没反应）；涟漪色 #22FFFFFF，和胶囊背景同一套。mask 传 null，
     * 涟漪按内容 drawable 的圆角轮廓裁切（未选中是透明底也能正常显示）。
     */
    private fun chipBackground(selected: Boolean): Drawable {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            if (selected) {
                setColor(Color.parseColor("#1AFFFFFF"))
                setStroke(dp(1), context.getColor(R.color.film_accent))
            } else {
                setColor(Color.TRANSPARENT)
            }
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#22FFFFFF")),
            content,
            null,
        )
    }

    // ------------------------------------------------------------------
    // 预览
    // ------------------------------------------------------------------
    /** 换相机：降采样底片重跑管线（后台线程，旧的渲染直接丢弃）。 */
    private fun renderPreview(cameraId: String) {
        val generation = ++previewGeneration
        previewExecutor.execute {
            val profile = FilmLooks.byId(cameraId)
            val bytes = AlbumRefilter.refilterJpeg(context, photo, profile, previewMaxDim)
            if (generation != previewGeneration) return@execute
            if (bytes == null) {
                binding.root.post {
                    Toast.makeText(
                        context, R.string.album_refilter_failed, Toast.LENGTH_SHORT).show()
                }
                return@execute
            }
            // 字节在内存里：先写临时文件再解码（decodeSampled 只认路径），解完就删。
            val tmp = File(context.cacheDir, "album_preview_${System.nanoTime()}.jpg")
            tmp.writeBytes(bytes)
            val bmp = ThumbnailLoader.decodeSampled(tmp.absolutePath, previewMaxDim, previewMaxDim)
            tmp.delete()
            if (generation != previewGeneration) return@execute
            if (bmp != null) {
                basePreview?.recycle()
                basePreview = bmp
                binding.root.post { showPreview() }
            }
        }
    }

    /** 把底图 + 当前相框显示到预览里（换框不用重跑管线）。 */
    private fun showPreview() {
        val base = basePreview ?: return
        val framed = FrameRenderer.apply(base, selectedFrameId)
        val old = displayedPreview
        if (old != null && old !== base && old !== framed) old.recycle()
        displayedPreview = framed
        binding.editPreview.setImageBitmap(framed)
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
