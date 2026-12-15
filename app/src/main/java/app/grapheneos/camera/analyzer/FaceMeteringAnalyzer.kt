package app.grapheneos.camera.analyzer

import android.graphics.ImageFormat
import android.graphics.RectF
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis.Analyzer
import androidx.camera.core.ImageProxy
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import app.grapheneos.camera.ui.FaceBoxView
import app.grapheneos.camera.ui.activities.MainActivity
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min

/**
 * 预览人脸测光（v1.10.0，人像保护 #6）：拍的时候按脸测光。
 *
 * 做法：预览帧上跑 ML Kit 人脸检测（FAST 模式，节流到 1.5 秒一次），
 * 有脸就把 AE 测光点设到人脸中心——只设 AE（FLAG_AE），不动对焦、
 * 不动白平衡，避免跟用户点按对焦打架；脸没动就不重复设，避免曝光来回跳。
 *
 * 坐标：分析器图像已按显示方向转正（setOutputImageRotationEnabled），
 * 人脸框是转正后的坐标；预览是 FIT_START，按 min(宽比，高比) 缩放、
 * 左上角对齐，所以直接按比例映射到 PreviewView 坐标。
 *
 * 开关：设置里的「人像保护」关了就不测光（每次分析前先查开关）。
 * 组合不支持时 CameraX 会先放弃这个分析器（它加在用例列表最后），
 * 预览和拍照不受影响。检测只在当次拍照会话里用，不保存、不上传。
 *
 * v1.14.0 全自动：同一个分析器顺手测场景亮度 + 冷暖（读 YUV 平面，
 * 每 1.5s 一次，不受人像保护开关影响），交给 MainActivity 做自动决策；
 * 每次检测到人脸都记下时间（lastFaceSeenMs），给全自动的人像识别用。
 */
class FaceMeteringAnalyzer(private val mActivity: MainActivity) : Analyzer {
    companion object {
        private const val TAG = "FaceMeteringAnalyzer"

        /**
         * v1.63.0：场景亮度/冷暖采样的节流间隔（毫秒）。检测本身不再节流
         * （每帧都跑），场景统计不能跟着每帧跑，单独按这个间隔采。
         */
        private const val SCENE_INTERVAL_MS = 1500L

        /**
         * 2026-12-11 功耗（第 4 项）：人脸检测的节流间隔（毫秒）——
         * 每 200ms 最多测一次（约 5Hz）。v1.63.0 改成每帧都测是为了框平滑，
         * 但 ACCURATE 单次检测本身就慢（约 10Hz），每帧测等于一直满负荷；
         * 显示层有 EMA 插值，200ms 一测框也不会跳。场景统计在上面照常
         * 1.5s 跑，不受这个节流影响。
         */
        private const val DETECT_INTERVAL_MS = 200L

        /**
         * v1.63.2：去重阈值——两个框的交并比超过这个值就认为是同一张脸
         * 被报了两次，只留大的。
         */
        private const val NMS_IOU_THRESHOLD = 0.35f

        /**
         * v1.63.4：人脸框最小尺寸（画面宽的比例）。小于这个的框直接丢掉，
         * 不画、不测光、不算看到脸。
         */
        private const val MIN_BOX_FRACTION = 0.08f

        /** 脸中心移动超过 PreviewView 宽度的这个比例，才重新设测光点。 */
        private const val MOVE_THRESHOLD = 0.08f

        /** 测光区域大小：按人脸相对宽度，夹在 0.15..0.6。 */
        private const val METER_SIZE_MIN = 0.15f
        private const val METER_SIZE_MAX = 0.6f

        /** v1.14.0：最近一次在取景里看到人脸的时间（毫秒）。全自动用它判断
         *  是不是人像场景（3 秒内看到过脸 = 有人脸）。只记时间，不存图像。 */
        @Volatile
        var lastFaceSeenMs: Long = 0L
            private set

        /** v1.14.0：场景采样步长（像素），每 8 个像素采一个，全图覆盖就够了。 */
        private const val SCENE_SAMPLE_STEP = 8
    }

