package com.lin.filmcam.film

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import app.grapheneos.camera.R
import kotlin.math.roundToInt

/**
 * 镜头选择面板（2026-12-11 建，2026-12-12 改非模态）：原画模式「镜头」
 * 按钮点开的底部面板。
 *
 * 实现方式（2026-12-12 第二次修复）：普通覆盖面板，不用
 * BottomSheetBehavior。之前面板可见性由两套状态共同决定——这里的
 * isShowing 标志和 behavior 内部状态机（HIDDEN/COLLAPSED/SETTLING、
 * 延迟 setState、fitToContents 偏移重算、嵌套滚动回调），两轮同步
 * 补丁在真机上仍脱节：点两次才开、选系列后自己退出。现在只有一个
 * 事实来源 isShowing，show()/dismiss() 当场翻转，动画只是
 * translationY 的视觉效果，不参与状态判断：
 * - 点镜头按钮：isShowing 为 false 必开、为 true 必关，冷热一致；
 * - 点系列/档位 chip：没有任何关面板的代码路径，构造上不可能退出；
 * - 点面板外空白：MainActivity 的 dispatchTouchEvent 按面板停稳
 *   区域判定，收起并吃掉这一击（不触发对焦）；
 * - 下滑收起：拖把手/标题区，拖过 35% 高度松手收起，否则弹回；
 * - 返回键、「完成」、再点镜头按钮、切模式、退后台都走 dismiss()。
 *
 * 内容形式（2026-12-12 第二轮点评压缩成两层）：标题行（镜头 +
 * 右上「完成」收起），第一行横排「关 / 黑柔 / 白柔 / 星光」系列
 * chip（带示意图小图，点 = 选这个系列；已在该系列时保持当前档位，
 * 否则用默认档位），第二行只显示当前系列的档位 chips（选「关」
 * 时整行 INVISIBLE 占位，面板高度不跳）。示意图是该镜头的默认档
 * 效果（黑柔 1/4 / 白柔 1/4 / 星光 中），640×480 放
 * drawable-nodpi，只缩小显示。一次只开一个镜头，选新的就替换旧的。
 * 选中状态在面板里原地刷新，不重建列表。
 *
 * 列表直接读 Lenses.ALL：以后加新镜头不用改这里。
 */
