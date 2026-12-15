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
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.lin.filmcam.film.FilmLooks
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * v1.38.0 相册 v2：编辑面板（BottomSheetDialog）。
 *
 * 上面预览、中间换胶片（全部胶片横向滑）、下面选相框（带效果缩略图）、
 * 底部取消 / 完成。预览是降采样底片重跑管线（长边 1024，快）；
 * 点完成才由详情页全分辨率重跑。
 * 没留底片时胶片区折叠成一行锁提示（2026-12-12 第二轮点评：原来
 * 整块置灰占两成屏高），省出的高度给预览放大，相框照常用。
 * 点完成回调 onDone(选中的胶片 id, 选中的相框 id)；没选过胶片时传 null
 * （= 胶片不动）；详情页负责写回文件 + 更新数据库。
 */
class EditPhotoSheet(
    private val context: Context,
    private val photo: Photo,
    private val onDone: (cameraId: String?, frameId: String) -> Unit,
) {

    /** 预览用降采样长边（快，够看清影调）。 */
    private val previewMaxDim = 1024

    private val hasNegative: Boolean =
        photo.origFilePath != null && File(photo.origFilePath).exists()

    /**
     * 当前选中的相机（没点过 = 拍照那台；原画照片一开始没选中任何一台）。
     * 2026-12-13 砍卷后编辑列表只剩可见的 10 卷 + 4 台相机：老照片
     * 拍照那台若是被砍的卷，列表里没有它，selectedCameraId = null
     * （= 胶片不动，成片和配方原样保留），用户选了别的才换。
     */
    private var selectedCameraId: String? =
        if (FilmLooks.VISIBLE.any { it.id == photo.cameraId }) photo.cameraId else null

    /** 用户在本次编辑里手动选过相框没有（选过就不再被相机默认框顶掉）。 */
    private var frameTouchedByUser = false
    private var selectedFrameId: String =
        EditRecipe.frameId(photo.editRecipe).let {
            // 老配方里的 white/polaroid/sprocket 已删，按无框处理，选中“无”。
            if (it in FrameRenderer.ALL) it else FrameRenderer.NONE
        }

    private lateinit var binding: AlbumEditSheetBinding
    private lateinit var dialog: BottomSheetDialog

    /** 预览渲染线程（单线程，串行跑，旧的渲染直接丢弃）。 */
    private val previewExecutor = Executors.newSingleThreadExecutor()
    private var previewGeneration = 0

    /** 预览的底图（不带框）；换框时直接在这张上画，不用重跑管线。 */
    private var basePreview: Bitmap? = null

    /** 当前显示在预览里的图（带框的新图时和底图不是同一张，要回收）。 */
    private var displayedPreview: Bitmap? = null

    /** 相框选项的效果缩略图（frameId → 小图，底图变了就重生成）。 */
    private var frameThumbs: Map<String, Bitmap> = emptyMap()

    fun show() {
        binding = AlbumEditSheetBinding.inflate(LayoutInflater.from(context))
        dialog = BottomSheetDialog(context)
        dialog.setContentView(binding.root)
        dialog.setOnDismissListener {
            previewExecutor.shutdownNow()
            frameThumbs.values.forEach { it.recycle() }
            frameThumbs = emptyMap()
        }

        buildCameraRow()
        buildFrameRow()
        // 2026-12-12 第二轮点评：没底片时胶片区折叠成一行锁提示，
        // 省出的高度给预览（380→460dp，图更宽、左右黑边更窄）。
        if (hasNegative) {
            binding.editNoNegative.visibility = View.GONE
        } else {
            binding.editCameraTitle.visibility = View.GONE
            binding.editCameraScroll.visibility = View.GONE
            binding.editNoNegative.visibility = View.VISIBLE
            binding.editPreview.layoutParams =
                binding.editPreview.layoutParams.apply { height = dp(460) }
        }
        binding.editCancel.setOnClickListener { dialog.dismiss() }
        binding.editDone.setOnClickListener {
            dialog.dismiss()
            onDone(selectedCameraId, selectedFrameId)
        }

        // 打开时先显示当前成片（降采样），再等用户点胶片。
        previewExecutor.execute {
            val bmp = ThumbnailLoader.decodeSampled(photo.filePath, 1024, 1024)
            if (bmp != null) {
                basePreview = bmp
                binding.root.post {
                    refreshFrameThumbs()
                    showPreview()
                }
            }
        }

        dialog.show()
        // 2026-12-12 第二轮点评：弹窗窗口默认会把状态栏带回来，详情页
        // 是沉浸式的，面板一开状态栏出现、画面跳一下——弹窗也隐藏
        // 状态栏（边缘下滑临时显示，和详情页一致）。
        dialog.window?.let { window ->
            WindowInsetsControllerCompat(window, window.decorView).let { controller ->
                controller.hide(WindowInsetsCompat.Type.statusBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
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
        // 2026-12-13 三段模式：14 个保留，分「胶片」「相机」两组呈现，
        // 每组前面一个组标题签（竖排小字 + 分隔），老配方兼容不变。
        val groups = listOf(
            "胶片" to FilmLooks.VISIBLE_FILMS,
            "相机" to FilmLooks.VISIBLE_DEVICES,
        )
        for ((groupName, profiles) in groups) {
            row.addView(groupHeaderView(groupName))
            for (profile in profiles) {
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
                    // 选 SX70/BIGSHOT 时相框跟到它的默认框（宝丽来/撕拉片），
                    // 除非用户本次编辑已经手动选过相框；没有默认框的
                    // 相机不动相框（保留照片原来的框）。
                    if (!frameTouchedByUser && profile.defaultFrameId != null) {
                        selectedFrameId = profile.defaultFrameId
                        buildFrameRow()
                    }
                    buildCameraRow()
                    renderPreview(profile.id)
                }
            }
            row.addView(chip)
            }
        }
    }

    /** 相机行组标题签：竖排两字 + 右侧细分隔线，和卡片同高居中。 */
    private fun groupHeaderView(name: String): View {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply { marginEnd = dp(8) }
            alpha = if (hasNegative) 1f else 0.5f
            addView(TextView(context).apply {
                // 竖排：两字中间加换行
                text = name.toCharArray().joinToString("\n")
                textSize = 12f
                setTextColor(context.getColor(R.color.film_text_secondary))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            addView(View(context).apply {
                setBackgroundColor(Color.parseColor("#343538")) // divider 色（无 color 资源）
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(56)).apply {
                    marginStart = dp(6)
                }
            })
        }
    }

    // ------------------------------------------------------------------
    // 相框行（2026-12-11：旧的四个全删，只剩胶片条；同日补回“无”选项；
    // 同日 23:07 lin 挑了 15 号“底部题字”，加进选择器）
    // v1.45.0：和相机卡片同一套选中样式（1dp 琥珀细边 + 微亮底 + 琥珀字），
    // 不再是整块琥珀底 + 深色字；未选中透明底 + 暖白字。
    // 2026-12-12 第二轮点评：每个选项配效果缩略图（当前照片套上该相框
    // 的小预览，见 refreshFrameThumbs），不再是裸文字看不出效果；
    // 底部题字是自动印胶片名的，没有文字输入。
    // ------------------------------------------------------------------
    private fun buildFrameRow() {
        val row = binding.editFrameRow
        row.removeAllViews()
        val labels = mapOf(
            FrameRenderer.NONE to context.getString(R.string.album_frame_none),
            FrameRenderer.FILMSTRIP to context.getString(R.string.album_frame_filmstrip),
            FrameRenderer.CAPTION to context.getString(R.string.album_frame_caption),
            FrameRenderer.POLAROID to context.getString(R.string.album_frame_polaroid),
            FrameRenderer.PEELAPART to context.getString(R.string.album_frame_peelapart),
        )
        for (frameId in FrameRenderer.ALL) {
            val selected = frameId == selectedFrameId
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = chipBackground(selected)
                isClickable = true
                isFocusable = true
            }
            val params = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = dp(8) }
            chip.layoutParams = params
            // 效果缩略图：72×54dp 框内 fitCenter（带框的图比例不同，
            // 不裁切）；底图还没解出来时先空着，好了 refreshFrameThumbs 重建。
            chip.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.parseColor("#000000"))
                }
                clipToOutline = true
                frameThumbs[frameId]?.let { setImageBitmap(it) }
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(54)).apply {
                    gravity = Gravity.CENTER
                }
            })
            chip.addView(TextView(context).apply {
                text = labels[frameId] ?: frameId
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(
                    if (selected) context.getColor(R.color.film_accent)
                    else context.getColor(R.color.film_text_primary),
                )
                setTypeface(
                    Typeface.DEFAULT,
                    if (selected) Typeface.BOLD else Typeface.NORMAL,
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, dp(6), 0, 0) }
            })
            chip.setOnClickListener {
                if (selectedFrameId == frameId) return@setOnClickListener
                selectedFrameId = frameId
                frameTouchedByUser = true
                buildFrameRow()
                showPreview()
            }
            row.addView(chip)
        }
    }

    /**
     * 生成相框效果缩略图：底图缩到 144px 宽，逐个套相框渲染。
     * 底图或选中的胶片（下条印字）变了就重生成；旧图回收。
     * 在主线程跑：三张小图，毫秒级，不卡面板。
     */
    private fun refreshFrameThumbs() {
        val base = basePreview ?: return
        val thumbW = 144
        val thumbH = (base.height * thumbW / base.width).coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(base, thumbW, thumbH, true)
        val edgeText = FrameRenderer.edgeTextFor(selectedCameraId ?: photo.cameraId)
        val newThumbs = FrameRenderer.ALL.associateWith { frameId ->
            // apply 对 NONE 原样返回入参——每张都要独立副本，回收时不互相影响。
            val framed = FrameRenderer.apply(small, frameId, edgeText)
            if (framed === small) {
                small.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                framed
            }
        }
        small.recycle()
        frameThumbs.values.forEach { it.recycle() }
        frameThumbs = newThumbs
        buildFrameRow()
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
                binding.root.post {
                    // 换了胶片：底图和下条印字都变了，相框缩略图跟着重生成。
                    refreshFrameThumbs()
                    showPreview()
                }
            }
        }
    }

    /**
     * 把底图 + 当前相框显示到预览里（换框不用重跑管线）。
     * 下条文字跟着当前选中的胶片走（换了胶片就换字）；还没选过胶片时
     * 用拍照那台，没胶片（原画照片）时印兜底文字。
     */
    private fun showPreview() {
        val base = basePreview ?: return
        val framed = FrameRenderer.apply(
            base, selectedFrameId,
            FrameRenderer.edgeTextFor(selectedCameraId ?: photo.cameraId),
        )
        val old = displayedPreview
        if (old != null && old !== base && old !== framed) old.recycle()
        displayedPreview = framed
        binding.editPreview.setImageBitmap(framed)
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()
}
