package com.lin.filmcam.film

import android.graphics.Bitmap
import kotlin.math.roundToInt

/**
 * 3D LUT（.cube 格式）。
 *
 * 这是未来「导入滤镜」的口子：
 * - 用户可以放一个 .cube 文件进来（从 DaVinci / Photoshop / Darkroom 等导出），
 *   [CubeLut.parse] 解析后用 [applyTo] 烤进照片；
 * - 内置档案也可以用 [FilmProfile.toCubeLut] 采样成 LUT，导出分享。
 *
 * 参考：
 * - Delectible/Darkroom：FilmProfile 算出 33³ 3D LUT 再应用；
 * - VirtuaTOA/Spektrafilm-android：28 个胶片档案，本质上也是 LUT + 参数；
 * - cats-oss/android-gpuimage：内置 LUT 滤镜。
 *
 * .cube 格式（Adobe / Iridas）：
 *   # 注释
 *   TITLE "名字"
 *   LUT_3D_SIZE 33
 *   DOMAIN_MIN 0.0 0.0 0.0
 *   DOMAIN_MAX 1.0 1.0 1.0
 *   0.000000 0.000000 0.000000   <- R G B，每行一个格点
 *   ...
 * 格点顺序：R 最快，G 其次，B 最慢（即先遍历 R，再 G，再 B）。
 */