    private val detector by lazy {
        val opts = FaceDetectorOptions.Builder()
            // v1.63.3：FAST 改 ACCURATE——FAST 在这间教室里误检太飘，
            // 后脑勺、衣服褶皱都能报出“脸”，而且位置一帧一跳（上一张
            // 还在头上，这一张就滑到后背上了），只靠眼睛过滤兜不住。
            // ACCURATE 严格得多，代价是单次检测变慢（估计 10 Hz 左右）；
            // 检测慢没关系，ImageAnalysis 是 KEEP_ONLY_LATEST（忙时丢帧），
            // 显示层还有 EMA 插值，框照样平滑。
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.15f)
            // v1.63.0：开跟踪，同一张脸在连续帧里保持同一个 trackingId，
            // 显示层靠它做逐脸平滑（多脸不串框）。注意：ML Kit 在 bare FAST
            // 配置下可能忽略 tracking（此时 getTrackingId() 返回 null），
            // 显示层有按中心点最近匹配的兜底，拿不到 ID 也能跟。
            .enableTracking()
            .build()
        FaceDetection.getClient(opts)
    }

    private var lastSceneMs = 0L
    private var lastMeterMs = 0L
    private var lastMeterX = -1f
    private var lastMeterY = -1f
    private var lastDetectMs = 0L

    override fun analyze(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            val mediaImage = image.image ?: return

            // v1.14.0 全自动：测场景亮度 + 冷暖，交给 MainActivity 做自动决策。
            // 只是读亮度/色度，不检测人脸，所以不受人像保护开关影响。
            // v1.63.0：场景统计单独 1.5 s 节流——之前是靠检测的 1.5 s 节流
            // 顺带节的，现在检测每帧都跑，场景统计不能跟着每帧跑。
            if (now - lastSceneMs >= SCENE_INTERVAL_MS) {
                lastSceneMs = now
                computeSceneStats(image)?.let { (lum, warm) ->
                    mActivity.runOnUiThread { mActivity.onSceneAnalyzed(lum, warm) }
                }
            }

            // 2026-12-11 功耗：人脸检测 200ms 最多一次（约 5Hz），其余帧
            // 直接跳过——整个 analyze() 包在 try-finally 里，return 也会关
            // image，不会堵住管线。跳过的帧不更新人脸框，显示层靠上一次的
            // 框 + EMA 平滑顶着。
            if (now - lastDetectMs < DETECT_INTERVAL_MS) return
            lastDetectMs = now

            val rotation = image.imageInfo.rotationDegrees
            val input = InputImage.fromMediaImage(mediaImage, rotation)
            val faces = try {
                // v1.63.0：每帧都检测（之前 1.5 s 节流一次，框只能 1.5 s 跳一次，
                // 再好的平滑也补不出中间的运动）。分析器跑在单线程 executor 上，
                // ImageAnalysis 是 KEEP_ONLY_LATEST：检测忙时新帧自动丢弃、
                // 不排队，检测帧率 = 1/单次检测耗时，天然就是“忙时丢帧”。
                Tasks.await(detector.process(input), 1, TimeUnit.SECONDS)
            } catch (e: Exception) {
                // 检测失败/超时 = 当没脸，清掉取景器上的旧框，别让它一直挂着
                mActivity.runOnUiThread { mActivity.onFacesDetectedInPreview(emptyList()) }
                return
            }
            if (faces.isEmpty()) {
                // 没脸 = 清掉取景器上的人脸框（人脸框开关开着时才画，没脸时本来就是空的）
                mActivity.runOnUiThread { mActivity.onFacesDetectedInPreview(emptyList()) }
                return
            }
            // v1.63.2：只保留能看到眼睛的脸——FAST 模式偶尔会把后脑勺/
            // 头发误认成人脸（截图里一个头上挂了两个框）。没有眼睛的
            // “脸”不是脸：要求左右眼至少一只可检出，侧脸也能过，
            // 后脑勺一定过不了。v1.63.3 检测器已切 ACCURATE，这层过滤留着
            // 当第二道关。下面的框、测光、人像场景识别都只用 realFaces。
            val realFaces = faces.filter { f ->
                f.getLandmark(FaceLandmark.LEFT_EYE) != null ||
                    f.getLandmark(FaceLandmark.RIGHT_EYE) != null
            }
            if (realFaces.isEmpty()) {
                mActivity.runOnUiThread { mActivity.onFacesDetectedInPreview(emptyList()) }
                return
            }
            // v1.14.0：记下最近一次看到脸的时间（给全自动的人像识别用）。
            // 人像保护关着时也记——只是记时间，不设测光点。
            // v1.63.4：移到尺寸过滤之后再记，小到只有 2–5% 画面宽的
            // “脸”（电动车、栏杆上的误检）不算看到脸。

            // 转正后的图像尺寸（ML Kit 的框是转正后的坐标）
            val uprightW: Int
            val uprightH: Int
            if (rotation == 90 || rotation == 270) {
                uprightW = image.height
                uprightH = image.width
            } else {
                uprightW = image.width
                uprightH = image.height
            }
            val pv = mActivity.previewView
            val pvW = pv.width.toFloat()
            val pvH = pv.height.toFloat()
            if (pvW <= 0f || pvH <= 0f || uprightW <= 0 || uprightH <= 0) return
            // FIT_START：按 min(宽比，高比) 缩放，左上角对齐
            val s = min(pvW / uprightW, pvH / uprightH)

            // v1.63.1：前摄镜像——PreviewView 显示的前摄画面是左右镜像的
            // （自拍镜面效果），但 ML Kit 的框是传感器坐标（不镜像）。
            // 后摄两边一致不用翻；前摄必须把 X 翻过来，否则框和测光点都会
            // 左右颠倒（脸在左、框在右）。镜像轴是显示出来的画面宽度
            // uprightW*s（和 pvW 一致，除非画面没铺满 view）。
            val isFrontCamera =
                mActivity.camConfig.lensFacing == CameraSelector.LENS_FACING_FRONT
            val imgW = uprightW * s
            val flipX: (Float) -> Float = { x -> if (isFrontCamera) imgW - x else x }

            // v1.62.0：把人脸框（PreviewView 坐标）交给 MainActivity。
            // 和下面测光点同一套换算；不管人像保护开关，都报（人脸框是独立开关，
            // 在 MainActivity 里按开关决定画不画、提示弹不弹）。
            // v1.63.0：每张脸带 trackingId（enableTracking 开着时同一张脸
            // 多帧同 ID，显示层靠它做逐脸平滑；ML Kit 在 bare FAST 配置下
            // 可能忽略 tracking，此时 id 为 null，显示层改按中心点最近匹配兜底）。
            // 框和测光都只用通过下面两道过滤的（face, target）配对。
            val pairs = realFaces.map { f ->
                val b = f.boundingBox
                val left = flipX(b.left * s)
                val right = flipX(b.right * s)
                f to FaceBoxView.Target(
                    id = f.trackingId,
                    rect = RectF(minOf(left, right), b.top * s, maxOf(left, right), b.bottom * s),
                )
            }
            // v1.63.4：太小的框直接丢掉——室外杂物（电动车、栏杆）会被报成
            // 只有 2–5% 画面宽的“小脸”，框只有十几 dp，圆角 10dp 一画就
            // 成了小圆圈，满屏都是；真脸哪怕在教室后排也有 10% 画面宽以上。
            // 阈值取画面宽的 8%，宽高都要够。
            val bigEnough = pairs.filter { (_, t) ->
                t.rect.width() >= pvW * MIN_BOX_FRACTION &&
                    t.rect.height() >= pvW * MIN_BOX_FRACTION
            }
            // v1.63.2：去重——同一张脸偶尔会被报成两个框（FAST 模式），
            // 重叠度高的只留最大的一个，免得一个头上挂两个框。
            val deduped = bigEnough.sortedByDescending { (_, t) -> t.rect.width() * t.rect.height() }
                .fold(mutableListOf<Pair<Face, FaceBoxView.Target>>()) { kept, p ->
                    if (kept.none { (_, k) -> iou(k.rect, p.second.rect) > NMS_IOU_THRESHOLD }) kept.add(p)
                    kept
                }
            if (deduped.isEmpty()) {
                mActivity.runOnUiThread { mActivity.onFacesDetectedInPreview(emptyList()) }
                return
            }
            lastFaceSeenMs = now
            mActivity.runOnUiThread { mActivity.onFacesDetectedInPreview(deduped.map { it.second }) }

            // 人像保护关了 = 不设测光点（上面的场景分析和人脸记录照常）
            if (!isFaceProtectionEnabled()) return
            // 只取最大的一张脸（通过了眼睛 + 尺寸过滤的）
            val face = deduped.maxByOrNull { (_, t) -> t.rect.width() * t.rect.height() }?.first
                ?: return
            val box = face.boundingBox
            // 测光点也要翻（和框同一个原因；测光工厂吃的是显示坐标，
            // 点按对焦就是这么传的，见 MainActivity 的 meteringPointFactory）
            val cx = flipX(box.centerX() * s)
            val cy = box.centerY() * s
            // 脸没动 + 没过 5 秒 = 不重复设（避免曝光来回跳）
            val moved = lastMeterX < 0f ||
                abs(cx - lastMeterX) > pvW * MOVE_THRESHOLD ||
                abs(cy - lastMeterY) > pvH * MOVE_THRESHOLD
            if (!moved && now - lastMeterMs < 5000L) return

            val meterSize = (box.width().toFloat() / uprightW)
                .coerceIn(METER_SIZE_MIN, METER_SIZE_MAX)
            val factory = SurfaceOrientedMeteringPointFactory(pvW, pvH)
            val point = factory.createPoint(
                cx.coerceIn(0f, pvW),
                cy.coerceIn(0f, pvH),
                meterSize,
            )
            val cameraControl = mActivity.camConfig.camera?.cameraControl ?: return
            cameraControl.startFocusAndMetering(
                FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AE)
                    .disableAutoCancel()
                    .build()
            )
            lastMeterMs = now
            lastMeterX = cx
            lastMeterY = cy
        } catch (e: Exception) {
            // 测光失败（相机还没绑好、设备不支持等）= 静默跳过，绝不影响拍照
            Log.w(TAG, "face metering failed, skip", e)
        } finally {
            image.close()
        }
    }

    /**
     * v1.14.0 全自动：从 YUV 平面测场景亮度 + 冷暖。
     *
     * 亮度 = Y 平面均值 / 255（0..1）。冷暖 = (V 均值 - U 均值) / 128，
     * 夹到 -1..1：暖光（钨丝灯、日落）偏红，V 高 U 低，值为正；
     * 冷光（阴天、阴影）偏蓝，U 高 V 低，值为负；中性光接近 0。
     * 注意相机 AWB 会削弱这个信号（它已经把强色偏纠了一部分回来），
     * 所以 AutoMode 的冷暖阈值取比较小，见 AutoMode 的注释。
     *
     * 采样：每 8 个像素采一个，全图覆盖，1.5 秒一次，量很小。
     * 返回 null = 不是 YUV_420_888 或读不到平面，跳过这次。
     */
    /** 两个矩形的交并比（IoU）：0 = 不重叠，1 = 完全重合。去重用。 */
    private fun iou(a: RectF, b: RectF): Float {
        val iw = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val ih = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (iw <= 0f || ih <= 0f) return 0f
        val inter = iw * ih
        val union = a.width() * a.height() + b.width() * b.height() - inter
        return if (union > 0f) inter / union else 0f
    }

    private fun computeSceneStats(image: ImageProxy): Pair<Float, Float>? {
        val mediaImage = image.image ?: return null
        if (mediaImage.format != ImageFormat.YUV_420_888) return null
        val planes = mediaImage.planes
        if (planes.size < 3) return null
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuf = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        var sumY = 0L
        var countY = 0
        var row = 0
        while (row < height) {
            var col = 0
            while (col < width) {
                val idx = row * yRowStride + col
                if (idx < yBuf.capacity()) {
                    sumY += (yBuf.get(idx).toInt() and 0xFF)
                    countY++
                }
                col += SCENE_SAMPLE_STEP
            }
            row += SCENE_SAMPLE_STEP
        }
        if (countY == 0) return null
        val luminance = sumY.toFloat() / countY / 255f
        // U/V 是半分辨率（YUV_420），按各自的 rowStride / pixelStride 读
        // （pixelStride 可能是 1 也可以是 2，交错排列时要按步长跳）。
        val uvW = (width + 1) / 2
        val uvH = (height + 1) / 2
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride
        var sumU = 0L
        var sumV = 0L
        var countUV = 0
        var uvRow = 0
        while (uvRow < uvH) {
            var uvCol = 0
            while (uvCol < uvW) {
                val uIdx = uvRow * uRowStride + uvCol * uPixelStride
                val vIdx = uvRow * vRowStride + uvCol * vPixelStride
                if (uIdx < uBuf.capacity() && vIdx < vBuf.capacity()) {
                    sumU += (uBuf.get(uIdx).toInt() and 0xFF)
                    sumV += (vBuf.get(vIdx).toInt() and 0xFF)
                    countUV++
                }
                uvCol += SCENE_SAMPLE_STEP
            }
            uvRow += SCENE_SAMPLE_STEP
        }
        if (countUV == 0) return null
        val meanU = sumU.toFloat() / countUV
        val meanV = sumV.toFloat() / countUV
        val warmth = ((meanV - meanU) / 128f).coerceIn(-1f, 1f)
        return luminance to warmth
    }

    /** 设置里的「人像保护」开关；filmController 还没初始化时当作开（默认开）。 */
    private fun isFaceProtectionEnabled(): Boolean {
        return try {
            mActivity.filmController.faceBrightenEnabled
        } catch (e: Exception) {
            // 未初始化（相机先绑、UI 后建）= 默认开
            true
        }
    }
}
