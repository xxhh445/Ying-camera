package com.lin.filmcam.album

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.grapheneos.camera.R
import app.grapheneos.camera.databinding.ActivityAlbumBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * v1.36.0 相册页：3 列网格，按日期分组；长按进多选（批量导出/删除）；
 * 顶部显示共 N 张和已用空间；空相册一句话引导；首次打开弹一次提示。
 *
 * v1.45.0 相册 UI 统一（和拍摄页黑橙配色、克制控件一致）：
 * - 安全区：顶栏 topMargin = 状态栏高，底栏 bottomMargin = 手势导航高，
 *   列表底留白跟着底栏走；黑底延伸到系统栏下面，内容不被遮。
 * - 工具栏：返回箭头 + “相册” + 右侧“选择”；多选时变“× / 已选 N 张 / 全选”。
 * - 网格：左右 16dp + 列间 4dp（ItemDecoration）+ 缩略图圆角 6dp；
 *   格子边长 = (屏宽 - 32dp - 8dp) / 3。
 * - 状态角标和多选圆圈彻底分开（见 item_album_photo.xml）。
 * - 多选 0 张时不自动退出，导出/删除按钮禁用（灰字）；全选可切“取消全选”。
 *
 * 数据库和文件操作都在后台线程跑，不在主线程碰。
 */
class AlbumActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAlbumBinding
    private lateinit var adapter: AlbumGridAdapter
    private val bgExecutor = Executors.newSingleThreadExecutor()

    private val prefs by lazy { getSharedPreferences("album", MODE_PRIVATE) }

    /** 系统栏高度（Insets 回调里记下来，切换多选模式时重算底留白）。 */
    private var statusBarHeight = 0
    private var navBarHeight = 0

    /** 2026-12-12 截图点评：顶部筛选（全部 / 胶片 / 原画 / 收藏）。 */
    private enum class AlbumFilter { ALL, FILM, ORIGINAL, FAVORITE }

    private var currentFilter = AlbumFilter.ALL
    private var allPhotos: List<Photo> = emptyList()

    /** 已用空间（统计行用，loadPhotos 时更新）。 */
    private var usedSpaceBytes = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAlbumBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyWindowInsets()
        // 2026-12-12 截图点评：状态栏和相机页统一沉浸式（隐藏，边缘下滑
        // 临时显示），进出相册不再跳一下。Insets 监听照常工作，
        // 顶栏 topMargin 随状态栏显隐自动调整。
        WindowInsetsControllerCompat(window, binding.albumRoot).let { controller ->
            controller.hide(WindowInsetsCompat.Type.statusBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        binding.albumBack.setOnClickListener { finish() }
        binding.albumSelectAction.setOnClickListener { onSelectActionClicked() }
        binding.albumFilterAll.setOnClickListener { setFilter(AlbumFilter.ALL) }
        binding.albumFilterFilm.setOnClickListener { setFilter(AlbumFilter.FILM) }
        binding.albumFilterOriginal.setOnClickListener { setFilter(AlbumFilter.ORIGINAL) }
        binding.albumFilterFavorite.setOnClickListener { setFilter(AlbumFilter.FAVORITE) }
        refreshFilterUi()

        adapter = AlbumGridAdapter(
            onPhotoClick = { photo ->
                val intent = Intent(this, PhotoDetailActivity::class.java).apply {
                    putExtra(PhotoDetailActivity.EXTRA_PHOTO_ID, photo.id)
                }
                startActivity(intent)
                // v1.65.0：进详情页也淡入（和回相册配对）。
                overridePendingTransition(R.anim.album_enter, R.anim.album_exit)
            },
            onPhotoLongClick = { photo ->
                enterSelectionMode(photo)
                true
            },
            onSelectionChanged = { updateSelectionBar() },
        )
        val layoutManager = GridLayoutManager(this, 3)
        layoutManager.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int): Int =
                if (adapter.getItemViewType(position) == AlbumGridAdapter.TYPE_HEADER) 3 else 1
        }
        binding.albumGrid.layoutManager = layoutManager
        binding.albumGrid.adapter = adapter
        // 列间距 4dp（ItemDecoration 给，表头整行不受影响）。
        binding.albumGrid.addItemDecoration(GridSpacingItemDecoration(3, dp(4)))
        // 格子正方形：(屏宽 - 左右 16dp - 两处列间距 4dp) / 3。
        val density = resources.displayMetrics.density
        adapter.cellPx =
            ((resources.displayMetrics.widthPixels - 40 * density) / 3).roundToInt()

        binding.albumExportSelected.setOnClickListener { exportSelected() }
        binding.albumDeleteSelected.setOnClickListener { deleteSelected() }

        // 返回键：多选模式下先退多选，再退出相册
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (adapter.selectionMode) {
                    exitSelectionMode()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        maybeShowFirstTip()
    }

    override fun onResume() {
        super.onResume()
        loadPhotos()
    }

    override fun onDestroy() {
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    /**
     * 安全区：黑底延伸到系统栏下面（Theme.Album 已把状态栏/导航栏设透明），
     * 但顶栏、底栏和列表内容按真实 Insets 避开。
     * - 顶栏 topMargin = 状态栏高（刘海也算在 systemBars 里）。
     * - 底栏 bottomMargin = 手势导航高。
     * - 列表底留白 = 12dp + 手势导航高（底栏隐藏时）；底栏显示时列表底就是
     *   底栏的顶，留白只要 12dp（底栏自己带了导航高）。
     */
    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.albumRoot) { _, insets ->
            // 2026-12-12 第二轮点评：用 ignoringVisibility 的高度——
            // 状态栏隐藏时 insets 为 0，顶栏贴屏幕顶，边缘下滑呼出
            // 状态栏时系统图标和顶栏重叠、画面还跳。按真实高度恒定留白。
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars(),
            )
            statusBarHeight = bars.top
            navBarHeight = bars.bottom
            binding.albumToolbar.updateLayoutParamsTopMargin(bars.top)
            binding.albumSelectionBar.updateLayoutParamsBottomMargin(bars.bottom)
            updateGridBottomPadding()
            insets
        }
    }

    private fun updateGridBottomPadding() {
        val density = resources.displayMetrics.density
        val base = (12 * density).roundToInt()
        val extra = if (binding.albumSelectionBar.visibility == View.VISIBLE) 0 else navBarHeight
        binding.albumGrid.setPadding(
            binding.albumGrid.paddingLeft, binding.albumGrid.paddingTop,
            binding.albumGrid.paddingRight, base + extra,
        )
    }

    private fun loadPhotos() {
        // v1.71.0：加载中显示转圈（布局里默认可见），加载完再藏；
        // 空态文案只在加载完、确认是空时才出现，加载中不露旧状态。
        binding.albumLoading.visibility = View.VISIBLE
        binding.albumEmpty.visibility = View.GONE
        bgExecutor.execute {
            val list = AlbumRepository.allPhotos(this)
            val used = AlbumRepository.usedSpaceBytes(this)
            runOnUiThread {
                binding.albumLoading.visibility = View.GONE
                if (adapter.selectionMode) exitSelectionMode()
                allPhotos = list
                usedSpaceBytes = used
                applyFilter()
            }
        }
    }

    /** 切筛选：多选状态先退出（选中集是按旧列表选的），再换列表内容。 */
    private fun setFilter(filter: AlbumFilter) {
        if (filter == currentFilter) return
        currentFilter = filter
        if (adapter.selectionMode) exitSelectionMode()
        refreshFilterUi()
        applyFilter()
    }

    private fun refreshFilterUi() {
        val chips = listOf(
            binding.albumFilterAll to AlbumFilter.ALL,
            binding.albumFilterFilm to AlbumFilter.FILM,
            binding.albumFilterOriginal to AlbumFilter.ORIGINAL,
            binding.albumFilterFavorite to AlbumFilter.FAVORITE,
        )
        for ((chip, filter) in chips) {
            val selected = filter == currentFilter
            chip.setBackgroundResource(
                if (selected) R.drawable.film_capsule_active_bg
                else R.drawable.album_filter_inactive_bg,
            )
            chip.setTextColor(
                getColor(if (selected) R.color.film_accent else R.color.film_text_secondary),
            )
        }
    }

    /** 按当前筛选把照片喂给网格；空态文案区分「相册是空的」和「这个分类没有」。 */
    private fun applyFilter() {
        val filtered = when (currentFilter) {
            AlbumFilter.ALL -> allPhotos
            AlbumFilter.FILM -> allPhotos.filter { it.cameraId != "original" }
            AlbumFilter.ORIGINAL -> allPhotos.filter { it.cameraId == "original" }
            AlbumFilter.FAVORITE -> allPhotos.filter { it.isFavorite }
        }
        adapter.submitList(filtered)
        // 2026-12-12 第二轮点评：统计行张数随当前筛选变（切到「胶片」
        // 显示胶片张数，不再一直是总数）；已用空间仍是全相册的。
        binding.albumInfo.text = getString(
            R.string.album_count_format, filtered.size, formatSize(usedSpaceBytes),
        )
        binding.albumEmpty.text = getString(
            if (allPhotos.isEmpty()) R.string.album_empty else R.string.album_filter_empty,
        )
        binding.albumEmpty.visibility =
            if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    /** 首次打开弹一次：照片在哪、卸载会删（深色对话框，跟随 Theme.Album）。 */
    private fun maybeShowFirstTip() {
        if (prefs.getBoolean("album_tip_shown", false)) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.album_title)
            .setMessage(R.string.album_first_tip)
            .setPositiveButton(R.string.album_first_tip_ok) { _, _ ->
                prefs.edit().putBoolean("album_tip_shown", true).apply()
            }
            .setCancelable(false)
            .show()
    }

    /** 顶栏右侧按钮：正常模式 = 进多选；多选模式 = 全选 / 取消全选。 */
    private fun onSelectActionClicked() {
        if (!adapter.selectionMode) {
            // 没进多选时，点“选择”直接进多选（不预选任何一张；点照片再选）。
            adapter.enterSelectionModeEmpty()
            binding.albumSelectionBar.visibility = View.VISIBLE
            updateSelectionBar()
            updateToolbarForSelection()
            updateGridBottomPadding()
        } else {
            if (adapter.isAllSelected()) adapter.deselectAll() else adapter.selectAll()
        }
    }

    private fun enterSelectionMode(photo: Photo) {
        adapter.enterSelectionMode(photo)
        binding.albumSelectionBar.visibility = View.VISIBLE
        updateSelectionBar()
        updateToolbarForSelection()
        updateGridBottomPadding()
    }

    private fun exitSelectionMode() {
        adapter.exitSelectionMode()
        binding.albumSelectionBar.visibility = View.GONE
        updateSelectionBar()
        updateToolbarForSelection()
        updateGridBottomPadding()
    }

    /**
     * 顶栏随模式切换：
     * - 正常：返回箭头 + “相册” + “选择”。
     * - 多选：× 退出 + “已选 N 张” + “全选”/“取消全选”。
     */
    private fun updateToolbarForSelection() {
        if (adapter.selectionMode) {
            binding.albumBack.setImageResource(R.drawable.cancel)
            binding.albumBack.contentDescription = getString(R.string.album_exit_selection)
            binding.albumBack.setOnClickListener { exitSelectionMode() }
            binding.albumTitle.text =
                getString(R.string.album_selected_format, adapter.selectedCount())
            binding.albumSelectAction.text =
                if (adapter.isAllSelected()) getString(R.string.album_deselect_all)
                else getString(R.string.album_select_all)
        } else {
            binding.albumBack.setImageResource(R.drawable.back)
            binding.albumBack.contentDescription = getString(R.string.album_title)
            binding.albumBack.setOnClickListener { finish() }
            binding.albumTitle.text = getString(R.string.album_title)
            binding.albumSelectAction.text = getString(R.string.album_select)
        }
    }

    /**
     * 多选底栏：已选 N 张 + 导出 / 删除。
     * v1.45.0：0 张时不自动退出（之前一到 0 张就退多选），导出/删除改成
     * 禁用态（灰字 + 不可点），顶栏的“×”或返回键退出。
     */
    override fun finish() {
        super.finish()
        // v1.65.0：退回拍摄界面时和进场配对淡出。
        overridePendingTransition(R.anim.album_enter, R.anim.album_exit)
    }

    private fun updateSelectionBar() {
        val count = adapter.selectedCount()
        binding.albumSelectedCount.text =
            getString(R.string.album_selected_format, count)
        // 顶栏标题和全选文案跟着数量变。
        if (adapter.selectionMode) updateToolbarForSelection()
        val enabled = count > 0
        binding.albumExportSelected.isEnabled = enabled
        binding.albumDeleteSelected.isEnabled = enabled
        binding.albumExportSelected.alpha = if (enabled) 1f else 0.4f
        binding.albumDeleteSelected.alpha = if (enabled) 1f else 0.4f
        binding.albumExportSelected.setTextColor(
            getColor(if (enabled) R.color.film_accent else R.color.film_text_aux),
        )
        binding.albumDeleteSelected.setTextColor(
            getColor(if (enabled) R.color.film_text_primary else R.color.film_text_aux),
        )
    }

    /** 批量导出到系统相册。 */
    private fun exportSelected() {
        val selected = adapter.selectedPhotos()
        if (selected.isEmpty()) return
        bgExecutor.execute {
            var ok = 0
            for (photo in selected) {
                if (AlbumRepository.exportPhoto(this, photo) != null) ok++
            }
            runOnUiThread {
                showMessage(getString(R.string.album_exported_format, ok))
                exitSelectionMode()
                loadPhotos()
            }
        }
    }

    /** 批量删除：删相册里的文件 + 记录；已导出的系统那份不动。 */
    private fun deleteSelected() {
        val selected = adapter.selectedPhotos()
        if (selected.isEmpty()) return
        val anyExported = selected.any { it.isExported }
        val msg = if (anyExported) getString(R.string.album_delete_confirm_exported)
        else getString(R.string.album_delete_confirm)
        MaterialAlertDialogBuilder(this)
            .setMessage(msg)
            .setPositiveButton(R.string.album_delete) { _, _ ->
                bgExecutor.execute {
                    for (photo in selected) AlbumRepository.deletePhoto(this, photo)
                    runOnUiThread {
                        showMessage(
                            if (anyExported) getString(R.string.album_deleted_exported_kept)
                            else getString(R.string.album_deleted),
                        )
                        exitSelectionMode()
                        loadPhotos()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
            .let { dialog ->
                // 删除只在确认这一步用危险色（红字），平时按钮不红。
                dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                    ?.setTextColor(getColor(R.color.album_danger))
            }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024 * 1024 ->
                String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024 / 1024)
            bytes >= 1024L * 1024 ->
                String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024)
            bytes >= 1024L ->
                String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    private fun showMessage(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun View.updateLayoutParamsTopMargin(marginPx: Int) {
        val lp = layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.topMargin != marginPx) {
            lp.topMargin = marginPx
            layoutParams = lp
        }
    }

    private fun View.updateLayoutParamsBottomMargin(marginPx: Int) {
        val lp = layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.bottomMargin != marginPx) {
            lp.bottomMargin = marginPx
            layoutParams = lp
        }
    }

    /**
     * 三列网格的列间距（4dp）：表头（占 3 列）不受影响，左右外缘不留白
     * （外缘靠 RecyclerView 的 16dp 内边距）。
     * 列内分配：左列 left=0/right=3， 中列 left=1/right=2， 右列 left=2/right=0
     * （4dp 按列均分，缝隙恒为 4dp）；行间统一 4dp（bottom 偏移）。
     */
    private class GridSpacingItemDecoration(
        private val spanCount: Int,
        private val spacingPx: Int,
    ) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State,
        ) {
            val position = parent.getChildAdapterPosition(view)
            if (position == RecyclerView.NO_POSITION) return
            val lp = view.layoutParams as? GridLayoutManager.LayoutParams ?: return
            // 表头占整行：不加任何偏移（它的上下间距靠自己的 padding）。
            if (lp.spanSize == spanCount) return
            val column = lp.spanIndex
            outRect.left = column * spacingPx / spanCount
            outRect.right = spacingPx - (column + 1) * spacingPx / spanCount
            outRect.bottom = spacingPx
        }
    }
}
