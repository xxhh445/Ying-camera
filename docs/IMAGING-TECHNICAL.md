# 「影」成像系统技术说明

> 面向需要接手 / 评审成像代码的工程师。本文只讲成像（拍摄、滤镜、调色、焦段、存储），不讲 UI 布局。
> 代码版本：v1.50.0（versionCode 59），2026-11-30。包名 `com.lin.filmcam`，基于 GrapheneOS Camera（MIT）+ CameraX 1.7.0。
> 源码位置：`~/workspace/projects/film-camera/`（本文所有路径均为该项目内的相对路径）。

---

## 1. 总览：两条管线，一套参数

成像分两条管线，**参数同源、实现不同**：

| | 取景预览（Preview） | 成片（Capture） |
|---|---|---|
| 目的 | 实时所见即所得 | 最终 JPEG |
| 实现 | GPU `RenderEffect`（AGSL shader，API 33+）+ 轻量叠加层 | CPU 逐像素管线 `FilmProcessor.process()` |
| 滤镜 | 3D LUT 经 AGSL 三线性插值实时采样；无 LUT 的档案用色罩 + 暗角 + 颗粒浮层近似 | 同一套 `FilmProfile`，完整逐像素管线（曲线、颗粒、光晕、漏光、锐化） |
| 调色盘 | `PalettePreviewEffect`，与成片同一个 `Palette.colorMatrix()` | `ImageSaver.applyPalette()`，同一个矩阵 |
| 帧率 | 实时（GPU） | 秒级（取决于分辨率与机型；4 线程并行，见 §3.7） |

**关键结论**：预览和成片不是同一份代码。预览是近似（尤其颗粒、光晕、漏光只在成片里真实计算），所以预览与成片在颗粒密度、光晕强度上会有可察觉的差异；这是已知取舍，不是 bug。调色盘的色调/色彩/强度是唯一在两条管线里逐数相同的量。

---

## 2. 拍摄链路：从按下快门到落盘

```
按下快门
  → ImageCapturer.takePicture()            # 锁定本次拍摄的全部参数
  → CameraX ImageCapture 输出原生 JPEG（YUV → JPEG，jpegQuality 来自 ImageCapture 配置）
  → ImageSaver.save()
      ├─ EXIF 处理（processExif）：方向、位置、时间
      ├─ 焦段裁切（cropCenterRegion，见 §7）：35/50/85mm 只解码中心区域
      ├─ 胶片管线 applyFilm()（相机模式，或原画+叠加时）   → §3
      ├─ 调色盘 applyPalette()（原画模式且盘起作用时）     → §5
      ├─ 写入相册目录（默认存储位置时）
      ├─ keepOriginal 开时再存一张未处理底片（_orig）
      └─ 记入 Room 相册数据库（Photo 表）
```

### 2.1 拍摄瞬间锁定的参数（ImageCapturer）

`ImageCapturer` 在快门瞬间从 `FilmController` 取值，之后再改 UI 不会影响这张照片：

| 参数 | 来源 | 说明 |
|---|---|---|
| `filmLook`（FilmProfile?） | 当前选中的相机；原画模式为 `null`，除非叠加了一台相机（此时传叠加相机的 profile） | `null` = 不跑胶片管线 |
| `filmTempKelvin`（Int?） | 色温滑杆，`null` = 自动 | 2500–9000 K，见 §6.1 |
| `filmExposureEv`（Float） | 曝光，−2…+2 EV | 后处理增益，见 §6.2 |
| `paletteTone / paletteColor / paletteIntensity / paletteWarmth` | 调色盘当前值 | **仅原画模式传真实值；相机模式传 0**（两种模式严格独立） |
| `paletteStyleId`、`overlayCameraId` | 当前风格 id、叠加相机 id | 只记入数据库，供相册二次换滤镜用 |
| 人脸遮罩 / faceEv | `FaceBrighten.detect()` 在 `applyFilm` 内实时算出 | 见 §8 |

**模式独立性**：相机模式只用胶片管线，不用调色盘；原画模式只用调色盘，不用胶片管线；只有用户在原画模式里点了「叠加」并选了一台相机，才是「胶片在前、调色盘在后」的叠加态。叠加照片的水印与文件名后缀取叠加相机的名字。

### 2.2 失败回退

胶片管线或调色盘任一环节抛异常，**不丢照片**：`ImageSaver` 捕获异常后回退到处理前的 JPEG（胶片失败回退到原生 JPEG，调色盘失败回退到套盘前的成片），并写警告日志。

---

## 3. 胶片管线：FilmProcessor.process()

入口：`app/src/main/java/com/lin/filmcam/film/FilmProcessor.kt`，`object FilmProcessor`。

输入是一张已按 EXIF 方向转正的 `ARGB_8888` Bitmap；输出一张新 Bitmap（输入会被回收）。处理上限：**长边 4096 px**（`MAX_DIMENSION`），超出的先按 2 的幂下采样再处理（50MP 原图直接解码要 200MB+ 内存）。

### 3.1 阶段顺序（固定，不可调换）

