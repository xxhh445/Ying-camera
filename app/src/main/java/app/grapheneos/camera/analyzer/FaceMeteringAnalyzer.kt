package app.grapheneos.camera.analyzer

import android.graphics.ImageFormat
import android.util.Log
import androidx.camera.core.ImageAnalysis.Analyzer
import androidx.camera.core.ImageProxy
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import app.grapheneos.camera.ui.activities.MainActivity
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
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

        /** 两次检测之间至少间隔多久（毫秒），避免一直跑检测耗电、避免 AE 来回跳。 */
        private const val ANALYZE_INTERVAL_MS = 1500L

        /** 两次设测光点之间至少间隔多久（毫秒）。 */
        private const val METER_INTERVAL_MS = 1500L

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
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(0.15f)
            .build()
        FaceDetection.getClient(opts)
    }

    private var lastAnalyzeMs = 0L
    private var lastMeterMs = 0L
    private var lastMeterX = -1f
    private var lastMeterY = -1f

    override fun analyze(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            // 节流：1.5 秒才检测一次
            if (now - lastAnalyzeMs < ANALYZE_INTERVAL_MS) return
            lastAnalyzeMs = now

            val mediaImage = image.image ?: return

            // v1.14.0 全自动：测场景亮度 + 冷暖，交给 MainActivity 做自动决策。
            // 只是读亮度/色度，不检测人脸，所以不受人像保护开关影响。
            computeSceneStats(image)?.let { (lum, warm) ->
                mActivity.runOnUiThread { mActivity.onSceneAnalyzed(lum, warm) }
            }

            val rotation = image.imageInfo.rotationDegrees
            val input = InputImage.fromMediaImage(mediaImage, rotation)
            val faces = try {
                Tasks.await(detector.process(input), 1, TimeUnit.SECONDS)
            } catch (e: Exception) {
                return
            }
            if (faces.isEmpty()) return
            // v1.14.0：记下最近一次看到脸的时间（给全自动的人像识别用）。
            // 人像保护关着时也记——只是记时间，不设测光点。
            lastFaceSeenMs = now
            // 人像保护关了 = 不设测光点（上面的场景分析和人脸记录照常）
            if (!isFaceProtectionEnabled()) return
            // 只取最大的一张脸
            val face = faces.maxByOrNull {
                it.boundingBox.width() * it.boundingBox.height()
            } ?: return
            val box = face.boundingBox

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
            val cx = box.centerX() * s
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
