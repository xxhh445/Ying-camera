# 影 — Android 胶片相机

DAZZ 风格的 Android 胶片相机 App。14 台「相机」，每台有自己的影调（不是滤镜），拍出来就是那台相机的味道。

基于 [GrapheneOS Camera](https://github.com/GrapheneOS/Camera)（MIT）+ CameraX，Kotlin。

## 相机

| 代号 | 影调 | 来源 |
| --- | --- | --- |
| FXN R | 富士暖调 | t3mujinpack LUT（Fuji Pro 400H） |
| FQS R | 富士 Superia | spektrafilm 烘焙（Superia X-Tra 400） |
| CCD R | 千禧卡片 | 参数化 |
| GRD R | GR 街头 | 参数化 |
| D FunS | Kodak Gold 200 | t3mujinpack LUT |
| DQS | Agfa Vista 200 | t3mujinpack LUT |
| S 67 | Kodak Portra 400 | t3mujinpack LUT |
| Classic U | Kodak Ektar 100 | t3mujinpack LUT |
| NT16 | CineStill 800T | spektrafilm 烘焙 |
| CPM35 | Kodak Portra 160NC | t3mujinpack LUT |
| Inst C | 拍立得 | 参数化 |
| KV88 | Fuji Pro 160C | t3mujinpack LUT |
| LEICA | 德味浓郁 | 参数化 |
| HASSELBLAD | 自然真实 | 参数化 |

LUT 在 `app/src/main/assets/luts/`（`.cube`，25³ / 33³）。参数化相机用片内曲线 + 颗粒 + 暗角 + 晕影 + 漏光。

## 功能

- 焦段：14 / 24 / 35 / 50 / 85 / 120mm（35/50/85 为主摄裁切，带裁切框；14/120 切换物理镜头）
- 全自动模式：按场景亮度 / 色温 / 人脸自动选相机和曝光
- 人像保护：人脸区域提亮、防过曝
- 取景器 GPU LUT 预览（所见即所得，API 33+）
- 相机名水印、辅助线、保留原始照片

## 构建

```bash
./gradlew assembleDebug
```

需要 Android SDK（API 37）、JDK 17。首次克隆后先跑一次 `chmod +x gradlew`（文件权限不会随仓库保留）。

产物在 `app/build/outputs/apk/debug/app-debug.apk`。仅 arm64。

## 目录

- `app/` — App 源码（`com.lin.filmcam.film` 是胶片管线：FilmProfile / FilmProcessor / CubeLut / FilmController / AutoMode）
- `base/` — GrapheneOS Camera 基础库（MIT，改动极少）
- `docs/` — 设计文档（V1.x、影调数据、质感优化方案等）
- `reference/` — 参考资料（spektrafilm、t3mujinpack 等，体积大，**不在仓库里**）

## License

MIT（`base/` 沿用 GrapheneOS Camera 的 MIT 协议；LUT 来自 t3mujinpack（MIT）与 spektrafilm 烘焙（CC BY-SA 4.0），见 `docs/`）。