```
0.  柔焦（soften，仅 CCD R）：色调之前把原图轻微模糊（3×3 盒式，半径 1）
0.5 边角柔焦副本（cornerSoften，仅一次性）：低分辨率模糊副本，供主遍历混合
1.  线性色调：白平衡 × ColorMatrix（饱和/色温/对比/亮度）
    → 用户色温矩阵（kelvinMatrix）→ 用户曝光增益（exposureMatrix，2^EV）
    ※ 有 3D LUT 时，档案自己的色调矩阵跳过（LUT 里已经有了），只保留用户色温/曝光
2.  曲线/LUT + 闪光 + 后期染色 + 颗粒 + 暗角 + 褪色黑场：一次像素遍历（256 行分条）
    ※ 有 LUT 时：LUT 代替逐通道曲线；filmGrade / redHot / fadedBlack 跳过（避免 double）
    ※ 同时采样光晕掩码与紫边掩码（1/4 分辨率）
2.5 紫边（fringe，仅 CCD R）：高光边缘的紫色镶边
3.  光晕（halation）：高光提取 → 堆栈模糊 → SCREEN 叠加
4.  漏光（lightLeak）：按种子生成的暖色光斑，SCREEN 叠加
5.  锐化 USM（sharpenAmount）：收尾 unsharp mask
6.  水印（可选，默认开）：右下角打「代号 · 影调」（如 FXN R · 富士暖调）
```

### 3.2 阶段 1：线性色调（ColorMatrix）

`FilmProfile.toneMatrix()` 按以下顺序后乘（postConcat）四个矩阵：

| 矩阵 | 公式 | 说明 |
|---|---|---|
| 白平衡 `wbGains[R,G,B]` | 对角增益 | 如 CCD R 冷白平衡 `0.965 / 1.0 / 1.07` |
| 饱和 `saturation` | 标准亮度权重饱和矩阵（Rec.709：R 0.2126 / G 0.7152 / B 0.0722） | 1.0 正常，0 = 黑白 |
| 色温 `warmth`（−1…1） | R 增益 `1 + w×0.12`，B 增益 `1 − w×0.12` | 正数偏暖 |
| 对比 `contrast` + 亮度 `brightness` | 绕 0.5 中灰缩放；`offset = (1−c)×127.5 + b×255` | |

### 3.3 阶段 2：逐通道特征曲线

`FilmProfile.curveLuts()` 生成 3×256 查找表（每通道一条）。标准曲线公式：

```
y = W · t^g / (t^g + m^g)，再叠加黑场抬升
t = 输入亮度 0…1；g = curveGamma（每通道），m = curveMid（每通道，一般 0.45–0.55）
```

**交叉色调**：三通道的 g / m 不同时，暗部与高光会偏向不同色相（例如 FQS R：暗部青绿、高光暖），这是「胶片感」与「套一层颜色」的本质区别。

两种曲线模式：

- **标准 S 曲线**（默认）：上式 + 黑场抬升 `blackLift`（0…0.25，最黑处不再纯黑，呈褪色灰黑）+ 白场缩放 `whiteScale`（0.85…1.0，高光柔和压顶）+ 高光硬裁（`highlightKnee < 1` 时，超过 knee 的部分按 `highlightSlope` 继续走；CCD R：knee 0.88 / slope 1.5，高光说裁就裁）。
- **柔和肩部曲线**（`filmShoulder = true`，一次性/闪光）：aub `filmCurve`——中段轻微 S（0.22 混合）+ 0.70 以上的指数肩部，高光奶油般化开、不硬裁。开启时忽略 `curveGamma / curveMid / blackLift`（黑场改由 `fadedBlack` 管）。

其他逐像素项（同一遍遍历内完成）：

| 项 | 参数 | 说明 |
|---|---|---|
| 闪光 `flash` | 径向衰减（中心增益 2.0 → 边缘 0.28），线性光里算 | 仅 CCD R / F1 系 |
| 红色格外艳 `redHot` | 0…1 | R 是最亮通道时额外加红（CCD R 0.08） |
| 后期染色 `filmGrade` | bool | 一次性式：暖调、黄高光、绿暗部，饱和向两端衰减 |
| 褪色黑场 `fadedBlack[R,G,B]` | 每通道 0…1 | 终值 = `fb + v×(1−fb)`，黑永远到不了纯黑（一次性 R 0.045 / G 0.050 / B 0.050） |
| 横向色散 `chromaticAberration` | 0.006 | 红蓝通道在边角的半径偏移（一次性） |
| 边角柔焦 `cornerSoften` | 0…1 | 向低分辨率模糊副本混合的强度 |

### 3.4 颗粒：cinegrain 模型（v1.9.1 重写）

不是逐像素白噪点，而是**亮度加权的多尺度成团值噪声**，模拟胶片染料云：

- **亮度钟形权重** `grainLuminanceWeight(lum, rolloff)`：峰值在亮度 0.40，亮部紧收、暗部 3% 以下归零。公式为高斯钟形 `exp(−0.5·d²)`（`d = (lum−0.40)/r`）乘以暗部压制项 `min((lum/0.40)^0.18, 1) · smoothstep(0, 0.03, lum)`。`rolloff`：MIDTONE 0.25，SHADOW 0.35。
- **三档成团值噪声**（value noise：格点哈希 + smootherstep 五次插值，返回 [−1, 1]）：细（cell）+ 中（2.3×）+ 粗（4×，约 8px，染料云成团），权重 1 / 0.5 / 0.4。各档不相关，均方根只比原来高约 6%，峰值强度不变。
- **彩色颗粒** `grainChroma`：另一档值噪声（R/B 两路，G 取 −0.5×(R+B)），同样按亮度钟形加权。CCD R 暗部斑驳 0.033，一次性微量 0.019，黑白 0。
- **分辨率缩放**（v1.18.0）：颗粒 cell 按输出分辨率缩放，`resScale = max(w,h)/4096`，`grainCell = profile.grainCell × resScale`（下限 1px）。颗粒是胶片的物理属性，相对尺寸应随画面走；裁切焦段（35/50/85mm 长边更小）cell 跟着变小，颗粒相对尺寸不变。
- **权重模式** `GrainWeight`：`MIDTONE`（中间调最强，一次性/35mm/黑白，`0.35 + 0.65·4L(1−L)`）与 `SHADOW`（暗部最强、亮部干净，CCD 的斑驳彩色噪点，`1 − smoothstep(0.05, 0.6, L)`）。

