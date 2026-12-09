package com.lin.filmcam.album

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.grapheneos.camera.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lin.filmcam.film.AiLutRetouch
import com.lin.filmcam.film.AiStyle
import com.lin.filmcam.film.FilmProcessor
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * AI 修图流程（拍摄自动触发和相册入口共用同一套；v1.71.0 起走端侧 LUT 模型，
 * 不再调云端接口、不再上传照片）：
 *
 * 端侧推理一张 1024px 预览 → 前后对比浮层（修后图 + 强度滑杆 + 点图切换 /
 * 长按看原片）→ 点「保留修好的」才全分辨率重渲染并替换照片文件、更新数据库。
 *
 * - 点「还是原片」什么都不改；推理失败就 toast，不崩溃、不改照片。
 * - 同一张照片同时只跑一趟（running 集合防重复提交；拍完自动触发时
 *   用户又在相册点了同一张也不会跑两趟）。
 * - 拍摄流可以传一个 AnalyzingListener：MainActivity 在分析期间全屏显示
 *   分析动画并锁快门，流程在对比框出现/失败时回调，让 MainActivity 收起
 *   覆盖层、解锁；用户切模式或按返回可取消（cancel() 置标志位，迟到的
 *   结果直接丢掉）。
 * - 2026-12-07 事故教训：分析线程和保留线程整体包 try/catch Throwable，
 *   任何失败都在主线程弹 ai_failed；点保留失败时降到 2048 重试一次。
 * - 应用后的写库逻辑和 PhotoDetailActivity.applyEdit 同一套：写回成片文件、
 *   清缩略图缓存、更新尺寸/大小、isExported 清掉（系统相册里的旧导出是
 *   旧影调了）、强度 + 模型名写进 editRecipe 的 ai 字段。
 * - 点「保留」全分辨率渲染要几秒：弹一个不可取消的等待提示（ai_processing
 *   文案 + 转圈），跑完/失败都关掉，别让用户以为卡死。
 */
object AiRetouchFlow {
    private const val TAG = "AiRetouchFlow"
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 正在跑 AI 的照片 id（防重复提交；浮层关掉/失败时移除）。 */
    private val running = mutableSetOf<Long>()

    /** 用户取消中的一趟（切模式/按返回）：后台线程看到就丢掉迟到的结果。 */
    private val cancelled = mutableSetOf<Long>()

    /**
     * 分析过程的生命周期回调（都在主线程调；只给拍摄流用，相册流传 null）。
     * MainActivity 靠它收起全屏分析覆盖层、解锁快门。
     */
    interface AnalyzingListener {
        /** 对比框即将弹出：调用方先收起分析覆盖层，流程随即弹框（同一帧，不闪）。 */
        fun onCompareReady()
        /** 分析失败（推理/渲染/其他）：调用方收起覆盖层、解锁快门。 */
        fun onFailed()
    }

    /** 取消一趟正在跑的分析（只对还在 running 里的 id 有效；结果出来也丢掉）。 */
    fun cancel(photoId: Long) {
        synchronized(running) {
            if (photoId in running) {
                synchronized(cancelled) { cancelled.add(photoId) }
            }
        }
    }

    private fun isCancelled(photoId: Long): Boolean =
        synchronized(cancelled) { photoId in cancelled }

