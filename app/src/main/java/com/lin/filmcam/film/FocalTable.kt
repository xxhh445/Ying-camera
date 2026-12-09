package com.lin.filmcam.film

import android.content.Context
import android.util.Log
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 动态焦段表（v1.56.0，多机型适配第二步）。
 *
 * 之前焦段是写死的六档（14 / 24 / 35 / 50 / 85 / 120），只对小米 15 Pro
 * 成立；别的手机装上，按钮还是这六档，裁切还是按 24mm 主摄算，拍出来
 * 就不对。现在启动时按本机实际镜头生成焦段表：
 *
 * 1. 读 LensProbe 的探测结果（缓存的，没有就现场探测一次——只读元数据，
 *    很快；探测失败就回退写死表）。
 * 2. 每颗物理后摄镜头是一档原生档（cropFactor = 1，用变焦倍率换镜头）。
 * 3. 35 / 50 / 85 三档中间焦段，从最近的更广物理镜头裁切
 *    （cropFactor = 底镜头等效 / 目标等效，和以前 35/50/85 从 24mm
 *    裁一个道理；有 70mm 长焦的手机，85mm 就从 70mm 裁，比从主摄裁画质好）。
 * 4. 按钮按这张表生成，有几颗镜头就显示几档，不再固定六个。
 *
 * 等效焦距要贴近标准值：传感器尺寸是厂商报的毫米数，算出来的等效焦距
 * 有零点几毫米误差（比如 15 Pro 主摄算出来约 23.8，标称是 24），所以
 * 先贴到最近的标准值（优先本 App 的六档 14/24/35/50/85/120，
 * 再贴 16/28/70），贴不上（差 > 1.5mm）就保留实测值取整。
 * 这样 15 Pro 生成的表和以前的写死表完全一致（只差超广角变焦请求
 * 0.6x → 0.583x = 14/24 的真实比值，HAL 会按超广角原生视野出片，
 * 实际画面基本没变化）。
 *
 * 主摄判定：等效焦距在 20..35mm 里传感器最大的那颗；都没有就取
 * 传感器最大的那颗；都没有传感器数据就取最接近 24mm 的。
 * 主摄是变焦倍率的分母（zoomRatio = 目标等效 / 主摄等效）。
 *
 * 表在进程内只建一次（FocalTable.tableFor），FilmController 和
 * CamConfig（经由 FilmController 伴生方法）都读同一张表。
 */
object FocalTable {

    private const val TAG = "FocalTable"

    /** 焦段表里的一档。 */
    data class Entry(
        /** pill 上显示的焦段，也是 focalLengthMm。 */
        val equivMm: Int,
        /** 发给 HAL 的变焦倍率 = equivMm / 主摄等效焦距。 */
        val zoomRatio: Float,
        /** 1f = 原生镜头全幅；<1 = 从 baseEquivMm 镜头画面中心裁切。 */
        val cropFactor: Float,
        /** 这一档实际用的物理镜头（等效焦距）。 */
        val baseEquivMm: Int,
        /** pill 上显示的倍率，如 "0.6x" / "2x"。 */
        val zoomLabel: String,
    ) {
        /**
         * 重度数字裁切（保留不足 1/3 画面）：取景框右上角显示
         * 【数字裁切】提醒。以前只有 85mm（24/85 = 0.282）符合；
         * 别的手机上符合哪档由裁切系数决定，不再写死 85mm。
         */
        val isDigitalCrop: Boolean get() = cropFactor < 0.35f
    }

    /** 这张表的数据来源（打日志用）。 */
    enum class Source { CACHED_PROBE, LIVE_PROBE, DEFAULT }

    data class Table(
        val entries: List<Entry>,
        /** 主摄等效焦距（变焦倍率的分母；也是默认焦段）。 */
        val mainEquivMm: Int,
        val source: Source,
    ) {
        val focalLengths: List<Int> get() = entries.map { it.equivMm }
        val croppedFocals: Set<Int>
            get() = entries.filter { it.cropFactor < 1f }.map { it.equivMm }.toSet()

        fun entryFor(mm: Int): Entry? = entries.firstOrNull { it.equivMm == mm }

        /** 最近的一档（持久化的焦段不在表里时回落用）。 */
        fun nearestEntry(mm: Int): Entry =
            entries.minByOrNull { abs(it.equivMm - mm) } ?: entries.first()
    }