颗粒种子 = 拍摄时间戳（`captureDate.time`），同一张照片的颗粒确定、可复现；相册二次换滤镜时用同一粒种子重跑。

### 3.5 光晕、漏光、锐化、紫边

| 阶段 | 实现 | 关键参数 |
|---|---|---|
| 光晕（halation） | 高光掩码（亮度 > **0.82** 才采样，1/4 分辨率）→ 掩码缩到 10% 并堆栈模糊（复用底包 `BlurBitmap`）→ `SCREEN` 叠加，alpha = `halationStrength × 255` | 强度 0…1；色温 `halationWarmth`（0…1，越大越偏红橙；光晕色 = R 255 / G 110+90×(1−warmth) / B 40，即光的颜色本身，不是红色） |
| 漏光（lightLeak） | 按种子生成的暖色光斑位图 → `SCREEN` 叠加，alpha = `lightLeakStrength × 200` | 强度 0…1；每张照片位置不同（种子驱动） |
| 锐化 USM | 收尾 unsharp mask；半径按图片尺寸算（`unit = 长边/1600`，`radius = max(1, 1.5×unit)`） | `sharpenAmount`（全部 14 台都有，0.3 为主；CCD R 0.6，LEICA 0.4）；裁切档额外 `sharpenBoost` 1.0…1.5（裁切后像素少，观感上更需要锐化） |
| 紫边（fringe） | 高光边缘的紫色镶边，单独一遍 | 仅 CCD R，强度 1.0（aub 配方强度） |

### 3.6 水印

可选（设置开关，默认开），最后一步做，盖在所有影调之上。右下角，等宽字体、暖白（`#F5F1E8`，alpha 230）、带阴影；字号与边距按长边缩放（4096px 图字高约 68px）。文字 = `cameraCode · cameraTone`（影调为空时只打代号）。水印是烤进照片像素的，不是 UI 叠层；叠加模式下打叠加相机的名字。

### 3.7 性能

- **多线程**（v1.8.0）：逐像素循环（主遍历 / USM / 紫边 / 盒式模糊）改成 4 线程并行（条带分块，只写自己的行和掩码行），输出与单线程逐字节一致（颗粒是 `valueNoise(x, y, seed)`，同一像素谁算结果都一样）。小米 15 Pro（8 核）上主循环约 2.5–3.5 倍加速；4 线程是速度与功耗的折中。
- **分条处理**：颗粒的像素遍历按 256 行分条，避免一次性分配整张图的 IntArray。
- **内存**：长边超 4096 先下采样；裁切档用 `BitmapRegionDecoder` 只解码中心区域（见 §7），不解整张图。

---

## 4. FilmProfile：一个「胶片机」就是一份参数档案

`app/src/main/java/com/lin/filmcam/film/FilmProfile.kt`，`data class FilmProfile`。设计参考 Delectible/Darkroom（档案 = 参数 + 3D LUT + 逐通道曲线）与 523co/aub-camera（每种模式是一组可调参数）。

**加新相机 = 新建一个 FilmProfile（参数 + 可选 .cube 文件），不用改管线代码，也不用写 if-else 分支。** 选择器卡片会自动多一张。

### 4.1 全部参数（按管线阶段分组）

| 分组 | 参数 | 类型/范围 | 说明 |
|---|---|---|---|
| 标识 | `id` | String | 唯一 id，写进文件名后缀与 EXIF UserComment |
| | `cameraCode` / `cameraTone` | String | 选择器显示的代号与影调（如 `FXN R` / `富士暖调`） |
| | `cartoonResId` | drawable id | 选择器卡通图 |
| | `lutAsset` | String? | 内置 3D LUT（assets 里的 .cube 文件），`null` = 不用 LUT |
| 线性色调 | `wbGains[3]` | FloatArray | 白平衡增益 [R,G,B] |
| | `saturation` | Float | 饱和度，1.0 正常 |
| | `warmth` | Float，−1…1 | 色温，正数偏暖 |
| | `contrast` | Float | 对比，1.0 正常 |
| | `brightness` | Float，−1…1 | 亮度 |
| 特征曲线 | `curveGamma[3]` / `curveMid[3]` | FloatArray | 每通道曲线指数 / 中点 |
| | `blackLift` | Float，0…0.25 | 黑场抬升 |
| | `whiteScale` | Float，0.85…1.0 | 白场缩放 |
| | `redHot` | Float | 红色格外艳 |
| | `highlightKnee` / `highlightSlope` | Float | 高光硬裁拐点 / 斜率（knee=1 关闭） |
| | `filmShoulder` | Boolean | 柔和肩部曲线（一次性/闪光） |
| | `fadedBlack[3]` | FloatArray | 褪色黑场 |
| | `filmGrade` | Boolean | 一次性式后期染色 |
| | `flash` | Boolean | 闪光灯（径向衰减） |
| 柔焦/锐化 | `soften` | Boolean | 轻微柔焦（CCD） |
| | `sharpenAmount` | Float | 锐化 USM，0 = 关闭 |
| | `fringeStrength` | Float | 紫边，0 = 关闭 |
| | `cornerSoften` | Float，0…1 | 边角柔焦 |
| | `chromaticAberration` | Float | 横向色散（0.006） |
| 颗粒 | `grainStrength` | Float，0…1 | 颗粒强度，主开关 |
| | `grainCell` | Float（px） | 颗粒 cell，约 2–3px 成团 |
| | `grainAmp` | Float | 峰值亮度颗粒幅度（aub 一次性配方 0.055） |
| | `grainWeight` | MIDTONE / SHADOW | 颗粒亮度权重 |
| | `grainChroma` | Float | 成团彩色颗粒幅度 |
| 暗角 | `vignetteStrength` | Float，0…1 | 暗角强度 |
| 光晕 | `halationStrength` | Float，0…1 | 光晕强度 |
| | `halationWarmth` | Float，0…1 | 光晕色温 |
| 漏光 | `lightLeakStrength` | Float，0…1 | 漏光强度 |
| 预览近似 | `previewTint` / `previewTintAlpha` | Int / Float 0…0.25 | 预览色罩颜色与不透明度 |
| | `previewVignetteAlpha` / `previewGrainAlpha` | Float 0…1 | 预览暗角 / 颗粒不透明度 |

