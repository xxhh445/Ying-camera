package com.lin.filmcam.album

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import app.grapheneos.camera.R
import app.grapheneos.camera.databinding.ActivityPhotoDetailBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lin.filmcam.film.FilmLooks
import com.lin.filmcam.film.FilmProcessor
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * v1.36.0 相册详情页：ViewPager2 左右滑；信息行（相机 · 焦段 · 日期 · 尺寸）；
 * 操作：导出、收藏、删除、分享、编辑。
 */
class PhotoDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PHOTO_ID = "photo_id"
        private const val TAG = "PhotoDetailActivity"
    }

    private lateinit var binding: ActivityPhotoDetailBinding
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private lateinit var pagerAdapter: PhotoPagerAdapter

    private var photos: List<Photo> = emptyList()
    private var currentIndex = 0

    /** 正在导出（按钮内显示“导出中…”，防重复提交；等宽按钮，文案变了也不移位）。 */
    private var isExporting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPhotoDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // v1.45.0 安全区：顶栏 topMargin = 状态栏高，操作区 bottomMargin =
        // 手势导航高；黑底延伸到系统栏下面，内容不被遮。
        ViewCompat.setOnApplyWindowInsetsListener(binding.detailRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            (binding.detailToolbar.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                if (it.topMargin != bars.top) {
                    it.topMargin = bars.top
                    binding.detailToolbar.layoutParams = it
                }
            }
            (binding.detailActions.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                if (it.bottomMargin != bars.bottom) {
                    it.bottomMargin = bars.bottom
                    binding.detailActions.layoutParams = it
                }
            }
            insets
        }

        val photoId = intent.getLongExtra(EXTRA_PHOTO_ID, -1L)

        // v1.46.0 顶部留白成因（实测 1.45.0 截图 921×2048）：
        // 3:4 照片（1475×1966）FIT_CENTER 满宽显示高 1228px，浏览区约
        // 1447px，上下黑边各约 127px、对称——照片已在浏览区内居中，
        // 不是固定顶部占位，也不是按整屏高度居中（照片中心 y≈931，
        // 整屏中心 y=1024）。黑边是比例适配的正常结果，不裁切、不拉伸，
        // 所以不删；信息区和操作区收紧后，浏览区更高、黑边会略增，
        // 这是照片满宽显示的代价，不是布局错误。
        pagerAdapter = PhotoPagerAdapter()
        binding.detailPager.adapter = pagerAdapter
        binding.detailPager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    currentIndex = position
                    updateDetailUi()
                }
            },
        )

        binding.detailBack.setOnClickListener { finish() }
        binding.detailExport.setOnClickListener { exportCurrent() }
        binding.detailFavorite.setOnClickListener { toggleFavorite() }
        binding.detailDelete.setOnClickListener { deleteCurrent() }
        binding.detailShare.setOnClickListener { shareCurrent() }
        binding.detailEdit.setOnClickListener { openEditSheet() }

        loadPhotos(photoId)
    }

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun loadPhotos(photoId: Long) {
        bgExecutor.execute {
            val list = AlbumRepository.allPhotos(this)
            runOnUiThread {
                if (list.isEmpty()) {
                    finish()
                    return@runOnUiThread
                }
                photos = list
                pagerAdapter.submitList(list)
                val idx = list.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
                currentIndex = idx
                binding.detailPager.setCurrentItem(idx, false)
                updateDetailUi()
            }
        }
    }

    private fun currentPhoto(): Photo? = photos.getOrNull(currentIndex)

    override fun finish() {
        super.finish()
        // v1.65.0：回相册时和进场配对淡出。
        overridePendingTransition(R.anim.album_enter, R.anim.album_exit)
    }

    private fun updateDetailUi() {
        val photo = currentPhoto() ?: return
        binding.detailCounter.text = "${currentIndex + 1} / ${photos.size}"
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            .format(Date(photo.takenAt))
        // v1.46.0 信息区两级、左对齐：
        // 第一行 相机 · 焦段（原画照片显示“原画”或真实风格名，不套相机名）；
        // 第二行 日期 · 时间 · 尺寸；底片状态是第一行右侧的小标签。
        binding.detailInfoMain.text = "${cameraLabel(photo)} · ${photo.focalLengthMm}mm"
        binding.detailInfoSub.text =
            "$date · ${photo.width} × ${photo.height}"
        val hasNegative = photo.origFilePath != null && File(photo.origFilePath).exists()
        binding.detailInfoNegative.text =
            if (hasNegative) getString(R.string.album_detail_has_negative)
            else getString(R.string.album_detail_no_negative)
        // 收藏：实心星 + 橙字 = 已收藏；描边星 + 暖白字 = 未收藏。
        binding.detailFavoriteIcon.setImageResource(
            if (photo.isFavorite) R.drawable.ic_album_star
            else R.drawable.ic_album_star_outline,
        )
        binding.detailFavoriteIcon.imageTintList =
            android.content.res.ColorStateList.valueOf(
                if (photo.isFavorite) getColor(R.color.film_accent)
                else getColor(R.color.film_text_primary),
            )
        binding.detailFavoriteText.text =
            if (photo.isFavorite) getString(R.string.album_favorited)
            else getString(R.string.album_favorite)
        binding.detailFavoriteText.setTextColor(
            if (photo.isFavorite) getColor(R.color.film_accent)
            else getColor(R.color.film_text_primary),
        )
        updateExportButton(photo)
    }

    /**
     * 第一行的相机名：原画照片没有相机，显示“原画”；如果当时用了非标准
     * 摄影风格，显示真实风格名（“原画 · 耀目”），不套用某台相机名。
     * 有叠加相机的原画照片，cameraCode 本来就是那台叠加相机的代号。
     */
    private fun cameraLabel(photo: Photo): String {
        if (photo.cameraId != "original") return photo.cameraCode
        val style = com.lin.filmcam.film.Palette.styleById(photo.paletteStyleId)
        return if (style.id == "standard") photo.cameraCode
        else "${photo.cameraCode} · ${style.nameCn}"
    }

    /** 导出按钮文案：导出中 / 曾导出 / 导出。等宽按钮，文案变了也不移位。 */
    private fun updateExportButton(photo: Photo) {
        binding.detailExportText.text =
            when {
                isExporting -> getString(R.string.album_exporting)
                photo.isExported -> getString(R.string.album_exported_label)
                else -> getString(R.string.album_export)
            }
        // 曾导出的照片仍可再导出（原逻辑），按钮不禁用；只有导出进行中才禁点。
        binding.detailExport.isEnabled = !isExporting
        binding.detailExport.alpha = if (isExporting) 0.6f else 1f
    }

    /** 导出当前这张到系统相册。 */
    private fun exportCurrent() {
        val photo = currentPhoto() ?: return
        if (isExporting) return
        isExporting = true
        updateExportButton(photo)
        bgExecutor.execute {
            val uri = AlbumRepository.exportPhoto(this, photo)
            runOnUiThread {
                isExporting = false
                if (uri != null) {
                    showMessage(getString(R.string.album_exported_toast))
                    val updated = photo.copy(
                        isExported = true, exportedUri = uri.toString(),
                    )
                    photos = photos.toMutableList().also { it[currentIndex] = updated }
                    pagerAdapter.updatePhoto(updated)
                    updateDetailUi()
                } else {
                    showMessage(getString(R.string.album_export_failed))
                    updateExportButton(photo)
                }
            }
        }
    }

    /** 收藏开关。 */
    private fun toggleFavorite() {
        val photo = currentPhoto() ?: return
        val updated = photo.copy(isFavorite = !photo.isFavorite)
        bgExecutor.execute {
            AlbumRepository.updatePhoto(this, updated)
            runOnUiThread {
                photos = photos.toMutableList().also { it[currentIndex] = updated }
                updateDetailUi()
            }
        }
    }

    /** 删除当前这张：成片 + 底片 + 记录都删；已导出的系统那份不动。 */
    private fun deleteCurrent() {
        val photo = currentPhoto() ?: return
        val msg = if (photo.isExported) getString(R.string.album_delete_confirm_exported)
        else getString(R.string.album_delete_confirm)
        MaterialAlertDialogBuilder(this)
            .setMessage(msg)
            .setPositiveButton(R.string.album_delete) { _, _ -> deleteCurrentConfirmed(photo) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
            .let { dialog ->
                // 删除只在确认这一步用危险色（红字），平时按钮不红。
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                    ?.setTextColor(getColor(R.color.album_danger))
            }
    }

    private fun deleteCurrentConfirmed(photo: Photo) {
        bgExecutor.execute {
            AlbumRepository.deletePhoto(this, photo)
            runOnUiThread {
                showMessage(
                    if (photo.isExported) getString(R.string.album_deleted_exported_kept)
                    else getString(R.string.album_deleted),
                )
                val pos = currentIndex
                photos = photos.toMutableList().also { it.removeAt(pos) }
                if (photos.isEmpty()) {
                    finish()
                    return@runOnUiThread
                }
                pagerAdapter.removeAt(pos)
                if (currentIndex >= photos.size) currentIndex = photos.size - 1
                updateDetailUi()
            }
        }
    }

    /** 打开编辑面板：换相机（要底片）+ 换相框（不要底片也行）+ AI 修图（要底片）。 */
    private fun openEditSheet() {
        val photo = currentPhoto() ?: return
        EditPhotoSheet(
            this,
            photo,
            onDone = { cameraId, frameId -> applyEdit(photo, cameraId, frameId) },
            // v1.69.0 AI 修图：同一套后端和对比浮层（source=album），
            // 应用后按 id 找位置更新（用户在后台处理时滑到别的照片也不要紧）。
            onAiRetouch = {
                AiRetouchFlow.start(this, photo, onApplied = { updated ->
                    val idx = photos.indexOfFirst { it.id == updated.id }
                    if (idx >= 0) {
                        photos = photos.toMutableList().also { it[idx] = updated }
                        if (idx == currentIndex) {
                            pagerAdapter.crossfadePhotoId = updated.id
                        }
                        pagerAdapter.updatePhoto(updated)
                        if (idx == currentIndex) updateDetailUi()
                    }
                })
            },
        ).show()
    }

    /**
     * 面板点完成：相机换了 = 全分辨率重跑并写回成片文件；只换了相框 = 只改配方。
     * 底片不动。换完相机后，之前导出到系统相册的那份是旧影调了，isExported 清掉
     * （系统相册里的旧导出不动，用户愿意再导一次）。
     * 用户在后台处理时滑到别的照片也不要紧：完成时按 id 找位置更新。
     */
    private fun applyEdit(photo: Photo, newCameraId: String?, newFrameId: String) {
        val currentFrameId = EditRecipe.frameId(photo.editRecipe)
        val cameraChanged = newCameraId != null &&
            newCameraId != photo.cameraId &&
            photo.origFilePath != null && File(photo.origFilePath).exists()
        val frameChanged = newFrameId != currentFrameId
        if (!cameraChanged && !frameChanged) return
        if (cameraChanged) showMessage(getString(R.string.album_refilter_processing))
        bgExecutor.execute {
            var updated = photo
            if (cameraChanged) {
                val profile = FilmLooks.byId(newCameraId)
                val bytes = AlbumRefilter.refilterJpeg(
                    this, photo, profile, FilmProcessor.MAX_DIMENSION)
                if (bytes == null) {
                    runOnUiThread { showMessage(getString(R.string.album_refilter_failed)) }
                    return@execute
                }
                try {
                    FileOutputStream(File(photo.filePath)).use { it.write(bytes) }
                } catch (e: Exception) {
                    Log.w(TAG, "failed to write refiltered photo", e)
                    runOnUiThread { showMessage(getString(R.string.album_refilter_failed)) }
                    return@execute
                }
                ThumbnailLoader.evict(photo.filePath)
                val bounds = ThumbnailLoader.decodeBounds(photo.filePath)
                updated = photo.copy(
                    cameraId = profile.id,
                    cameraCode = profile.cameraCode,
                    width = bounds?.first ?: photo.width,
                    height = bounds?.second ?: photo.height,
                    fileSize = File(photo.filePath).length(),
                    isExported = false,
                    exportedUri = null,
                    editRecipe = EditRecipe.withFrameId(photo.editRecipe, newFrameId),
                )
            } else {
                updated = photo.copy(
                    editRecipe = EditRecipe.withFrameId(photo.editRecipe, newFrameId),
                )
            }
            AlbumRepository.updatePhoto(this, updated)
            val finalUpdated = updated
            val doneText = if (cameraChanged) {
                getString(R.string.album_refilter_done, finalUpdated.cameraCode)
            } else {
                getString(R.string.album_edit_saved)
            }
            runOnUiThread {
                val idx = photos.indexOfFirst { it.id == photo.id }
                if (idx >= 0) {
                    photos = photos.toMutableList().also { it[idx] = finalUpdated }
                    // v1.65.0：正在看的这张换了相机，重滤完淡入新图（不是硬切）。
                    if (idx == currentIndex && cameraChanged) {
                        pagerAdapter.crossfadePhotoId = finalUpdated.id
                    }
                    pagerAdapter.updatePhoto(finalUpdated)
                    if (idx == currentIndex) updateDetailUi()
                }
                showMessage(doneText)
            }
        }
    }

    /** 分享当前这张：FileProvider 给临时读权限，走系统分享。 */
    private fun shareCurrent() {
        val photo = currentPhoto() ?: return
        val file = File(photo.filePath)
        if (!file.exists()) {
            showMessage(getString(R.string.album_share_failed))
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                this, "${packageName}.fileprovider", file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.album_share)))
        } catch (e: Exception) {
            Log.w(TAG, "share failed", e)
            showMessage(getString(R.string.album_share_failed))
        }
    }

    private fun showMessage(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** 详情页的图片翻页：每页一张全屏图，按屏幕尺寸解码。 */
    private class PhotoPagerAdapter : RecyclerView.Adapter<PhotoPagerAdapter.PageViewHolder>() {

        private var photos: List<Photo> = emptyList()

        fun submitList(list: List<Photo>) {
            photos = list
            notifyDataSetChanged()
        }

        fun updatePhoto(photo: Photo) {
            val idx = photos.indexOfFirst { it.id == photo.id }
            if (idx < 0) return
            photos = photos.toMutableList().also { it[idx] = photo }
            notifyItemChanged(idx)
        }

        /** 刚重滤完的那张：绑定时淡入新图（新图是异步解码的，淡入从黑底起，不闪旧图）。 */
        var crossfadePhotoId: Long? = null

        fun removeAt(position: Int) {
            if (position < 0 || position >= photos.size) return
            photos = photos.toMutableList().also { it.removeAt(position) }
            notifyItemRemoved(position)
        }

        override fun getItemCount(): Int = photos.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
            val imageView = ImageView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.BLACK)
            }
            return PageViewHolder(imageView)
        }

        override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
            val photo = photos[position]
            val metrics = holder.itemView.resources.displayMetrics
            // v1.38.0：配方里有相框时，看图就带框显示（网格缩略图不带框）。
            ThumbnailLoader.load(
                photo.filePath, holder.imageView,
                metrics.widthPixels, metrics.heightPixels,
                EditRecipe.frameId(photo.editRecipe),
            )
            // v1.65.0：刚重滤完的那张淡入（从黑底起 250ms，晚 120ms 等新图
            // 解码到；只淡这一张，左右滑着看别的照片不淡）。先把 alpha 复位，
            // 不然复用的 holder 会带着上次淡入的 0 透明度把新照片藏起来。
            holder.imageView.alpha = 1f
            if (photo.id == crossfadePhotoId) {
                crossfadePhotoId = null
                holder.imageView.alpha = 0f
                val targetId = photo.id
                holder.imageView.postDelayed({
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION &&
                        photos.getOrNull(pos)?.id == targetId
                    ) {
                        holder.imageView.animate().alpha(1f).setDuration(250).start()
                    }
                }, 120)
            }
        }

        class PageViewHolder(val imageView: ImageView) : RecyclerView.ViewHolder(imageView)
    }
}