    /** 一颗物理镜头的探测数据（等效焦距 + 传感器面积）。 */
    data class PhysicalLens(
        val equivMm: Float,
        val sensorAreaMm2: Float?,
    )

    /**
     * 15 Pro 实测配置（写死表）：探测失败 / 数据不可用时的回退，
     * 也是以前的固定六档（变焦请求沿用以前的手写值 0.6x / 5x）。
     */
    val DEFAULT_ENTRIES: List<Entry> = listOf(
        Entry(14, 0.6f, 1f, 14, "0.6x"),
        Entry(24, 1f, 1f, 24, "1x"),
        Entry(35, 1f, 24f / 35f, 24, "1.5x"),
        Entry(50, 1f, 24f / 50f, 24, "2x"),
        Entry(85, 1f, 24f / 85f, 24, "3.5x"),
        Entry(120, 5f, 1f, 120, "5x"),
    )

    /** 中间焦段档位（从最近的更广物理镜头裁切）。 */
    private val INTERMEDIATE_FOCALS = intArrayOf(35, 50, 85)

    /** 贴近标准值的候选：先贴本 App 的六档，再贴扩展值。 */
    private val SNAP_CANONICAL = intArrayOf(14, 24, 35, 50, 85, 120)
    private val SNAP_EXTENDED = intArrayOf(16, 28, 70)
    private const val SNAP_TOLERANCE_MM = 1.5f

    private var cached: Table? = null

    /**
     * 取本机的焦段表（进程内只建一次）。
     * 来源：缓存的探测结果 → 现场探测一次 → 写死表。
     * 现场探测不存盘——存盘和 Toast 还是走 MainActivity 的首次进入探测。
     */
    fun tableFor(context: Context): Table {
        cached?.let { return it }
        val appContext = context.applicationContext
        val table = try {
            val cachedProbe = LensProbe.loadCached(appContext)
            if (cachedProbe != null && cachedProbe.back.isNotEmpty()) {
                buildFromProbe(cachedProbe, Source.CACHED_PROBE)
                    ?: Table(DEFAULT_ENTRIES, 24, Source.DEFAULT)
            } else {
                val live = LensProbe.probe(appContext)
                buildFromProbe(live, Source.LIVE_PROBE)
                    ?: Table(DEFAULT_ENTRIES, 24, Source.DEFAULT)
            }
        } catch (e: Exception) {
            Log.w(TAG, "FocalTable: build failed, using default", e)
            Table(DEFAULT_ENTRIES, 24, Source.DEFAULT)
        }
        Log.d(TAG, "FocalTable: source=${table.source} main=${table.mainEquivMm}mm " +
            "entries=${table.entries.map { it.equivMm }}")
        cached = table
        return table
    }

    /** 从一次探测结果建表；没有可用物理镜头返回 null（调用方回退写死表）。 */
    fun buildFromProbe(result: LensProbe.LensProbeResult, source: Source): Table? {
        // 逻辑相机本身（physicalIds 非空）排除，只留物理镜头 / 独立相机。
        // 每颗物理镜头的等效焦距列表各成一档（可变长焦镜头可能有多个值）。
        val physicals = result.back
            .filter { it.physicalIds.isEmpty() }
            .flatMap { lens ->
                lens.equivMm.map { equiv ->
                    PhysicalLens(
                        equiv,
                        lens.sensorMm?.let { (w, h) -> w * h },
                    )
                }
            }
        return buildFromPhysicals(physicals, source)
    }

