package com.lin.filmcam.film

import android.graphics.ColorMatrix
import kotlin.math.ln
import kotlin.math.pow

/**
 * 色温 / 曝光的全局参数 → ColorMatrix。
 *
 * 自研实现（标准近似算法，不抄任何参考项目的引擎代码）：
 *
 * ## 色温（Kelvin → RGB，Tanner Helland 近似）
 * 先算出色温 K 的光源本身的 RGB，再算 5500K（日光）光源的 RGB，
 * 增益 = 5500K 的分量 / K 的分量（以绿通道归一化为 1）。
 *
 * 方向注意：这里算的是「白平衡设为 K 时相机给画面的补偿」，
 * 不是光源本身的颜色——
 * - K 越低（2500K 钨丝灯暖光），补偿越偏冷（B 增益 > 1，R 增益 < 1）；
 * - K 越高（9000K 冷色日光），补偿越偏暖（R 增益 > 1，B 增益 < 1）。
 * 所以滑条左冷右暖，和 DAZZ 的说法一致（"从左下至右上越来越暖"）。
 * 5500K 时增益全为 1，等于不加色温偏移（和「自动」档等价）。
 *
 * ## 曝光（EV → 增益）
 * 增益 = 2^EV，做成对角亮度矩阵。+2 EV = 4 倍亮，-2 EV = 1/4 亮。
 * v1.2 是后处理曝光（烤片时加），不动相机硬件曝光补偿。
 */
object ColorTemperature {

    /** 日光参考点：增益的锚点，5500K 时矩阵为单位阵。 */
    const val REFERENCE_KELVIN = 5500

    /** 色温滑条范围。 */
    const val MIN_KELVIN = 2500
    const val MAX_KELVIN = 9000

    /** 日光预设 / 冷光预设（和 DAZZ 的预设一致）。 */
    const val DAYLIGHT_KELVIN = 5500
    const val COOL_KELVIN = 7500

    /** 曝光范围（EV），步进 1/3。 */
    const val MIN_EV = -2f
    const val MAX_EV = 2f

    /**
     * 色温矩阵：null（自动）返回单位阵。
     * [kelvin] 2500..9000。
     */
    fun kelvinMatrix(kelvin: Int?): ColorMatrix {
        if (kelvin == null) return ColorMatrix()
        val k = kelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)
        val (r, g, b) = kelvinToRgb(k)
        val (rr, gg, bb) = kelvinToRgb(REFERENCE_KELVIN)
        // 增益 = 参考光源 / 当前光源，绿通道归一化为 1（避免整体亮度漂移）
        val gr = ((rr / r) / (gg / g)).toFloat()
        val gb = ((bb / b) / (gg / g)).toFloat()
        return ColorMatrix(
            floatArrayOf(
                gr, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, gb, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    }

    /** 曝光矩阵：增益 = 2^EV。EV = 0 时为单位阵。 */
    fun exposureMatrix(ev: Float): ColorMatrix {
        val gain = 2f.pow(ev.coerceIn(MIN_EV, MAX_EV))
        return ColorMatrix(
            floatArrayOf(
                gain, 0f, 0f, 0f, 0f,
                0f, gain, 0f, 0f, 0f,
                0f, 0f, gain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        )
    }

    /**
     * Tanner Helland 的 Kelvin→RGB 近似：返回光源本身的 RGB（0..255）。
     * 2500K 偏橙（R 高 B 低），9000K 偏蓝白（B 高）。
     */
    private fun kelvinToRgb(kelvin: Int): Triple<Double, Double, Double> {
        val temp = kelvin / 100.0
        // 红
        val r = if (temp <= 66.0) 255.0
        else (329.698727446 * (temp - 60.0).pow(-0.1332047592)).coerceIn(0.0, 255.0)
        // 绿
        val g = if (temp <= 66.0) {
            (99.4708025861 * ln(temp) - 161.1195681661).coerceIn(0.0, 255.0)
        } else {
            (288.1221695283 * (temp - 60.0).pow(-0.0755148492)).coerceIn(0.0, 255.0)
        }
        // 蓝
        val b = when {
            temp >= 66.0 -> 255.0
            temp <= 19.0 -> 0.0
            else -> (138.5177312231 * ln(temp - 10.0) - 305.0447927307).coerceIn(0.0, 255.0)
        }
        return Triple(r, g, b)
    }
}
