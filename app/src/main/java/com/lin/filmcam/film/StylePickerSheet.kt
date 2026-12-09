package com.lin.filmcam.film

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.grapheneos.camera.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 摄影风格选择面板（v1.44.0）。
 *
 * 原画模式顶行的常驻风格名按钮（「标准 ▾」）点开的 BottomSheet，
 * 复用项目现有的底片式弹层形式（和相册编辑面板 EditPhotoSheet 同款）。
 *
 * 按现有分组展示：基础 / 底色 / 心情；当前选中的风格有清晰标识
 * （琥珀橙字 + 橙边 + 深灰底 + 加粗，不只靠颜色）。
 *
 * 刻意做成纯文字 chips——和相机插画列表（卡通图 + 代号 + 影调）是
 * 两种概念，样式上能一眼区分。点一个 chip 就切过去（和手势切风格
 * 同一个状态源 filmController），面板随即关掉。
 */
class StylePickerSheet(
    private val context: Context,
    private val currentStyle: Palette.Style,
    private val onStyleSelected: (Palette.Style) -> Unit,
) {

    private lateinit var dialog: BottomSheetDialog

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    fun show() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        // 标题
        root.addView(TextView(context).apply {
            text = context.getString(R.string.film_palette_style_title)
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(context.getColor(R.color.film_text_primary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(4), 0, dp(4), dp(8)) }
        })

        // 分组顺序照苹果挑选器（左→右）：基础在前，底色在中，心情在后。
        val groups = listOf(
            R.string.film_style_group_basic to Palette.Group.STANDARD,
            R.string.film_style_group_undertone to Palette.Group.UNDERTONE,
            R.string.film_style_group_mood to Palette.Group.MOOD,
        )
        for ((groupIndex, pair) in groups.withIndex()) {
            val (labelRes, group) = pair
            val styles = Palette.STYLES.filter { it.group == group }
            if (styles.isEmpty()) continue
            root.addView(makeGroupLabel(context.getString(labelRes), groupIndex == 0))
            // 每行 3 个 chip；最后一行不满 3 个时补透明占位，保持 chip 一样宽。
            for (rowStyles in styles.chunked(3)) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    )
                }
                for (style in rowStyles) {
                    row.addView(makeChip(style, style == currentStyle))
                }
                repeat(3 - rowStyles.size) {
                    row.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                        ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                    })
                }
                root.addView(row)
            }
        }

        val scroll = ScrollView(context).apply { addView(root) }
        dialog = BottomSheetDialog(context)
        dialog.setContentView(scroll)
        dialog.show()
        // 直接全展开（内容不高，半展开会裁掉心情组）。
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.let { sheet ->
                BottomSheetBehavior.from(sheet).state = BottomSheetBehavior.STATE_EXPANDED
            }
    }

    /** 分组小标题（12sp 灰字）。 */
    private fun makeGroupLabel(text: String, first: Boolean): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12f
            setTextColor(context.getColor(R.color.film_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { setMargins(dp(4), if (first) dp(4) else dp(12), dp(4), dp(4)) }
        }

    /** 风格 chip：文字按钮。选中 = 琥珀橙字 + 橙边 + 深灰底 + 加粗。
     * v1.71.0：圆角 10→12dp，统一成 M 档；外面包 RippleDrawable 点按有
     * 涟漪（之前是纯色）；触摸目标补到 48dp（原来约 38dp）。 */
    private fun makeChip(style: Palette.Style, selected: Boolean): TextView =
        TextView(context).apply {
            text = style.nameCn
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            minimumHeight = dp(48)
            setTextColor(if (selected) context.getColor(R.color.film_accent) else context.getColor(R.color.film_text_primary))
            setTypeface(if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
            val content = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor(if (selected) "#292A2D" else "#191A1D"))
                if (selected) {
                    setStroke(dp(1), context.getColor(R.color.film_accent))
                }
            }
            background = RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#22FFFFFF")),
                content,
                null,
            )
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                onStyleSelected(style)
            }
        }
}