### 4.2 有 LUT 与无 LUT 的两条子管线

| | 有 LUT（9 台） | 无 LUT（5 台：CCD R、GRD R、Inst C、LEICA、HASSELBLAD） |
|---|---|---|
| 颜色/影调 | 完全由 LUT 定 | 走参数化管线（线性色调矩阵 + 逐通道曲线） |
| 跳过的环节 | 档案的线性色调矩阵、逐通道曲线、`filmGrade`、`redHot`、`fadedBlack`（避免 double） | — |
| 保留的环节 | 用户色温/曝光（LUT 之前）+ 颗粒/暗角/光晕/漏光（LUT 之后） | 全部 |

---

## 5. 3D LUT 系统

### 5.1 文件与来源

`app/src/main/assets/luts/`，共 9 个 `.cube` 文件（Adobe .cube 格式，`LUT_3D_SIZE 33`，即 33³ = 35,937 个采样点 × RGB）。

| LUT 文件 | 对应相机 | 来源 | 大小 |
|---|---|---|---|
| `fxnr.cube`、`dfuns.cube`、`dqs.cube`、`s67.cube`、`classicu.cube`、`cpm35.cube`、`kv88.cube` | FXN R、D FunS、DQS、S 67、Classic U、CPM35、KV88 | t3mujinpack HaldCLUT 烤出（MIT） | 各约 328 KB |
| `fqsr.cube` | FQS R | spektrafilm 烤出：Superia X-Tra 400 + Fuji Crystal Archive Type II 印纸，`stops_above_midgray=3.0`（CC BY-SA 4.0） | 约 1.4 MB |
| `nt16.cube` | NT16 | spektrafilm 烤出（同上，CC BY-SA 4.0） | 约 1.4 MB |

> 注意：spektrafilm 是 GPL-3.0，**只用了它烤出来的 LUT 文件（数据），没有复制引擎代码**。t3mujinpack 为 MIT。

### 5.2 加载与采样（CubeLut.kt）

- 解析：读 `LUT_3D_SIZE` 与 `DOMAIN_MIN/MAX`，校验数据点数 = `size³×3`，否则抛异常。
- 采样：`sample(r, g, b)` 做**三线性插值**（8 个角点取样）。`sampleInto()` 是零分配版本，供逐像素循环调用。
- `toCubeLut(size = 33)`：把一个参数化档案（线性色调 + 曲线）采样成一个 3D LUT，供导出 / 与 .cube 导入对称。
- 烘焙工具链（spektrafilm）：Python venv 在 `reference/spektrafilm/.venv`。**已知坑：CLI 的 `--stops-above-gray` 参数在 0.3.4 里是坏的（静默忽略），必须用 `--from spec.toml` + `stops_above_midgray` 烘焙。**

### 5.3 预览里的 LUT（GPU）

`LutPreviewEffect.kt`：PreviewView 是 TextureView（API 33+），挂一个 `RenderEffect`，内含一段 AGSL shader——先按用户色温/曝光调，再查 LUT。

- LUT 以 2D 位图形式传给 shader：33³ 的 LUT 打包成一张 **1089×33** 的图，像素 `(r + g×33, b) = LUT[b][g][r]`；shader 里对 8 个角点取样再三线性插值。
- 只在 Android 13+（API 33，RuntimeShader）可用；低版本回落到原来的色罩近似。
- 叠加模式：LUT shader 与调色盘 shader 用 `RenderEffect.createChainEffect(paletteEffect, lutEffect)` 链起来（胶片在前、盘在后，与成片顺序一致）。

---

## 6. 14 台相机一览

顺序即选择器顺序（`FilmLooks.ALL`）。参数为当前值（v1.17.0 统一收过一轮：颗粒强度/幅度、暗角、光晕 ×0.75，彩色颗粒 ×0.6；各台之间的相对强弱不变）。