class LensPickerSheet(
    private val context: Context,
    private val container: FrameLayout,
    private var currentLensId: String?,
    private var currentLevelId: String?,
    private val onSelected: (lensId: String?, levelId: String?) -> Unit,
    private val onShowingChanged: (Boolean) -> Unit = {},
) {

    /**
     * 面板是否开着——唯一的事实来源。只在 show()/dismiss() 里当场
     * 翻转，动画跑没跑完与它无关。
     */
    var isShowing: Boolean = false
        private set

    /** 当前系列的档位 chip（lensId/levelId），选中变化时原地刷样式。 */
    private val chips = mutableListOf<Triple<String?, String?, TextView>>()

    /** 系列 chip（null = 关）：容器 + 名字，选中变化时原地刷样式。 */
    private val seriesChips = mutableListOf<Triple<String?, LinearLayout, TextView>>()

    /** 第二行档位行容器（选「关」时 INVISIBLE 占位，高度不跳）。 */
    private var levelRow: LinearLayout? = null

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    init {
        // 面板底：深灰 + 顶部 16dp 圆角（全局 L 号圆角），无遮罩靠它
        // 和预览分开；elevation 给一层影子。
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(
                dp(16).toFloat(), dp(16).toFloat(),
                dp(16).toFloat(), dp(16).toFloat(),
                0f, 0f, 0f, 0f,
            )
            setColor(context.getColor(R.color.film_control_bg))
        }
        container.elevation = dp(8).toFloat()
        container.isClickable = true
        container.isFocusable = true
    }

    /** 打开面板。重复调用无副作用；收起动画中途调用则从当前位置滑回。 */
    fun show() {
        if (isShowing) return
        buildContent()
        // 先翻标志再取消动画：收起动画的结束动作靠 isShowing 判断
        // 要不要 GONE，标志已是 true 就不会把刚打开的面板藏掉。
        isShowing = true
        onShowingChanged(true)
        container.animate().cancel()
        if (container.visibility == View.VISIBLE && container.height > 0) {
            // 收起动画还没跑完就重开：从当前位置滑回原位。
            container.animate()
                .translationY(0f)
                .setDuration(250)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            // 冷打开：先放到屏幕外（保证不闪一帧），布局完拿到高度
            // 再从正下方滑入。
            container.visibility = View.VISIBLE
            container.translationY =
                context.resources.displayMetrics.heightPixels.toFloat()
            container.post {
                if (!isShowing) return@post
                container.translationY = container.height.toFloat()
                container.animate()
                    .translationY(0f)
                    .setDuration(250)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    /** 收起面板。标志同步清，动画只是视觉效果，期间点按钮 = 重开。 */
    fun dismiss() {
        if (!isShowing) return
        isShowing = false
        onShowingChanged(false)
        container.animate().cancel()
        if (container.height == 0) {
            container.visibility = View.GONE
            container.translationY = 0f
            return
        }
        container.animate()
            .translationY(container.height.toFloat())
            .setDuration(200)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                // 动画期间被重开（isShowing 又变 true）就不藏。
                if (!isShowing) {
                    container.visibility = View.GONE
                    container.translationY = 0f
                }
            }
            .start()
    }

    /**
     * 触摸点是否在面板停稳后的区域内（贴屏幕底边，屏幕坐标）。
     * 点空白判定用这个：打开动画还没滑到位时，按 chip 停稳位置
     * 点下去也算点在面板里，不会误判成点空白收起。
     */
    fun containsBounds(rawX: Float, rawY: Float): Boolean {
        if (!isShowing || container.height == 0) return false
        val loc = IntArray(2)
        container.getLocationOnScreen(loc)
        val screenH = context.resources.displayMetrics.heightPixels
        val finalTop = screenH - container.height
        return rawX >= loc[0] && rawX < loc[0] + container.width && rawY >= finalTop
    }

    /** 触摸点是否在面板当前实际位置内（动画中途位置，屏幕坐标）。 */
    fun containsCurrentBounds(rawX: Float, rawY: Float): Boolean {
        if (container.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        container.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + container.width &&
            rawY >= loc[1] && rawY < loc[1] + container.height
    }

    private fun select(lensId: String?, levelId: String?) {
        val seriesChanged = lensId != currentLensId
        currentLensId = lensId
        currentLevelId = levelId
        // 换了系列，第二行档位要跟着换（两层布局）。
        if (seriesChanged) buildLevelRow()
        refreshChipStyles()
        onSelected(lensId, levelId)
        // 选中不关面板：这里没有任何关面板的代码，选完直接接着选强度。
    }

    /**
     * 把手/标题区的下滑手势：拖动时面板跟手下移，松手拖过 35%
     * 高度收起，否则弹回原位。chip 区不参与拖拽，点按不受影响。
     */
    private fun attachDragToDismiss(zone: View) {
        var downRawY = 0f
        var startTranslation = 0f
        zone.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // 不让外层 NestedScrollView 把下滑拖拽抢去滚动。
                    zone.parent?.requestDisallowInterceptTouchEvent(true)
                    container.animate().cancel()
                    downRawY = ev.rawY
                    startTranslation = container.translationY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = ev.rawY - downRawY
                    container.translationY = (startTranslation + dy).coerceAtLeast(0f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (container.height > 0 &&
                        container.translationY > container.height * 0.35f
                    ) {
                        dismiss()
                    } else {
                        container.animate()
                            .translationY(0f)
                            .setDuration(200)
                            .setInterpolator(DecelerateInterpolator())
                            .start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun buildContent() {
        chips.clear()
        seriesChips.clear()
        container.removeAllViews()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }

        // 拖拽区：把手 + 标题行，下滑收起从这里拖。
        val dragZone = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        // 拖拽把手：提示这块能下滑收起。
        dragZone.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(2).toFloat()
                setColor(Color.parseColor("#4A4B4F"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(4), 0, dp(8))
            }
        })

        // 标题行：左「镜头」，右上「完成」明确收起入口（2026-12-12
        // 第二轮点评：原来只有小把手，收起方式不明确）。
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        titleRow.addView(TextView(context).apply {
            text = context.getString(R.string.lens_sheet_title)
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(context.getColor(R.color.film_text_primary))
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { setMargins(dp(4), 0, dp(4), 0) }
        })
        titleRow.addView(TextView(context).apply {
            text = context.getString(R.string.lens_done)
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(context.getColor(R.color.film_accent))
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(4), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener { dismiss() }
        })
        dragZone.addView(titleRow)
        attachDragToDismiss(dragZone)
        root.addView(dragZone)

        // 第一行：系列 chips（关 + 全部镜头），带示意图小图。
        // 点系列 = 选这个系列（已在该系列保持当前档位，否则默认档位）；
        // 点「关」= 不用镜头。示意图 56×42dp + centerCrop，只缩小显示。
        val seriesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        seriesRow.addView(makeSeriesChip(null, context.getString(R.string.lens_off), null))
        for (def in Lenses.ALL) {
            seriesRow.addView(makeSeriesChip(def.id, def.nameCn, def.thumbRes))
        }
        root.addView(seriesRow)

        // 第二行：当前系列的档位 chips（选「关」时 INVISIBLE 占位，
        // 面板高度不跳）。换系列时重建这一行。
        levelRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        root.addView(levelRow)
        buildLevelRow()

        val scroll = NestedScrollView(context).apply {
            addView(root)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        container.addView(scroll)
        refreshChipStyles()
    }

    /** 系列 chip：示意图（或镜头图标）+ 名字，选中 = 橙边 + 亮底 + 橙字。 */
    private fun makeSeriesChip(lensId: String?, label: String, thumbRes: Int?): LinearLayout {
        val name = TextView(context).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(0, dp(4), 0, 0) }
        }
        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(8), dp(6), dp(8))
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (lensId == null) {
                    select(null, null)
                } else if (lensId == currentLensId) {
                    // 已在该系列：保持当前档位，只刷样式。
                    refreshChipStyles()
                } else {
                    val def = Lenses.ALL.first { it.id == lensId }
                    select(def.id, def.defaultLevelId)
                }
            }
        }
        chip.addView(ImageView(context).apply {
            if (thumbRes != null) {
                setImageResource(thumbRes)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = context.getString(R.string.lens_thumb_desc, label)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(8).toFloat()
                }
                clipToOutline = true
            } else {
                // 「关」没有示意图，用镜头图标占位，和其他 chip 同高。
                setImageResource(R.drawable.ic_lens)
                scaleType = ImageView.ScaleType.FIT_CENTER
                imageTintList = ColorStateList.valueOf(
                    context.getColor(R.color.film_text_secondary),
                )
                contentDescription = label
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(42)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        })
        chip.addView(name)
        seriesChips.add(Triple(lensId, chip, name))
        return chip
    }

    /** 重建第二行档位 chips（换系列时调用）；选「关」时整行占位隐藏。 */
    private fun buildLevelRow() {
        val row = levelRow ?: return
        row.removeAllViews()
        chips.clear()
        val def = Lenses.ALL.firstOrNull { it.id == currentLensId }
        if (def == null) {
            // 占位：放一颗看不见的 chip 撑住高度，面板不跳。
            row.visibility = View.INVISIBLE
            row.addView(makeChip("", null, null).apply { isClickable = false })
            return
        }
        row.visibility = View.VISIBLE
        val levels = def.levels.filter { it.params != null }
        for (level in levels) {
            row.addView(makeChip(level.label, def.id, level.id))
        }
        repeat((3 - levels.size).coerceAtLeast(0)) {
            row.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            })
        }
    }

    private fun refreshChipStyles() {
        for ((lensId, chip, name) in seriesChips) {
            val selected = lensId == currentLensId
            name.setTextColor(
                if (selected) context.getColor(R.color.film_accent)
                else context.getColor(R.color.film_text_primary),
            )
            name.setTypeface(if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
            applyChipBackground(chip, selected)
        }
        for ((lensId, levelId, chip) in chips) {
            applyChipStyle(chip, lensId == currentLensId && levelId == currentLevelId)
        }
    }

    /** 档位 chip：和 StylePickerSheet 同款（选中 = 琥珀橙字 + 橙边 + 深灰底 + 加粗）。 */
    private fun makeChip(label: String, lensId: String?, levelId: String?): TextView =
        TextView(context).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            isClickable = true
            isFocusable = true
            setOnClickListener { select(lensId, levelId) }
        }.also { chips.add(Triple(lensId, levelId, it)) }

    private fun applyChipStyle(chip: TextView, selected: Boolean) {
        chip.setTextColor(
            if (selected) context.getColor(R.color.film_accent)
            else context.getColor(R.color.film_text_primary),
        )
        chip.setTypeface(if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
        applyChipBackground(chip, selected)
    }

    /** chip 底（系列 chip 和档位 chip 共用）：选中 = 亮一档底 + 橙边。 */
    private fun applyChipBackground(view: View, selected: Boolean) {
        val content = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            // 面板底是 film_control_bg（#191A1D），chip 未选中底要比面板
            // 亮一档才分得开（原来弹窗底更深，chip 用 #191A1D 正好）。
            setColor(Color.parseColor(if (selected) "#3A3B3F" else "#292A2D"))
            if (selected) {
                setStroke(dp(1), context.getColor(R.color.film_accent))
            }
        }
        view.background = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#22FFFFFF")),
            content,
            null,
        )
    }
}