    /**
     * 纯逻辑：物理镜头 → 焦段表（离线可验证，见 workspace/focal_table_replica.py）。
     * 没有可用物理镜头（等效焦距都读不到）返回 null。
     */
    fun buildFromPhysicals(physicals: List<PhysicalLens>, source: Source): Table? {
        // 贴近标准值 → 过滤不合理值 → 同一等效焦距只留一颗（传感器大的优先）。
        val snapped = physicals
            .map { it.copy(equivMm = snapEquiv(it.equivMm).toFloat()) }
            .filter { it.equivMm in 10f..300f }
            .sortedWith(
                compareByDescending<PhysicalLens> { it.sensorAreaMm2 ?: -1f }
                    .thenBy { it.equivMm },
            )
            .distinctBy { it.equivMm }
        if (snapped.isEmpty()) return null

        val main = pickMain(snapped)
        val mainMm = main.equivMm.toInt()
        val entries = mutableListOf<Entry>()

        // 原生档：每颗物理镜头一档，用变焦倍率换镜头，不裁切。
        for (p in snapped.sortedBy { it.equivMm }) {
            val e = p.equivMm.toInt()
            entries += Entry(
                equivMm = e,
                zoomRatio = e.toFloat() / mainMm,
                cropFactor = 1f,
                baseEquivMm = e,
                zoomLabel = zoomLabel(e.toFloat() / mainMm),
            )
        }
        // 中间档：从最近的更广物理镜头裁切（没有更广的镜头就跳过这一档，
        // 比如只有 50mm 一颗镜头的手机就没有 35mm 档）。
        for (s in INTERMEDIATE_FOCALS) {
            if (entries.any { it.equivMm == s }) continue
            val base = snapped.filter { it.equivMm <= s }.maxByOrNull { it.equivMm }
                ?: continue
            val b = base.equivMm.toInt()
            entries += Entry(
                equivMm = s,
                zoomRatio = b.toFloat() / mainMm,
                cropFactor = b.toFloat() / s,
                baseEquivMm = b,
                zoomLabel = zoomLabel(s.toFloat() / mainMm),
            )
        }
        entries.sortBy { it.equivMm }
        return Table(entries, mainMm, source)
    }

    /** 等效焦距贴近标准值（差 ≤ 1.5mm 才贴，贴不上保留实测值取整）。 */
    fun snapEquiv(raw: Float): Int {
        for (set in listOf(SNAP_CANONICAL, SNAP_EXTENDED)) {
            var best: Int? = null
            var bestDiff = Float.MAX_VALUE
            for (c in set) {
                val d = abs(raw - c)
                if (d < bestDiff) {
                    bestDiff = d
                    best = c
                }
            }
            if (best != null && bestDiff <= SNAP_TOLERANCE_MM) return best
        }
        return raw.roundToInt()
    }

    /**
     * 主摄判定：等效焦距在 20..35mm 里传感器最大的那颗；都没有就取
     * 传感器最大的那颗；都没有传感器数据就取最接近 24mm 的。
     */
    private fun pickMain(physicals: List<PhysicalLens>): PhysicalLens {
        val inMainRange = physicals.filter { it.equivMm in 20f..35f }
        val candidates = inMainRange.ifEmpty { physicals }
        val withSensor = candidates.filter { it.sensorAreaMm2 != null }
        if (withSensor.isNotEmpty()) {
            val maxArea = withSensor.maxOf { it.sensorAreaMm2!! }
            val biggest = withSensor.filter { it.sensorAreaMm2 == maxArea }
            if (biggest.size == 1) return biggest[0]
            return biggest.minByOrNull { abs(it.equivMm - 24f) }!!
        }
        return candidates.minByOrNull { abs(it.equivMm - 24f) }!!
    }

    /**
     * 倍率标签（相对主摄）：< 2x 保留一位小数，≥ 2x 取整到 0.5。
     * 15 Pro 上正好还原以前的手写标签：0.6x / 1x / 1.5x / 2x / 3.5x / 5x。
     */
    fun zoomLabel(ratio: Float): String {
        val rounded = if (ratio < 2f) {
            (ratio * 10).roundToInt() / 10f
        } else {
            (ratio * 2).roundToInt() / 2f
        }
        val text = if (rounded == rounded.toInt().toFloat()) {
            rounded.toInt().toString()
        } else {
            // 一位小数或 .5：去掉浮点尾巴（Locale.US，避免某些语言用逗号做小数点）
            "%.1f".format(java.util.Locale.US, rounded)
        }
        return "${text}x"
    }
}