| 代号 | 影调 | LUT | 颗粒强度/幅度 | 暗角 | 光晕 | 漏光 | 锐化 | 备注 |
|---|---|---|---|---|---|---|---|---|
| FXN R | 富士暖调 | ✓ | 0.525 / 0.038 | 0.225 | 0.188 | 0 | 0.3 | NC 经典负片，高光暖、暗部微冷 |
| FQS R | 晴天外景 | ✓ | 0.525 / 0.030 | 0.150 | 0.150 | 0 | 0.3 | 富士 Superia，青绿暗部 + 暖高光 |
| CCD R | Y2K闪光 | — | 0.750 / 0.022 | 0.225 | 0 | 0 | 0.6 | 冷白平衡、闪光、紫边、暗部斑驳颗粒 |
| GRD R | 理光蓝绿 | — | 0.600 / 0.034 | 0.225 | 0.112 | 0 | 0.3 | 冷调，绿暗部 |
| D FunS | 柯达高饱和 | ✓ | 0.675 / 0.041 | 0.315 | 0.300 | 0.5 | 0.3 | 一次性，艳 |
| DQS | 平价一次性 | ✓ | 0.675 / 0.045 | 0.338 | 0.225 | 0.5 | 0.3 | 一次性，平褪 |
| S 67 | 美食黄调 | ✓ | 0.525 / 0.038 | 0.112 | 0.225 | 0 | 0.3 | Portra 400，最浓暖黄 |
| Classic U | 日落夜景 | ✓ | 0.750 / 0.060 | 0.375 | 0.375 | 0.3 | 0.3 | 最重的一台（颗粒/暗角/光晕都最高） |
| NT16 | 蓝调时刻 | ✓ | 0.525 / 0.038 | 0.300 | 0.262 | 0 | 0.3 | 800T 钨丝夜景片；2383 打印 LUT 提亮中间调约 +0.23，白天易过曝 |
| CPM35 | 室内暖黄 | ✓ | 0.450 / 0.030 | 0.150 | 0.150 | 0 | 0.3 | Portra，通体暖黄、暖灰浮黑 |
| Inst C | 拍立得 | — | 0.225 / 0.015 | 0.188 | 0.165 | 0 | 0.35 | 最轻颗粒 |
| KV88 | 日系清冷 | ✓ | 0.450 / 0.030 | 0.112 | 0 | 0 | 0.3 | 清冷 |
| LEICA | 德味浓郁 | — | 0.375 / 0.030 | 0.112 | 0.150 | 0 | 0.4 | 浓/饱和/高反差/深黑/品红倾向 |
| HASSELBLAD | 自然真实 | — | 0.225 / 0.022 | 0.188 | 0 | 0 | 0.3 | HNCS，中性/克制/阴影开阔 |

影调依据：DAZZ 用户指南/测评 + 所模拟的真实胶片/相机的公开色彩特性（专项调研 `research_notes/dazz-9-cameras-real-tone-20261127-1437/report.md` 与 `leica-hasselblad-tone-data-20261128-0118/report.md`）。关键区分点是**交叉色调的方向**，不是整体冷暖。DAZZ 没有公开数值参数，这里的参数是按描述转成的算法起点，真机实拍后按台微调。

---

## 7. 焦段系统：镜头切换 + 数字裁切

六档：**14 / 24 / 35 / 50 / 85 / 120mm**，倍率 0.6× / 1× / 1.5× / 2× / 3.5× / 5×。

| 焦段 | 性质 | `cropFactor` | `zoomRatio`（逻辑相机） |
|---|---|---|---|
| 14mm | 超广角原生镜头 | 1.0 | 0.6× |
| 24mm | 主摄原生镜头（默认） | 1.0 | 1× |
| 35mm | 主摄裁切 | 24/35 ≈ 0.686 | 1× |
| 50mm | 主摄裁切 | 24/50 = 0.48 | 1× |
| 85mm | 主摄裁切（数字裁切，画质下降，取景框右上角标注提醒） | 24/85 ≈ 0.282 | 1× |
| 120mm | 5× 潜望长焦原生镜头 | 1.0 | 5× |

### 7.1 预览

预览始终显示当前镜头的完整视野（不整体放大）；裁切档在取景器上叠一个 `CropFrameView`——框外半透明压暗（v1.50.0：30% 黑），框内就是最终成像区域。框 = 以取景器中心为中心、宽高各 × `cropFactor` 的矩形（保持 3:4 比例）。切换焦段时只有框的大小变（250ms 减速动画），背景全景不动。辅助线（九宫格）开时只画在成片区域里（全幅满屏、裁切只在框内）。

### 7.2 成片

`ImageSaver.cropCenterRegion()`：**只解码 JPEG 的中心区域（全分辨率）**，不解整张图（50MP 原图整张解码要 200MB+ 内存；区域解码只占框内那份）。中心裁切与方向无关（对称），直接按存储尺寸算中心矩形；方向交给 `rotateIfNeeded` 转正。输出长边封顶 4096：35mm 的框本身就超过 4096，采样到 4096 以内再进管线；50mm/85mm 的框在 4096 以内，全分辨率保留。

### 7.3 分辨率现状（已知问题）

**当前实测成片约 12.5MP（3072×4096），不是 50MP。** 原因：`PREFER_HIGHER_RESOLUTION_OVER_CAPTURE_RATE` 并不能让 HAL 选出 50MP——HAL 不把 50MP 暴露为标准 JPEG 输出尺寸（50MP 一般只在 API 31+ 的高分辨率输出尺寸里）。v1.15.1 已加显式最大 JPEG 尺寸请求（`CamConfig.getMaxJpegSize()`），但 2026-11-30 的实机截图仍显示 50mm 成片为 1475×1966（约 12.5MP 级），说明该路子未生效；要强制 50MP 需要换一条路线（待定）。

---

## 8. 全局参数：色温与曝光

这两个是**全局参数，不随胶片机切换重置**；拍照瞬间由调用方锁定传入。

### 8.1 色温（ColorTemperature.kt）

- 范围 2500–9000 K，基准 5500 K（`REFERENCE_KELVIN`），`null` = 自动（不加色温偏移）。
- 矩阵：Tanner Helland 的 Kelvin→RGB 近似算出当前色温与基准色温的 RGB，增益 = 参考光源 / 当前光源，**绿通道归一化为 1**（避免整体亮度漂移）。即只调 R/B 相对增益，不动亮度。
- 在管线里的位置：阶段 1，档案色调矩阵之后、LUT 之前（有 LUT 时也保留）。

### 8.2 曝光（后处理曝光）

- 范围 −2…+2 EV，1/3 档步进。矩阵增益 = **2^EV**（`ColorTemperature.exposureMatrix`），三通道同乘。
- 这是**后处理曝光**，不是相机硬件曝光补偿。取景器里的 EV 浮层（点对焦后出现、2 秒隐藏）与相机模式参数行的曝光入口共用同一个状态 `filmController.exposureEv`，不存在两套曝光参数。
- 在管线里的位置：阶段 1，色温矩阵之后。

