package app.grapheneos.camera.ui

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.View
import app.grapheneos.camera.ui.activities.MainActivity

/**
 * v1.49.0：九宫格搬进 CropFrameView（只画在成片区域里：全幅满屏、裁切只在框内），
 * 这里不再画东西。view 还留在布局里、显隐逻辑不动，只是什么都不画；
 * MainActivity 里 setMainActivity 的调用保留，省得改调用处。
 * （旧实现的问题：格子线白 alpha 20，淡到看不见，以为辅助线坏了；
 * 而且格子铺满整个取景器，大焦距时框外的格子也是多余的。）
 */
class CustomGrid @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private lateinit var mActivity: MainActivity

    fun setMainActivity(mActivity: MainActivity) {
        this.mActivity = mActivity
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 不画东西：九宫格现在由 CropFrameView 画。
    }
}
