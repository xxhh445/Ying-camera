package com.lin.filmcam.album

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import app.grapheneos.camera.databinding.ItemAlbumHeaderBinding
import app.grapheneos.camera.databinding.ItemAlbumPhotoBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * v1.36.0 相册网格：3 列，按日期分组（今天 / 昨天 / 11月28日……），
 * 日期头占整行。长按进多选模式，点一下切换选中。
 */
class AlbumGridAdapter(
    private val onPhotoClick: (Photo) -> Unit,
    private val onPhotoLongClick: (Photo) -> Boolean,
    private val onSelectionChanged: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val TYPE_HEADER = 0
        const val TYPE_PHOTO = 1
    }

    sealed class Item {
        data class Header(val label: String, val count: Int) : Item()
        data class PhotoItem(val photo: Photo) : Item()
    }

    private var items: List<Item> = emptyList()
    private var photos: List<Photo> = emptyList()

    /** 是否在多选模式。 */
    var selectionMode: Boolean = false
        private set
    private val selectedIds = mutableSetOf<Long>()

    /** 格子边长（正方形），Activity 按屏幕宽度算好传进来。 */
    var cellPx: Int = 0

    fun submitList(newPhotos: List<Photo>) {
        photos = newPhotos
        val built = mutableListOf<Item>()
        var i = 0
        while (i < newPhotos.size) {
            val label = dateLabel(newPhotos[i].takenAt)
            var j = i
            while (j < newPhotos.size && dateLabel(newPhotos[j].takenAt) == label) j++
            built.add(Item.Header(label, j - i))
            for (k in i until j) built.add(Item.PhotoItem(newPhotos[k]))
            i = j
        }
        items = built
        notifyDataSetChanged()
    }

    fun selectedPhotos(): List<Photo> =
        photos.filter { it.id in selectedIds }

    fun selectedCount(): Int = selectedIds.size

    fun enterSelectionMode(photo: Photo) {
        selectionMode = true
        selectedIds.add(photo.id)
        notifyDataSetChanged()
        onSelectionChanged()
    }

    /** 从顶栏“选择”进多选：不预选任何一张，等用户点照片再选。 */
    fun enterSelectionModeEmpty() {
        selectionMode = true
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    /** 全选：把当前全部照片都加进选中集。 */
    fun selectAll() {
        selectedIds.addAll(photos.map { it.id })
        notifyDataSetChanged()
        onSelectionChanged()
    }

    /** 取消全选：清空选中集（不退出多选模式）。 */
    fun deselectAll() {
        selectedIds.clear()
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun isAllSelected(): Boolean =
        photos.isNotEmpty() && selectedIds.size == photos.size

    fun toggleSelection(photo: Photo) {
        if (photo.id in selectedIds) {
            selectedIds.remove(photo.id)
        } else {
            selectedIds.add(photo.id)
        }
        notifyDataSetChanged()
        onSelectionChanged()
    }

    fun exitSelectionMode() {
        selectionMode = false
        selectedIds.clear()
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int =
        when (items[position]) {
            is Item.Header -> TYPE_HEADER
            is Item.PhotoItem -> TYPE_PHOTO
        }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderViewHolder(ItemAlbumHeaderBinding.inflate(inflater, parent, false))
        } else {
            val binding = ItemAlbumPhotoBinding.inflate(inflater, parent, false)
            if (cellPx > 0) {
                binding.root.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, cellPx,
                )
            }
            PhotoViewHolder(binding)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is Item.Header -> {
                // v1.45.0：日期和数量两级文字、同一行——日期 15sp 加粗（主信息），
                // 数量 12sp 中灰（次级信息）。不再拼成一串“今天 · 3 张”。
                val vh = holder as HeaderViewHolder
                vh.binding.albumHeaderLabel.text = item.label
                vh.binding.albumHeaderCount.text =
                    vh.itemView.context.getString(
                        app.grapheneos.camera.R.string.album_header_count_format,
                        item.count,
                    )
            }
            is Item.PhotoItem -> {
                val photo = item.photo
                val vh = holder as PhotoViewHolder
                val selected = photo.id in selectedIds
                // 多选圆圈（右上角）：只在多选模式出现；未选空心圆 / 已选橙实心圆 + 白勾。
                vh.binding.albumPhotoCheck.visibility =
                    if (selectionMode) View.VISIBLE else View.GONE
                if (selectionMode) {
                    vh.binding.albumPhotoCheck.setImageResource(
                        if (selected) app.grapheneos.camera.R.drawable.ic_album_select_checked
                        else app.grapheneos.camera.R.drawable.ic_album_select_empty,
                    )
                }
                // 选中遮罩：选中才有（轻微变暗 + 圆圈，不只靠颜色）。
                vh.binding.albumPhotoSelectedOverlay.visibility =
                    if (selected) View.VISIBLE else View.GONE
                // 收藏星标（左上角）：正常浏览才显示。
                vh.binding.albumPhotoFavorite.visibility =
                    if (photo.isFavorite && !selectionMode) View.VISIBLE else View.GONE
                // 已保存角标（右下角对勾）：正常浏览才显示；多选时隐藏，
                // 避免和选择圆圈的勾混淆（v1.45.0 brief 第七节；
                // 2026-12-12 第二轮点评托盘上箭头换对勾）。
                vh.binding.albumPhotoExported.visibility =
                    if (photo.isExported && !selectionMode) View.VISIBLE else View.GONE
                // 2026-12-12 截图点评：胶片身份标签（左下角代号，如 G200；
                // 原画不加，多选时隐藏）。cameraCode 就是选择器里的代号。
                val showFilmLabel = photo.cameraId != "original" && !selectionMode
                vh.binding.albumPhotoFilmLabel.visibility =
                    if (showFilmLabel) View.VISIBLE else View.GONE
                if (showFilmLabel) {
                    vh.binding.albumPhotoFilmLabel.text = photo.cameraCode
                }
                val metrics = vh.itemView.resources.displayMetrics
                val side = if (cellPx > 0) cellPx else metrics.widthPixels / 3
                ThumbnailLoader.load(photo.filePath, vh.binding.albumPhotoThumb, side, side)
                vh.itemView.setOnClickListener {
                    if (selectionMode) toggleSelection(photo) else onPhotoClick(photo)
                }
                vh.itemView.setOnLongClickListener {
                    if (!selectionMode) {
                        onPhotoLongClick(photo)
                    } else {
                        toggleSelection(photo)
                        true
                    }
                }
            }
        }
    }

    private class HeaderViewHolder(val binding: ItemAlbumHeaderBinding) :
        RecyclerView.ViewHolder(binding.root)

    private class PhotoViewHolder(val binding: ItemAlbumPhotoBinding) :
        RecyclerView.ViewHolder(binding.root)

    /** 日期分组的标题：今天 / 昨天 / M月d日 / yyyy年M月d日。 */
    private fun dateLabel(takenAt: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = takenAt }
        val today = Calendar.getInstance()
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        fun sameDay(a: Calendar, b: Calendar): Boolean =
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        return when {
            sameDay(cal, today) -> "今天"
            sameDay(cal, yesterday) -> "昨天"
            cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) ->
                SimpleDateFormat("M月d日", Locale.CHINA).format(Date(takenAt))
            else ->
                SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(Date(takenAt))
        }
    }
}