---

## 9. 调色盘：iOS 摄影风格（Photographic Styles Gen 2）

`app/src/main/java/com/lin/filmcam/film/Palette.kt`。复刻 iOS 摄影风格第二代的调色盘，只在**原画模式**可用。

### 9.1 三个轴 + 强度

| 轴 | 盘上方向 | 范围 | 含义 |
|---|---|---|---|
| 色调 Tone（纵轴） | 上更亮、影调更平；下更暗、反差更大 | −100…100 | 亮度 + 对比 |
| 色彩 Color（横轴） | 左去饱和（到头是黑白）；右色彩更深 | −100…100 | 饱和度 |
| 强度 Palette（竖向滑杆） | — | 0…100 | 盘的效果打几折；0 = 盘完全不起作用 |
| 底色暖度 Warmth | 不在盘上调，是风格本身的性格 | −100…100 | 冷暖底色 |

### 9.2 矩阵（Palette.colorMatrix）

顺序：**色调（亮度+对比）→ 色彩（饱和度）→ 底色暖度（冷暖）**。三个量都先按 `强度/100` 缩放再夹到范围里；强度 0 或三者全为 0 时返回单位矩阵（等于没动）。

- **色调**：亮度 `t×0.002`（±0.2），对比 `1 − t×0.003`（0.7…1.3），绕 0.5 转。`offset = (0.5 − 0.5×contrast + brightness) × 255`。
- **色彩**：饱和度。正向 `1 + c×0.005`（+100 → **1.5**，v1.25.0 之前是 2.0——拖到右下角整个画面会发绿：饱和拉满后暖色先顶到 255 被钳住，绿通道相对抬头，低色调的高反差再把这个偏色放大）；负向 `1 + c×0.01`（−100 → 0，真黑白）。
- **暖度**：R 增益 `1 + w×0.0025`，B 增益 `1 − w×0.0025`（±100 → ±25%）。

**与苹果的差异（已核对，见 `research_notes/ios-photographic-styles-palette-verify-20261128-1535/report.md`）**：苹果的色调是阴影加权的影调映射（HDR 强度），不是全局亮度+对比；色彩是色相选择性的调色板，不是全局饱和；Gen 2 没有 Warmth 参数，暖度是藏进调色板里的、且对肤色有选择性。这里的全局 ColorMatrix 只是粗方向近似，人像上误差最大。

### 9.3 16 种风格（预设值）

顺序照苹果挑选器（左→右）：底色在左，标准在中，心情在右。

| 风格 | 分组 | 色调 / 色彩 / 强度 / 暖度 | 盘面底色 |
|---|---|---|---|
| 冷调玫瑰色 Cool Rose | 底色 | 0 / 0 / 100 / −40 | 粉 (217,108,138) |
| 中性 Neutral | 底色 | 0 / 0 / 100 / −10 | 灰 (176,168,160) |
| 玫瑰金色 Rose Gold | 底色 | 0 / 0 / 100 / +25 | 粉橙 (226,158,138) |
| 金色 Gold | 底色 | 0 / 0 / 100 / +50 | 金黄 (232,178,74) |
| 琥珀色 Amber | 底色 | 0 / 0 / 100 / +60 | 橙 (255,138,61) |
| 明亮 Bright（iOS 26 新增） | 底色 | 0 / 0 / 100 / +10 | 浅橙 (255,182,110) |
| 标准 Standard | 标准 | 0 / 0 / **0** / 0 | 棕 (205,170,135) |
| 耀目 Vibrant | 心情 | +20 / +60 / 100 / 0 | 橙红 (255,110,60) |
| 自然 Natural | 心情 | 0 / +10 / 100 / 0 | 浅棕 (222,178,130) |
| 珠光 Luminous | 心情 | +40 / +20 / 100 / +15 | 米黄 (240,205,150) |
| 反差色 Dramatic | 心情 | −50 / +30 / 100 / 0 | 暗紫 (110,90,105) |
| 安静 Quiet | 心情 | −10 / −30 / 100 / +20 | 灰蓝 (140,150,168) |
| 温馨 Cozy | 心情 | −10 / +40 / 100 / +40 | 暖棕 (210,140,88) |
| 空灵 Ethereal | 心情 | +30 / −20 / 100 / −30 | 淡紫 (180,175,210) |
| 柔和黑白 Muted B&W | 心情 | 0 / −100 / 100 / 0 | 灰 (150,150,150) |
| 黑白对比 Stark B&W | 心情 | −30 / −100 / 100 / 0 | 深灰 (90,90,90) |

> **诚实说明**：除标准（0/0/0）外，苹果不公布任何风格的数值，以上除「底色色调/色彩归 0」外均为拟的起步值。底色归 0 的依据是 GSMArena（iPhone 16 Plus 评测，单源）：心情风格三个参数都有预设值（Palette 恒为 100），底色风格只改 Palette、色调/色彩默认都是 0。金色 −61/100 是 Huxsterized 的一条用户配方（不是默认值），同一作者另一张照片的金色配方是 +49/100，互相打架。不要把这张表当成苹果官方值。

### 9.4 成片应用

`ImageSaver.applyPalette()`：解码 → 转正 → 套 `Palette.colorMatrix()`（色调/色彩/强度 + 当前风格的底色暖度）→ 重新编码 JPEG → EXIF 抄回。只做色调+饱和两件事，不碰颗粒/晕影/暗角/锐化。盘不起作用（强度 0 或三者全为 0）时跳过，成片就是相机原生 JPEG，不重新编码。

**顺序**：胶片在前、调色盘在后（叠加态与相册二次换滤镜都是这个顺序）。