    /**
     * 入口：拍摄自动触发或相册点按钮。
     * 没底片的照片调了也没用，调用方（相册按钮只在有底片时显示）已经拦过，
     * 这里再守一道。onApplied 在「保留修好的」写库成功后在主线程回调，
     * 调用方刷新自己的界面（拍摄页刷缩略图、详情页刷当前照片）。
     * [listener] 只给拍摄流用：分析动画的收起/解锁都走它（主线程回调）。
     */
    fun start(
        activity: Activity,
        photo: Photo,
        onApplied: (Photo) -> Unit = {},
        listener: AnalyzingListener? = null,
    ) {
        if (photo.origFilePath == null || !File(photo.origFilePath).exists()) {
            Toast.makeText(activity, R.string.ai_failed, Toast.LENGTH_SHORT).show()
            listener?.onFailed()
            return
        }
        synchronized(running) {
            if (!running.add(photo.id)) {
                Toast.makeText(activity, R.string.ai_processing, Toast.LENGTH_SHORT).show()
                return
            }
        }
        Toast.makeText(activity, R.string.ai_processing, Toast.LENGTH_SHORT).show()
        thread {
            try {
                // 预览只要 1024px（够看清修图效果，快）；全分辨率等点了保留再跑。
                // before = 底片原片（AI 只修原片，对比的基准也是原片）；
                // after = 模型输出（100% 强度），滑杆只改混合比例，不重新推理。
                // 风格在推理这一刻定下来（后面存配方时记这个模型名；对比框开着
                // 的时候相机页的风格按钮点不到，所以推理和保存不会串风格）。
                val styleUsed = AiLutRetouch.currentStyle(activity.applicationContext)
                val beforeBmp = AiLutRetouch.decodeOriginal(photo, 1024)
                val afterBmp = beforeBmp?.let {
                    AiLutRetouch.enhanceBitmap(activity.applicationContext, it)
                }
                // 用户中途取消（切模式/按返回）：迟到的结果直接丢掉，
                // 不弹框、不提示、不回调（调用方已经自己收了覆盖层）。
                if (isCancelled(photo.id)) {
                    beforeBmp?.recycle()
                    afterBmp?.recycle()
                    finish(photo.id)
                    return@thread
                }
                mainHandler.post {
                    if (isCancelled(photo.id)) {
                        beforeBmp?.recycle()
                        afterBmp?.recycle()
                        finish(photo.id)
                        return@post
                    }
                    if (activity.isFinishing || activity.isDestroyed) {
                        beforeBmp?.recycle()
                        afterBmp?.recycle()
                        finish(photo.id)
                        return@post
                    }
                    if (beforeBmp == null || afterBmp == null) {
                        finish(photo.id)
                        Toast.makeText(activity, R.string.ai_failed, Toast.LENGTH_SHORT).show()
                        listener?.onFailed()
                        return@post
                    }
                    // 对比框要出来了：先让调用方收起分析覆盖层，再弹框，
                    // 两步在同一个 post 里做，中间不经过下一帧，不闪黑屏/预览。
                    listener?.onCompareReady()
                    showCompareDialog(activity, photo, beforeBmp, afterBmp, onApplied, styleUsed)
                }
            } catch (t: Throwable) {
                // 兜底：分析线程里任何错（包括 OOM 这种 Error）都不能悄悄死，
                // 一定弹失败提示、通知调用方收覆盖层（2026-12-07 事故教训）。
                Log.w(TAG, "AI analysis failed for photo ${photo.id}", t)
                finish(photo.id)
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, R.string.ai_failed, Toast.LENGTH_SHORT).show()
                    }
                    listener?.onFailed()
                }
            }
        }
    }

    /**
     * 前后对比浮层：修后图 + 强度滑杆 + 两种看原片的手势。
     * - 点图片：切换看原片 / 修后；按住图片：看原片，松手回修后。
     * - 滑杆拖动实时重混预览（只重画 1024 预览图，不重新推理，跟手不卡）；
     *   滑杆和图片是两个独立控件，触摸不互相抢。
     * 浮层关掉（任何一种方式）就回收三张预览图、把照片 id 从 running 里拿掉；
     * 点「保留」时按当前强度写盘（重新从底片全分辨率渲染，不用预览图）。
     */
    private fun showCompareDialog(
        activity: Activity,
        photo: Photo,
        beforeBmp: Bitmap,
        afterBmp: Bitmap,
        onApplied: (Photo) -> Unit,
        styleUsed: AiStyle,
    ) {
        val ctx = activity
        val density = ctx.resources.displayMetrics.density
        var intensity = 1f
        var showingAfter = true

        // 混合显示图：复用同一张位图，滑杆拖动时只往里重画，不重新分配
        // （Canvas 两笔：原片打底 + 修后按强度盖上去；1024 图一两毫秒，跟手）。
        val displayBmp = Bitmap.createBitmap(
            beforeBmp.width, beforeBmp.height, Bitmap.Config.ARGB_8888)
        val blendPaint = Paint()
        fun redrawDisplay() {
            val canvas = Canvas(displayBmp)
            canvas.drawBitmap(beforeBmp, 0f, 0f, null)
            blendPaint.alpha = (intensity.coerceIn(0f, 1f) * 255f).toInt()
            canvas.drawBitmap(afterBmp, 0f, 0f, blendPaint)
            // ImageView 正显示这张图：原地重画后调用方 invalidate 即可，不用换对象。
        }
        redrawDisplay()

        val imageView = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                // v1.71.0：图片高 52%→48% 屏高，短屏上给滑杆/提示/按钮留余量。
                (ctx.resources.displayMetrics.heightPixels * 0.48).toInt(),
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
            adjustViewBounds = true
            setImageBitmap(displayBmp)
        }
        fun refreshImage() {
            imageView.setImageBitmap(if (showingAfter) displayBmp else beforeBmp)
        }
        // 长按看原片：按下 300ms 还没抬起 = 长按，切到原片；松手回修后。
        // 300ms 内抬起 = 点按，切换原片/修后。只用触摸监听，不用 click，
        // 和点按不双重触发；滑杆是另一个控件，触摸不会抢到这里。
        var longPressFired = false
        val longPressRunnable = Runnable {
            longPressFired = true
            imageView.setImageBitmap(beforeBmp)
        }
        imageView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressFired = false
                    imageView.postDelayed(longPressRunnable, 300L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    imageView.removeCallbacks(longPressRunnable)
                    if (longPressFired) {
                        refreshImage()
                    } else {
                        showingAfter = !showingAfter
                        refreshImage()
                    }
                    true
                }
                else -> true
            }
        }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * density).toInt()
            setPadding(pad, pad, pad, 0)
        }
        root.addView(imageView)
        val intensityLabel = TextView(ctx).apply {
            text = ctx.getString(R.string.ai_intensity, 100)
            textSize = 14f
            setTextColor(ctx.getColor(R.color.film_text_primary))
            // v1.71.0：标签定宽 80dp——“强度 100%”→“强度 5%”时宽度变化，
            // 之前拖动滑杆会左右伸缩；定宽后滑杆位置不动。
            layoutParams = LinearLayout.LayoutParams(
                (80 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val seekBar = SeekBar(ctx).apply {
            max = 100
            progress = 100
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sliderRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padTop = (12 * density).toInt()
            setPadding(0, padTop, 0, 0)
        }
        sliderRow.addView(intensityLabel)
        sliderRow.addView(seekBar)
        root.addView(sliderRow)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                intensity = progress / 100f
                intensityLabel.text = ctx.getString(R.string.ai_intensity, progress)
                redrawDisplay()
                if (showingAfter) imageView.invalidate()
            }

            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        val hintView = TextView(ctx).apply {
            text = ctx.getString(R.string.ai_compare_hint)
            textSize = 12f
            setTextColor(ctx.getColor(R.color.film_text_secondary))
            gravity = Gravity.CENTER
            val pad = (8 * density).toInt()
            setPadding(0, pad, 0, 0)
        }
        root.addView(hintView)

        // v1.71.0：根布局包一层 ScrollView——内容（图 + 滑杆 + 提示 + 标题 +
        // 按钮）约占屏高 48% + 260dp，短屏或字体放大时顶出屏幕也能滑着看。
        val scrollView = ScrollView(ctx).apply { addView(root) }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.ai_retouch)
            .setView(scrollView)
            .setPositiveButton(R.string.ai_keep) { _, _ ->
                applyResult(activity, photo, intensity, onApplied, styleUsed)
            }
            .setNegativeButton(R.string.ai_keep_original, null)
            .setOnDismissListener {
                imageView.removeCallbacks(longPressRunnable)
                beforeBmp.recycle()
                afterBmp.recycle()
                displayBmp.recycle()
                finish(photo.id)
            }
            .setCancelable(true)
            .show()
    }

    /**
     * 点「保留修好的」：按当前强度全分辨率重渲染并替换照片文件、更新数据库
     * （和 PhotoDetailActivity.applyEdit 同一套写库逻辑）。
     * 失败只 toast，不动原片。全分辨率渲染要几秒：弹一个不可取消的
     * 等待提示（复用现有的 ai_processing 文案 + 一个转圈），跑完/失败都
     * 关掉，别让用户以为卡死。
     * 2026-12-07 事故：整个线程体包 try/catch Throwable（Error 也接住），
     * 任何失败都在主线程弹 ai_failed，绝不再静默死；全分辨率失败时
     * 先 System.gc() 回收上一轮的满幅位图，再降到 2048 重试一次。
     */
    private fun applyResult(
        activity: Activity,
        photo: Photo,
        intensity: Float,
        onApplied: (Photo) -> Unit,
        styleUsed: AiStyle,
    ) {
        Toast.makeText(activity, R.string.ai_processing, Toast.LENGTH_SHORT).show()
        // 对比浮层点「保留」后才跑这里；等待框在主线程建，关的时候也要回主线程。
        val progressDialog = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.ai_processing)
            .setView(android.widget.ProgressBar(activity).apply {
                isIndeterminate = true
                val pad = (24 * activity.resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, 0)
            })
            .setCancelable(false)
            .show()
        val dismissProgress = {
            mainHandler.post {
                try {
                    if (progressDialog?.isShowing == true) progressDialog.dismiss()
                } catch (_: Exception) {
                }
            }
        }
        var failedReported = false
        val failOnMain = {
            // 失败只报一次（写库抛错等极端情况别连弹两个 ai_failed）。
            if (!failedReported) {
                failedReported = true
                dismissProgress()
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, R.string.ai_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        thread {
            try {
                var bytes = AiLutRetouch.render(
                    activity.applicationContext, photo, intensity,
                    FilmProcessor.MAX_DIMENSION)
                if (bytes == null) {
                    System.gc()
                    bytes = AiLutRetouch.render(
                        activity.applicationContext, photo, intensity, 2048)
                }
                if (bytes == null) {
                    failOnMain()
                    return@thread
                }
                try {
                    FileOutputStream(File(photo.filePath)).use { it.write(bytes) }
                } catch (e: Exception) {
                    Log.w(TAG, "failed to write AI retouched photo ${photo.id}", e)
                    failOnMain()
                    return@thread
                }
                ThumbnailLoader.evict(photo.filePath)
                val bounds = ThumbnailLoader.decodeBounds(photo.filePath)
                val updated = photo.copy(
                    width = bounds?.first ?: photo.width,
                    height = bounds?.second ?: photo.height,
                    fileSize = File(photo.filePath).length(),
                    isExported = false,
                    exportedUri = null,
                    editRecipe = EditRecipe.withAi(photo.editRecipe, intensity, styleUsed.modelName),
                )
                AlbumRepository.updatePhoto(activity.applicationContext, updated)
                dismissProgress()
                mainHandler.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        Toast.makeText(activity, R.string.ai_applied, Toast.LENGTH_SHORT).show()
                    }
                    onApplied(updated)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "AI apply failed for photo ${photo.id}", t)
                failOnMain()
            }
        }
    }

    private fun finish(photoId: Long) {
        synchronized(running) { running.remove(photoId) }
        synchronized(cancelled) { cancelled.remove(photoId) }
    }
}