class CubeLut(
    val title: String,
    val size: Int,
    /** 展平的格点数据，长度 size³ × 3，顺序为 (b * size + g) * size + r。 */
    val data: FloatArray,
) {
    init {
        require(size >= 2) { "LUT size must be >= 2" }
        require(data.size == size * size * size * 3) {
            "data size ${data.size} != ${size * size * size * 3}"
        }
    }

    /**
     * 三线性插值采样，写进 [out]（长度 >= 3），不分配新数组。
     * 给 FilmProcessor 的逐像素遍历用：每像素调 sample() 会 new 一个
     * FloatArray，1200 万像素就是 1200 万次分配，GC 会卡死。
     * 输入输出均为 0..1。
     */
    fun sampleInto(r: Float, g: Float, b: Float, out: FloatArray) {
        val max = (size - 1).toFloat()
        val rf = (r.coerceIn(0f, 1f) * max)
        val gf = (g.coerceIn(0f, 1f) * max)
        val bf = (b.coerceIn(0f, 1f) * max)
        val r0 = rf.toInt().coerceAtMost(size - 2)
        val g0 = gf.toInt().coerceAtMost(size - 2)
        val b0 = bf.toInt().coerceAtMost(size - 2)
        val r1 = r0 + 1
        val g1 = g0 + 1
        val b1 = b0 + 1
        val fr = rf - r0
        val fg = gf - g0
        val fb = bf - b0

        fun at(rr: Int, gg: Int, bb: Int, ch: Int): Float =
            data[((bb * size + gg) * size + rr) * 3 + ch]

        for (ch in 0..2) {
            val c000 = at(r0, g0, b0, ch)
            val c100 = at(r1, g0, b0, ch)
            val c010 = at(r0, g1, b0, ch)
            val c110 = at(r1, g1, b0, ch)
            val c001 = at(r0, g0, b1, ch)
            val c101 = at(r1, g0, b1, ch)
            val c011 = at(r0, g1, b1, ch)
            val c111 = at(r1, g1, b1, ch)
            val x00 = c000 + (c100 - c000) * fr
            val x10 = c010 + (c110 - c010) * fr
            val x01 = c001 + (c101 - c001) * fr
            val x11 = c011 + (c111 - c011) * fr
            val y0 = x00 + (x10 - x00) * fg
            val y1 = x01 + (x11 - x01) * fg
            out[ch] = y0 + (y1 - y0) * fb
        }
    }

    /** 三线性插值采样。输入输出均为 0..1。 */
    fun sample(r: Float, g: Float, b: Float): FloatArray {
        val max = (size - 1).toFloat()
        val rf = (r.coerceIn(0f, 1f) * max)
        val gf = (g.coerceIn(0f, 1f) * max)
        val bf = (b.coerceIn(0f, 1f) * max)
        val r0 = rf.toInt().coerceAtMost(size - 2)
        val g0 = gf.toInt().coerceAtMost(size - 2)
        val b0 = bf.toInt().coerceAtMost(size - 2)
        val r1 = r0 + 1
        val g1 = g0 + 1
        val b1 = b0 + 1
        val fr = rf - r0
        val fg = gf - g0
        val fb = bf - b0

        fun at(rr: Int, gg: Int, bb: Int, ch: Int): Float =
            data[((bb * size + gg) * size + rr) * 3 + ch]

        val out = FloatArray(3)
        for (ch in 0..2) {
            val c000 = at(r0, g0, b0, ch)
            val c100 = at(r1, g0, b0, ch)
            val c010 = at(r0, g1, b0, ch)
            val c110 = at(r1, g1, b0, ch)
            val c001 = at(r0, g0, b1, ch)
            val c101 = at(r1, g0, b1, ch)
            val c011 = at(r0, g1, b1, ch)
            val c111 = at(r1, g1, b1, ch)
            val x00 = c000 + (c100 - c000) * fr
            val x10 = c010 + (c110 - c010) * fr
            val x01 = c001 + (c101 - c001) * fr
            val x11 = c011 + (c111 - c011) * fr
            val y0 = x00 + (x10 - x00) * fg
            val y1 = x01 + (x11 - x01) * fg
            out[ch] = y0 + (y1 - y0) * fb
        }
        return out
    }

    /**
     * 把 LUT 应用到整张位图（逐像素三线性插值，纯 Kotlin，慢）。
     * 仅用于用户导入的 .cube；内置档案走 FilmProcessor 的快速路径
     * （ColorMatrix + 曲线 LUT + 单次像素遍历）。
     */
    fun applyTo(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = p ushr 24
            val out = sample(
                ((p shr 16) and 0xFF) / 255f,
                ((p shr 8) and 0xFF) / 255f,
                (p and 0xFF) / 255f,
            )
            pixels[i] = (a shl 24) or
                ((out[0] * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                ((out[1] * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                (out[2] * 255f).roundToInt().coerceIn(0, 255)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    companion object {
        /** 从 .cube 文本解析。解析失败抛 IllegalArgumentException。 */
        fun parse(text: String): CubeLut {
            var title = "Imported LUT"
            var size = 0
            var domainMin = floatArrayOf(0f, 0f, 0f)
            var domainMax = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                when {
                    line.startsWith("TITLE") -> {
                        title = line.removePrefix("TITLE").trim().trim('"')
                    }
                    line.startsWith("LUT_3D_SIZE") -> {
                        size = line.removePrefix("LUT_3D_SIZE").trim().toInt()
                        require(size in 2..256) { "LUT_3D_SIZE out of range: $size" }
                    }
                    line.startsWith("DOMAIN_MIN") -> {
                        domainMin = parseTriple(line.removePrefix("DOMAIN_MIN"))
                    }
                    line.startsWith("DOMAIN_MAX") -> {
                        domainMax = parseTriple(line.removePrefix("DOMAIN_MAX"))
                    }
                    line.startsWith("LUT_1D_SIZE") -> {
                        throw IllegalArgumentException("1D LUT not supported (need 3D)")
                    }
                    else -> {
                        // 数据行：R G B
                        val parts = line.split(Regex("\\s+"))
                        require(parts.size == 3) { "bad LUT data line: $line" }
                        values.add(parts[0].toFloat())
                        values.add(parts[1].toFloat())
                        values.add(parts[2].toFloat())
                    }
                }
            }
            require(size > 0) { "missing LUT_3D_SIZE" }
            require(values.size == size * size * size * 3) {
                "data rows ${values.size / 3} != ${size * size * size}"
            }
            // 归一化到 DOMAIN
            val data = FloatArray(values.size)
            for (i in values.indices) {
                val ch = i % 3
                val span = domainMax[ch] - domainMin[ch]
                data[i] = if (span == 0f) values[i]
                else (values[i] - domainMin[ch]) / span
            }
            return CubeLut(title, size, data)
        }

        private fun parseTriple(s: String): FloatArray {
            val parts = s.trim().split(Regex("\\s+"))
            require(parts.size == 3) { "bad domain: $s" }
            return floatArrayOf(parts[0].toFloat(), parts[1].toFloat(), parts[2].toFloat())
        }

        /**
         * 用一个采样函数生成 LUT：对每个格点 (r, g, b) 调用 [sampler] 得到输出。
         * 内置档案用它把参数采样成标准 LUT（可导出、可与 .cube 导入对称）。
         */
        fun generate(size: Int, sampler: (r: Float, g: Float, b: Float) -> FloatArray): CubeLut {
            val data = FloatArray(size * size * size * 3)
            var idx = 0
            for (b in 0 until size) {
                for (g in 0 until size) {
                    for (r in 0 until size) {
                        val out = sampler(
                            r / (size - 1).toFloat(),
                            g / (size - 1).toFloat(),
                            b / (size - 1).toFloat(),
                        )
                        data[idx++] = out[0].coerceIn(0f, 1f)
                        data[idx++] = out[1].coerceIn(0f, 1f)
                        data[idx++] = out[2].coerceIn(0f, 1f)
                    }
                }
            }
            return CubeLut("Generated", size, data)
        }
    }
}