---

## 10. 人像保护（FaceBrighten，v1.10.0）

`app/src/main/java/com/lin/filmcam/film/FaceBrighten.kt`。六步方案里的 #1/#2/#3/#5，参数是调研综合起点（Pixel / iPhone / DaVinci / Capture One / darktable），不是厂商实测值。

### 10.1 流程

1. **检测**：在转正后的图上，用 ML Kit 人脸检测（`FaceDetection`，16.1.7）。检测图先缩到长边 1024（`DETECT_LONG_EDGE`），超时 3 秒（`DETECT_TIMEOUT_SEC`）——超时/失败/无脸/开关关了 = 不处理，走正常流程。
2. **算增益** `computeFaceEv`：按脸部亮度统计出有符号的人脸增益——脸暗提亮（上限 **+0.7 EV**，`MAX_LIFT_EV`）、脸亮压暗（上限 **−0.5 EV**，`MAX_DARKEN_EV`，拐点 0.75）。换算成线性增益 `2^faceEv`。
3. **建遮罩** `buildMask`：低分辨率羽化遮罩（宽 256，`MASK_W`；高按比例），0…1。
4. **应用**：遮罩与 faceEv 传进 `FilmProcessor.process()`，在主遍历里逐像素应用；即使 faceEv = 0 也传遮罩（给 LUT 后的高光保护用）。

### 10.2 管线内的六层保护（FilmProcessor 常量）

| # | 机制 | 参数 |
|---|---|---|
| #3 | 肩部压平（LUT 之前）：脸部亮度超过拐点就开始压缩 | 拐点 0.6，超过部分保留 65%（压掉 35%） |
| #1 | 高光软截断（LUT 之后）：脸部亮度超过拐点就开始压向天花板 | 拐点 0.78，天花板 0.93（不压到 1.0，留纹理），强度 0.8（压掉超限部分的 80%） |
| #2 | 高光去饱和：亮度越接近白，去饱和越强 | 上限 60% |
| #5 | 肤色钳制：往肤色线推 20% | 因子 0.0562（= 0.2 / (1.6² + 1)） |

另外取景器里有独立的预览人脸优先 AE（`FaceMeteringAnalyzer`），与成片的人像保护是两套东西。

---

## 11. 全自动模式（AutoMode，v1.14.0）

`app/src/main/java/com/lin/filmcam/film/AutoMode.kt`。按取景画面的光线自动挑相机、自动调曝光。**规则是启发式的（不是 AI 识图）**，输入是取景帧测到的场景数据 `SceneStats`（平均亮度、冷暖、人脸、时间）。

### 11.1 选相机（decideCamera）

| 条件 | 选谁 | 场景类别 |
|---|---|---|
| 平均亮度 < 0.22（夜里） | NT16（800T 夜景片） | night |
| 最近 3 秒内取景里有人脸 | S 67（Portra 400，人像） | portrait |
| 偏暖 > 0.18 且亮度 > 0.4（日落） | Classic U | golden |
| 偏暖 > 0.07 | FXN R | warm |
| 偏冷 < −0.07（阴天） | LEICA | cool |
| 其他 | FQS R | daylight |

阈值说明：亮度是取景 Y 平面均值（0…1），相机 AE 的目标在 0.45 左右，所以亮/暗分界取 0.6 / 0.25；冷暖是 YUV 的 V−U 差，AWB 会削弱这个信号，所以阈值取小一点（暖 > 0.07、金黄 > 0.18、冷 < −0.07）。都是先凭经验给的初值。

### 11.2 曝光（decideExposure）

只做**后处理曝光**（不动相机硬件曝光）：亮场景（> 0.6）压 0.3，暗场景（< 0.25）提 0.3；NT16 在白天（亮度 > 0.45）额外再压 0.3——它的 2383 打印 LUT 提亮中间调约 +0.23，白天用会过曝；夜里用 NT16 不压。结果按 1/3 档取整，夹在 −1…+1 EV。

手动选过相机后，切换场景类别时自动模式恢复选片。

---

## 12. 预览近似：所见即所得的边界

`MainActivity.applyFilmPreview()`。

- **相机模式**：先试 GPU LUT 预览（Android 13+ 且有 LUT 的档案才挂得上，`LutPreviewEffect.applyTo`）；无 LUT 的档案用轻量近似——色罩（`previewTint` + `previewTintAlpha`）+ 暗角遮罩（`previewVignetteAlpha`）+ 颗粒浮层（`previewGrainAlpha`）。颗粒 cell 按输出分辨率缩放的规则（§3.4）意味着预览（低分辨率）与成片（高分辨率）天然用不同的有效颗粒尺寸。
- **原画模式**：不上任何胶片影调（清掉 LUT shader、所有色罩、暗角），预览就是相机原生画面；再套调色盘（`PalettePreviewEffect`，与成片同一个矩阵），拖盘实时见效。
- **叠加模式**：LUT shader 与调色盘 shader 用 `RenderEffect.createChainEffect` 链起来。

**预览与成片的差异是结构性的**：预览没有真实的逐像素颗粒、光晕、漏光、锐化与紫边，只有近似。调色盘的色调/色彩/强度是唯一逐数相同的量。

---

## 13. 存储、相册与二次换滤镜

### 13.1 落盘

默认存储位置时，成片存到应用私有相册目录（`getExternalFilesDir(Pictures)/影/`），**系统相册看不到**；卸载 App 会清除未导出的照片。导出是手动的（复制到系统相册 `Pictures/影`，EXIF 保留，重复导出覆盖）。

### 13.2 底片（Negative）

「保留原始照片」开关（默认关）开时，拍照会再存一张未处理的原片（文件名 `_orig` 后缀）。**只有开了开关的照片才有底片，才能二次换滤镜；没开的照片永远换不了。** 原画模式无叠加的照片没有底片（`saveOriginalPhoto` 要求 `filmLook != null`）。

### 13.3 相册二次换滤镜（AlbumRefilter）

`album/AlbumRefilter.refilterJpeg()`：解码底片 → EXIF 转正 → `FilmProcessor.process`（新相机胶片管线）→ 再叠加该照片存的调色盘数值（胶片在前、盘在后）→ 编码 + EXIF 保留。颗粒种子 = 拍摄时间戳（与拍照时同一粒种子）。换滤镜后 `isExported` 清掉（旧导出是旧影调）。

**已知限制**：重跑时色温/曝光按自动/0（Photo 表没存这两个字段）；人像保护不重跑（拍照时的人脸遮罩没存）；叠加相机不保留（换滤镜后叠加被新相机替换）；分享仍分享原文件（不带相框）。

### 13.4 相框（FrameRenderer）

只记 `editRecipe` JSON 里的 `frameId`，详情页看图带框、导出时烤进 JPEG，网格缩略图不带框。4 个内置相框：无 / 白边（短边 3% 白边）/ 拍立得（米白 #FAFAF5，下边 12%）/ 胶片齿孔（上下 8% 黑条 + 浅灰圆角小孔）。

### 13.5 EXIF

成片重编码后抄回的 EXIF 标签（`FILM_EXIF_TAGS_TO_COPY`）：方向归 1（方向已烤进像素），尺寸按新图重写；`UserComment` 写 `影 · {displayName}`（标记这张是胶片机烤过的）。

---

## 14. 关键文件索引

| 文件 | 职责 |
|---|---|
| `film/FilmProcessor.kt`（1200 行） | 成片逐像素管线（§3）：色调、曲线、颗粒、光晕、漏光、锐化、水印、人像保护 |
| `film/FilmProfile.kt`（320 行） | 胶片档案数据结构 + 线性色调矩阵 + 逐通道曲线 LUT（§4） |
| `film/FilmLooks.kt`（582 行） | 14 台相机参数（§6） |
| `film/CubeLut.kt`（236 行） | .cube 解析 + 三线性插值采样（§5.2） |
| `film/LutPreviewEffect.kt`（210 行） | 预览 GPU LUT shader（AGSL，API 33+）（§5.3） |
| `film/PalettePreviewEffect.kt` | 预览调色盘 RenderEffect |
| `film/Palette.kt`（193 行） | 调色盘矩阵 + 16 风格预设（§9） |
| `film/ColorTemperature.kt` | 色温（Kelvin→RGB）与曝光（2^EV）矩阵（§8） |
| `film/FaceBrighten.kt`（271 行） | ML Kit 人脸检测 + 遮罩 + 双向增益（§10） |
| `film/AutoMode.kt`（100 行） | 全自动选相机 + 曝光规则（§11） |
| `film/FilmController.kt`（418 行） | 状态中心：当前相机、焦段、色温/曝光、调色盘、叠加、开关（持久化 SharedPreferences） |
| `capturer/ImageSaver.kt`（880 行） | 落盘：EXIF、裁切、applyFilm、applyPalette、底片、相册入库（§2） |
| `capturer/ImageCapturer.kt`（298 行） | 快门瞬间锁定参数（§2.1） |
| `ui/CropFrameView.kt` | 取景器裁切框 + 九宫格绘制（§7.1） |
| `album/AlbumRefilter.kt` | 相册二次换滤镜（§13.3） |
| `album/FrameRenderer.kt` | 相框绘制（§13.4） |
| `app/src/main/assets/luts/` | 9 个 .cube 文件（§5.1） |
| `docs/ALBUM-PLAN.md`、`docs/V1.md` 等 | 相册方案与版本记录（项目 docs/ 目录） |
| `research_notes/` | 专项调研报告（影调、黑柔、DAZZ 焦段、iOS 调色盘核对等） |

---

## 15. 已知限制与待定项（工程师评审时请注意）

1. **成片分辨率**：当前实测约 12.5MP，不是 50MP（§7.3）。`getMaxJpegSize()` 的显式请求未生效；要强制 50MP 需要换路线。
2. **预览 ≠ 成片**：颗粒、光晕、漏光、锐化只在成片里真实计算；预览是近似（§12）。
3. **调色盘精度**：全局 ColorMatrix 只是 iOS 摄影风格的粗方向近似；苹果的色调是阴影加权、色彩是色相选择性的，这里都没有。风格预设值（除标准外）是拟的起步值，不是苹果官方值（§9.3）。
4. **黑柔滤镜**：已调研，未实现。结论是 LUT  alone 做不了（空间效应，需要阈值化高光模糊 + screen 混合）；推荐形态是可开关的镜头滤镜叠加层（Off/1/8/1/4/1/2，默认 1/4）。报告见 `research_notes/black-pro-mist-filter-research-20261128-0650/report.md`。
5. **人像保护参数**：六层保护的参数是调研综合起点，不是厂商实测值；需按实拍人脸效果微调（§10）。
6. **二次换滤镜限制**：色温/曝光不重跑、人像保护不重跑、叠加不保留（§13.3）。
7. **GPL 红线**：spektrafilm / SpektraLab 是 GPL-3.0，**引擎代码不得复制进本 MIT 项目**，只借鉴思路/结构与烤出来的 LUT 数据。
8. **镜头**：14/24/120mm 是物理镜头切换（CameraX zoom ratio 0.6×/1×/5×）；35/50/85mm 是主摄数字裁切（§7）。DAZZ 的 13/24/35/50/120mm 逻辑与此对应，但 DAZZ 是 iOS 专属，本项目是独立实现。
